package kplayer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import java.awt.EventQueue
import java.awt.KeyboardFocusManager
import kplayer.videoplayer.pictureInPicture
import kplayer.interruption.VideoPlaybackPolicy
import kplayer.core.MediaPlayer
import kplayer.core.state.eligibleForVideoPresentation
import kplayer.engine.*

@Composable
internal actual fun PlatformPictureInPictureHost(
    player: MediaPlayer<*, *>,
    policy: VideoPlaybackPolicy?,
    restore: ((Boolean) -> Unit) -> Unit,
    content: @Composable () -> Unit,
) {
    val controller = player.pictureInPicture
    if (player.desktopPlayerOrNull()?.frameSource != null) key(player) {
        var floating by remember { mutableStateOf(value = false) }
        var binding by remember { mutableStateOf<PictureInPictureController.Binding?>(value = null) }
        val latestRestore by rememberUpdatedState(newValue = restore)
        val main = remember { KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow }
        val videoSession = controller.videoSession.collectAsState().value
        fun returnToMain(
            host: PictureInPictureController.Binding?,
            videoSession: Long,
        ) {
            if (host == null || !host.isCurrent || controller.videoSession.value != videoSession) return
            host.report(event = PictureInPictureHostEvent.PresentationChanged(presentation = VideoPresentation.Restoring), videoSession = videoSession)
            latestRestore { restored ->
                if (!host.isCurrent || controller.videoSession.value != videoSession) return@latestRestore
                if (restored) {
                    floating = false
                    main?.toFront()
                } else host.report(event = PictureInPictureHostEvent.RestoreFailed, videoSession = videoSession)
            }
        }
        DisposableEffect(key1 = controller) {
            lateinit var host: PictureInPictureController.Binding
            host = controller.bind(
                capabilities = PictureInPictureState(
                    kind = PictureInPictureKind.FloatingWindow,
                    available = true,
                    canEnter = true,
                    canRestore = true,
                    presentation = if (floating) VideoPresentation.Active else VideoPresentation.Inline,
                ),
                transition = { enter ->
                    val requestedSession = controller.videoSession.value
                    EventQueue.invokeLater {
                        if (host.isCurrent && controller.videoSession.value == requestedSession) {
                            if (enter) floating = true else returnToMain(host = host, videoSession = requestedSession)
                        }
                    }
                    true
                },
            )
            binding = host
            onDispose(onDisposeEffect = host::detach)
        }
        if (floating) {
            Window(
                title = "KPlayer floating mini-player",
                alwaysOnTop = true,
                state = rememberWindowState(width = 384.dp, height = 216.dp),
                onCloseRequest = { returnToMain(host = binding, videoSession = videoSession) },
            ) {
                DisposableEffect(key1 = binding, key2 = videoSession) {
                    val host = binding
                    host?.report(event = PictureInPictureHostEvent.PresentationChanged(presentation = VideoPresentation.Active), videoSession = videoSession)
                    onDispose {
                        host?.report(event = PictureInPictureHostEvent.PresentationChanged(presentation = VideoPresentation.Inline), videoSession = videoSession)
                    }
                }
                val playback by player.state.collectAsState()
                Box(modifier = Modifier.fillMaxSize()) {
                    PlatformVideoSurface(player = player, config = VideoSurfaceConfig(), modifier = Modifier.fillMaxSize())
                    Row(modifier = Modifier.align(alignment = Alignment.BottomCenter)) {
                        Button(onClick = { if (playback.eligibleForVideoPresentation) player.pause() else player.play() }) {
                            Text(text = if (playback.eligibleForVideoPresentation) "Pause" else "Play")
                        }
                        Button(onClick = { returnToMain(host = binding, videoSession = videoSession) }) { Text(text = "Return to player") }
                    }
                }
            }
        }
    }
    content()
}
