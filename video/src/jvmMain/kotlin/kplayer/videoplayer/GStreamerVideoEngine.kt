package kplayer.videoplayer

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kplayer.core.event.PlaybackEvent
import kplayer.core.player.MediaEngine
import kplayer.core.player.MediaEventReporter
import kplayer.core.player.NativeReadOnce
import kplayer.core.player.closeResources
import org.freedesktop.gstreamer.query.LatencyQuery
import kplayer.core.state.MediaSource
import kplayer.core.state.NativeError
import kplayer.videoplayer.frame.FrameBuffer
import kplayer.videoplayer.frame.FrameOutputFailures
import kplayer.videoplayer.frame.VideoFrame
import kplayer.videoplayer.frame.VideoFrameSource
import org.freedesktop.gstreamer.Bus
import org.freedesktop.gstreamer.Caps
import org.freedesktop.gstreamer.ElementFactory
import org.freedesktop.gstreamer.FlowReturn
import org.freedesktop.gstreamer.Format
import org.freedesktop.gstreamer.GstObject
import org.freedesktop.gstreamer.State
import org.freedesktop.gstreamer.elements.AppSink
import org.freedesktop.gstreamer.elements.PlayBin
import org.freedesktop.gstreamer.event.SeekFlags
import org.freedesktop.gstreamer.event.SeekType
import java.io.File
import java.net.URI
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/**
 * [MediaEngine] backed by GStreamer on Linux — `playbin` decoding into an
 * `appsink`.
 *
 * The counterpart of the other two desktop engines, and the one that differs
 * most: `playbin` pushes frames at us through a `NEW_SAMPLE` callback, so unlike
 * macOS and Windows there is nothing to poll for pictures. Playback *state* is
 * still reported through the bus, which is a real callback too — GStreamer is the
 * only desktop stack of the three that does not need synthesising, because
 * `gst1-java-core` already owns the native callback object JNA cannot create.
 *
 * **The GStreamer natives must be installed**: `apt install libgstreamer1.0-0
 * gstreamer1.0-plugins-base gstreamer1.0-plugins-good`. `gst1-java-core` is
 * bindings only, and `DesktopVideoEngines.isAvailable` probes for them so a
 * missing install is a message rather than an `UnsatisfiedLinkError`.
 */
internal class GStreamerVideoEngine : MediaEngine, VideoFrameSource {
    private val reporter = MediaEventReporter()
    override val events = reporter.events
    @Volatile private var pipeline: Pipeline? = null
    private var volume = 1f
    private var speed = 1f
    private val failures = FrameOutputFailures()
    @Volatile private var frameOutputEnabled = true
    override val frameOutputFailure get() = failures.failure
    override fun latestFrame() = if (frameOutputEnabled) pipeline?.frames?.latest() else null
    override fun setFrameOutputEnabled(
        enabled: Boolean,
    ) {
        frameOutputEnabled = enabled
    }

    override fun setSource(
        source: MediaSource,
        generation: Long,
    ): Boolean {
        pipeline?.close()
        pipeline = null
        val next = Pipeline(reporter = reporter.forGeneration(generation = generation))
        pipeline = next
        return next.setSource(source = source)
    }

    override fun prepare() { pipeline?.prepare() }
    override fun play() {
        pipeline?.apply {
            setVolume(volume = volume)
            play()
            applySpeed()
        }
    }
    override fun pause() { pipeline?.pause() }
    override fun seekTo(
        positionMs: Long,
    ) { pipeline?.seekTo(positionMs = positionMs) }
    override fun setSpeed(
        speed: Float,
    ) {
        this.speed = speed
        pipeline?.applySpeed()
    }
    override fun setVolume(
        volume: Float,
    ) {
        this.volume = volume
        pipeline?.setVolume(volume = volume)
    }
    override fun currentPositionMs() = pipeline?.currentPositionMs() ?: 0L
    override fun release() {
        reporter.close()
        pipeline?.close()
        pipeline = null
    }

    private inner class Pipeline(
        private val reporter: MediaEventReporter,
    ) {
        val frames = FrameBuffer()
        private val playBin: PlayBin = PlayBin("kplayer-video")

        /** Set once metadata is known, so `Ready` is reported exactly once per source. */
        private val metadata = NativeReadOnce()
        private var segmentRate = 1f

        /**
         * `appsink` rather than a windowed sink, for the same reason macOS pulls pixel
         * buffers: it renders nowhere, which is what makes it testable and what lets
         * Compose own the surface. A `glimagesink` in an X11/Wayland window would be
         * faster and is the eventual zero-copy path.
         */
        private val videoSink: AppSink = (ElementFactory.make("appsink", "kplayer-video-sink") as AppSink).apply {
            // BGRx, not BGRA: `playbin` will happily hand over an alpha channel it had
            // to invent, and video has no transparency to carry. The byte layout is
            // identical, so the padding byte simply lands where alpha would.
            val requestedCaps = Caps("video/x-raw,format=BGRx")
            try {
                caps = requestedCaps
            } finally {
                requestedCaps.dispose()
            }
            set("emit-signals", true)
            // Without these, a paused renderer would let the pipeline queue frames until
            // it ran out of memory. One-deep and dropping matches FrameBuffer's own
            // latest-wins policy, so the two do not fight.
            set("max-buffers", 1)
            set("drop", true)
            set("sync", true)
        }

        private val sampleListener = AppSink.NEW_SAMPLE { sink ->
            val sample = sink.pullSample() ?: return@NEW_SAMPLE FlowReturn.OK
            // Pulled and dropped rather than left unpulled: an appsink whose samples
            // are never collected blocks the pipeline once its queue fills.
            if (!frameOutputEnabled) {
                sample.dispose()
                return@NEW_SAMPLE FlowReturn.OK
            }
            try {
                // Nothing in here may throw past this point: a NEW_SAMPLE callback that
                // propagates an exception into GStreamer's streaming thread takes the
                // pipeline down. The reason is kept instead, which is also the only way
                // a caps or stride surprise becomes visible — otherwise it is a black
                // surface and a healthy-looking transport.
                runCatching {
                    val structure = sample.caps.getStructure(0)
                    val width = structure.getInteger("width")
                    val height = structure.getInteger("height")
                    val buffer = sample.buffer

                    val mapped = buffer.map(false)
                    if (mapped == null) {
                        failures.report(reason = "GStreamer buffer could not be mapped for reading")
                        return@runCatching
                    }
                    try {
                        // GStreamer's own stride, not width * 4: the negotiated caps
                        // do not carry padding, so this is derived from what actually
                        // arrived. A hardware decoder can align rows well past width.
                        val rowBytes = mapped.remaining() / height
                        frames.publish(width = width, height = height, rowBytes = rowBytes) { destination ->
                            mapped.duplicate().get(destination, 0, minOf(a = destination.size, b = mapped.remaining()))
                        }
                    } finally {
                        buffer.unmap()
                    }
                }.onFailure { failure ->
                    failures.report(reason = "${failure::class.simpleName}: ${failure.message}")
                }
            } finally {
                // gst1-java-core does not free samples on GC promptly enough for video;
                // an unreleased sample per frame holds the whole decoded buffer.
                sample.dispose()
            }
            FlowReturn.OK
        }

        private val eosListener = Bus.EOS {
            reporter.reportBuffering(isBuffering = false)
            reporter.reportCompleted()
        }

        private val errorListener = Bus.ERROR { _: GstObject, code: Int, message: String ->
            reporter.reportError(native = NativeError.gstreamer(code = code, message = message))
        }

        private val bufferingListener = Bus.BUFFERING { _: GstObject, percent: Int ->
            reporter.reportBuffering(isBuffering = percent < 100)
        }

        /**
         * `playbin` has no "ready" message — reaching `PLAYING` or `PAUSED` is what
         * tells us the pipeline pre-rolled and duration is queryable.
         */
        private val stateListener = Bus.STATE_CHANGED { source: GstObject, _: State, current: State, _: State ->
            if (source != playBin) return@STATE_CHANGED
            when (current) {
                State.PAUSED, State.PLAYING -> {
                    val ready = metadata.read {
                        val latency = LatencyQuery()
                        try {
                            val live = true.takeIf { playBin.query(latency) && latency.isLive }
                            PlaybackEvent.Ready(durationMs = queryDurationMs(), isLive = live)
                        } finally {
                            latency.dispose()
                        }
                    }
                    if (ready != null) {
                        reporter.reportBuffering(isBuffering = false)
                        reporter.report(event = ready)
                    }
                    reporter.reportPlaying(isPlaying = current == State.PLAYING)
                }

                else -> Unit
            }
        }

        init {
            playBin.setVideoSink(videoSink)
            videoSink.connect(sampleListener)
            with(receiver = playBin.bus) {
                connect(eosListener)
                connect(errorListener)
                connect(bufferingListener)
                connect(stateListener)
            }
        }

        fun setSource(
            source: MediaSource,
        ): Boolean {
            val uri = when (source) {
                is MediaSource.Url -> source.value
                // playbin takes a URI, never a path, and a bare path silently resolves
                // to nothing rather than failing.
                is MediaSource.FilePath -> File(source.path).toURI().toString()
                is MediaSource.AndroidUriString -> source.value
                is MediaSource.Custom -> source.value
            }
            if (uri.isBlank()) return false

            frames.clear()
            // The previous item's reason must not be shown against this one.
            failures.clear()
            playBin.setURI(URI.create(uri))
            return true
        }

        fun prepare() {
            // PAUSED, not PLAYING: pre-rolls the pipeline so duration becomes
            // queryable and the first frame is decoded, without starting playback that
            // EngineMediaPlayer has not asked for.
            reporter.reportBuffering(isBuffering = true)
            playBin.state = State.PAUSED
        }

        fun play() {
            playBin.state = State.PLAYING
        }

        fun pause() {
            playBin.state = State.PAUSED
        }

        fun seekTo(
            positionMs: Long,
        ) {
            seek(positionNs = TimeUnit.MILLISECONDS.toNanos(positionMs), precision = SeekFlags.KEY_UNIT)
        }

        fun applySpeed() {
            if (segmentRate == speed) return
            val position = playBin.queryPosition(TimeUnit.NANOSECONDS)
            if (position >= 0) seek(positionNs = position, precision = SeekFlags.ACCURATE)
        }

        private fun seek(
            positionNs: Long,
            precision: SeekFlags,
        ) {
            // Each seek configures a new segment, including its playback rate.
            val accepted = playBin.seek(
                speed.toDouble(),
                Format.TIME,
                EnumSet.of(SeekFlags.FLUSH, precision),
                SeekType.SET,
                positionNs,
                SeekType.NONE,
                -1L,
            )
            if (accepted) segmentRate = speed
        }

        /** `playbin`'s volume is a linear 0..1 double, same range as the shared contract. */
        fun setVolume(
            volume: Float,
        ) {
            playBin.set("volume", volume.toDouble())
        }

        fun currentPositionMs(): Long =
            playBin.queryPosition(TimeUnit.MILLISECONDS).coerceAtLeast(minimumValue = 0L)

        fun close() = closeResources(
            metadata::close,
            { videoSink.disconnect(sampleListener) },
            { playBin.bus.disconnect(eosListener) },
            { playBin.bus.disconnect(errorListener) },
            { playBin.bus.disconnect(bufferingListener) },
            { playBin.bus.disconnect(stateListener) },
            { playBin.state = State.NULL },
            playBin::dispose,
            videoSink::dispose,
            frames::clear,
        )

        private fun queryDurationMs(): Long =
            playBin.queryDuration(TimeUnit.MILLISECONDS).coerceAtLeast(minimumValue = 0L)
    }
}
