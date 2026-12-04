package kplayer.audioplayer

import android.os.Looper
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kplayer.AndroidAudioPlayer
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackStatus
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class Media3PlaybackTest {
    @Test
    fun replaceWhilePreparingThenPlayOnApplicationLooper() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File.createTempFile("playback", ".wav", context.cacheDir)
        val pcm = ByteArray(size = 32_000)
        val wav = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray())
        wav.putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
        wav.put("data".toByteArray()).putInt(pcm.size).put(pcm)
        file.writeBytes(array = wav.array())
        lateinit var player: AndroidAudioPlayer
        instrumentation.runOnMainSync { player = AndroidAudioPlayer(context = context) }
        try {
            val source = MediaSource.FilePath(path = file.absolutePath)
            player.load(source = source)
            player.pause()
            player.load(source = source)
            runBlocking {
                withTimeout(timeMillis = 15000) {
                    val ready = player.state.first { it.details.generation == 2L && it.durationMs > 0 }
                    assertFalse(actual = ready.playWhenReady)
                    assertEquals(expected = false, actual = ready.details.isLive)
                    instrumentation.runOnMainSync {
                        assertEquals(expected = Looper.myLooper(), actual = player.exoPlayer.applicationLooper)
                        assertEquals(expected = "2", actual = player.exoPlayer.currentMediaItem?.mediaId)
                        assertFalse(actual = player.exoPlayer.playWhenReady)
                    }
                    player.setPlaybackSpeed(speed = 0.75f)
                    player.seekTo(positionMs = 700)
                    player.state.first { it.positionMs == 700L }
                    instrumentation.runOnMainSync {
                        assertFalse(actual = player.exoPlayer.playWhenReady)
                        assertEquals(expected = 0.75f, actual = player.exoPlayer.playbackParameters.speed)
                    }
                    player.play()
                    player.state.first { it.status == PlaybackStatus.Playing }
                    player.seekTo(positionMs = 100)
                    player.state.first { it.positionMs in 100L..500L }
                    instrumentation.runOnMainSync {
                        assertEquals(expected = 0.75f, actual = player.exoPlayer.playbackParameters.speed)
                    }
                }
            }
        } finally {
            player.release()
            runBlocking { withTimeout(timeMillis = 5000) { player.state.first { it.status == PlaybackStatus.Released } } }
            file.delete()
        }
    }
}
