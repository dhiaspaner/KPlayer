package kplayer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitViewController
import kotlinx.cinterop.ExperimentalForeignApi
import kplayer.IosVideoPlayer
import kplayer.ui.model.VideoScalingMode
import kplayer.core.MediaPlayer
import kplayer.engine.KMediaManager
import platform.AVFoundation.AVLayerVideoGravityResize
import platform.AVFoundation.AVLayerVideoGravityResizeAspect
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVKit.AVPlayerViewController
import platform.UIKit.UIColor

/** AVKit renders frames. The common SDK controls own transport. */
@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun PlatformVideoSurface(
    player: MediaPlayer<*, *>,
    config: VideoSurfaceConfig,
    modifier: Modifier,
) {
    // Renders nothing rather than crashing for a player with no AVPlayer behind
    // it (a fake in a preview or test).
    val iosBackend = player.iosPlayerOrNull() ?: return
    val inline = LocalPipPlayer.current?.takeIf { it.player === player }
    val retained = inline?.controller
    val surface = androidx.compose.runtime.remember(key1 = retained) { Any() }
    val avPlayer = iosBackend.avPlayer

    val surfaceModifier = modifier.then(other = keepScreenOnModifier(player = player, config = config))

    // On iOS, extracting cues for Compose and letting AVFoundation draw them are
    // mutually exclusive — attaching a legible output suppresses native
    // rendering. So the choice has to be pushed into the engine rather than
    // settled at draw time the way it is on Android.
    LaunchedEffect(key1 = iosBackend, key2 = config.showNativeSubtitles) {
        iosBackend.routesSubtitlesToState = !config.showNativeSubtitles
    }

    val attachments = androidx.compose.runtime.remember(key1 = iosBackend) { mutableMapOf<AVPlayerViewController, () -> Unit>() }
    androidx.compose.runtime.key(iosBackend) {
    UIKitViewController(
        modifier = surfaceModifier,
        factory = {
            (retained ?: AVPlayerViewController()).apply {
                inline?.surface = surface
                val view = this
                if (retained == null) attachments[view] = iosBackend.surfaces.attach(connect = { view.setPlayer(player = avPlayer) }, disconnect = { view.setPlayer(player = null) })
                applyConfig(config = config, pip = retained != null)
            }
        },
        update = { controller ->
            controller.applyConfig(config = config, pip = retained != null)
        },
        onRelease = { controller ->
            // Detach only. IosVideoPlayer owns the AVPlayer and outlives this view.
            if (inline?.surface === surface) inline.surface = null
            attachments.remove(key = controller)?.invoke()
        },
        properties = UIKitInteropProperties(
            isNativeAccessibilityEnabled = true
        )
    )
    }
}

/** The parts of [VideoSurfaceConfig] the view controller can honour. */
@OptIn(ExperimentalForeignApi::class)
private fun AVPlayerViewController.applyConfig(
    config: VideoSurfaceConfig,
    pip: Boolean,
) {
    videoGravity = config.scalingMode.toVideoGravity()
    allowsPictureInPicturePlayback = pip
    updatesNowPlayingInfoCenter = false
    view.backgroundColor = config.backgroundColor.toUIColor()
    // Off by default, which is what makes the Compose overlay the only chrome —
    // AVKit's controls would otherwise sit under it and eat the same taps.
    setShowsPlaybackControls(showsPlaybackControls = pip)
}

/**
 * Digs the backend out of the player — the `AVPlayer` for DIRECT, the frame
 * source for TEXTURE, and the subtitle-routing switch for both.
 *
 * `VideoPlayer()` returns a [KMediaManager] that delegates to the platform
 * player, so the backend is one level down; the direct case is handled too for
 * callers who built an [IosVideoPlayer] without the manager. `null` for anything
 * else — a fake in a preview or a test — which is what makes both render paths
 * draw nothing rather than crash.
 */
internal fun MediaPlayer<*, *>.iosPlayerOrNull(): IosVideoPlayer? = when (this) {
    is IosVideoPlayer -> this
    is KMediaManager<*, *> -> player as? IosVideoPlayer
    else -> null
}

/**
 * FIT letterboxes, CROP fills and clips, FILL stretches.
 *
 * The `AVLayerVideoGravity*` bindings are typed `String?` but are documented
 * non-null constants, hence the assertion.
 */
private fun VideoScalingMode.toVideoGravity(): String = when (this) {
    VideoScalingMode.FIT -> AVLayerVideoGravityResizeAspect
    VideoScalingMode.CROP -> AVLayerVideoGravityResizeAspectFill
    VideoScalingMode.FILL -> AVLayerVideoGravityResize
}!!

/** Compose colours are sRGB floats, which is exactly what this initialiser wants. */
private fun Color.toUIColor(): UIColor = UIColor(
    red = red.toDouble(),
    green = green.toDouble(),
    blue = blue.toDouble(),
    alpha = alpha.toDouble(),
)
