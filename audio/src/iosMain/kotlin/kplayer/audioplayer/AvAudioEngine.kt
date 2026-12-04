package kplayer.audioplayer

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.Flow
import kplayer.core.event.PlaybackEvent
import kplayer.core.player.MediaEngine
import kplayer.core.player.MediaEventReporter
import kplayer.core.player.toIosUrl
import kplayer.core.state.MediaSource
import kplayer.core.state.NativeError
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemAccessLogEvent
import platform.AVFoundation.accessLog
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.reasonForWaitingToPlay
import platform.AVFoundation.rate
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.volume
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSKeyValueObservingOptionNew
import platform.Foundation.NSLog
import platform.Foundation.NSNotificationCenter
import platform.Foundation.addObserver
import platform.Foundation.removeObserver
import platform.darwin.NSEC_PER_SEC
import platform.darwin.NSObjectProtocol

/**
 * [MediaEngine] backed by `AVPlayer`.
 *
 * `AVPlayer` rather than `AVAudioPlayer`: the latter only plays fully-available
 * local data, so it cannot stream a URL or handle HLS.
 *
 * Nothing here configures `AVAudioSession` — it is a process-wide singleton owned
 * by `:core`'s `IosAudioSession`, whose category and mode already govern this
 * player's output.
 *
 * All the sequencing lives in [EngineMediaPlayer]; this file is only the
 * translation of AVFoundation's KVO and notifications into the vocabulary
 * [MediaEngine.events] carries.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class AvAudioEngine : MediaEngine {

    private val reporter = MediaEventReporter()
    override val events: Flow<PlaybackEvent> = reporter.events

    val avPlayer: AVPlayer = AVPlayer()

    private var observedItem: AVPlayerItem? = null
    private var playbackEndObserver: NSObjectProtocol? = null

    /**
     * `AVPlayer.play()` always resumes at rate 1.0, so the requested speed has to
     * be remembered and re-applied after every start. Kept here rather than
     * upstream because it is purely an AVFoundation quirk.
     */
    private var playbackSpeed: Float = 1f

    private var removeObservation: () -> Unit = {}

    override fun setSource(
        source: MediaSource,
        generation: Long,
    ): Boolean {
        val url = source.toIosUrl() ?: return false

        removeItemObservers()
        avPlayer.pause()
        val sink = reporter.forGeneration(generation = generation)

        val item = AVPlayerItem(uRL = url)
        observedItem = item

        val itemStatusObserver = AudioItemStatusObserver { status ->
            when (status) {
                AVPlayerItemStatusReadyToPlay -> {
                    val seconds = CMTimeGetSeconds(time = item.duration)
                    val playbackType = (item.accessLog()?.events?.lastOrNull() as? AVPlayerItemAccessLogEvent)?.playbackType
                    val live = when (playbackType) {
                        "LIVE" -> true
                        "VOD", "FILE" -> false
                        else -> false.takeIf { url.scheme == "file" }
                    }
                    sink.reportReady(durationMs = if (seconds.isFinite()) (seconds * 1000).toLong() else 0, isLive = live)
                }
                AVPlayerItemStatusFailed -> sink.reportError(native = NativeError.avError(error = item.error))
                else -> Unit
            }
        }
        val bufferingObserver = AudioBufferingObserver { likely -> sink.reportBuffering(isBuffering = !likely) }
        val reportWaitingReason = {
            if (avPlayer.currentItem == item) avPlayer.reasonForWaitingToPlay?.let { sink.report(event = PlaybackEvent.NativeWaiting(reason = it)) }
        }
        val activityObserver = AudioTimeControlObserver(reasonChanged = reportWaitingReason) { status ->
            if (avPlayer.currentItem == item) when (status) {
                0 -> sink.reportPlaying(isPlaying = false)
                1 -> sink.report(event = PlaybackEvent.NativeWaiting(reason = avPlayer.reasonForWaitingToPlay))
                2 -> sink.reportPlaying(isPlaying = true)
            }
        }
        avPlayer.addObserver(observer = activityObserver, forKeyPath = "timeControlStatus",
            options = NSKeyValueObservingOptionNew, context = null)
        avPlayer.addObserver(observer = activityObserver, forKeyPath = "reasonForWaitingToPlay",
            options = NSKeyValueObservingOptionNew, context = null)
        removeObservation = {
            kplayer.core.player.closeResources(
                { avPlayer.removeObserver(observer = activityObserver, forKeyPath = "timeControlStatus") },
                { avPlayer.removeObserver(observer = activityObserver, forKeyPath = "reasonForWaitingToPlay") },
                { item.removeObserver(observer = itemStatusObserver, forKeyPath = "status") },
                { item.removeObserver(observer = bufferingObserver, forKeyPath = "playbackLikelyToKeepUp") },
            )
        }
        item.addObserver(
            observer = itemStatusObserver,
            forKeyPath = "status",
            options = NSKeyValueObservingOptionNew,
            context = null,
        )
        item.addObserver(
            observer = bufferingObserver,
            forKeyPath = "playbackLikelyToKeepUp",
            options = NSKeyValueObservingOptionNew,
            context = null,
        )
        playbackEndObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVPlayerItemDidPlayToEndTimeNotification,
            `object` = item,
            queue = null,
        ) { _ ->
            sink.reportCompleted()
        }

        return true
    }

    /**
     * Handing the item to the player is what starts loading, so preparing is
     * exactly `replaceCurrentItemWithPlayerItem` — `setSource` only built the item.
     */
    override fun prepare() {
        avPlayer.replaceCurrentItemWithPlayerItem(item = observedItem)
    }

    override fun play() {
        avPlayer.play()
        if (playbackSpeed != 1f) avPlayer.rate = playbackSpeed
    }

    override fun pause() = avPlayer.pause()

    override fun seekTo(
        positionMs: Long,
    ) {
        avPlayer.seekToTime(
            time = CMTimeMakeWithSeconds(seconds = positionMs / 1000.0, preferredTimescale = NSEC_PER_SEC.toInt())
        )
    }

    override fun seekTo(
        positionMs: Long,
        settled: (Boolean) -> Unit,
    ): Boolean {
        avPlayer.seekToTime(
            time = CMTimeMakeWithSeconds(seconds = positionMs / 1000.0, preferredTimescale = NSEC_PER_SEC.toInt()),
            completionHandler = { finished -> settled(finished) },
        )
        return true
    }

    override fun setSpeed(
        speed: Float,
    ) {
        playbackSpeed = speed
        // Setting a non-zero rate on a paused player would start it playing, so a
        // speed change only takes effect immediately if we are already moving.
        if (avPlayer.rate != 0f) avPlayer.rate = speed
    }

    override fun setVolume(
        volume: Float,
    ) {
        avPlayer.volume = volume
    }

    override fun currentPositionMs(): Long {
        val seconds = CMTimeGetSeconds(time = avPlayer.currentTime())
        return if (seconds.isNaN() || seconds.isInfinite()) 0L else (seconds * 1000.0).toLong()
    }

    override fun release() {
        kplayer.core.player.closeResources(
            ::removeItemObservers,
            reporter::close,
            { avPlayer.replaceCurrentItemWithPlayerItem(item = null) },
        )
    }

    private fun removeItemObservers() {
        val removeKvo = removeObservation
        val notification = playbackEndObserver
        removeObservation = {}
        playbackEndObserver = null
        observedItem = null
        kplayer.core.player.closeResources(
            removeKvo,
            { notification?.let { NSNotificationCenter.defaultCenter.removeObserver(observer = it) } },
        )
    }

}
