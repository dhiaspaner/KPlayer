package kplayer.audioplayer

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.Flow
import kplayer.core.audio.AudioSessionMode
import kplayer.core.event.PlaybackEvent
import kplayer.core.player.MediaEngine
import kplayer.core.player.MediaEventReporter
import kplayer.core.player.toAndroidUri
import kplayer.core.state.MediaSource
import kplayer.core.state.NativeError

/**
 * [MediaEngine] backed by ExoPlayer.
 *
 * ExoPlayer rather than `android.media.MediaPlayer` even though nothing is
 * rendered: audio apps stream, and ExoPlayer brings adaptive HLS/DASH audio and
 * usable buffering behaviour.
 *
 * All the sequencing lives in [EngineMediaPlayer]; this file is only the
 * translation of media3's vocabulary into the one [MediaEngine.events] carries.
 */
internal class ExoAudioEngine(
    context: Context,
    audioSessionMode: AudioSessionMode,
) : MediaEngine {

    init {
        check(value = android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) { "Create the player on the main Looper" }
    }

    private val reporter = MediaEventReporter()
    override val events: Flow<PlaybackEvent> = reporter.events

    // handleAudioFocus = false because AudioSession (see KMediaManager) owns focus
    // arbitration. The attributes themselves are still applied so the output
    // stream — routing, volume curve, Bluetooth profile — matches what was
    // negotiated for focus over the same AudioSessionMode.
    val exoPlayer: ExoPlayer =
        ExoPlayer.Builder(context).setLooper(android.os.Looper.getMainLooper())
            .setAudioAttributes(exoAudioAttributesFor(mode = audioSessionMode), false)
            .build()

    private var playerListener: Player.Listener? = null

    private fun listener(
        item: MediaItem,
        reporter: MediaEventReporter,
    ) = object : Player.Listener {
        override fun onEvents(
            player: Player,
            events: Player.Events,
        ) {
            if (player.currentMediaItem !== item && player.currentMediaItem?.mediaId != item.mediaId) return
            if (events.contains(Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED)) {
                reporter.report(event = PlaybackEvent.NativeSuppressionChanged(reason = player.playbackSuppressionReason))
            }
            if (!events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED)) return
            when (player.playbackState) {
                Player.STATE_BUFFERING -> reporter.reportBuffering(isBuffering = true)
                Player.STATE_READY -> {
                    reporter.reportBuffering(isBuffering = false)
                    reporter.reportReady(durationMs = player.duration.takeUnless { it == C.TIME_UNSET } ?: 0L, isLive = player.isCurrentMediaItemLive)
                    if (player.isPlaying || !player.playWhenReady ||
                        player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                        reporter.reportPlaying(isPlaying = player.isPlaying)
                    }
                }
                Player.STATE_ENDED -> reporter.reportCompleted()
                Player.STATE_IDLE -> Unit
            }
        }

        override fun onPlayerError(
            error: PlaybackException,
        ) {
            reporter.reportError(native = error.toNativeError())
        }
    }

    override fun setSource(
        source: MediaSource,
        generation: Long,
    ): Boolean {
        val uri = source.toAndroidUri() ?: return false
        playerListener?.let(block = exoPlayer::removeListener)
        exoPlayer.pause()
        val item = MediaItem.Builder().setUri(uri).setMediaId(generation.toString()).build()
        exoPlayer.setMediaItem(item)
        playerListener = listener(item = item, reporter = reporter.forGeneration(generation = generation)).also(block = exoPlayer::addListener)
        return true
    }

    override fun prepare() = exoPlayer.prepare()

    override fun play() = exoPlayer.play()

    override fun pause() = exoPlayer.pause()

    override fun seekTo(
        positionMs: Long,
    ) = exoPlayer.seekTo(positionMs)

    override fun setSpeed(
        speed: Float,
    ) {
        exoPlayer.playbackParameters = PlaybackParameters(speed)
    }

    override fun setVolume(
        volume: Float,
    ) {
        exoPlayer.volume = volume
    }

    override fun currentPositionMs(): Long = exoPlayer.currentPosition

    override fun release() {
        kplayer.core.player.closeResources(
            reporter::close,
            { playerListener?.let(block = exoPlayer::removeListener) },
            exoPlayer::release,
        )
    }

}

/**
 * media3's failure vocabulary, extracted — step 1 of the three in [MediaEngine]'s
 * class doc.
 *
 * Only the *extraction* is here; the classification is `:core`'s, behind the one
 * [NativeError] seam every backend goes through. Digging the HTTP status and the
 * codec out of media3's exception hierarchy needs media3 types, which may not cross
 * into `:core` (ADR 0001), so this small helper is the one part that stays here —
 * and it is the part with no decisions in it.
 */
private fun PlaybackException.toNativeError(): NativeError = NativeError.media3(
    errorCode = errorCode,
    message = message,
    cause = cause,
    httpStatusCode = httpStatusCode(),
    mimeType = (this as? ExoPlaybackException)?.rendererFormat?.sampleMimeType,
)

/**
 * The response code behind a failed HTTP read, when there was one.
 *
 * media3 buries it in an `InvalidResponseCodeException` somewhere down the cause
 * chain rather than exposing it on `PlaybackException`, and it is the difference
 * between a 503 worth retrying and a 403 that never heals — so it is worth the walk.
 */
private fun PlaybackException.httpStatusCode(): Int? {
    var current: Throwable? = cause
    while (current != null) {
        if (current is HttpDataSource.InvalidResponseCodeException) return current.responseCode
        current = current.cause
    }
    return null
}
