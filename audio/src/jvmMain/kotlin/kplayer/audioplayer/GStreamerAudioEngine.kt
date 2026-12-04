package kplayer.audioplayer

import kotlinx.coroutines.flow.Flow
import kplayer.core.event.PlaybackEvent
import kplayer.core.player.MediaEngine
import kplayer.core.player.MediaEventReporter
import kplayer.core.player.NativeReadOnce
import kplayer.core.player.closeResources
import org.freedesktop.gstreamer.query.LatencyQuery
import kplayer.core.state.MediaSource
import kplayer.core.state.NativeError
import org.freedesktop.gstreamer.Bus
import org.freedesktop.gstreamer.Format
import org.freedesktop.gstreamer.GstObject
import org.freedesktop.gstreamer.State
import org.freedesktop.gstreamer.elements.PlayBin
import org.freedesktop.gstreamer.event.SeekFlags
import org.freedesktop.gstreamer.event.SeekType
import java.io.File
import java.net.URI
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/**
 * [MediaEngine] backed by GStreamer, via `gst1-java-core`.
 *
 * This is the Linux backend Compose Media Player uses, applied to all three desktop
 * OSes: `playbin` auto-plugs a decoder and an audio sink per platform, so one
 * implementation covers Windows, macOS and Linux.
 *
 * **The GStreamer natives must be installed on the machine** — `brew install
 * gstreamer`, `apt install libgstreamer1.0-0 gstreamer1.0-plugins-{base,good}`, or the
 * Windows MSI. `gst1-java-core` is bindings only. [isAvailable] reports whether the
 * native library could be loaded, so a caller can fail informatively rather than at
 * the first `play()`.
 *
 * All the sequencing lives in `EngineMediaPlayer`; this file is only the translation
 * of GStreamer bus messages into the vocabulary [MediaEngine.events] carries.
 */
internal class GStreamerAudioEngine : MediaEngine {
    private val reporter = MediaEventReporter()
    override val events = reporter.events
    private var pipeline: Pipeline? = null
    private var volume = 1f
    private var speed = 1f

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
        private val playBin: PlayBin = PlayBin("kplayer-audio")

        /** Set once metadata is known, so `Ready` is reported exactly once per source. */
        private val metadata = NativeReadOnce()
        private var segmentRate = 1f

        private val eosListener = Bus.EOS {
            reporter.reportBuffering(isBuffering = false)
            reporter.reportCompleted()
        }

        private val errorListener = Bus.ERROR { _: GstObject, code: Int, message: String ->
            reporter.reportError(native = NativeError.gstreamer(code = code, message = message))
        }

        private val bufferingListener = Bus.BUFFERING { _: GstObject, percent: Int ->
            // playbin reports a 0..100 fill level; anything short of full is a stall.
            reporter.reportBuffering(isBuffering = percent < 100)
        }

        /**
         * `playbin` has no "ready" message — reaching `PLAYING` or `PAUSED` is what tells
         * us the pipeline pre-rolled and duration is queryable.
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

        private fun queryDurationMs(): Long =
            playBin.queryDuration(TimeUnit.MILLISECONDS).coerceAtLeast(minimumValue = 0L)

        init {
            with(receiver = playBin.bus) {
                connect(eosListener)
                connect(errorListener)
                connect(bufferingListener)
                connect(stateListener)
            }
        }

        /**
         * GStreamer takes a URI, so a local path has to be converted — `File.toURI()`
         * produces the `file:` form it expects.
         */
        fun setSource(
            source: MediaSource,
        ): Boolean {
            val uri = runCatching {
                when (source) {
                    is MediaSource.Url -> URI.create(source.value)
                    is MediaSource.FilePath -> File(source.path).toURI()
                    is MediaSource.AndroidUriString -> URI.create(source.value)
                    is MediaSource.Custom -> URI.create(source.value)
                }
            }.getOrNull() ?: return false

            // A source swap needs the pipeline back to NULL, or playbin keeps the old one.
            playBin.state = State.NULL
            playBin.setURI(uri)
            return true
        }

        /**
         * `PAUSED` is GStreamer's pre-roll state: it builds the pipeline and decodes the
         * first frames without playing, which is exactly "prepare".
         */
        fun prepare() {
            reporter.reportBuffering(isBuffering = true)
            playBin.state = State.PAUSED
        }

        fun play() {
            playBin.play()
        }

        fun pause() {
            playBin.pause()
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
            { playBin.bus.disconnect(eosListener) },
            { playBin.bus.disconnect(errorListener) },
            { playBin.bus.disconnect(bufferingListener) },
            { playBin.bus.disconnect(stateListener) },
            { playBin.state = State.NULL },
            playBin::dispose,
        )
    }
}
