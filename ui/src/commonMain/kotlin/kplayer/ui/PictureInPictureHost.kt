package kplayer.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import kplayer.core.MediaPlayer
import kplayer.engine.KMediaManager
import kplayer.videoplayer.pictureInPicture
import kplayer.engine.PictureInPictureController

internal val LocalNativePipControls = androidx.compose.runtime.staticCompositionLocalOf<MediaPlayer<*, *>?> { null }

/** Place above the inline video screen in the session owner's composition. */
@Composable
fun PictureInPictureHost(
    player: MediaPlayer<*, *>,
    restore: ((Boolean) -> Unit) -> Unit = { it(true) },
    content: @Composable () -> Unit,
) {
    val config = (player as? KMediaManager<*, *>)?.interruptionConfig?.collectAsState()?.value
    if (player.pictureInPicture === PictureInPictureController.Unsupported ||
        player.state.collectAsState().value.status == kplayer.core.state.PlaybackStatus.Released
    ) content()
    else PlatformPictureInPictureHost(
        player = player,
        policy = config?.videoPolicy,
        restore = restore,
        content = content,
    )
}

@Composable
internal expect fun PlatformPictureInPictureHost(
    player: MediaPlayer<*, *>,
    policy: kplayer.interruption.VideoPlaybackPolicy?,
    restore: ((Boolean) -> Unit) -> Unit,
    content: @Composable () -> Unit,
)
