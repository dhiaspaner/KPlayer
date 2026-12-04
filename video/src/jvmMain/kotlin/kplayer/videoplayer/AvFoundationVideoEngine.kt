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
import kplayer.videoplayer.mac.CMTime
import kplayer.videoplayer.mac.CoreVideo
import kplayer.videoplayer.mac.ObjC
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * [MediaEngine] backed by AVFoundation on macOS, driven through the Objective-C
 * runtime with JNA (see [ObjC]).
 *
 * This is the same `AVPlayer` `:video`'s iOS backend uses; what differs is how it
 * is *observed*. On iOS the engine registers KVO observers. Here it cannot: JNA
 * can call into Objective-C but cannot define a class, so there is no object to
 * receive `observeValueForKeyPath:…`. The engine therefore **polls** — every
 * callback below is synthesised from a property read on a timer.
 *
 * That is a deliberate trade against the alternative, a JNI/Objective-C shim
 * compiled into the repo:
 *
 * - **Polling costs latency and a thread.** State changes are reported up to
 *   [POLL_INTERVAL_MS] late, and end-of-media is inferred rather than announced.
 * - **A shim costs a build.** Every consumer would need a toolchain, a per-arch
 *   dylib and a packaging story, and its absence is an `UnsatisfiedLinkError` at
 *   the first `play()` rather than a message.
 *
 * Polling wins because the shape already exists: `EngineMediaPlayer` polls
 * [currentPositionMs] regardless, so this adds a cadence, not a concept.
 *
 * All the sequencing lives in `EngineMediaPlayer`; this file is only the
 * translation of `AVPlayer` state into the vocabulary [MediaEngine.events] carries.
 */
internal class AvFoundationVideoEngine :
    DesktopPollingEngine<MacPlayback>(name = "kplayer-avfoundation", create = ::MacPlayback) {
    internal val framePumpError get() = native.framePumpError
    internal fun attachedOutputCount() = call(operation = native::attachedOutputCount)
}

internal class MacPlayback(
    private val poller: ScheduledExecutorService,
) : MediaEngine, VideoFrameSource, PixelSource {

    private val intake = MediaEventReporter()
    private var pendingReporter = intake
    private var reporter = intake
    override val events: Flow<PlaybackEvent> = intake.events

    /** The `AVPlayerItemVideoOutput` decoded frames are pulled from. */
    private var videoOutput: Pointer? = null

    private val frames = FrameBuffer()

    /**
     * The same policy iOS uses; see [FramePump]. The AVFoundation calls differ —
     * `objc_msgSend` here, cinterop there — but when to make them does not.
     */
    private val pump = FramePump(frames = frames, source = this)

    /** On by default — see [setFrameOutputEnabled] for why desktop differs from iOS. */
    private var frameOutputEnabled = true

    private var framePumpHandle: ScheduledFuture<*>? = null

    /**
     * The first failure the frame pump hit, for diagnostics. Never surfaces as a
     * playback error — see [pumpFrame].
     */
    private val failures = FrameOutputFailures()

    override val frameOutputFailure: StateFlow<String?> get() = failures.failure

    /** The same value, unwrapped, for tests and for anything reading it once. */
    internal val framePumpError: String? get() = failures.failure.value

    /** The `AVPlayer`, retained. Null until [prepare]. */
    private var player: Pointer? = null

    /** The `AVPlayerItem`, retained, so status and buffering can be read. */
    private var item: Pointer? = null

    /** The `NSURL` for the pending source, retained between [setSource] and [prepare]. */
    private var url: Pointer? = null

    private var pollHandle: ScheduledFuture<*>? = null

    // ── Polled state, owned by the poll thread ────────────────────────────────

    private var reportedReady = false
    private var reportedCompleted = false
    private var lastPlaying: Boolean? = false
    private var lastWaitingReason: String? = null
    private var lastBuffering = false

    /** Retain the selected rate while paused so the next play starts at that rate. */
    private var speed = 1f
    private var volume = 1f

    override fun setSource(
        source: MediaSource,
        generation: Long,
    ): Boolean {
        val spec = when (source) {
            is MediaSource.Url -> source.value
            is MediaSource.FilePath -> source.path
            is MediaSource.AndroidUriString -> source.value
            is MediaSource.Custom -> source.value
        }
        if (spec.isBlank()) return false

        pendingReporter = intake.forGeneration(generation = generation)
        return ObjC.autoreleasing {
            val nsSpec = ObjC.nsString(value = spec)
            try {
                // A path with a scheme is already a URL; fileURLWithPath: would
                // percent-escape the "://" into a path that resolves to nothing.
                val created = if (spec.contains(other = "://")) {
                    ObjC.send(target = ObjC.cls(name = "NSURL"), selector = "URLWithString:", nsSpec)
                } else {
                    ObjC.send(target = ObjC.cls(name = "NSURL"), selector = "fileURLWithPath:", nsSpec)
                }
                // NSURL returns nil for a string it cannot parse. Nothing has
                // changed yet at this point, which is what `false` promises.
                if (created == null) return@autoreleasing false

                releaseUrl()
                url = ObjC.retain(obj = created)
                true
            } finally {
                ObjC.release(obj = nsSpec)
            }
        }
    }

    override fun prepare() {
        val source = url ?: return
        teardownPlayer()
        reporter = pendingReporter

        reportedReady = false
        reportedCompleted = false
        lastPlaying = false
        lastBuffering = false
        lastWaitingReason = null
        // A reason belonging to the previous item must not sit on the new one's
        // diagnostics, and first-wins would otherwise hide whatever this item hits.
        failures.clear()

        ObjC.autoreleasing {
            val newItem = ObjC.send(target = ObjC.cls(name = "AVPlayerItem"), selector = "playerItemWithURL:", source)
            if (newItem == null) {
                // A nil factory return, not a failure AVFoundation described: there
                // is no NSError to read, so there is nothing to classify.
                reporter.reportEngineFault(
                    error = PlaybackError.Source(message = "AVFoundation could not open the source")
                )
                return@autoreleasing
            }
            val newPlayer = ObjC.send(target = ObjC.cls(name = "AVPlayer"), selector = "playerWithPlayerItem:", newItem)
            if (newPlayer == null) {
                reporter.reportEngineFault(message = "AVFoundation could not create a player")
                return@autoreleasing
            }
            // Both factories return autoreleased objects and the pool drains on the
            // way out of this block, so anything kept has to be retained here.
            item = ObjC.retain(obj = newItem)
            player = ObjC.retain(obj = newPlayer)
            ObjC.sendVoid(target = newPlayer, selector = "setVolume:", volume)
        }

        if (player == null) return

        if (frameOutputEnabled) attachVideoOutput()

        // Loading has begun and no frame is available yet — reported as buffering
        // rather than left silent, so the UI has something to show before onReady.
        lastBuffering = true
        reporter.reportBuffering(isBuffering = true)
        startPolling()
    }

    override fun latestFrame(): VideoFrame? = frames.latest()

    /**
     * Unlike iOS, desktop defaults this **on**: there is no native view to hand
     * frames to, so pulling them is the only way to get a picture at all and a
     * surface that never asked would show nothing. Turning it off is still
     * worthwhile for audio-only playback of a video-capable engine.
     */
    override fun setFrameOutputEnabled(
        enabled: Boolean,
    ) {
        if (enabled == frameOutputEnabled) return
        frameOutputEnabled = enabled
        if (enabled) {
            if (videoOutput != null) startFramePump() else attachVideoOutput()
        } else {
            releaseVideoOutput()
        }
    }

    /**
     * Attaches an `AVPlayerItemVideoOutput` so decoded frames can be pulled.
     *
     * The alternative is an `AVPlayerLayer` in an `NSView`, which is zero-copy and
     * hardware-composited — but it needs a real view in the window hierarchy, which
     * means AppKit interop and Compose's layering. Pulling pixel buffers costs one
     * copy per frame and works with nothing on screen at all, so it is the path
     * that can be tested and the one to start from.
     *
     * A failure here is not fatal: the audio track still plays and the transport
     * still works, so the engine reports it and carries on without frames.
     */
    private fun attachVideoOutput() {
        // Not a failure: `prepare` attaches before there is an item on a load that
        // is still in flight, and `ensureAttached` retries every tick.
        val currentItem = item ?: return

        ObjC.autoreleasing {
            // @{ kCVPixelBufferPixelFormatTypeKey: @(kCVPixelFormatType_32BGRA) }.
            // Asking for BGRA up front makes AVFoundation do any conversion from
            // the codec's native YUV itself, on the GPU where it belongs — doing it
            // here would be a colour-space conversion per frame in Java.
            val format = ObjC.send(
                target = ObjC.cls(name = "NSNumber"),
                selector = "numberWithInt:",
                CoreVideo.PIXEL_FORMAT_32_BGRA,
            ) ?: return@autoreleasing failures.report(reason = "could not box the BGRA pixel format")

            val attributes = ObjC.send(
                target = ObjC.cls(name = "NSDictionary"),
                selector = "dictionaryWithObject:forKey:",
                format,
                CoreVideo.kCVPixelBufferPixelFormatTypeKey,
            ) ?: return@autoreleasing failures.report(reason = "could not build the pixel-buffer attributes")

            val output = ObjC.send(target = ObjC.cls(name = "AVPlayerItemVideoOutput"), selector = "alloc")
                ?.let { ObjC.send(target = it, selector = "initWithPixelBufferAttributes:", attributes) }

            if (output == null) {
                failures.report(reason = "AVFoundation could not create a video output")
                reporter.reportEngineFault(message = "AVFoundation could not create a video output")
                return@autoreleasing
            }

            // -initWith… returns +1 already, so it is owned rather than autoreleased
            // and must not be retained again here.
            videoOutput = output
            ObjC.sendVoid(target = currentItem, selector = "addOutput:", output)
        }

        if (videoOutput != null) startFramePump()
    }

    /**
     * How many outputs the current `AVPlayerItem` actually holds.
     *
     * `addOutput:` returns nothing and fails silently, so "we called it" and "it
     * took effect" are different claims — this is what lets a test assert the
     * second one, and what distinguishes a missing attachment from a decoder that
     * simply has no frame yet.
     */
    internal fun attachedOutputCount(): Int {
        val currentItem = item ?: return 0
        val outputs = ObjC.send(target = currentItem, selector = "outputs") ?: return 0
        return ObjC.sendLong(target = outputs, selector = "count").toInt()
    }

    override fun play() {
        // setRate: rather than play(): they are the same call for speed 1.0, and
        // play() would stamp on a non-default speed. Nothing is reported here —
        // the poller will see timeControlStatus move, which is the fact.
        player?.let { ObjC.sendVoid(target = it, selector = "setRate:", speed) }
    }

    override fun pause() {
        player?.let { ObjC.sendVoid(target = it, selector = "pause") }
    }

    override fun seekTo(
        positionMs: Long,
    ) {
        val target = player ?: return
        // A seek away from the end reopens the item, so a completion already
        // reported must not suppress the next one.
        reportedCompleted = false
        ObjC.sendVoid(target = target, selector = "seekToTime:", CMTime.fromMillis(millis = positionMs))
        // Seeking while paused moves the picture without advancing time, so
        // nothing is "new" and the cheap gate would hold the pre-seek frame.
        pump.requestRefresh()
    }

    override fun setSpeed(
        speed: Float,
    ) {
        this.speed = speed
        // Only while playing: setRate: on a paused player is how you *start* it,
        // so applying it here would resume playback nobody asked to resume.
        val target = player ?: return
        if (ObjC.sendLong(target = target, selector = "timeControlStatus") == TIME_CONTROL_PLAYING) {
            ObjC.sendVoid(target = target, selector = "setRate:", speed)
        }
    }

    override fun setVolume(
        volume: Float,
    ) {
        this.volume = volume
        player?.let { ObjC.sendVoid(target = it, selector = "setVolume:", volume) }
    }

    override fun currentPositionMs(): Long {
        val target = player ?: return 0L
        return ObjC.sendTime(target = target, selector = "currentTime").toMillisOrNull() ?: 0L
    }

    override fun release() {
        intake.close()
        pollHandle?.cancel(false)
        pollHandle = null
        teardownPlayer()
        releaseUrl()
    }

    // ── The poll loop ─────────────────────────────────────────────────────────

    private fun startPolling() {
        pollHandle?.cancel(false)
        val registration = reporter
        pollHandle = poller.scheduleWithFixedDelay(
            { poll(registration = registration) },
            0,
            POLL_INTERVAL_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    /**
     * One tick: read the item and the player, and report whatever changed.
     *
     * Wrapped in `runCatching` because this runs on a scheduled executor, where an
     * escaping exception silently cancels all future ticks — the player would
     * simply stop updating with nothing logged.
     */
    private fun poll(
        registration: MediaEventReporter,
    ) {
        runCatching {
            if (registration === reporter) pollOnce()
        }.onFailure {
            // A throw from a poll tick is a JVM exception like any other, so it
            // goes through the same classifier the action boundary uses.
            registration.reportError(cause = it)
        }
    }

    private fun pollOnce() {
        val currentItem = item ?: return
        val currentPlayer = player ?: return

        when (ObjC.sendLong(target = currentItem, selector = "status")) {
            STATUS_FAILED -> {
                stopPolling()
                reporter.reportBuffering(isBuffering = false)
                // An item may fail without an NSError to say why. iOS reports that
                // through the same null-tolerant path and gets Unknown; matching it
                // here keeps one native condition to one verdict on both routes.
                itemError(currentItem = currentItem)
                    ?.let(block = reporter::reportError)
                    ?: reporter.reportEngineFault(message = "AVFoundation failed the item with no error provided")
                return
            }

            STATUS_READY -> if (!reportedReady) {
                reportedReady = true
                val duration = ObjC.sendTime(target = currentItem, selector = "duration").toMillisOrNull()
                lastBuffering = false
                reporter.reportBuffering(isBuffering = false)
                // 0, not the null we got: a live stream has no duration, and that
                // is exactly what onReady's contract says 0 means.
                val log = ObjC.send(target = currentItem, selector = "accessLog")
                val entries = log?.let { ObjC.send(target = it, selector = "events") }
                val entry = entries?.let { ObjC.send(target = it, selector = "lastObject") }
                val live = when (entry?.let { ObjC.javaString(nsString = ObjC.send(target = it, selector = "playbackType")) }) {
                    "LIVE" -> true
                    "VOD", "FILE" -> false
                    else -> false.takeIf { url?.let { ObjC.sendBoolean(target = it, selector = "isFileURL") } == true }
                }
                reporter.reportReady(durationMs = duration ?: 0L, isLive = live)
            }

            else -> return // still unknown; nothing to report yet
        }

        val timeControl = ObjC.sendLong(target = currentPlayer, selector = "timeControlStatus")

        // Completion is checked before the playing transition, and this ordering is
        // the whole wart. AVFoundation stops at the end of an item by dropping
        // timeControlStatus to paused — the same value a real pause produces — so
        // reporting the transition first would step the player visibly through
        // Paused on its way to Completed. Both HTML engines and ExoVideoEngine
        // swallow the identical event.
        if (!reportedCompleted && timeControl == TIME_CONTROL_PAUSED && isAtEnd(currentItem = currentItem, currentPlayer = currentPlayer)) {
            reportedCompleted = true
            lastPlaying = false
            if (lastBuffering) {
                lastBuffering = false
                reporter.reportBuffering(isBuffering = false)
            }
            reporter.reportCompleted()
            return
        }

        val buffering = ObjC.sendBoolean(target = currentItem, selector = "isPlaybackBufferEmpty")
        if (buffering != lastBuffering) {
            lastBuffering = buffering
            reporter.reportBuffering(isBuffering = buffering)
        }

        if (timeControl == TIME_CONTROL_WAITING) {
            val reason = ObjC.javaString(nsString = ObjC.send(target = currentPlayer, selector = "reasonForWaitingToPlay"))
            if (lastPlaying != null || reason != lastWaitingReason) reporter.report(event = PlaybackEvent.NativeWaiting(reason = reason))
            lastPlaying = null
            lastWaitingReason = reason
            return
        }
        val playing = timeControl == TIME_CONTROL_PLAYING
        if (!buffering && playing != lastPlaying) {
            lastPlaying = playing
            reporter.reportPlaying(isPlaying = playing)
        }
    }

    /**
     * Whether the item has played through.
     *
     * Inferred, because there is no property to read: the notification that would
     * say so, `AVPlayerItemDidPlayToEndTime`, needs an observer object we cannot
     * create. [END_TOLERANCE_MS] covers the last frame's worth of rounding — a
     * 30fps item stops ~33ms short of its stated duration.
     */
    private fun isAtEnd(
        currentItem: Pointer,
        currentPlayer: Pointer,
    ): Boolean {
        val duration = ObjC.sendTime(target = currentItem, selector = "duration").toMillisOrNull() ?: return false
        if (duration <= 0L) return false // live stream: never "at the end"
        val position = ObjC.sendTime(target = currentPlayer, selector = "currentTime").toMillisOrNull() ?: return false
        return position >= duration - END_TOLERANCE_MS
    }

    /**
     * The failed item's `NSError`, extracted — or `null` when the item failed
     * without providing one, which AVFoundation does allow.
     *
     * Reads `domain`, `code` and `localizedDescription` off the error by
     * `objc_msgSend` and hands them to `:core` as a [NativeError] — the same seam,
     * and behind it the same table, that iOS reaches through Kotlin/Native interop.
     * Two entirely different routes to AVFoundation, one classification.
     */
    private fun itemError(
        currentItem: Pointer,
    ): NativeError? = ObjC.autoreleasing {
        val error = ObjC.send(target = currentItem, selector = "error") ?: return@autoreleasing null
        NativeError.avError(
            domain = ObjC.javaString(nsString = ObjC.send(target = error, selector = "domain")),
            code = ObjC.sendLong(target = error, selector = "code"),
            description = ObjC.javaString(nsString = ObjC.send(target = error, selector = "localizedDescription")),
        )
    }

    // ── The frame pump ────────────────────────────────────────────────────────

    /**
     * Separate from the state poller, and much faster.
     *
     * State changes at human speed and is read at [POLL_INTERVAL_MS]; frames
     * arrive at the media's frame rate, so pumping them on the same 100 ms cadence
     * would cap playback at 10fps. Both run on the same single-threaded executor,
     * which keeps every `objc_msgSend` in this engine on one thread and means the
     * state poll and a 33 MB frame copy can never overlap.
     */
    private fun startFramePump() {
        framePumpHandle?.cancel(false)
        framePumpHandle = poller.scheduleWithFixedDelay(
            ::pumpFrame,
            0,
            FRAME_PUMP_INTERVAL_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    /**
     * A frame that fails to arrive is a dropped frame, not a playback failure, so
     * this never calls `onError` — at 16 ms it would bury the log and put the
     * player into `Error` over something cosmetic.
     *
     * It is not swallowed silently either. The *first* failure is kept in
     * [framePumpError], because a pump that throws on every tick and says nothing
     * looks exactly like a pump that is working on a video with no frames — which
     * cost an hour the first time.
     */
    private fun pumpFrame() {
        // The whole tick under the lock, copy included: a 4K copy is a few
        // milliseconds, and briefly blocking a `setFrameOutputEnabled` is a much
        // better trade than reading a buffer that is being freed underneath it.
        runCatching { pump.tick() }.onFailure { failure ->
            failures.report(reason = "${failure::class.simpleName}: ${failure.message}")
        }
    }

    // ── PixelSource: the platform half of the shared pump ────────────────────

    override fun ensureAttached(): Boolean {
        if (videoOutput == null && frameOutputEnabled) attachVideoOutput()
        return videoOutput != null
    }

    override fun hasNewFrame(): Boolean {
        val output = videoOutput ?: return false
        val currentPlayer = player ?: return false
        val itemTime = ObjC.sendTime(target = currentPlayer, selector = "currentTime")
        if (!itemTime.isValid) return false
        return ObjC.sendBoolean(target = output, selector = "hasNewPixelBufferForItemTime:", itemTime)
    }

    override fun publishCurrentFrame(
        into: FrameBuffer,
    ): Boolean {
        val output = videoOutput ?: return false
        val currentPlayer = player ?: return false

        val itemTime = ObjC.sendTime(target = currentPlayer, selector = "currentTime")
        if (!itemTime.isValid) return false

        // Not gated on hasNewPixelBufferForItemTime: the pump decides that, and
        // deliberately bypasses it for the first frame and after a seek, which is
        // what lets a paused player draw at all.
        val pixelBuffer = ObjC.send(
            target = output,
            selector = "copyPixelBufferForItemTime:itemTimeForDisplay:",
            itemTime,
            Pointer.NULL,
        ) ?: return false

        return try {
            val width = CoreVideo.width(pixelBuffer = pixelBuffer)
            val height = CoreVideo.height(pixelBuffer = pixelBuffer)
            val rowBytes = CoreVideo.bytesPerRow(pixelBuffer = pixelBuffer)

            val copied = CoreVideo.withLockedBytes(pixelBuffer = pixelBuffer) { base ->
                into.publish(width = width, height = height, rowBytes = rowBytes) { destination ->
                    // One bulk copy out of the locked buffer. The lock is held for
                    // exactly this long — anything else in here would be blocking
                    // the decoder from reusing the buffer.
                    base.read(0, destination, 0, destination.size)
                }
            } != null

            if (!copied) {
                // Either the lock failed or the buffer has no single base address,
                // which means it is **planar** — the pixel-format request did not
                // take effect and the decoder is vending its native YUV. Silent
                // here is exactly how that bug hid on iOS: a black surface and no
                // error anywhere. Desktop has no CoreImage fallback yet, so it says
                // so instead.
                failures.report(
                    reason = "pixel buffer could not be read as packed BGRA (${width}x$height, " +
                        "stride $rowBytes) — the decoder is probably vending planar YUV"
                )
            }
            copied
        } finally {
            // "copy" in the selector name means we own it. Without this the
            // decoder leaks a full frame every tick.
            CoreVideo.release(pixelBuffer = pixelBuffer)
        }
    }

    private fun stopFramePump() {
        framePumpHandle?.cancel(false)
        framePumpHandle = null
    }

    private fun releaseVideoOutput() {
        stopFramePump()
        pump.reset()
        val output = videoOutput ?: return
        // Detach before releasing: the item retains its outputs, so releasing a
        // still-attached output leaves the item holding a dangling reference.
        item?.let { ObjC.sendVoid(target = it, selector = "removeOutput:", output) }
        ObjC.release(obj = output)
        videoOutput = null
        frames.clear()
    }

    private fun stopPolling() {
        pollHandle?.cancel(false)
        pollHandle = null
    }

    private fun teardownPlayer() {
        stopPolling()
        // Before the item goes: removeOutput: needs it to still be alive.
        releaseVideoOutput()
        player?.let {
            ObjC.sendVoid(target = it, selector = "pause")
            ObjC.release(obj = it)
        }
        player = null
        ObjC.release(obj = item)
        item = null
    }

    private fun releaseUrl() {
        ObjC.release(obj = url)
        url = null
    }

    private companion object {
        /**
         * Fast enough that a pause reads as instant, slow enough that a dozen
         * `objc_msgSend`s per tick stay invisible. `EngineMediaPlayer`'s own
         * position sync runs at its own cadence and is unaffected by this.
         */
        const val POLL_INTERVAL_MS = 100L

        /**
         * ~60fps. Not synchronised to the media's frame rate, because
         * `hasNewPixelBufferForItemTime:` already answers "is there anything new?"
         * — over-polling costs one cheap message send, under-polling drops frames.
         */
        const val FRAME_PUMP_INTERVAL_MS = 16L

        /** One frame at 30fps, rounded up. */
        const val END_TOLERANCE_MS = 40L

        // AVPlayerItemStatus
        const val STATUS_READY = 1L
        const val STATUS_FAILED = 2L

        // AVPlayerTimeControlStatus
        const val TIME_CONTROL_PAUSED = 0L
        const val TIME_CONTROL_WAITING = 1L
        const val TIME_CONTROL_PLAYING = 2L
    }
}
