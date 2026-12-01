package studio

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kplayer.engine.KMediaManager
import kplayer.videoplayer.DesktopVideoPlayer
import org.junit.Assume.assumeTrue
import kotlin.test.*

/** Opt in on a macOS desktop with audio output and GStreamer installed. */
class NativeStudioPlaybackTest {
    @Test fun bundledVideoAndNarrationUseRealBackends() {
        assumeTrue(System.getenv("STUDIO_NATIVE_TEST") == "1" && System.getProperty("os.name").startsWith("Mac"))
        configureDesktopAudio()
        nativePlayback()
    }

    @Test fun remoteCatalogPlaysOnMac() {
        assumeTrue(System.getenv("STUDIO_NETWORK_TEST") == "1" && System.getProperty("os.name").startsWith("Mac"))
        configureDesktopAudio()
        runBlocking {
            withContext(Dispatchers.Main) {
                val owner = StudioPlayback(StudioLibrary({ null }, { _, _ -> }))
                val failures = mutableListOf<String>()
                try {
                    for ((item, part) in listOf(Catalog.trailer to 0, Catalog.adaptive to 0, Catalog.live to 0,
                        Catalog.book to 0, Catalog.book to 1)) {
                        owner.load(item, part)
                        val handle = owner.active.value!!
                        val s = withTimeoutOrNull(20000) { handle.state.first {
                            (it.playing && (it.position > 0 || it.live)) || it.mode == Mode.Failure
                        } }
                        println("Remote ${item.id}/$part: ${s?.mode}, position=${s?.position}, duration=${s?.duration}")
                        if (s?.playing != true) failures += "${item.id}/$part ${handle.state.value.mode} at ${handle.state.value.position}: ${handle.events.value.takeLast(12).map { it.name }}"
                    }
                } finally { owner.close() }
                assertTrue(failures.isEmpty(), failures.joinToString())
            }
        }
    }

    private fun nativePlayback() = runBlocking {
        withContext(Dispatchers.Main) {
            val library = StudioLibrary({ null }, { _, _ -> })
            val owner = StudioPlayback(library)
            try {
                withTimeout(30000) {
                    owner.load(Catalog.ridge)
                    val video = owner.active.value!!
                    val first = video.state.first { it.playing && it.position > 0 || it.mode == Mode.Failure }
                    assertTrue(first.playing, first.toString())
                    assertTrue(first.duration in 11000..13000)
                    val player = (video.engine.value as KMediaManager<*, *>).player as DesktopVideoPlayer
                    val frames = assertNotNull(player.frameSource)
                    frames.setFrameOutputEnabled(true)
                    while (frames.latestFrame() == null) delay(40)
                    assertEquals(960, frames.latestFrame()!!.width)
                    frames.setFrameOutputEnabled(false)
                    owner.action(video, PlayerAction.Toggle)
                    video.state.first { it.mode == Mode.Paused }
                    owner.action(video, PlayerAction.Seek(6000))
                    video.state.first { it.position >= 5900 }
                    owner.action(video, PlayerAction.SetSpeed(1.25f))
                    video.state.first { it.speed == 1.25f }
                    owner.load(Catalog.river)
                    val audio = owner.active.value!!
                    val spoken = audio.state.first { it.playing && it.position > 0 || it.mode == Mode.Failure }
                    assertTrue(spoken.playing, spoken.failureDetail.orEmpty())
                    assertTrue(spoken.duration in 34000..36000)
                    owner.action(audio, PlayerAction.Seek(spoken.duration - 1200))
                    audio.state.first { it.mode == Mode.Completed }
                    assertTrue(audio.events.value.any { it.name == "Ready" })
                    val missing = Catalog.ridge.copy(id = "test-missing", bundled = null,
                        sources = listOf(kplayer.core.state.MediaSource.FilePath("/kplayer-studio/missing-example.mp4")))
                    owner.load(missing, demo = true, replace = true)
                    val failed = owner.active.value!!
                    assertNotNull(failed.state.first { it.mode == Mode.Failure }.failureDetail)
                    failed.events.first { rows -> rows.any { it.name == "Failure" } }
                    owner.load(Catalog.ridge, demo = true, replace = true)
                    owner.active.value!!.state.first { it.playing }
                    println("Native video ${first.duration} ms, 960 px frame; spoken audio ${spoken.duration} ms, completed.")
                }
            } finally { owner.close() }
        }
    }
}
