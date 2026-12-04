package kplayer.core

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kplayer.core.event.PlaybackAction
import kplayer.core.event.PlaybackEvent
import kplayer.core.state.PlaybackState
import kplayer.core.state.MediaSource


/**
 * Transport commands submit work. Built-in players serialize native effects and observe
 * their outcomes asynchronously. A repeated [release] is safe. Await the Released
 * state when subsequent work depends on completion of teardown.
 */
interface MediaPlayer<S : MediaSource, T : PlaybackState> {
    /** Latest committed snapshot. Collectors may skip intermediate revisions. */
    val state: StateFlow<T>

    /**
     * Accepted decisions and observations. Built-in players publish after reducing state,
     * preserve order per subscriber and replay zero events. Reading [state] in a collector
     * may see a later decision. A slow collector can receive
     * [kplayer.core.player.PlaybackEventOverflowException] after its buffered prefix.
     */
    val events: SharedFlow<PlaybackEvent>

    fun load(
        source: S,
    )
    fun play()
    fun pause()
    fun stop()
    fun release()
    fun seekTo(
        positionMs: Long,
    )
    fun setPlaybackSpeed(
        speed: Float,
    )
    fun setVolume(
        volume: Float,
    )


    /**
     * Typed command entry point for UI controls, remote transport and other consumers.
     * The default forwards to the corresponding public method. A delegating decorator
     * that enforces policy must override this entry point as well as its named methods.
     *
     * The cast on [PlaybackAction.Load] is the one price of keeping
     * [PlaybackAction] non-generic. Every backend in this library is a
     * `MediaPlayer<MediaSource, …>`, so it always holds; a player that narrows
     * `S` further should override this and reject foreign sources.
     */
    fun onAction(
        action: PlaybackAction,
    ) {
        when (action) {
            is PlaybackAction.Load -> load(source = action.source as S)
            PlaybackAction.Play -> play()
            PlaybackAction.Pause -> pause()
            PlaybackAction.Stop -> stop()
            PlaybackAction.Release -> release()
            is PlaybackAction.SeekTo -> seekTo(positionMs = action.positionMs)
            is PlaybackAction.SetPlaybackSpeed -> setPlaybackSpeed(speed = action.speed)
            is PlaybackAction.SetVolume -> setVolume(volume = action.volume)
        }
    }
}
