package kplayer.videoplayer

import com.sun.jna.Pointer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kplayer.core.event.PlaybackEvent
import kplayer.core.player.MediaEngine
import kplayer.core.player.MediaEventReporter
import kplayer.core.state.MediaSource
import kplayer.core.state.NativeError
import kplayer.core.state.PlaybackError
import kplayer.videoplayer.frame.FrameBuffer
import kplayer.videoplayer.frame.FrameOutputFailures
import kplayer.videoplayer.frame.FramePump
import kplayer.videoplayer.frame.PixelSource
import kplayer.videoplayer.frame.VideoFrame
import kplayer.videoplayer.frame.VideoFrameSource
import kplayer.videoplayer.win.MediaEngineNotify
import kplayer.videoplayer.win.MediaFoundation
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * [MediaEngine] backed by Media Foundation on Windows, through `IMFMediaEngine`
 * in frame-server mode.
 *
 * > **Unverified — written on macOS and never executed.** See
 * > `kplayer.videoplayer.win.MediaFoundation`'s class doc for how the vtable
 * > indices and GUIDs here were checked, and `video/README.md` § Desktop.
 *
 * Structurally the twin of [AvFoundationVideoEngine]: `IMFMediaEngine` offers no
 * way to observe state changes without a synthesised COM callback
 * ([MediaEngineNotify]), and that sink is left inert — every fact this engine
 * needs is polled from a `GetState`-shaped read, exactly as MFPlay was polled
 * before it. What is new relative to the MFPlay version this replaced is
 * [VideoFrameSource]: frame-server mode decodes without drawing anywhere, so
 * frames are pulled through [MediaFoundation.transferVideoFrame] into a WIC
 * bitmap and published through the same [FrameBuffer] / [FramePump] macOS uses,
 * which is what lets `:ui` draw Windows video exactly as it draws macOS and Linux
 * video — no more embedded native window.
 *
 * All the sequencing lives in `EngineMediaPlayer`; this file is only the
 * translation of `IMFMediaEngine` state into the vocabulary [MediaEngine.events]
 * carries.
 */
internal class MediaFoundationVideoEngine :
    DesktopPollingEngine<WindowsPlayback>(name = "kplayer-mediafoundation", create = ::WindowsPlayback)

internal class WindowsPlayback(
    private val poller: java.util.concurrent.ScheduledExecutorService,
) : MediaEngine, VideoFrameSource, PixelSource {
    private val intake = MediaEventReporter()
    private var reporter = intake
    private var pendingReporter = intake
    private var initialized = false
    override val events = intake.events

    private var engine: Pointer? = null

    /** Kept alive for exactly as long as [engine] — see [MediaEngineNotify]'s class doc. */
    private var notify: MediaEngineNotify? = null

    /** The URL accepted by [setSource], applied to the engine in [prepare]. */
    private var pendingUrl: String? = null

    /**
     * Created once and reused for the engine's whole lifetime — a WIC imaging
     * factory has no per-source state, unlike the bitmap it creates.
     */
    private var wicFactory: Pointer? = null

    /** The frame-server destination surface, sized to the source's native video size. */
    private var wicBitmap: Pointer? = null
    private var wicBitmapWidth = 0
    private var wicBitmapHeight = 0

    private val frames = FrameBuffer()
    private val pump = FramePump(frames = frames, source = this)
    private val failures = FrameOutputFailures()

    override val frameOutputFailure: StateFlow<String?> get() = failures.failure

    /** On by default, as on macOS and Linux: there is no native view to hand frames to instead. */
    private var frameOutputEnabled = true

    private var pollHandle: ScheduledFuture<*>? = null
    private var framePumpHandle: ScheduledFuture<*>? = null

    private var reportedReady = false
    private var reportedCompleted = false
    private var lastPlaying = false
    private var lastBuffering = false

    /** Re-applied after every `Play()`, defensively — see `setSpeed`. */
    private var speed = 1f

    private var volume = 1f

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
        // Nothing native happens here: the engine is (re)built in prepare(), so a
        // rejected source leaves the current one untouched as the contract asks.
        pendingReporter = intake.forGeneration(generation = generation)
        pendingUrl = url
        return true
    }

    override fun prepare() {
        val url = pendingUrl ?: return
        teardownEngine()
        reporter = pendingReporter

        reportedReady = false
        reportedCompleted = false
        lastPlaying = false
        lastBuffering = false
        failures.clear()

        // Per-thread, and prepare() is the first native call this engine makes.
        if (!initialized) {
            MediaFoundation.initializeThread()
            initialized = true
        }

        val sink = MediaEngineNotify()
        val created = MediaFoundation.createMediaEngine(notify = sink)
        if (created == null) {
            // A failed COM creation, not a described playback failure: there is no
            // IMFMediaError to read off an engine that does not exist.
            reporter.reportEngineFault(message = "Media Foundation could not create a media engine")
            return
        }
        notify = sink
        engine = created

        reporter.reportBuffering(isBuffering = true)

        if (!MediaFoundation.setSource(engine = created, url = url) || !MediaFoundation.load(engine = created)) {
            reporter.reportBuffering(isBuffering = false)
            // A failed HRESULT on the way in, before the engine has an error code of
            // its own to report. The poll loop below is what reports the described
            // failures, once there is an IMFMediaError to read.
            reporter.reportEngineFault(error = PlaybackError.Source(message = "Media Foundation could not open $url"))
            teardownEngine()
            return
        }

        MediaFoundation.setVolume(engine = created, volume = volume.toDouble())
        startPolling()
        startFramePump()
    }

    override fun play() {
        val target = engine ?: return
        MediaFoundation.play(engine = target)
        // Defensively re-applied: every other engine in this codebase re-asserts
        // its speed after starting playback rather than trusting the native side
        // to preserve a non-default rate across the call, and nothing in the
        // Media Foundation docs promises otherwise here.
        if (speed != 1f) MediaFoundation.setPlaybackRate(engine = target, rate = speed.toDouble())
    }

    override fun pause() {
        engine?.let { MediaFoundation.pause(engine = it) }
    }

    override fun seekTo(
        positionMs: Long,
    ) {
        reportedCompleted = false
        engine?.let { MediaFoundation.setCurrentTimeSeconds(engine = it, seconds = positionMs / 1000.0) }
        // Seeking while paused moves the picture without advancing time, so
        // nothing is "new" and the cheap gate in FramePump would hold the
        // pre-seek frame — see FramePump's doc.
        pump.requestRefresh()
    }

    override fun setSpeed(
        speed: Float,
    ) {
        this.speed = speed
        val target = engine ?: return
        if (!MediaFoundation.isPaused(engine = target)) {
            MediaFoundation.setPlaybackRate(engine = target, rate = speed.toDouble())
        }
    }

    override fun setVolume(
        volume: Float,
    ) {
        this.volume = volume
        engine?.let { MediaFoundation.setVolume(engine = it, volume = volume.toDouble()) }
    }

    override fun currentPositionMs(): Long =
        engine?.let { (MediaFoundation.currentTimeSeconds(engine = it) * 1000).toLong().coerceAtLeast(minimumValue = 0L) } ?: 0L

    override fun latestFrame(): VideoFrame? = frames.latest()

    override fun setFrameOutputEnabled(
        enabled: Boolean,
    ) {
        if (enabled == frameOutputEnabled) return
        frameOutputEnabled = enabled
        if (!enabled) {
            releaseWicBitmap()
            frames.clear()
        }
    }

    override fun release() {
        stopPolling()
        stopFramePump()
        intake.close()
        kplayer.core.player.closeResources(
            ::teardownEngine,
            ::releaseWicFactory,
            { if (initialized) MediaFoundation.shutdownThread() },
        )
    }

    // ── State polling ─────────────────────────────────────────────────────────

    private fun startPolling() {
        pollHandle?.cancel(false)
        pollHandle = poller.scheduleWithFixedDelay(::poll, 0, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS)
    }

    /** As on macOS: an escaping exception would silently cancel every later tick. */
    private fun poll() {
        // Classified exactly as AvFoundationVideoEngine classifies its own poll tick,
        // and as the action boundary classifies a throw: same table, same verdict,
        // and the throwable itself is kept rather than flattened into a string.
        runCatching { pollOnce() }.onFailure { reporter.reportError(cause = it) }
    }

    private fun pollOnce() {
        val target = engine ?: return

        val errorCode = MediaFoundation.errorCode(engine = target)
        if (errorCode != MF_MEDIA_ENGINE_ERR_NOERROR) {
            stopPolling()
            reporter.reportBuffering(isBuffering = false)
            // The code is Media Foundation's own account of the failure, so it goes
            // to :core to classify rather than being called Source on the way past.
            // MF_MEDIA_ENGINE_ERR is the HTML5 MediaError model, so this ends up
            // with the same verdict the browser engines get for the same condition.
            reporter.reportError(native = NativeError.mediaFoundation(code = errorCode))
            return
        }

        if (!reportedReady) {
            if (MediaFoundation.readyState(engine = target) < MediaFoundation.READY_HAVE_FUTURE_DATA) return
            val durationSeconds = MediaFoundation.durationSeconds(engine = target)
            // 0, not NaN or +Inf: unknown and unbounded both mean "no duration",
            // matching onReady's contract for a live stream.
            val durationMs = if (durationSeconds.isFinite() && durationSeconds >= 0) {
                (durationSeconds * 1000).toLong()
            } else {
                0L
            }
            reportedReady = true
            reporter.reportBuffering(isBuffering = false)
            reporter.reportReady(durationMs = durationMs, isLive = true.takeIf { durationSeconds == Double.POSITIVE_INFINITY })
        }

        if (!reportedCompleted && MediaFoundation.isEnded(engine = target)) {
            reportedCompleted = true
            lastPlaying = false
            reporter.reportCompleted()
            return
        }

        val playing = !MediaFoundation.isPaused(engine = target)
        // Waiting for data while trying to play is buffering; the same condition
        // while paused is not — a paused player is supposed to have nothing new.
        val buffering = playing && MediaFoundation.readyState(engine = target) < MediaFoundation.READY_HAVE_FUTURE_DATA
        if (buffering != lastBuffering) {
            lastBuffering = buffering
            reporter.reportBuffering(isBuffering = buffering)
        }
        if (!buffering && playing != lastPlaying) {
            lastPlaying = playing
            reporter.reportPlaying(isPlaying = playing)
        }
    }

    private fun stopPolling() {
        pollHandle?.cancel(false)
        pollHandle = null
    }

    // ── The frame pump ────────────────────────────────────────────────────────

    /**
     * Separate from the state poller and much faster, exactly as on macOS: state
     * changes at human speed, frames arrive at the media's frame rate, and both
     * run on the same single-threaded executor so no two native calls into this
     * engine ever overlap.
     */
    private fun startFramePump() {
        framePumpHandle?.cancel(false)
        framePumpHandle = poller.scheduleWithFixedDelay(::pumpFrame, 0, FRAME_PUMP_INTERVAL_MS, TimeUnit.MILLISECONDS)
    }

    private fun stopFramePump() {
        framePumpHandle?.cancel(false)
        framePumpHandle = null
    }

    /**
     * A frame that fails to arrive is a dropped frame, not a playback failure —
     * see [AvFoundationVideoEngine.pumpFrame], which this mirrors exactly.
     */
    private fun pumpFrame() {
        runCatching { pump.tick() }.onFailure { failures.report(reason = "${it::class.simpleName}: ${it.message}") }
    }

    // ── PixelSource: the platform half of the shared pump ────────────────────

    override fun ensureAttached(): Boolean {
        val target = engine ?: return false
        if (!frameOutputEnabled) return false
        if (!MediaFoundation.hasVideo(engine = target)) return false

        val size = MediaFoundation.nativeVideoSize(engine = target) ?: return false
        val (width, height) = size[0] to size[1]
        if (wicBitmap != null && width == wicBitmapWidth && height == wicBitmapHeight) return true

        releaseWicBitmap()
        val factory = wicFactory ?: MediaFoundation.createWicFactory()?.also { wicFactory = it }
        val bitmap = factory?.let { MediaFoundation.createBitmap(factory = it, width = width, height = height) }
        if (bitmap == null) {
            failures.report(reason = "Media Foundation could not create a WIC destination bitmap")
            return false
        }
        wicBitmap = bitmap
        wicBitmapWidth = width
        wicBitmapHeight = height
        return true
    }

    override fun hasNewFrame(): Boolean {
        val target = engine ?: return false
        return MediaFoundation.onVideoStreamTick(engine = target)
    }

    override fun publishCurrentFrame(
        into: FrameBuffer,
    ): Boolean {
        val target = engine ?: return false
        val bitmap = wicBitmap ?: return false

        if (!MediaFoundation.transferVideoFrame(engine = target, destination = bitmap, width = wicBitmapWidth, height = wicBitmapHeight)) return false

        val lock = MediaFoundation.lockBitmapForReading(bitmap = bitmap) ?: run {
            failures.report(reason = "Media Foundation could not lock the WIC bitmap for reading")
            return false
        }
        return try {
            val stride = MediaFoundation.lockStride(lock = lock)
            val data = MediaFoundation.lockDataPointer(lock = lock)
            if (stride <= 0 || data == null) {
                failures.report(reason = "Media Foundation returned an empty WIC bitmap lock")
                return false
            }
            val (pointer, availableBytes) = data
            into.publish(width = wicBitmapWidth, height = wicBitmapHeight, rowBytes = stride) { destination ->
                pointer.read(0, destination, 0, minOf(a = destination.size, b = availableBytes))
            }
            true
        } finally {
            MediaFoundation.release(comObject = lock)
        }
    }

    private fun releaseWicBitmap() {
        wicBitmap?.let { MediaFoundation.release(comObject = it) }
        wicBitmap = null
        wicBitmapWidth = 0
        wicBitmapHeight = 0
    }

    private fun releaseWicFactory() {
        wicFactory?.let { MediaFoundation.release(comObject = it) }
        wicFactory = null
    }

    private fun teardownEngine() {
        stopPolling()
        stopFramePump()
        pump.reset()
        releaseWicBitmap()
        frames.clear()
        engine?.let { MediaFoundation.shutdown(engine = it) }
        engine = null
        notify = null
    }

    private companion object {
        const val POLL_INTERVAL_MS = 100L

        /** ~60fps — see [AvFoundationVideoEngine]'s identical constant. */
        const val FRAME_PUMP_INTERVAL_MS = 16L

        const val MF_MEDIA_ENGINE_ERR_NOERROR = 0
    }
}
