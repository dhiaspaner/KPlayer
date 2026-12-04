package kplayer.videoplayer

import java.io.File
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kplayer.core.event.PlaybackEvent
import kplayer.core.player.EngineMediaPlayer
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackStatus
import kplayer.sampleVideoBase64
import org.freedesktop.gstreamer.Gst
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class NativeVideoReplacementTest {
    @Test
    fun gstreamerReplacementProducesFramesAndLateDetachIsSafe() {
        assumeTrue("GStreamer is unavailable", runCatching { Gst.init("kplayer-test") }.isSuccess)
        checkReplacement(engine = GStreamerVideoEngine())
    }

    @Test
    fun gstreamerSeekKeepsHalfSpeed() {
        assumeTrue("GStreamer is unavailable", runCatching { Gst.init("kplayer-test") }.isSuccess)
        val file = File.createTempFile("kplayer-rate", ".mp4")
        file.writeBytes(array = Base64.getMimeDecoder().decode(sampleVideoBase64))
        val engine = GStreamerVideoEngine()
        try {
            runBlocking {
                withTimeout(timeMillis = 10000) {
                    engine.setSource(source = MediaSource.FilePath(path = file.absolutePath))
                    engine.prepare()
                    engine.events.first { it is PlaybackEvent.Ready }
                    engine.play()
                    engine.setSpeed(speed = 0.5f)
                    while (engine.currentPositionMs() < 100) delay(timeMillis = 10)
                    engine.seekTo(positionMs = 500)
                    while (engine.currentPositionMs() < 600) delay(timeMillis = 10)
                    val position = engine.currentPositionMs()
                    val start = TimeSource.Monotonic.markNow()
                    delay(timeMillis = 500)
                    val rate = (engine.currentPositionMs() - position).toDouble() / start.elapsedNow().inWholeMilliseconds
                    assertTrue(actual = rate in 0.35..0.65, message = "Native video clock advanced at ${rate}x after seeking at 0.5x")
                }
            }
        } finally {
            engine.release()
            file.delete()
        }
    }

    @Test
    fun mediaFoundationReplacementProducesFramesAndLateDetachIsSafe() {
        assumeTrue("Requires Windows Media Foundation", System.getProperty("os.name").startsWith(prefix = "Windows"))
        checkReplacement(engine = MediaFoundationVideoEngine())
    }

    private fun <E> checkReplacement(
        engine: E,
    ) where E : kplayer.core.player.MediaEngine, E : kplayer.videoplayer.frame.VideoFrameSource {
        val file = File.createTempFile("kplayer", ".mp4")
        file.writeBytes(array = Base64.getMimeDecoder().decode(sampleVideoBase64))
        val player = EngineMediaPlayer(engine = engine, initialState = VideoPlayerState(), scope = CoroutineScope(context = Dispatchers.Default))
        try {
            val source = MediaSource.FilePath(path = file.absolutePath)
            player.load(source = source)
            player.load(source = source)
            runBlocking {
                withTimeout(timeMillis = 10000) {
                    player.state.first { it.details.generation == 2L && it.status == PlaybackStatus.Playing }
                    while (engine.latestFrame() == null) delay(timeMillis = 10)
                }
            }
            assertNull(actual = engine.frameOutputFailure.value)
        } finally {
            player.release()
            runBlocking { withTimeout(timeMillis = 5000) { player.state.first { it.status == PlaybackStatus.Released } } }
            engine.setFrameOutputEnabled(enabled = false)
            assertNull(actual = engine.latestFrame())
            file.delete()
        }
    }
}
