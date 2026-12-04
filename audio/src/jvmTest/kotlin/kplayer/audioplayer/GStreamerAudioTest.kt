package kplayer.audioplayer

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kplayer.core.player.EngineMediaPlayer
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackStatus
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class GStreamerAudioTest {
    @Test
    fun replacementPrerollsASeparatePipelineAndPlays() {
        assumeTrue("GStreamer is unavailable", DesktopAudioEngines.isAvailable)
        val file = File.createTempFile("kplayer", ".wav")
        val samples = ByteArray(size = 128_000)
        val wave = ByteBuffer.allocate(44 + samples.size).order(ByteOrder.LITTLE_ENDIAN)
        wave.put("RIFF".toByteArray()).putInt(36 + samples.size).put("WAVEfmt ".toByteArray())
        wave.putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
        wave.put("data".toByteArray()).putInt(samples.size).put(samples)
        file.writeBytes(array = wave.array())
        val player = EngineMediaPlayer(engine = GStreamerAudioEngine(), initialState = AudioPlayerState(), scope = CoroutineScope(context = Dispatchers.Default))
        try {
            val source = MediaSource.FilePath(path = file.absolutePath)
            player.load(source = source)
            player.pause()
            player.load(source = source)
            runBlocking {
                withTimeout(timeMillis = 15000) {
                    val ready = player.state.first { it.details.generation == 2L && it.durationMs > 0 }
                    assertFalse(actual = ready.playWhenReady)
                    player.setPlaybackSpeed(speed = 2f)
                    player.seekTo(positionMs = 2000)
                    player.state.first { !it.playWhenReady && it.positionMs == 2000L }
                    player.play()
                    player.state.first { it.status == PlaybackStatus.Playing && it.positionMs > 2200 }

                    // A running seek must retain the rate selected while paused.
                    player.seekTo(positionMs = 4000)
                    val first = player.state.first { it.positionMs >= 4300 }
                    val start = TimeSource.Monotonic.markNow()
                    val next = player.state.first { it.positionMs >= first.positionMs + 1400 }
                    val rate = (next.positionMs - first.positionMs).toDouble() / start.elapsedNow().inWholeMilliseconds
                    assertTrue(actual = rate in 1.6..2.4, message = "Native audio clock advanced at ${rate}x after seeking at 2x")
                }
            }
        } finally {
            player.release()
            runBlocking { withTimeout(timeMillis = 5000) { player.state.first { it.status == PlaybackStatus.Released } } }
            file.delete()
        }
    }
}
