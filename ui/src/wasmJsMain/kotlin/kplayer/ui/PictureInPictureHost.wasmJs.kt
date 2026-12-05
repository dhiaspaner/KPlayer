package kplayer.ui

import androidx.compose.runtime.Composable
import kplayer.interruption.VideoPlaybackPolicy
import kplayer.core.MediaPlayer

@Composable
internal actual fun PlatformPictureInPictureHost(
    player: MediaPlayer<*, *>,
    policy: VideoPlaybackPolicy?,
    restore: ((Boolean) -> Unit) -> Unit,
    content: @Composable () -> Unit,
) = content()
