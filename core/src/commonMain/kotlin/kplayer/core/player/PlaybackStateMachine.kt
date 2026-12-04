package kplayer.core.player

import com.dhiachemingui.statemachine.Graph
import com.dhiachemingui.statemachine.MachineState
import com.dhiachemingui.statemachine.graph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kplayer.core.event.PlaybackEvent
import kplayer.core.state.PlaybackDetails
import kplayer.core.state.PlaybackError
import kplayer.core.state.PlaybackActivity
import kplayer.core.state.PlaybackStatus
import kplayer.core.state.PlayerState

/**
 * Drives a [PlayerState] from the [PlaybackEvent]s a native engine reports.
 *
 * One graph node per [PlaybackStatus]; each [PlaybackEvent] subtype is dispatched
 * by type (`KClass` key), so dispatch is a hash lookup rather than a `when` chain,
 * and an illegal transition is simply absent from the graph.
 *
 * Shared by every backend — audio and video both run this exact graph. The two
 * hooks below are the only places a backend may differ, which is what keeps the
 * shared version honest: anything a hook cannot express does not belong here.
 *
 * [onEvent] is synchronous, and takes no dispatcher to be so: it applies the event on
 * the calling thread, under the graph's re-entrant transition lock, and returns only
 * once the event — and any [com.dhiachemingui.statemachine.Decision] chain it sets
 * off — has been committed to [state]. The playback consumer calls this reducer
 * after accepting an observation. Platform callbacks submit through a reporter.
 *
 * @param reduceCustom applies status-neutral events the shared vocabulary does not
 *   model, returning `null` to leave the state alone. Today that is only
 *   [PlaybackEvent.SubtitleCueChanged] — video maps it onto `activeSubtitle`, and
 *   audio, having no surface to draw on, absorbs it.
 * @param onLoad applied to the state built when a new source starts loading, for
 *   fields only a specific backend has. Video clears `activeSubtitle` here, so the
 *   outgoing media's last cue does not sit on screen until the new one produces
 *   its first.
 */
class PlaybackStateMachine<S : PlayerState<S>>(
    initialState: S,
    private val reduceCustom: (S, PlaybackEvent) -> S? = { _, _ -> null },
    private val onLoad: (S) -> S = { it },
) {
    private val _state = MutableStateFlow(value = initialState)
    val state: StateFlow<S> = _state.asStateFlow()

    // A mid-stream stall can end without another native Ready or Playing notification.
    // A new load, by contrast, must still wait for its own readiness notification.
    private var statusBeforeStall: PlaybackStatus? = null
    private val machine: Graph = buildGraph()

    init {
        machine.start(startingState = MachineState.Dwelling(state = initialState.status))
    }

    /**
     * Applies [event] and returns with [state] already updated.
     *
     * The whole `when` runs inside the graph's transition lock, so the fast paths below
     * — which write [_state] without moving the machine — cannot land in the middle of
     * another thread's transition. The lock is re-entrant, so the `machine.consume` /
     * `machine.transitionTo` calls in the slow paths simply re-acquire it.
     */
    fun onEvent(
        event: PlaybackEvent,
    ): Unit = machine.withTransitionLock {
        if (_state.value.status == PlaybackStatus.Released) return@withTransitionLock
        when (event) {
            is PlaybackEvent.OperationRecovered -> {
                machine.transitionTo(state = event.status, trigger = event)
                _state.update { it.copyBase(error = null, details = it.details.copy(recovering = false)) }
            }
            is PlaybackEvent.IntentionChanged -> _state.update { it.copyBase(playWhenReady = event.playWhenReady) }
            is PlaybackEvent.SuppressionChanged -> _state.update {
                it.copyBase(details = it.details.copy(suppressed = event.suppressed))
            }
            is PlaybackEvent.SeekToStarted -> _state.update {
                it.copyBase(details = it.details.copy(pendingSeekMs = event.positionMs.takeIf { _ -> event.awaitsCompletion }))
            }
            PlaybackEvent.SeekSettled, PlaybackEvent.SeekCancelled -> _state.update { it.copyBase(details = it.details.copy(pendingSeekMs = null)) }
            is PlaybackEvent.NativeWaiting -> {
                val current = _state.value
                if (current.status == PlaybackStatus.Playing || current.status == PlaybackStatus.Paused)
                    machine.transitionTo(state = PlaybackStatus.Ready, trigger = event)
                if (statusBeforeStall != null) statusBeforeStall = PlaybackStatus.Ready
                if (_state.value.status == PlaybackStatus.Ready || _state.value.status == PlaybackStatus.Buffering)
                    _state.update { it.copyBase(details = it.details.copy(activity = PlaybackActivity.Waiting, waitingReason = event.reason)) }
            }
            is PlaybackEvent.NativeSuppressionChanged -> _state.update {
                it.copyBase(details = it.details.copy(nativeSuppressionReason = event.reason))
            }
            is PlaybackEvent.RecoveryScheduled -> _state.update {
                it.copyBase(details = it.details.copy(recovering = true))
            }
            is PlaybackEvent.LoadRequested -> machine.transitionTo(state = PlaybackStatus.Buffering, trigger = event)
            PlaybackEvent.StopRequested, PlaybackEvent.Stopped -> machine.transitionTo(state = PlaybackStatus.Stopped, trigger = event)
            PlaybackEvent.BufferingEnded -> {
                val current = _state.value
                val restore = statusBeforeStall
                if (restore != null) {
                    val canAdvance = current.playWhenReady && !current.details.suppressed
                    machine.transitionTo(state = if (restore == PlaybackStatus.Playing && !canAdvance) PlaybackStatus.Ready else restore, trigger = event)
                }
                _state.update { it.copyBase(details = it.details.copy(buffering = false)) }
            }

            PlaybackEvent.PlaybackPaused, PlaybackEvent.PlaybackStarted, PlaybackEvent.PlaybackCompleted -> {
                if (_state.value.status == PlaybackStatus.Playing && event == PlaybackEvent.PlaybackStarted)
                    _state.update { it.copyBase(details = it.details.copy(waitingReason = null, activity = PlaybackActivity.Advancing)) }
                else if (statusBeforeStall == null) machine.consume(event = event)
                else machine.transitionTo(state = when (event) {
                    PlaybackEvent.PlaybackStarted -> PlaybackStatus.Playing
                    PlaybackEvent.PlaybackPaused -> PlaybackStatus.Paused
                    else -> PlaybackStatus.Completed
                }, trigger = event)
            }

            // High-frequency positional update: no status change, skip the graph.
            //
            // Only where a position means something. Idle, Stopped, Error and
            // Released have no position, and Buffering/Ready have one that was
            // just reset by a load — a sync tick already in flight when the load
            // landed would otherwise put the outgoing media's position back.
            // Completed is in the list because seeking away from the end is how
            // every replay starts: drop it there and the seek bar stays pinned at
            // the end while the media plays from the beginning.
            is PlaybackEvent.PositionSynced -> _state.update { prev ->
                when (prev.status) {
                    PlaybackStatus.Ready,
                    PlaybackStatus.Playing,
                    PlaybackStatus.Paused,
                    PlaybackStatus.Completed -> prev.copyBase(positionMs = event.positionMs)

                    PlaybackStatus.Idle, PlaybackStatus.Buffering, PlaybackStatus.Stopped,
                    PlaybackStatus.Error, PlaybackStatus.Released -> prev
                }
            }

            is PlaybackEvent.SpeedChanged ->
                _state.update { it.copyBase(playbackSpeed = event.speed) }

            is PlaybackEvent.VolumeChanged ->
                _state.update { it.copyBase(volume = event.volume) }

            // Also high-frequency and status-neutral: cues change several times a
            // minute and must never move the player through the graph.
            is PlaybackEvent.SubtitleCueChanged ->
                _state.update { reduceCustom(it, event) ?: it }

            // Global transitions: valid from any state, bypass the per-state edge map.
            is PlaybackEvent.Failure -> {
                if (event.error is PlaybackError.PlaybackBlocked && !_state.value.details.preparing &&
                    _state.value.status in listOf(PlaybackStatus.Ready, PlaybackStatus.Paused, PlaybackStatus.Playing, PlaybackStatus.Buffering, PlaybackStatus.Completed)) {
                    machine.transitionTo(state = PlaybackStatus.Ready, trigger = event)
                    _state.update { it.copyBase(error = event.error, details = it.details.copy(waitingReason = null, activity = PlaybackActivity.Paused)) }
                } else machine.transitionTo(state = PlaybackStatus.Error, trigger = event)
            }

            is PlaybackEvent.ReleaseRequested ->
                machine.transitionTo(state = PlaybackStatus.Released, trigger = event)

            PlaybackEvent.BufferingStarted, is PlaybackEvent.Ready -> machine.consume(event = event)
        }
        Unit
    }

    private fun buildGraph(): Graph = graph {
        initialState(id = PlaybackStatus.Idle)

        // ── Terminal / inactive states: only a new Load restarts the pipeline ──
        listOf(
            PlaybackStatus.Idle,
            PlaybackStatus.Stopped,
            PlaybackStatus.Error,
            PlaybackStatus.Released,
        ).forEach { status ->
            state(id = status) {
                onEnter { enteredStatus, trigger ->
                    _state.update { prev ->
                        when (enteredStatus) {
                            PlaybackStatus.Released -> prev.copyBase(status = PlaybackStatus.Released,
                                playWhenReady = false, details = PlaybackDetails(generation = prev.details.generation))
                            PlaybackStatus.Stopped ->
                                prev.copyBase(status = PlaybackStatus.Stopped, positionMs = 0L, playWhenReady = false, error = null, details = PlaybackDetails(generation = prev.details.generation + 1, suppressed = prev.details.suppressed))

                            PlaybackStatus.Error ->
                                prev.copyBase(
                                    status = PlaybackStatus.Error,
                                    details = prev.details.copy(waitingReason = null, activity = PlaybackActivity.Unknown, buffering = false, preparing = false, recovering = false, pendingSeekMs = null),
                                    error = (trigger as? PlaybackEvent.Failure)?.error
                                )

                            else -> prev.copyBase(status = enteredStatus as PlaybackStatus)
                        }
                    }
                }
            }
        }

        // ── Buffering ─────────────────────────────────────────────────────────
        state(id = PlaybackStatus.Buffering) {
            onExit { _, _ -> statusBeforeStall = null }
            onEnter { _, trigger ->
                statusBeforeStall = _state.value.status.takeIf { trigger == PlaybackEvent.BufferingStarted }
                _state.update { prev ->
                    when (trigger) {
                        is PlaybackEvent.LoadRequested -> onLoad(
                            prev.copyBase(
                                status = PlaybackStatus.Buffering,
                                source = trigger.source,
                                bufferedPositionMs = 0,
                                details = prev.details.copy(generation = prev.details.generation + 1, isLive = null, waitingReason = null, activity = PlaybackActivity.Unknown, buffering = true, preparing = true, recovering = trigger.recovering, nativeSuppressionReason = 0, pendingSeekMs = null),
                                positionMs = 0L,
                                durationMs = 0L,
                                error = null,
                            )
                        )

                        else -> prev.copyBase(status = PlaybackStatus.Buffering, details = prev.details.copy(buffering = true, activity = PlaybackActivity.Waiting))
                    }
                }
            }
            on<PlaybackEvent.Ready> { transitionTo(id = PlaybackStatus.Ready) }
            on<PlaybackEvent.Stopped> { transitionTo(id = PlaybackStatus.Stopped) }
        }

        // ── Ready ─────────────────────────────────────────────────────────────
        state(id = PlaybackStatus.Ready) {
            onEnter { _, trigger ->
                _state.update { prev ->
                    prev.copyBase(
                        status = PlaybackStatus.Ready,
                        details = prev.details.copy(preparing = false, recovering = false, buffering = false,
                            isLive = (trigger as? PlaybackEvent.Ready)?.isLive ?: prev.details.isLive),
                        durationMs = (trigger as? PlaybackEvent.Ready)?.durationMs ?: prev.durationMs
                    )
                }
            }
            on<PlaybackEvent.BufferingStarted> { transitionTo(id = PlaybackStatus.Buffering) }
            on<PlaybackEvent.PlaybackStarted> { transitionTo(id = PlaybackStatus.Playing) }
            on<PlaybackEvent.PlaybackPaused> { transitionTo(id = PlaybackStatus.Paused) }
            on<PlaybackEvent.PlaybackCompleted> { transitionTo(id = PlaybackStatus.Completed) }
            on<PlaybackEvent.Stopped> { transitionTo(id = PlaybackStatus.Stopped) }
        }

        // ── Playing ───────────────────────────────────────────────────────────
        state(id = PlaybackStatus.Playing) {
            onEnter { _, trigger ->
                _state.update { prev ->
                    prev.copyBase(status = PlaybackStatus.Playing, error = null, details = prev.details.copy(
                        waitingReason = null,
                        activity = if (trigger == PlaybackEvent.PlaybackStarted) PlaybackActivity.Advancing else PlaybackActivity.Unknown,
                        buffering = false,
                    ))
                }
            }
            on<PlaybackEvent.PlaybackPaused> { transitionTo(id = PlaybackStatus.Paused) }
            on<PlaybackEvent.BufferingStarted> { transitionTo(id = PlaybackStatus.Buffering) }
            on<PlaybackEvent.PlaybackCompleted> { transitionTo(id = PlaybackStatus.Completed) }
            on<PlaybackEvent.Stopped> { transitionTo(id = PlaybackStatus.Stopped) }
        }

        // ── Paused ────────────────────────────────────────────────────────────
        state(id = PlaybackStatus.Paused) {
            onEnter { _, _ -> _state.update { it.copyBase(status = PlaybackStatus.Paused, details = it.details.copy(waitingReason = null, activity = PlaybackActivity.Paused)) } }
            on<PlaybackEvent.BufferingStarted> { transitionTo(id = PlaybackStatus.Buffering) }
            on<PlaybackEvent.PlaybackStarted> { transitionTo(id = PlaybackStatus.Playing) }
            // End-of-media: native players flip to "not playing" (ExoPlayer
            // isPlaying=false, AVPlayer rate=0) and *then* signal completion. If
            // the pause lands first we're in Paused when PlaybackCompleted arrives,
            // so it must be accepted here too — a genuinely paused stream never
            // completes, so this only ever fires at the true end of playback.
            on<PlaybackEvent.PlaybackCompleted> { transitionTo(id = PlaybackStatus.Completed) }
            on<PlaybackEvent.Stopped> { transitionTo(id = PlaybackStatus.Stopped) }
        }

        // ── Completed ─────────────────────────────────────────────────────────
        // Reached the end, but *not* a dead end: replaying the same item is a
        // seek and a play, not a reload, on every engine we drive. Grouped with
        // the terminal states it accepted only LoadRequested, so a restart played
        // for real while the machine sat here — and with the status stuck,
        // `positionMs` stopped updating and the seek bar stayed pinned at the end.
        state(id = PlaybackStatus.Completed) {
            onEnter { _, _ ->
                _state.update { prev ->
                    prev.copyBase(
                        status = PlaybackStatus.Completed,
                        details = prev.details.copy(waitingReason = null, activity = PlaybackActivity.Ended, buffering = false, pendingSeekMs = null),
                        // The last sync tick lands wherever the polling interval
                        // left it, typically just short of the end. The item did
                        // finish, so say so rather than showing 1:39 / 1:40 under
                        // a bar that never quite fills. Live streams (duration 0)
                        // have no end to snap to.
                        positionMs = if (prev.durationMs > 0L) prev.durationMs else prev.positionMs,
                    )
                }
            }
            // The engine reports it started again — from a seek back, or from the
            // implicit rewind a media element does when play() is called at the end.
            on<PlaybackEvent.PlaybackStarted> { transitionTo(id = PlaybackStatus.Playing) }
            on<PlaybackEvent.BufferingStarted> { transitionTo(id = PlaybackStatus.Buffering) }
            on<PlaybackEvent.Stopped> { transitionTo(id = PlaybackStatus.Stopped) }
        }
    }
}
