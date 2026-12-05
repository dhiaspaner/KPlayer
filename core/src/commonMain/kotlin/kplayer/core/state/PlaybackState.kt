package kplayer.core.state

import kplayer.core.state.PlaybackError
import kplayer.core.state.toDisplayMessage


/**
 * Public, platform-agnostic playback state exposed to shared code.
 */
enum class PlaybackActivity { Unknown, Waiting, Advancing, Paused, Ended }

data class PlaybackDetails(
    val generation: Long = 0,
    val suppressed: Boolean = false,
    val nativeSuppressionReason: Int = 0,
    val activity: PlaybackActivity = PlaybackActivity.Unknown,
    val buffering: Boolean = false,
    val preparing: Boolean = false,
    val pendingSeekMs: Long? = null,
    val recovering: Boolean = false,
    /** Null while the engine cannot classify the timeline. Live windows can have finite duration. */
    val isLive: Boolean? = null,
    /** Native waiting reason when available, independent of buffer occupancy. */
    val waitingReason: String? = null,
)

interface PlaybackState {
    val details: PlaybackDetails get() = PlaybackDetails()
    val status: PlaybackStatus
    val playWhenReady: Boolean
    val positionMs: Long
    val durationMs: Long
    val bufferedPositionMs: Long
    val playbackSpeed: Float

    /** Output volume in [0, 1]. Lowered transiently while audio is ducked. */
    val volume: Float

    val source: MediaSource?

    /**
     * Why playback failed, or `null` when it has not. Structured rather than a
     * string so a caller can react to the *kind* of failure — offer "retry" for a
     * dropped connection and "this file cannot be played" for a codec it will never
     * decode — instead of pattern-matching prose.
     */
    val error: PlaybackError?

    /**
     * [error] rendered for display, for the common case of a UI that only wants
     * something to put on screen. Derived, so implementations carry [error] alone.
     */
    val errorMessage: String? get() = error?.toDisplayMessage()
}

/** Includes a pending play during preparation, while excluding terminal and interrupted sessions. */
val PlaybackState.eligibleForVideoPresentation: Boolean
    get() = source != null && playWhenReady && !details.suppressed &&
        (status == PlaybackStatus.Playing || status == PlaybackStatus.Buffering || status == PlaybackStatus.Ready)
