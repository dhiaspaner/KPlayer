package kplayer.core.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharedFlow
import kplayer.core.MediaPlayer
import kplayer.core.event.PlaybackAction
import kplayer.core.event.PlaybackEvent
import kplayer.core.state.MediaSource
import kplayer.core.state.PlayerState

/**
 * Projects processor decisions and accepted native observations into state and events.
 * Public commands are translated to [PlaybackAction] and dispatched through [execute].
 * [onEvent] commits the state before publishing to active subscribers.
 *
 * @param reduceCustom see [PlaybackStateMachine.reduceCustom].
 * @param onLoad see [PlaybackStateMachine.onLoad].
 * @param scope retained for subclass source compatibility.
 */
abstract class AbstractMediaPlayer<S : PlayerState<S>>(
    initialState: S,
    scope: CoroutineScope,
    reduceCustom: (S, PlaybackEvent) -> S? = { _, _ -> null },
    onLoad: (S) -> S = { it },
) : MediaPlayer<MediaSource, S> {

    private val machine = PlaybackStateMachine(
        initialState = initialState,
        reduceCustom = reduceCustom,
        onLoad = onLoad,
    )

    override val state = machine.state

    private val stream = PlaybackEventStream()
    final override val events: SharedFlow<PlaybackEvent> get() = stream

    protected fun publishEvent(
        event: PlaybackEvent,
    ) = stream.publish(event = event)

    protected fun onEvent(
        event: PlaybackEvent,
    ) {
        machine.onEvent(event = event)
        stream.publish(event = event)
    }

    override fun load(
        source: MediaSource,
    ) = execute(action = PlaybackAction.Load(source = source))
    override fun play() = execute(action = PlaybackAction.Play)
    override fun pause() = execute(action = PlaybackAction.Pause)
    override fun stop() = execute(action = PlaybackAction.Stop)
    override fun release() = execute(action = PlaybackAction.Release)
    override fun seekTo(
        positionMs: Long,
    ) = execute(action = PlaybackAction.SeekTo(positionMs = positionMs))
    override fun setPlaybackSpeed(
        speed: Float,
    ) = execute(action = PlaybackAction.SetPlaybackSpeed(speed = speed))
    override fun setVolume(
        volume: Float,
    ) = execute(action = PlaybackAction.SetVolume(volume = volume))

    /**
     * Apply [action] to the native engine.
     *
     * Implementations must not update [state] directly; they issue the native call
     * and let the resulting callback come back through [onEvent].
     */
    protected abstract fun execute(
        action: PlaybackAction,
    )
}
