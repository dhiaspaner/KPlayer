package kplayer.videoplayer

import kotlinx.browser.document
import kotlinx.coroutines.flow.Flow
import kplayer.core.event.PlaybackEvent
import kplayer.core.player.MediaEngine
import kplayer.core.player.MediaEventReporter
import kplayer.core.state.MediaSource
import kplayer.core.state.NativeError
import org.w3c.dom.HTMLVideoElement
import org.w3c.dom.events.Event

/**
 * [MediaEngine] backed by an HTML5 `<video>` element — the same approach Compose
 * Media Player takes for its web target.
 *
 * The audio counterpart is `:audio`'s `HtmlAudioEngine`; the difference is that this
 * element has to be placed in the document to be visible, so [videoElement] is the
 * web's render surface rather than a private detail.
 *
 * All the sequencing lives in `EngineMediaPlayer`; this file is only the translation
 * of media-element events into the vocabulary [MediaEngine.events] carries.
 */
internal class HtmlVideoEngine : MediaEngine {

    private val reporter = MediaEventReporter()
    override val events: Flow<PlaybackEvent> = reporter.events

    val videoElement: HTMLVideoElement =
        (document.createElement(localName = "video") as HTMLVideoElement).apply {
            preload = "auto"
            // The library supplies its own controls through :ui; the browser's would
            // fight them and issue transport commands behind the state machine's back.
            // `:ui`'s NativeVideoSurface turns them back on for showNativeControls.
            controls = false
            // Without this, iOS Safari hijacks play() into its own fullscreen player
            // — the element never renders in place, so the Compose surface it was
            // composed into shows nothing.
            setAttribute(qualifiedName = "playsinline", value = "")
        }

    /** `NaN` until metadata loads, `Infinity` for a live stream — both mean unknown. */
    private fun durationMs(): Long {
        val seconds = videoElement.duration
        return if (seconds.isNaN() || seconds.isInfinite()) 0L else (seconds * 1000.0).toLong()
    }

    private var detach: () -> Unit = {}
    private var sourceReporter = reporter
    private var pendingSeek: ((Boolean) -> Unit)? = null
    var transport: kplayer.core.player.BrowserTransport? = null
    private var playAttempt = 0L

    private fun attach(
        reporter: MediaEventReporter,
    ) {
        val onPlaying: (Event) -> Unit = { if (!videoElement.paused && !videoElement.ended) reporter.reportPlaying(isPlaying = true) }

        val onPause: (Event) -> Unit = {
            // `pause` also fires immediately before `ended`; reporting it would read as a
            // pause and step the player through Paused on its way to Completed.
            if (videoElement.paused && !videoElement.ended) reporter.reportPlaying(isPlaying = false)
        }

        val onWaiting: (Event) -> Unit = { if (videoElement.readyState.toInt() < 3) reporter.reportBuffering(isBuffering = true) }

        val onCanPlay: (Event) -> Unit = {
            if (videoElement.readyState.toInt() >= 3) {
                reporter.reportBuffering(isBuffering = false)
                reporter.reportReady(durationMs = durationMs(), isLive = true.takeIf { videoElement.duration == Double.POSITIVE_INFINITY })
            }
        }

        val onCanPlayThrough: (Event) -> Unit = { reporter.reportBuffering(isBuffering = false) }

        val onEnded: (Event) -> Unit = {
            if (videoElement.ended) {
                reporter.reportBuffering(isBuffering = false)
                reporter.reportCompleted()
            }
        }

        val onError: (Event) -> Unit = {
            // The code is the only detail there is: `MediaError.message` is empty in
            // most browsers and `org.w3c.dom.MediaError` does not even bind it. So the
            // code is carried through to :core rather than flattened into prose that
            // would classify as Unknown.
            videoElement.error?.let { reporter.reportError(native = NativeError.mediaElement(code = it.code.toInt())) }
        }
        val onSeeked: (Event) -> Unit = {
            if (!videoElement.seeking) {
                val settled = pendingSeek
                pendingSeek = null
                settled?.invoke(true)
            }
        }

        with(receiver = videoElement) {
            addEventListener(type = "seeked", callback = onSeeked)
            addEventListener(type = "playing", callback = onPlaying)
            addEventListener(type = "pause", callback = onPause)
            addEventListener(type = "waiting", callback = onWaiting)
            addEventListener(type = "canplay", callback = onCanPlay)
            addEventListener(type = "canplaythrough", callback = onCanPlayThrough)
            addEventListener(type = "ended", callback = onEnded)
            addEventListener(type = "error", callback = onError)
        }
        detach = {
            with(receiver = videoElement) {
                removeEventListener(type = "seeked", callback = onSeeked)
                removeEventListener(type = "playing", callback = onPlaying)
                removeEventListener(type = "pause", callback = onPause)
                removeEventListener(type = "waiting", callback = onWaiting)
                removeEventListener(type = "canplay", callback = onCanPlay)
                removeEventListener(type = "canplaythrough", callback = onCanPlayThrough)
                removeEventListener(type = "ended", callback = onEnded)
                removeEventListener(type = "error", callback = onError)
            }
        }
    }

    /**
     * Every [MediaSource] variant is a URL string to a browser; a `FilePath` can only
     * be a served path or a `blob:` / `data:` URL, since a page cannot read the local
     * filesystem.
     */
    override fun setSource(
        source: MediaSource,
        generation: Long,
    ): Boolean {
        val url = when (source) {
            is MediaSource.Url -> source.value
            is MediaSource.FilePath -> source.path
            is MediaSource.AndroidUriString -> source.value
            is MediaSource.Custom -> source.value
        }
        if (url.isBlank()) return false
        playAttempt++
        pendingSeek = null
        detach()
        sourceReporter = reporter.forGeneration(generation = generation)
        videoElement.pause()
        videoElement.src = url
        return true
    }

    override fun prepare() {
        videoElement.load()
        attach(reporter = sourceReporter)
    }

    /** Rejects when autoplay policy blocks playback — before any user gesture. */
    override fun play() {
        transport?.claim()
        val attempt = ++playAttempt
        val target = sourceReporter
        videoElement.play().catch { error ->
            if (attempt == playAttempt) target.reportError(native = NativeError.rejected(description = error.toString()))
            null
        }
    }

    override fun pause() {
        playAttempt++
        videoElement.pause()
    }

    override fun seekTo(
        positionMs: Long,
    ) {
        videoElement.currentTime = positionMs / 1000.0
    }

    override fun seekTo(
        positionMs: Long,
        settled: (Boolean) -> Unit,
    ): Boolean {
        seekTo(positionMs = positionMs)
        if (!videoElement.seeking) return false
        pendingSeek = settled
        return true
    }

    override fun setSpeed(
        speed: Float,
    ) {
        videoElement.playbackRate = speed.toDouble()
    }

    override fun setVolume(
        volume: Float,
    ) {
        videoElement.volume = volume.toDouble()
    }

    override fun currentPositionMs(): Long = (videoElement.currentTime * 1000.0).toLong()

    override fun release() {
        transport?.release()
        transport = null
        playAttempt++
        pendingSeek = null
        detach()
        reporter.close()
        with(receiver = videoElement) {
            pause()
            // Dropping src and re-loading is how a media element releases its network
            // connection and decoder; there is no explicit dispose.
            removeAttribute(qualifiedName = "src")
            load()
        }
    }
}
