package kplayer.audioplayer

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kplayer.core.player.EngineMediaPlayer
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaybackConcurrencyTest {
    @Test
    fun parentCancellationReleasesEvenWithAnOutstandingNativeCallback() {
        val engine = FakeMediaEngine()
        val parent = CoroutineScope(context = Dispatchers.Default + Job())
        val player = EngineMediaPlayer(engine = engine, initialState = AudioPlayerState(), scope = parent)
        player.load(source = MediaSource.Url(value = "a"))
        runBlocking { withTimeout(timeMillis = 5000) { player.state.first { it.details.preparing } } }
        parent.cancel()
        runBlocking { withTimeout(timeMillis = 5000) { player.state.first { it.status == PlaybackStatus.Released } } }
        val calls = engine.calls.toList()
        engine.emitReady(durationMs = 5)
        player.play()
        player.release()
        assertEquals(expected = calls, actual = engine.calls)
        assertEquals(expected = 1, actual = calls.count { it == "release" })
    }

    @Test
    fun concurrentProducersAndReleaseShareOneNativeOwner() {
        repeat(times = 20) {
            val engine = FakeMediaEngine()
            val entered = AtomicInteger()
            val overlap = AtomicBoolean()
            engine.onNativeCall = {
                if (entered.incrementAndGet() != 1 || engine.released) overlap.set(true)
                Thread.yield()
                entered.decrementAndGet()
            }
            val scope = CoroutineScope(context = Dispatchers.Default + Job())
            val player = EngineMediaPlayer(engine = engine, initialState = AudioPlayerState(), scope = scope)
            val pool = Executors.newFixedThreadPool(8)
            try {
                player.load(source = MediaSource.Url(value = "a"))
                runBlocking { withTimeout(timeMillis = 5000) { player.state.first { it.source != null } } }
                val go = CountDownLatch(1)
                val workers = List(size = 8) { worker ->
                    pool.submit {
                        go.await()
                        repeat(times = 40) { n ->
                            player.seekTo(positionMs = n.toLong())
                            engine.emitPlaying(isPlaying = true)
                            if (worker == 0 && n == 20) player.release()
                        }
                        player.release()
                    }
                }
                go.countDown()
                workers.forEach { it.get(5, TimeUnit.SECONDS) }
                runBlocking { withTimeout(timeMillis = 5000) { player.state.first { it.status == PlaybackStatus.Released } } }
                assertEquals(expected = "release", actual = engine.calls.last())
                assertEquals(expected = 1, actual = engine.calls.count { it == "release" })
                assertEquals(expected = false, actual = overlap.get())
                assertTrue(actual = scope.coroutineContext[Job]!!.isActive)
            } finally {
                scope.cancel()
                pool.shutdownNow()
            }
        }
    }
}
