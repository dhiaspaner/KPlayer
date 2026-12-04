@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package studio

import designsystem.gallery.resources.Res
import io.github.vinceglb.filekit.PlatformFile
import kplayer.core.state.MediaSource
import kotlinx.browser.window
import org.w3c.dom.url.URL

internal actual fun setting(
    key: String,
) = runCatching { window.localStorage.getItem(key = "studio.$key") }.getOrNull()
internal actual fun storeSetting(
    key: String,
    value: String,
) { runCatching { window.localStorage.setItem(key = "studio.$key", value = value) } }
internal actual fun pickedSource(
    file: PlatformFile,
): MediaSource = MediaSource.Url(value = URL.createObjectURL(blob = file.file))
internal actual fun forgetSource(
    source: MediaSource,
) {
    if (source is MediaSource.Url && source.value.startsWith(prefix = "blob:")) URL.revokeObjectURL(url = source.value)
}
internal actual suspend fun bundledSource(
    name: String,
): MediaSource = MediaSource.Url(value = Res.getUri(path = "files/$name"))
private fun nativeHls(): Boolean = js(code = "!!document.createElement('video').canPlayType('application/vnd.apple.mpegurl')")
internal actual val supportsHls get() = nativeHls()
internal actual val platformDescription get() = "Browser · HTML media elements · native HLS ${if (supportsHls) "available" else "unavailable"}. Playback may require a user gesture."
internal actual val studioVideoMode = kplayer.ui.VideoRenderMode.TEXTURE

@androidx.compose.runtime.Composable
internal actual fun StudioBackHandler(
    enabled: Boolean,
    onBack: () -> Unit,
) = Unit

internal actual val playerCreationDispatcher: kotlinx.coroutines.CoroutineDispatcher get() = kotlinx.coroutines.Dispatchers.Main.immediate
