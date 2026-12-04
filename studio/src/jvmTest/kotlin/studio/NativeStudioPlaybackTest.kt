package studio

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kplayer.engine.KMediaManager
import kplayer.videoplayer.DesktopVideoPlayer
import org.junit.Assume.assumeTrue
import kotlin.test.*
import kotlin.time.TimeSource

/** Opt in on a macOS desktop with audio output and GStreamer installed. */
class NativeStudioPlaybackTest {
    @Test fun bundledVideoAndNarrationUseRealBackends() {
        assumeTrue(System.getenv("STUDIO_NATIVE_TEST") == "1" && System.getProperty("os.name").startsWith(prefix = "Mac"))
        configureDesktopAudio()
        nativePlayback()
    }

    @Test fun seekingKeepsTheSelectedSpeedForBundledVideoAndAudio() {
        assumeTrue(System.getenv("STUDIO_NATIVE_TEST") == "1" && System.getProperty("os.name").startsWith(prefix = "Mac"))
        configureDesktopAudio()
        runBlocking(context = Dispatchers.Main) {
            val owner = StudioPlayback(library = StudioLibrary(read = { null }, write = { _, _ -> }))
            try {
                for (item in listOf(Catalog.ridge, Catalog.river)) {
                    withTimeout(timeMillis = 15000) {
                        owner.load(item = item)
                        val session = owner.active.value!!
                        session.state.first { it.playing && it.position > 0 }
                        owner.action(h = session, action = PlayerAction.SetSpeed(rate = 2f))
                        session.state.first { it.playing && it.speed == 2f }
                        owner.action(h = session, action = PlayerAction.Seek(ms = 4000))
                        // Ignore the seek jump. Measure two subsequent native clock samples.
                        val first = session.state.first { it.playing && it.position >= 4600 }
                        val start = TimeSource.Monotonic.markNow()
                        val next = session.state.first { it.position >= first.position + 1600 }
                        val rate = (next.position - first.position).toDouble() / start.elapsedNow().inWholeMilliseconds
                        assertTrue(actual = rate in 1.6..2.4, message = "${item.id} advanced at ${rate}x after seeking at 2x")
                    }
                }
            } finally {
                owner.close()
            }
        }
    }

    @Test fun remoteCatalogPlaysOnMac() {
        assumeTrue(System.getenv("STUDIO_NETWORK_TEST") == "1" && System.getProperty("os.name").startsWith(prefix = "Mac"))
        configureDesktopAudio()
        runBlocking {
            withContext(context = Dispatchers.Main) {
                val owner = StudioPlayback(library = StudioLibrary(read = { null }, write = { _, _ -> }))
                val failures = mutableListOf<String>()
                try {
                    for ((item, part) in listOf(Catalog.trailer to 0, Catalog.adaptive to 0, Catalog.live to 0,
                        Catalog.book to 0, Catalog.book to 1)) {
                        owner.load(item = item, part = part)
                        val handle = owner.active.value!!
                        val s = withTimeoutOrNull(timeMillis = 20000) { handle.state.first {
                            (it.playing && (it.position > 0 || it.live)) || it.mode == Mode.Failure
                        } }
                        println(message = "Remote ${item.id}/$part: ${s?.mode}, position=${s?.position}, duration=${s?.duration}")
                        if (s?.playing != true) failures += "${item.id}/$part ${handle.state.value.mode} at ${handle.state.value.position}: ${handle.events.value.takeLast(n = 12).map { it.name }}"
                    }
                } finally { owner.close() }
                assertTrue(actual = failures.isEmpty(), message = failures.joinToString())
            }
        }
    }

    private fun nativePlayback() = runBlocking {
        withContext(context = Dispatchers.Main) {
            val library = StudioLibrary(read = { null }, write = { _, _ -> })
            val owner = StudioPlayback(library = library)
            try {
                withTimeout(timeMillis = 30000) {
                    owner.load(item = Catalog.ridge)
                    val video = owner.active.value!!
                    val first = video.state.first { it.playing && it.position > 0 || it.mode == Mode.Failure }
                    assertTrue(actual = first.playing, message = first.toString())
                    assertTrue(actual = first.duration in 11000..13000)
                    val player = (video.engine.value as KMediaManager<*, *>).player as DesktopVideoPlayer
                    val frames = assertNotNull(actual = player.frameSource)
                    frames.setFrameOutputEnabled(enabled = true)
                    while (frames.latestFrame() == null) delay(timeMillis = 40)
                    assertEquals(expected = 960, actual = frames.latestFrame()!!.width)
                    frames.setFrameOutputEnabled(enabled = false)
                    owner.action(h = video, action = PlayerAction.Toggle)
                    video.state.first { it.mode == Mode.Paused }
                    owner.action(h = video, action = PlayerAction.Seek(ms = 6000))
                    video.state.first { it.position >= 5900 }
                    owner.action(h = video, action = PlayerAction.SetSpeed(rate = 1.25f))
                    video.state.first { it.speed == 1.25f }
                    owner.load(item = Catalog.river)
                    val audio = owner.active.value!!
                    val spoken = audio.state.first { it.playing && it.position > 0 || it.mode == Mode.Failure }
                    assertTrue(actual = spoken.playing, message = spoken.failureDetail.orEmpty())
                    assertTrue(actual = spoken.duration in 34000..36000)
                    owner.action(h = audio, action = PlayerAction.Seek(ms = spoken.duration - 1200))
                    audio.state.first { it.mode == Mode.Completed }
                    assertTrue(actual = audio.events.value.any { it.name == "Ready" })
                    val missing = Catalog.ridge.copy(id = "test-missing", bundled = null,
                        sources = listOf(element = kplayer.core.state.MediaSource.FilePath(path = "/kplayer-studio/missing-example.mp4")))
                    owner.load(item = missing, demo = true, replace = true)
                    val failed = owner.active.value!!
                    assertNotNull(actual = failed.state.first { it.mode == Mode.Failure }.failureDetail)
                    failed.events.first { rows -> rows.any { it.name == "Failure" } }
                    owner.load(item = Catalog.ridge, demo = true, replace = true)
                    owner.active.value!!.state.first { it.playing }
                    println(message = "Native video ${first.duration} ms, 960 px frame; spoken audio ${spoken.duration} ms, completed.")
                }
            } finally { owner.close() }
        }
    }
}
