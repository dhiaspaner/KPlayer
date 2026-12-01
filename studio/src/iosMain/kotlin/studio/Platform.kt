package studio

import designsystem.gallery.resources.Res
import io.github.vinceglb.filekit.PlatformFile
import kplayer.core.state.MediaSource
import io.github.vinceglb.filekit.path
import platform.Foundation.NSUserDefaults

internal actual fun setting(key: String) = NSUserDefaults.standardUserDefaults.stringForKey("studio.$key")
internal actual fun storeSetting(key: String, value: String) = NSUserDefaults.standardUserDefaults.setObject(value, forKey = "studio.$key")
private val scopedFiles = mutableMapOf<MediaSource, MutableList<PlatformFile>>()
internal actual fun pickedSource(file: PlatformFile): MediaSource {
    val source = MediaSource.FilePath(requireNotNull(file.nsUrl.path))
    if (file.nsUrl.startAccessingSecurityScopedResource()) scopedFiles.getOrPut(source) { mutableListOf() }.add(file)
    return source
}
internal actual suspend fun bundledSource(name: String): MediaSource = MediaSource.Url(Res.getUri("files/$name"))
internal actual val supportsHls = true
internal actual val platformDescription = "iOS · AVPlayer · progressive and HLS media. The direct video surface permits system picture-in-picture on eligible hosts."
internal actual fun forgetSource(source: MediaSource) {
    scopedFiles[source]?.let { files ->
        files.removeAt(files.lastIndex).nsUrl.stopAccessingSecurityScopedResource()
        if (files.isEmpty()) scopedFiles.remove(source)
    }
}
internal actual val studioVideoMode = kplayer.ui.VideoRenderMode.DIRECT

@androidx.compose.runtime.Composable
internal actual fun StudioBackHandler(enabled: Boolean, onBack: () -> Unit) = Unit

internal actual val playerCreationDispatcher: kotlinx.coroutines.CoroutineDispatcher get() = kotlinx.coroutines.Dispatchers.Main.immediate
