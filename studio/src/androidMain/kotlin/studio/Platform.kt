package studio

import designsystem.gallery.resources.Res
import io.github.vinceglb.filekit.PlatformFile
import kplayer.core.state.MediaSource
import io.github.vinceglb.filekit.AndroidFile
import kplayer.appContext

private val preferences get() = appContext.getSharedPreferences("kplayer-studio", 0)
internal actual fun setting(
    key: String,
) = preferences.getString(key, null)
internal actual fun storeSetting(
    key: String,
    value: String,
) = preferences.edit().putString(key, value).apply()
internal actual fun pickedSource(
    file: PlatformFile,
): MediaSource = when (val f = file.androidFile) {
    is AndroidFile.UriWrapper -> MediaSource.AndroidUriString(value = f.uri.toString())
    is AndroidFile.FileWrapper -> MediaSource.FilePath(path = f.file.absolutePath)
}
internal actual suspend fun bundledSource(
    name: String,
): MediaSource = MediaSource.Url(value = Res.getUri(path = "files/$name"))
internal actual val supportsHls = false
internal actual val platformDescription = "Android · ExoPlayer · progressive files, URLs and content URIs. HLS is unavailable in this build."
internal actual fun forgetSource(
    source: MediaSource,
) = Unit
internal actual val studioVideoMode = kplayer.ui.VideoRenderMode.TEXTURE

@androidx.compose.runtime.Composable
internal actual fun StudioBackHandler(
    enabled: Boolean,
    onBack: () -> Unit,
) = androidx.activity.compose.BackHandler(enabled = enabled, onBack = onBack)

internal actual val playerCreationDispatcher: kotlinx.coroutines.CoroutineDispatcher get() = kotlinx.coroutines.Dispatchers.Main.immediate
