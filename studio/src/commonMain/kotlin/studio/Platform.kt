package studio

import io.github.vinceglb.filekit.PlatformFile
import kplayer.core.state.MediaSource

internal expect val platformDescription: String
internal expect val supportsHls: Boolean
internal expect suspend fun bundledSource(
    name: String,
): MediaSource
internal expect fun pickedSource(
    file: PlatformFile,
): MediaSource
internal expect fun forgetSource(
    source: MediaSource,
)
internal expect fun setting(
    key: String,
): String?
internal expect fun storeSetting(
    key: String,
    value: String,
)
internal expect val studioVideoMode: kplayer.ui.VideoRenderMode

@androidx.compose.runtime.Composable
internal expect fun StudioBackHandler(
    enabled: Boolean,
    onBack: () -> Unit,
)

internal expect val playerCreationDispatcher: kotlinx.coroutines.CoroutineDispatcher
