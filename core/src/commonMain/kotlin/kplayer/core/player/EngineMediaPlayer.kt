package kplayer.core.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kplayer.core.event.PlaybackAction
import kplayer.core.event.PlaybackEvent
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackActivity
import kplayer.core.state.PlaybackError
import kplayer.core.state.PlaybackStatus
import kplayer.core.state.PlayerState
import kplayer.core.state.toPlaybackError

/** The mailbox orders native effects, commands, observations and timer expirations.
 * Its dispatcher must match the native engine's application thread.
 */
open class EngineMediaPlayer<S : PlayerState<S>>(
    protected val engine: MediaEngine,
    initialState: S,
    scope: CoroutineScope = CoroutineScope(context = Dispatchers.Main),
    private val positionSyncIntervalMs: Long = 500L,
    retryPolicy: PlaybackRetryPolicy = ActionAwareRetryPolicy(),
    reduceCustom: (S, PlaybackEvent) -> S? = { _, _ -> null },
    onLoad: (S) -> S = { it },
) : AbstractMediaPlayer<S>(initialState = initialState, scope = scope, reduceCustom = reduceCustom, onLoad = onLoad) {
    private val owner = CoroutineScope(context = scope.coroutineContext + SupervisorJob(parent = scope.coroutineContext[Job]))
    private val inbox = Channel<() -> Unit>(capacity = 1024)
    private val attempts = RetryAttemptTracker(policy = retryPolicy)
    private var retryJob: Job? = null
    private var previousStatus = PlaybackStatus.Idle
    private var retryToken = 0L
    private var retryAction: PlaybackAction? = null
    private var positionJob: Job? = null
    private var generation = 0L
    private var seekId = 0L
    private var seekSample: Job? = null
    private var savedPosition = 0L
    private var requestedRecoverySeek: Long? = null
    private var rewindOnPlay = false

    // Registration must also survive cancellation before the first mailbox turn.
    private val session = MutableStateFlow<PlaybackSessionPolicy?>(value = null)
    private val control = object : PlaybackSessionControl {
        override fun suppress(
            value: Boolean,
            resume: Boolean,
        ) {
            if (state.value.details.suppressed == value) return
            onEvent(event = PlaybackEvent.SuppressionChanged(suppressed = value))
            if (value) sessionEffect(effect = engine::pause)
            else if (resume) resume()
        }

        override fun resume() {
            if (state.value.playWhenReady && !state.value.details.suppressed && canStart()) {
                sessionEffect(effect = engine::play)
            }
        }

        override fun systemVolume(
            value: Float,
        ) = applySafely(action = PlaybackAction.SetVolume(volume = value))
        override fun denied() = publishEvent(event = PlaybackEvent.Failure(error = PlaybackError.AudioSessionDenied))
    }

    fun installSession(
        policy: PlaybackSessionPolicy,
    ) {
        if (session.compareAndSet(expect = null, update = policy)) submit(operation = policy::open)
        else if (session.value === closedSession) policy.close()
        else error(message = "A playback session is already installed")
    }

    fun closeWithFailure(
        cause: Throwable,
    ) { inbox.close(cause = cause) }

    fun dispatchSession(
        operation: (PlaybackSessionControl) -> Unit,
    ) {
        tryDispatchSession(operation = operation)
    }

    /** Admission is thread-safe. Only the mailbox consumer invokes the operation. */
    fun tryDispatchSession(
        operation: (PlaybackSessionControl) -> Unit,
    ): Boolean = submit { operation(control) }

    init {
        require(value = positionSyncIntervalMs > 0)
        owner.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                for (operation in inbox) operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                reportFailure(error = failure.toPlaybackError())
            } finally {
                inbox.cancel()
                cancelRetry()
                positionJob?.cancel()
                seekSample?.cancel()
                try {
                    cleanup {
                        closeResources(engine::pause, engine::release, {
                            session.getAndUpdate { closedSession }?.close()
                        })
                    }
                } finally {
                    try {
                        onEvent(event = PlaybackEvent.ReleaseRequested)
                    } finally {
                        owner.cancel()
                    }
                }
            }
        }
        owner.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                engine.events.collect { observation ->
                    submit {
                        val scoped = observation as? MediaEventReporter.Observation
                        if ((scoped?.generation ?: 0L) == generation) {
                            observe(event = scoped?.event ?: observation)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                inbox.close(cause = failure)
            }
        }
    }

    private fun cleanup(
        block: () -> Unit,
    ) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            reportFailure(error = failure.toPlaybackError())
        }
    }

    private fun submit(
        operation: () -> Unit,
    ): Boolean {
        val sent = inbox.trySend(element = operation)
        if (sent.isFailure && !sent.isClosed) inbox.close(cause = PlaybackEventOverflowException())
        return sent.isSuccess
    }

    final override fun execute(
        action: PlaybackAction,
    ) {
        if (action == PlaybackAction.Release) {
            inbox.close()
            return
        }
        submit {
            val policy = session.value
            val accepted = if (policy == null) action else policy.command(action = action, control = control) ?: return@submit
            // Pause or volume changes during a recovering load still apply to the
            // prepared replacement. A new transport operation supersedes its own retry.
            val pending = retryAction
            if (action is PlaybackAction.Load || action == PlaybackAction.Stop) {
                cancelRetry()
            } else if (pending !is PlaybackAction.Load) {
                cancelRetry()
                if (pending != null && state.value.status == PlaybackStatus.Error) {
                    onEvent(event = PlaybackEvent.OperationRecovered(status = previousStatus))
                    if (previousStatus == PlaybackStatus.Playing) startPosition()
                }
            }
            if (action is PlaybackAction.Load || action == PlaybackAction.Stop) {
                savedPosition = 0
                requestedRecoverySeek = null
            }
            applySafely(action = accepted)
        }
    }

    private fun canStart() = !state.value.details.preparing && state.value.status in activeStatuses

    private fun sessionEffect(
        effect: () -> Unit,
    ) {
        try {
            effect()
        } catch (_: CancellationException) {
        } catch (failure: Throwable) {
            // A system pause failure must retain the user intention during recovery.
            fail(action = state.value.source?.let(block = PlaybackAction::Load), error = failure.toPlaybackError())
        }
    }

    private fun intention(
        play: Boolean,
    ) {
        if (state.value.playWhenReady != play) onEvent(event = PlaybackEvent.IntentionChanged(playWhenReady = play))
    }

    private fun applySafely(
        action: PlaybackAction,
    ): Unit = guarded(action = action) {
        when (action) {
            is PlaybackAction.Load -> {
                rewindOnPlay = false
                val replacing = state.value.source != null
                generation++
                stopPosition()
                onEvent(event = PlaybackEvent.LoadRequested(source = action.source, recovering = retryAction is PlaybackAction.Load))
                if (replacing) engine.pause()
                if (!engine.setSource(source = action.source, generation = generation)) {
                    fail(action = action, error = PlaybackError.Source(message = "Invalid source: ${action.source}"))
                } else engine.prepare()
            }
            PlaybackAction.Play -> {
                intention(play = true)
                if (!state.value.details.suppressed && !state.value.details.preparing && retryAction !is PlaybackAction.Load) {
                    val current = state.value
                    val source = current.source
                    if (source != null && (current.status == PlaybackStatus.Stopped || current.status == PlaybackStatus.Error)) {
                        applySafely(action = PlaybackAction.Load(source = source))
                    } else {
                        if (rewindOnPlay) seek(target = 0)
                        engine.play()
                    }
                }
            }
            PlaybackAction.Pause -> {
                intention(play = false)
                if (retryAction !is PlaybackAction.Load || state.value.status != PlaybackStatus.Error) engine.pause()
            }
            PlaybackAction.Stop -> {
                generation++
                stopPosition()
                onEvent(event = PlaybackEvent.StopRequested)
                engine.pause()
                engine.seekTo(positionMs = 0)
            }
            is PlaybackAction.SeekTo -> {
                if (retryAction is PlaybackAction.Load) requestedRecoverySeek = action.positionMs
                else seek(target = action.positionMs)
            }
            is PlaybackAction.SetPlaybackSpeed -> {
                engine.setSpeed(speed = action.speed)
                onEvent(event = PlaybackEvent.SpeedChanged(speed = action.speed))
            }
            is PlaybackAction.SetVolume -> {
                val volume = action.volume.coerceIn(minimumValue = 0f, maximumValue = 1f)
                engine.setVolume(volume = volume)
                onEvent(event = PlaybackEvent.VolumeChanged(volume = volume))
            }
            PlaybackAction.Release -> error(message = "release closes the mailbox")
        }
    }

    private fun seek(
        target: Long,
    ) {
        val request = ++seekId
        val source = generation
        seekSample?.cancel()
        val tracksCompletion = engine.seekTo(positionMs = target) { finished ->
            submit {
                if (source == generation && request == seekId && state.value.details.pendingSeekMs != null) {
                    onEvent(event = if (finished) PlaybackEvent.SeekSettled else PlaybackEvent.SeekCancelled)
                    samplePosition()
                }
            }
        }
        rewindOnPlay = false
        onEvent(event = PlaybackEvent.SeekToStarted(positionMs = target, awaitsCompletion = tracksCompletion))
        samplePosition()
        if (!tracksCompletion && state.value.positionMs != target) {
            // A paused polling engine has no position clock. Give its asynchronous
            // seek a subsequent measurement without declaring it completed.
            seekSample = owner.launch {
                delay(timeMillis = positionSyncIntervalMs)
                submit { if (source == generation && request == seekId) samplePosition() }
            }
        }
    }

    private inline fun guarded(
        action: PlaybackAction,
        effect: () -> Unit,
    ) {
        try {
            effect()
        } catch (_: CancellationException) {
            // A cancelled native operation does not cancel the mailbox.
        } catch (failure: Throwable) {
            fail(action = action, error = failure.toPlaybackError())
        }
    }

    private fun observe(
        event: PlaybackEvent,
    ) {
        val current = state.value
        when (event) {
            is PlaybackEvent.Ready -> {
                if (!current.details.preparing) {
                    if (current.status == PlaybackStatus.Buffering) observe(event = PlaybackEvent.BufferingEnded)
                    return
                }
                onEvent(event = PlaybackEvent.BufferingEnded)
                cancelRetry()
                onEvent(event = event)
                val target = requestedRecoverySeek ?: savedPosition.takeIf { it > 0 && event.durationMs > 0 && event.isLive != true }
                requestedRecoverySeek = null
                savedPosition = 0
                if (target != null) {
                    val bounded = if (event.durationMs > 0) target.coerceAtMost(maximumValue = event.durationMs) else target
                    applySafely(action = PlaybackAction.SeekTo(positionMs = bounded))
                }
                if (current.playWhenReady && !current.details.suppressed && state.value.status == PlaybackStatus.Ready)
                    guarded(action = PlaybackAction.Play, effect = engine::play)
            }
            PlaybackEvent.PlaybackStarted -> {
                if (current.status !in activeStatuses || current.details.preparing) return
                onEvent(event = event)
                if (!current.playWhenReady || current.details.suppressed) sessionEffect(effect = engine::pause)
                startPosition()
            }
            PlaybackEvent.PlaybackPaused, PlaybackEvent.PlaybackCompleted -> {
                if (current.status !in activeStatuses || current.details.preparing) return
                if (event == PlaybackEvent.PlaybackCompleted && current.status != PlaybackStatus.Completed) rewindOnPlay = true
                stopPosition()
                onEvent(event = event)
            }
            is PlaybackEvent.NativeWaiting -> {
                if (current.status !in activeStatuses || current.status == PlaybackStatus.Completed) return
                if (current.details.activity == PlaybackActivity.Waiting && current.details.waitingReason == event.reason) return
                stopPosition()
                onEvent(event = event)
            }
            PlaybackEvent.BufferingStarted -> {
                if (current.status !in activeStatuses || current.status == PlaybackStatus.Buffering) return
                stopPosition()
                onEvent(event = event)
            }
            PlaybackEvent.BufferingEnded -> {
                if (!current.details.buffering || current.details.preparing) return
                onEvent(event = event)
                if (state.value.status == PlaybackStatus.Playing) startPosition(immediate = false)
            }
            is PlaybackEvent.Failure -> {
                if (current.status == PlaybackStatus.Error) return
                if (event.error is PlaybackError.Aborted) {
                    generation++
                    cancelRetry()
                    stopPosition()
                    onEvent(event = PlaybackEvent.Stopped)
                    return
                }
                if (event.error is PlaybackError.PlaybackBlocked && !current.details.preparing && current.status in activeStatuses) {
                    stopPosition()
                    onEvent(event = event)
                    return
                }
                if (current.durationMs > 0 && current.details.isLive != true) savedPosition = current.positionMs
                fail(action = current.source?.let(block = PlaybackAction::Load), error = event.error)
            }
            is PlaybackEvent.SubtitleCueChanged -> onEvent(event = event)
            is PlaybackEvent.NativeSuppressionChanged -> onEvent(event = event)
            is PlaybackEvent.PositionSynced -> onEvent(event = event)
        }
    }

    protected open fun reportFailure(
        error: PlaybackError,
    ) {
        stopPosition()
        onEvent(event = PlaybackEvent.Failure(error = error))
    }

    private fun fail(
        action: PlaybackAction?,
        error: PlaybackError,
    ) {
        if (state.value.status != PlaybackStatus.Error) previousStatus = state.value.status
        retryJob?.cancel()
        retryToken++
        reportFailure(error = error)
        if (action == null) return
        retryAction = null
        val decision = attempts.decide(action = action, error = error) as? RetryDecision.RetryAfter ?: return
        val token = retryToken
        retryAction = action
        onEvent(event = PlaybackEvent.RecoveryScheduled)
        retryJob = owner.launch {
            delay(duration = decision.delay)
            submit {
                if (token == retryToken) {
                    applySafely(action = action)
                    if (token == retryToken && action !is PlaybackAction.Load) {
                        cancelRetry()
                        onEvent(event = PlaybackEvent.OperationRecovered(status = previousStatus))
                        if (state.value.status == PlaybackStatus.Playing) startPosition()
                    }
                }
            }
        }
    }

    private fun cancelRetry() {
        retryToken++
        retryJob?.cancel()
        retryJob = null
        retryAction = null
        attempts.reset()
    }

    private fun startPosition(
        immediate: Boolean = true,
    ) {
        if (positionJob?.isActive == true) return
        val source = generation
        if (immediate) samplePosition()
        if (state.value.status != PlaybackStatus.Playing) return
        positionJob = owner.launch {
            delay(timeMillis = positionSyncIntervalMs)
            submit {
                if (generation == source && state.value.status == PlaybackStatus.Playing) {
                    positionJob = null
                    startPosition()
                }
            }
        }
    }

    private fun samplePosition() {
        try {
            onEvent(event = PlaybackEvent.PositionSynced(positionMs = engine.currentPositionMs()))
        } catch (_: CancellationException) {
        } catch (failure: Throwable) {
            observe(event = PlaybackEvent.Failure(error = failure.toPlaybackError()))
        }
    }

    private fun stopPosition() {
        positionJob?.cancel()
        positionJob = null
    }

    private companion object {
        val closedSession = object : PlaybackSessionPolicy {
            override fun command(
                action: PlaybackAction,
                control: PlaybackSessionControl,
            ): PlaybackAction? = null
            override fun close() {}
        }

        val activeStatuses = setOf(PlaybackStatus.Buffering, PlaybackStatus.Ready,
            PlaybackStatus.Playing, PlaybackStatus.Paused, PlaybackStatus.Completed)
    }
}
