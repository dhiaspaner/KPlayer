package studio

import designsystem.gallery.resources.Res
import io.github.vinceglb.filekit.PlatformFile
import kplayer.core.state.MediaSource
import io.github.vinceglb.filekit.path
import java.io.File
import java.util.prefs.Preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val preferences by lazy { Preferences.userRoot().node("kplayer/studio") }
internal actual fun setting(
    key: String,
) = preferences.get(key, null)
internal actual fun storeSetting(
    key: String,
    value: String,
) = preferences.put(key, value)
private val directory by lazy { java.nio.file.Files.createTempDirectory("kplayer-studio-").toFile().apply { deleteOnExit() } }
internal actual suspend fun bundledSource(
    name: String,
): MediaSource = withContext(context = Dispatchers.IO) {
    val file = File(directory, name)
    if (!file.exists()) {
        val bytes = Res.readBytes(path = "files/$name")
        synchronized(lock = directory) { if (!file.exists()) { file.writeBytes(array = bytes); file.deleteOnExit() } }
    }
    MediaSource.FilePath(path = file.absolutePath)
}
internal actual fun pickedSource(
    file: PlatformFile,
): MediaSource = MediaSource.FilePath(path = file.path)
internal actual val supportsHls get() = System.getProperty("os.name").startsWith(prefix = "Mac", ignoreCase = true)
internal actual val platformDescription get() = "${System.getProperty("os.name")} · Desktop audio requires GStreamer. Video uses the native desktop backend."
internal actual fun forgetSource(
    source: MediaSource,
) = Unit
internal actual val studioVideoMode = kplayer.ui.VideoRenderMode.TEXTURE

@androidx.compose.runtime.Composable
internal actual fun StudioBackHandler(
    enabled: Boolean,
    onBack: () -> Unit,
) = Unit

internal actual val playerCreationDispatcher: kotlinx.coroutines.CoroutineDispatcher get() = kotlinx.coroutines.Dispatchers.Default
