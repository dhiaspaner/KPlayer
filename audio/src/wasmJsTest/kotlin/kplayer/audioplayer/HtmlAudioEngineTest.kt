package kplayer.audioplayer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kplayer.core.player.EngineMediaPlayer
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class HtmlAudioEngineTest {
    @Test
    fun resourceSelectionCancelsPreviousPlayAndReachesReadyPaused() = runTest {
        withContext(context = Dispatchers.Main) {
            val engine = HtmlAudioEngine()
            val player = EngineMediaPlayer(engine = engine, initialState = AudioPlayerState())
            // A PCM WAVE header plus 32 milliseconds of unsigned 8-bit silence.
            val source = MediaSource.Url(value = "data:audio/wav;base64," + fixture)
            try {
                player.load(source = source)
                player.play()
                player.pause()
                player.load(source = source)
                val ready = withTimeout(timeMillis = 8000) {
                    player.state.first { it.details.generation == 2L && it.durationMs > 0 }
                }
                assertFalse(actual = ready.playWhenReady)
                player.setPlaybackSpeed(speed = 1.5f)
                player.seekTo(positionMs = 10)
                withTimeout(timeMillis = 3000) { player.state.first { it.positionMs == 10L && it.details.pendingSeekMs == null } }
                assertEquals(expected = 1.5, actual = engine.audioElement.playbackRate)
                assertEquals(expected = true, actual = engine.audioElement.paused)
            } finally {
                player.release()
                withTimeout(timeMillis = 3000) { player.state.first { it.status == PlaybackStatus.Released } }
            }
        }
    }

    @Test
    fun latePlayRejectionCannotFaultAReplacedResource() = runTest {
        withContext(context = Dispatchers.Main) {
            val engine = HtmlAudioEngine()
            val reject = interceptPlay(element = engine.audioElement)
            val player = EngineMediaPlayer(engine = engine, initialState = AudioPlayerState())
            val source = MediaSource.Url(value = "data:audio/wav;base64," + fixture)
            try {
                player.load(source = source)
                withTimeout(timeMillis = 5000) { player.state.first { it.durationMs > 0 } }
                player.pause()
                player.load(source = source)
                withTimeout(timeMillis = 5000) { player.state.first { it.details.generation == 2L && it.durationMs > 0 } }
                reject()
                // Let the rejected promise and reporter drain on the browser loop.
                kotlinx.coroutines.delay(timeMillis = 30)
                assertEquals(expected = null, actual = player.state.value.error)
                assertFalse(actual = player.state.value.playWhenReady)
                player.play()
                withTimeout(timeMillis = 3000) {
                    while (!hasPendingPlay(element = engine.audioElement)) kotlinx.coroutines.delay(timeMillis = 1)
                }
                reject()
                withTimeout(timeMillis = 3000) { player.state.first { it.error is kplayer.core.state.PlaybackError.PlaybackBlocked } }
            } finally {
                player.release()
                withTimeout(timeMillis = 3000) { player.state.first { it.status == PlaybackStatus.Released } }
            }
        }
    }

    private val fixture = "UklGRiQBAABXQVZFZm10IBAAAAABAAEAQB8AAEAfAAABAAgAZGF0YQABAACAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICA"
}

private fun interceptPlay(
    element: org.w3c.dom.HTMLAudioElement,
): () -> Unit = js(code = """{
    element.play = () => new Promise((resolve, reject) => { element.kplayerReject = reject; });
    return () => {
        const reject = element.kplayerReject;
        delete element.kplayerReject;
        reject(new DOMException("gesture required", "NotAllowedError"));
    };
}""")

private fun hasPendingPlay(
    element: org.w3c.dom.HTMLAudioElement,
): Boolean = js(code = "!!element.kplayerReject")
