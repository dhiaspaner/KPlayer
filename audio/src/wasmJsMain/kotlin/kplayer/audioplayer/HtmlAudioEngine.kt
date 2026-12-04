package kplayer.audioplayer

import kotlinx.browser.document
import kotlinx.coroutines.flow.Flow
import kplayer.core.event.PlaybackEvent
import kplayer.core.player.MediaEngine
import kplayer.core.player.MediaEventReporter
import kplayer.core.state.MediaSource
import kplayer.core.state.NativeError
import org.w3c.dom.HTMLAudioElement
import org.w3c.dom.events.Event

/**
 * [MediaEngine] backed by an HTML5 `<audio>` element — the same approach Compose
 * Media Player takes for its web target.
 *
 * The element is created detached and never added to the document: an `<audio>`
 * element plays perfectly well out of the tree, and keeping it out means the page
 * gets no stray default controls. Web needs no equivalent of the Android or iOS
 * surface plumbing, so nothing above the seam changes.
 *
 * All the sequencing lives in `EngineMediaPlayer`; this file is only the
 * translation of media-element events into the vocabulary [MediaEngine.events]
 * carries.
 */
internal class HtmlAudioEngine : MediaEngine {

    private val reporter = MediaEventReporter()
    override val events: Flow<PlaybackEvent> = reporter.events

    val audioElement: HTMLAudioElement =
        (document.createElement(localName = "audio") as HTMLAudioElement).apply {
            preload = "auto"
        }

    /**
     * `<audio>` reports duration in seconds as a `Double`, and `NaN` until metadata
     * has loaded — `0` is the shared vocabulary's "unknown", same as a live stream.
     */
    private fun durationMs(): Long {
        val seconds = audioElement.duration
        return if (seconds.isNaN() || seconds.isInfinite()) 0L else (seconds * 1000.0).toLong()
    }

    // ── Element events → engine events ────────────────────────────────────────

    private var detach: () -> Unit = {}
    private var sourceReporter = reporter
    private var pendingSeek: ((Boolean) -> Unit)? = null
    var transport: kplayer.core.player.BrowserTransport? = null
    private var playAttempt = 0L

    private fun attach(
        reporter: MediaEventReporter,
    ) {
        val onPlaying: (Event) -> Unit = { if (!audioElement.paused && !audioElement.ended) reporter.reportPlaying(isPlaying = true) }

        val onPause: (Event) -> Unit = {
            // `pause` also fires immediately before `ended`. Reporting it would read as
            // a pause and make the player step through Paused on its way to Completed,
            // so it is swallowed here exactly as ExoPlayer's STATE_ENDED case is.
            if (audioElement.paused && !audioElement.ended) reporter.reportPlaying(isPlaying = false)
        }

        val onWaiting: (Event) -> Unit = { if (audioElement.readyState.toInt() < 3) reporter.reportBuffering(isBuffering = true) }

        val onCanPlay: (Event) -> Unit = {
            if (audioElement.readyState.toInt() >= 3) {
                reporter.reportBuffering(isBuffering = false)
                reporter.reportReady(durationMs = durationMs(), isLive = true.takeIf { audioElement.duration == Double.POSITIVE_INFINITY })
            }
        }

        val onPlayingBuffered: (Event) -> Unit = { reporter.reportBuffering(isBuffering = false) }

        val onEnded: (Event) -> Unit = {
            if (audioElement.ended) {
                reporter.reportBuffering(isBuffering = false)
                reporter.reportCompleted()
            }
        }

        val onError: (Event) -> Unit = {
            // The code is the only detail there is: `MediaError.message` is empty in
            // most browsers and `org.w3c.dom.MediaError` does not even bind it. So the
            // code is carried through to :core rather than flattened into prose that
            // would classify as Unknown.
            audioElement.error?.let { reporter.reportError(native = NativeError.mediaElement(code = it.code.toInt())) }
        }
        val onSeeked: (Event) -> Unit = {
            if (!audioElement.seeking) {
                val settled = pendingSeek
                pendingSeek = null
                settled?.invoke(true)
            }
        }

        with(receiver = audioElement) {
            addEventListener(type = "seeked", callback = onSeeked)
            addEventListener(type = "playing", callback = onPlaying)
            addEventListener(type = "pause", callback = onPause)
            addEventListener(type = "waiting", callback = onWaiting)
            addEventListener(type = "canplay", callback = onCanPlay)
            addEventListener(type = "canplaythrough", callback = onPlayingBuffered)
            addEventListener(type = "ended", callback = onEnded)
            addEventListener(type = "error", callback = onError)
        }
        detach = {
            with(receiver = audioElement) {
                removeEventListener(type = "seeked", callback = onSeeked)
                removeEventListener(type = "playing", callback = onPlaying)
                removeEventListener(type = "pause", callback = onPause)
                removeEventListener(type = "waiting", callback = onWaiting)
                removeEventListener(type = "canplay", callback = onCanPlay)
                removeEventListener(type = "canplaythrough", callback = onPlayingBuffered)
                removeEventListener(type = "ended", callback = onEnded)
                removeEventListener(type = "error", callback = onError)
            }
        }
    }

    /**
     * Every [MediaSource] variant is a URL string to a browser; a `FilePath` can
     * only be a served path or a `blob:` / `data:` URL, since a page cannot read
     * the local filesystem.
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
        audioElement.pause()
        audioElement.src = url
        return true
    }

    override fun prepare() {
        audioElement.load()
        attach(reporter = sourceReporter)
    }

    /**
     * The returned `Promise` rejects when autoplay policy blocks playback — before
     * any user gesture on the page. Surfacing that as an engine error is the only
     * way the caller finds out; the element itself stays silently paused.
     */
    @OptIn(ExperimentalWasmJsInterop::class)
    override fun play() {
        transport?.claim()
        val attempt = ++playAttempt
        val target = sourceReporter
        audioElement.play()
            .catch { error ->
                if (attempt == playAttempt) target.reportError(native = NativeError.rejected(description = error.toString()))
                null
            }

    }

    override fun pause() {
        playAttempt++
        audioElement.pause()
    }

    override fun seekTo(
        positionMs: Long,
    ) {
        audioElement.currentTime = positionMs / 1000.0
    }

    override fun seekTo(
        positionMs: Long,
        settled: (Boolean) -> Unit,
    ): Boolean {
        seekTo(positionMs = positionMs)
        if (!audioElement.seeking) return false
        pendingSeek = settled
        return true
    }

    override fun setSpeed(
        speed: Float,
    ) {
        audioElement.playbackRate = speed.toDouble()
    }

    override fun setVolume(
        volume: Float,
    ) {
        audioElement.volume = volume.toDouble()
    }

    override fun currentPositionMs(): Long = (audioElement.currentTime * 1000.0).toLong()

    override fun release() {
        transport?.release()
        transport = null
        playAttempt++
        pendingSeek = null
        detach()
        reporter.close()
        with(receiver = audioElement) {
            pause()
            // Dropping src and re-loading is how you make a media element release
            // its network connection and decoder; there is no explicit dispose.
            removeAttribute(qualifiedName = "src")
            load()
        }
    }
}
