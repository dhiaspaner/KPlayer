package kplayer.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kplayer.core.MediaPlayer
import kplayer.core.audio.AudioInterruption
import kplayer.core.event.PlaybackAction
import kplayer.core.event.PlaybackEvent
import kplayer.core.player.closeResources
import kplayer.core.player.EngineMediaPlayer
import kplayer.core.player.PlaybackEventOverflowException
import kplayer.core.player.PlaybackEventStream
import kplayer.core.player.PlaybackSessionControl
import kplayer.core.player.PlaybackSessionPolicy
import kplayer.core.state.eligibleForVideoPresentation
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackError
import kplayer.core.state.PlayerState
import kplayer.core.state.toPlaybackError
import kplayer.interruption.AppVisibility
import kplayer.interruption.PresentationDecision
import kplayer.interruption.responseFor
import kplayer.interruption.PlaybackDecision
import kplayer.interruption.DefaultPlaybackInterruptionHandler
import kplayer.interruption.InterruptionCause
import kplayer.interruption.InterruptionEvent
import kplayer.interruption.PlaybackInterruptionHandler
import kplayer.observers.InterruptionObserver

private class BackgroundTransition(
    var visibility: AppVisibility = AppVisibility.Backgrounded,
    var confirmed: Boolean = false,
    var awaitingClassification: Boolean = false,
    var allowEntry: Boolean = true,
    var pausedByGenericRule: Boolean = false,
    var leaveHint: PictureInPictureController.Report? = null,
)

private sealed interface SessionMessage {
    data class Command(
        val action: PlaybackAction,
    ) : SessionMessage

    data class Interruption(
        val event: InterruptionEvent,
    ) : SessionMessage

    data class HostReport(
        val report: PictureInPictureController.Report,
    ) : SessionMessage

    data class ConfirmGenericBackground(
        val transition: BackgroundTransition,
    ) : SessionMessage

    data class Recovery(
        val revision: Long,
    ) : SessionMessage

    data class PictureInPicture(
        val message: PipMessage,
    ) : SessionMessage
}

/**
 * Queue acceptance orders commands, host callbacks and lifecycle interruptions.
 * Audio-focus observations join that order when their flow collector submits them.
 * The engine authorizes commands inside the turn that performs their native effects.
 */
class KMediaManager<S : PlayerState<S>, P : MediaPlayer<MediaSource, S>>(
    val player: P,
    playbackInterruptionHandler: PlaybackInterruptionHandler,
    observers: List<InterruptionObserver>,
    val audioSessionCoordinator: AudioSessionCoordinator,
    scope: CoroutineScope,
    observerFactory: (PlaybackInterruptionHandler) -> List<InterruptionObserver> = { emptyList() },
) : MediaPlayer<MediaSource, S> {
    private val owner = CoroutineScope(context = scope.coroutineContext + SupervisorJob(parent = scope.coroutineContext[Job]))
    private val engine = player as? EngineMediaPlayer<*>
    private val fallback = if (engine == null) Channel<SessionMessage>(capacity = 1024) else null
    private val forwarded = PlaybackEventStream()
    override val events = engine?.events ?: forwarded
    override val state = player.state
    private val handler = playbackInterruptionHandler
    private val policy = handler as? DefaultPlaybackInterruptionHandler<*>

    val interruptionConfig get() = policy?.config
    private var background: BackgroundTransition? = null

    private fun reconcileEntry(
        returningToForeground: Boolean = false,
    ) {
        val transition = background ?: return
        if (!transition.confirmed || !transition.allowEntry) return
        val config = interruptionConfig?.value ?: return
        val rule = config.videoPolicy?.ruleFor(event = transition.visibility) ?: return
        if (rule.presentation != PresentationDecision.EnterPictureInPicture) return
        val cause = InterruptionCause.AppBackgrounded
        val entry = pictureInPicture.entry
        if (entry?.outcome == EntryOutcome.Failed && pictureInPicture.isCurrent(entry = entry)) {
            entry.outcome = EntryOutcome.Consumed
            if (transition.pausedByGenericRule) {
                val base = config.responseFor(cause = cause)
                policy?.reclassifyBackground(replacement = rule.unavailable?.resolve(base = base) ?: base)
                transition.pausedByGenericRule = false
            } else policy?.onBegan(cause = cause, rule = rule.unavailable)
        } else if (transition.pausedByGenericRule &&
            (returningToForeground || pictureInPicture.state.value.presentation == VideoPresentation.Active)
        ) {
            transition.pausedByGenericRule = false
            val replacement = rule.takeIf { it.playback == PlaybackDecision.Pause }?.resolve(base = config.responseFor(cause = cause))
            policy?.reclassifyBackground(replacement = replacement)
        }
    }

    val pictureInPicture: PictureInPictureController = PictureInPictureController(
        submit = { submit(message = SessionMessage.PictureInPicture(message = it)) },
        reportHost = { submit(message = SessionMessage.HostReport(report = it)) },
        scope = owner,
    )

    val playbackInterruptionHandler = object : PlaybackInterruptionHandler {
        override fun onEvent(
            event: InterruptionEvent,
        ) {
            submit(message = SessionMessage.Interruption(event = event))
        }
    }

    private fun interrupt(
        event: InterruptionEvent,
    ) {
        val backgroundCause = InterruptionCause.AppBackgrounded
        if (event !is InterruptionEvent.Began || event.cause != backgroundCause) confirmGeneric(transition = background)
        if (event is InterruptionEvent.Ended && event.cause == backgroundCause) {
            reconcileEntry(returningToForeground = true)
            background = null
            pictureInPicture.retireEntry()
        }
        if (event is InterruptionEvent.Began && event.cause == backgroundCause) {
            onBackgrounded(event = event)
        } else handler.onEvent(event = event)
    }

    val observers = observers + observerFactory(this.playbackInterruptionHandler)

    private var startedObservers = 0

    init {
        policy?.bindScope(owner = owner)
        policy?.acquireOnResume = audioSessionCoordinator::acquire
        policy?.dispatchRecovery = { submit(message = SessionMessage.Recovery(revision = it)) }
        engine?.installSession(policy = object : PlaybackSessionPolicy {
            override fun open() = startObservers()
            override fun command(
                action: PlaybackAction,
                control: PlaybackSessionControl,
            ) =
                process(message = SessionMessage.Command(action = action), control = control)
            override fun close() = closeSession()
        })
        if (fallback != null) {
            owner.launch(start = CoroutineStart.UNDISPATCHED) {
                player.events.collect(collector = forwarded::publish)
            }
            owner.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    startObservers()
                    for (message in fallback) {
                        process(message = message, control = null)?.let(block = player::onAction)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    forwarded.publish(event = PlaybackEvent.Failure(error = failure.toPlaybackError()))
                } finally {
                    closeSession()
                }
            }
        }
        owner.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                audioSessionCoordinator.interruptions.collect { change ->
                    val interruption = when (change) {
                        AudioInterruption.Began -> InterruptionEvent.Began(cause = InterruptionCause.AudioFocusLoss)
                        is AudioInterruption.Ended -> InterruptionEvent.Ended(
                            cause = InterruptionCause.AudioFocusLoss,
                            systemAllowsResume = change.systemAllowsResume,
                        )
                        AudioInterruption.DuckBegan -> InterruptionEvent.DuckBegan
                        AudioInterruption.DuckEnded -> InterruptionEvent.DuckEnded
                    }
                    submit(message = SessionMessage.Interruption(event = interruption))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (engine != null) engine.closeWithFailure(cause = failure) else fallback?.close(cause = failure)
            }
        }
        owner.coroutineContext[Job]?.invokeOnCompletion { release() }
    }

    private fun onBackgrounded(
        event: InterruptionEvent.Began,
    ) {
        val transition = background ?: BackgroundTransition().also { background = it }
        if (transition.leaveHint?.let { !pictureInPicture.isCurrent(report = it) } == true) {
            transition.visibility = AppVisibility.Backgrounded
        }
        transition.leaveHint = null
        val first = !transition.confirmed
        transition.confirmed = true
        if (event.visibility != AppVisibility.Backgrounded) transition.visibility = event.visibility
        val videoPolicy = interruptionConfig?.value?.videoPolicy
        if (first && transition.visibility == AppVisibility.Backgrounded &&
            videoPolicy?.entersWhenPlaying(event = AppVisibility.UserLeftApp) == true &&
            !videoPolicy.entersWhenPlaying(event = AppVisibility.Backgrounded)
        ) {
            // Resolve hints already admitted to this mailbox before committing a generic pause.
            transition.awaitingClassification = true
            if (submit(message = SessionMessage.ConfirmGenericBackground(transition = transition))) return
        }
        transition.awaitingClassification = false
        applyBackground(transition = transition)
    }

    private fun confirmGeneric(
        transition: BackgroundTransition?,
    ) {
        if (transition == null || transition !== background || !transition.awaitingClassification) return
        transition.awaitingClassification = false
        if (transition.visibility == AppVisibility.Backgrounded) applyBackground(transition = transition)
    }

    private fun applyBackground(
        transition: BackgroundTransition,
    ) {
        val cause = InterruptionCause.AppBackgrounded
        val rule = interruptionConfig?.value?.videoPolicy?.ruleFor(event = transition.visibility)
        val presenting = pictureInPicture.state.value.presentation != VideoPresentation.Inline
        val eligible = eligibleForEntry(transition = transition)
        val entry = pictureInPicture.entry
        val entryFailed = entry != null && pictureInPicture.isCurrent(entry = entry) &&
            (entry.outcome == EntryOutcome.Failed || entry.outcome == EntryOutcome.Consumed)
        if (rule == null || rule.whenPlaying && !eligible && !presenting && !entryFailed) {
            policy?.onBegan(cause = cause, rule = null) ?: handler.onEvent(
                event = InterruptionEvent.Began(cause = cause, visibility = transition.visibility),
            )
            rememberGenericPause(transition = transition, eligible = eligible)
            return
        }
        if (rule.presentation == PresentationDecision.KeepCurrent) {
            policy?.onBegan(cause = cause, rule = rule)
            rememberGenericPause(transition = transition, eligible = eligible)
            return
        }
        if (entryFailed) return
        if (rule.playback == PlaybackDecision.Pause || !eligible && !presenting) {
            policy?.onBegan(cause = cause, rule = rule)
        }
        if (eligible && !presenting) pictureInPicture.autoEnter()
    }

    private fun eligibleForEntry(
        transition: BackgroundTransition,
    ) = transition.allowEntry && (state.value.eligibleForVideoPresentation ||
        transition.pausedByGenericRule && policy?.onlyBackgroundInterrupts == true)

    private fun rememberGenericPause(
        transition: BackgroundTransition,
        eligible: Boolean,
    ) {
        if (transition.visibility == AppVisibility.Backgrounded && eligible && policy?.onlyBackgroundInterrupts == true) {
            transition.pausedByGenericRule = true
        }
    }

    private fun userLeft(
        report: PictureInPictureController.Report,
        event: PictureInPictureHostEvent.UserLeftApp,
    ) {
        val transition = background ?: BackgroundTransition().also { background = it }
        if (transition.visibility == AppVisibility.ScreenLocked || !transition.allowEntry) return
        val previous = transition.visibility
        transition.visibility = AppVisibility.UserLeftApp
        if (!transition.confirmed) transition.leaveHint = report
        val outcome = pictureInPicture.entry?.outcome
        if (eligibleForEntry(transition = transition) && (outcome == null || outcome == EntryOutcome.Retired)) {
            pictureInPicture.accept(event = event)
        }
        val policy = interruptionConfig?.value?.videoPolicy
        if (transition.confirmed && policy?.ruleFor(event = previous) !== policy?.ruleFor(event = transition.visibility)) {
            applyBackground(transition = transition)
        }
    }

    private fun startObservers() {
        for (observer in observers) {
            startedObservers++
            observer.start()
        }
    }

    private fun authorize(
        action: PlaybackAction,
        control: PlaybackSessionControl?,
    ): PlaybackAction? {
        confirmGeneric(transition = background)
        val manual = policy?.mayRequestFocusManually(action = action) == true && audioSessionCoordinator.allowsManualReacquisition
        val needsFocus = action == PlaybackAction.Play || action is PlaybackAction.Load
        if (needsFocus && (manual || policy?.needsAudioSession(action = action) != false)) {
            if (!audioSessionCoordinator.acquire()) {
                policy?.focusDenied()
                if (control != null) control.denied()
                else forwarded.publish(event = PlaybackEvent.Failure(error = PlaybackError.AudioSessionDenied))
                return null
            }
            if (manual) policy?.focusAcquiredManually()
        }
        if (action == PlaybackAction.Stop) audioSessionCoordinator.release()
        val accepted = if (policy != null) policy.onCommand(action = action) else action
        if (accepted == PlaybackAction.Pause || accepted == PlaybackAction.Stop) {
            background?.allowEntry = false
            pictureInPicture.retireEntry()
        } else if (accepted == PlaybackAction.Play) background?.allowEntry = true
        if (accepted is PlaybackAction.Load || accepted == PlaybackAction.Stop) {
            background = background?.takeIf { it.confirmed }?.let { BackgroundTransition(confirmed = true, allowEntry = false) }
            pictureInPicture.replaceVideoSession()
        }
        return accepted
    }

    private fun submit(
        message: SessionMessage,
    ): Boolean {
        if (engine != null) return engine.tryDispatchSession { control -> process(message = message, control = control) }
        val queue = checkNotNull(value = fallback)
        val sent = queue.trySend(element = message)
        if (sent.isFailure && !sent.isClosed) queue.close(cause = PlaybackEventOverflowException())
        return sent.isSuccess
    }

    /** The owning processor executes the authorized command in this same queue turn. */
    private fun process(
        message: SessionMessage,
        control: PlaybackSessionControl?,
    ): PlaybackAction? {
        policy?.control = control
        try {
            when (message) {
                is SessionMessage.Command -> return authorize(action = message.action, control = control)
                is SessionMessage.Interruption -> interrupt(event = message.event)
                is SessionMessage.ConfirmGenericBackground -> confirmGeneric(transition = message.transition)
                is SessionMessage.Recovery -> policy?.recover(expectedRevision = message.revision)
                is SessionMessage.PictureInPicture -> pictureInPicture.process(message = message.message)
                is SessionMessage.HostReport -> if (pictureInPicture.isCurrent(report = message.report)) {
                    val event = message.report.event
                    if (event is PictureInPictureHostEvent.UserLeftApp) userLeft(report = message.report, event = event)
                    else pictureInPicture.accept(event = event)
                }
            }
            reconcileEntry()
            return null
        } finally {
            policy?.control = null
        }
    }

    private fun closeSession() {
        val steps = buildList<() -> Unit> {
            if (fallback != null) {
                add { fallback.close() }
                add(player::release)
            }
            observers.take(n = startedObservers).asReversed().forEach { add(it::stop) }
            add(pictureInPicture::close)
            policy?.let { add(it::close) }
            add(audioSessionCoordinator::close)
            add { owner.cancel() }
        }
        try {
            closeResources(steps = steps.toTypedArray())
        } catch (failure: Throwable) {
            if (engine != null) throw failure
            forwarded.publish(event = PlaybackEvent.Failure(error = failure.toPlaybackError()))
        }
    }

    override fun onAction(
        action: PlaybackAction,
    ) {
        if (action == PlaybackAction.Release) release()
        else if (engine != null) engine.onAction(action = action)
        else submit(message = SessionMessage.Command(action = action))
    }

    override fun load(
        source: MediaSource,
    ) = onAction(action = PlaybackAction.Load(source = source))
    override fun play() = onAction(action = PlaybackAction.Play)
    override fun pause() = onAction(action = PlaybackAction.Pause)
    override fun stop() = onAction(action = PlaybackAction.Stop)
    override fun seekTo(
        positionMs: Long,
    ) = onAction(action = PlaybackAction.SeekTo(positionMs = positionMs))
    override fun setPlaybackSpeed(
        speed: Float,
    ) = onAction(action = PlaybackAction.SetPlaybackSpeed(speed = speed))
    override fun setVolume(
        volume: Float,
    ) = onAction(action = PlaybackAction.SetVolume(volume = volume))
    override fun release() {
        if (engine != null) engine.release() else fallback?.close()
    }
}
