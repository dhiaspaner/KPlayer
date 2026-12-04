package studio

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*

fun main() = launchStudio(initialView = StudioView.App)

internal fun launchStudio(
    initialView: StudioView,
) {
    configureDesktopAudio()
    val playback = StudioPlayback()
    try {
        application(exitProcessOnExit = false) {
            val window = rememberWindowState(width = 1280.dp, height = 860.dp)
            var beforeFullscreen by remember { mutableStateOf(value = window.placement) }
            Window(onCloseRequest = { playback.close(); exitApplication() }, state = window, title = "KPlayer Studio") {
                StudioContent(playback = playback, initialView = initialView, hostFullscreen = window.placement == WindowPlacement.Fullscreen, onFullscreen = { fullscreen ->
                    if (fullscreen && window.placement != WindowPlacement.Fullscreen) beforeFullscreen = window.placement
                    window.placement = if (fullscreen) WindowPlacement.Fullscreen else beforeFullscreen
                })
            }
        }
    } finally {
        playback.close()
    }
}

/** JNA does not search the Apple Silicon Homebrew prefix in a GUI-launched JVM. */
internal fun configureDesktopAudio() {
    if (!System.getProperty("os.name").startsWith(prefix = "Mac") || System.getProperty("jna.library.path") != null) return
    val paths = listOf("/opt/homebrew/lib", "/usr/local/lib", "/Library/Frameworks/GStreamer.framework/Libraries")
    paths.firstOrNull { java.io.File(it, "libgstreamer-1.0.dylib").isFile }?.let { System.setProperty("jna.library.path", it) }
}
