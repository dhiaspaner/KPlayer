package kplayer.core.player

import kplayer.core.event.PlaybackAction

/** Session hooks execute on the playback processor. The control is valid only inside its callback. */
interface PlaybackSessionPolicy {
    fun open() {}
    fun command(
        action: PlaybackAction,
        control: PlaybackSessionControl,
    ): PlaybackAction?
    fun close()
}

interface PlaybackSessionControl {
    fun suppress(
        value: Boolean,
        resume: Boolean = false,
    )
    fun systemVolume(
        value: Float,
    )
    fun resume()
    fun denied()
}
