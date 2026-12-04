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
import kplayer.core.player.EngineMediaPlayer
import kplayer.core.player.PlaybackEventOverflowException
import kplayer.core.player.PlaybackEventStream
import kplayer.core.player.PlaybackSessionControl
import kplayer.core.player.PlaybackSessionPolicy
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackError
import kplayer.core.state.PlayerState
import kplayer.core.state.toPlaybackError
import kplayer.interruption.DefaultPlaybackInterruptionHandler
import kplayer.interruption.InterruptionCause
import kplayer.interruption.InterruptionEvent
import kplayer.interruption.PlaybackInterruptionHandler
import kplayer.observers.InterruptionObserver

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
    private val fallback = if (engine == null) Channel<() -> Unit>(capacity = 1024) else null
    private val forwarded = PlaybackEventStream()
    override val events = engine?.events ?: forwarded
    override val state = player.state
    private val handler = playbackInterruptionHandler
    private val policy = handler as? DefaultPlaybackInterruptionHandler<*>

    val playbackInterruptionHandler = object : PlaybackInterruptionHandler {
        override fun onEvent(
            event: InterruptionEvent,
        ) = dispatch { control ->
            policy?.control = control
            handler.onEvent(event = event)
        }
    }
    val observers = observers + observerFactory(this.playbackInterruptionHandler)

    private var startedObservers = 0

    init {
        policy?.bindScope(owner = owner)
        policy?.acquireOnResume = audioSessionCoordinator::acquire
        policy?.dispatchRecovery = { operation -> dispatch { operation() } }
        engine?.installSession(policy = object : PlaybackSessionPolicy {
            override fun open() = startObservers()
            override fun command(
                action: PlaybackAction,
                control: PlaybackSessionControl,
            ) =
                authorize(action = action, control = control)
            override fun close() = closeSession()
        })
        if (fallback != null) {
            owner.launch(start = CoroutineStart.UNDISPATCHED) {
                player.events.collect(collector = forwarded::publish)
            }
            owner.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    startObservers()
                    for (operation in fallback) operation()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    forwarded.publish(event = PlaybackEvent.Failure(error = failure.toPlaybackError()))
                } finally {
                    try {
                        player.release()
                    } finally {
                        closeSession()
                    }
                }
            }
        }
        owner.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                audioSessionCoordinator.interruptions.collect { change ->
                    this@KMediaManager.playbackInterruptionHandler.onEvent(event = when (change) {
                        AudioInterruption.Began -> InterruptionEvent.Began(cause = InterruptionCause.AudioFocusLoss)
                        is AudioInterruption.Ended -> InterruptionEvent.Ended(
                            cause = InterruptionCause.AudioFocusLoss, systemAllowsResume = change.systemAllowsResume)
                        AudioInterruption.DuckBegan -> InterruptionEvent.DuckBegan
                        AudioInterruption.DuckEnded -> InterruptionEvent.DuckEnded
                    })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (engine != null) engine.closeWithFailure(cause = failure)
                else fallback?.close(cause = failure)
            }
        }
        owner.coroutineContext[Job]?.invokeOnCompletion { release() }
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
        policy?.control = control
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
        return if (policy != null) policy.onCommand(action = action) else action
    }

    private fun dispatch(
        block: (PlaybackSessionControl?) -> Unit,
    ) {
        if (engine != null) engine.dispatchSession(operation = block)
        else {
            val queue = checkNotNull(value = fallback)
            val sent = queue.trySend { block(null) }
            if (sent.isFailure && !sent.isClosed) queue.close(cause = PlaybackEventOverflowException())
        }
    }

    private fun closeSession() {
        var failure: Throwable? = null
        fun clean(
            operation: () -> Unit,
        ) {
            try {
                operation()
            } catch (error: Throwable) {
                if (failure == null) failure = error else failure?.addSuppressed(exception = error)
            }
        }
        observers.take(n = startedObservers).asReversed().forEach { clean(operation = it::stop) }
        policy?.let { clean(operation = it::close) }
        clean(operation = audioSessionCoordinator::close)
        owner.cancel()
        failure?.let {
            if (engine != null) throw it
            forwarded.publish(event = PlaybackEvent.Failure(error = it.toPlaybackError()))
        }
    }

    override fun onAction(
        action: PlaybackAction,
    ) {
        if (action == PlaybackAction.Release) release()
        else if (engine != null) engine.onAction(action = action)
        else dispatch { authorize(action = action, control = null)?.let(block = player::onAction) }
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
