package kplayer.ui

import androidx.compose.runtime.*
import kotlinx.cinterop.ExperimentalForeignApi
import kplayer.core.state.eligibleForVideoPresentation
import kplayer.videoplayer.pictureInPicture
import kplayer.interruption.AppVisibility
import kplayer.interruption.VideoPlaybackPolicy
import kplayer.core.MediaPlayer
import kplayer.engine.*
import platform.AVKit.*
import platform.AVFoundation.AVPlayerRateDidChangeNotification
import platform.AVFoundation.AVPlayerRateDidChangeReasonKey
import platform.AVFoundation.AVPlayerRateDidChangeReasonSetRateCalled
import platform.AVFoundation.rate
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSError
import platform.darwin.NSObject

internal class InlinePipPlayer(
    val player: MediaPlayer<*, *>,
    val controller: AVPlayerViewController,
) {
    var surface by mutableStateOf<Any?>(value = null)
}

internal val LocalPipPlayer = staticCompositionLocalOf<InlinePipPlayer?> { null }

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun PlatformPictureInPictureHost(
    player: MediaPlayer<*, *>,
    policy: VideoPlaybackPolicy?,
    restore: ((Boolean) -> Unit) -> Unit,
    content: @Composable () -> Unit,
) {
    val controller = player.pictureInPicture
    val backend = player.iosPlayerOrNull()
    if (backend == null || !AVPictureInPictureController.isPictureInPictureSupported()) {
        content()
        return
    }
    val inline = remember(key1 = player) { InlinePipPlayer(player = player, controller = AVPlayerViewController()) }
    val view = inline.controller
    var host by remember(key1 = player) { mutableStateOf<PictureInPictureController.Binding?>(value = null) }
    val capabilities = remember { PictureInPictureState(kind = PictureInPictureKind.System, systemAutoEntry = true) }
    val latestRestore by rememberUpdatedState(newValue = restore)
    DisposableEffect(key1 = view) {
        val binding = controller.bind(
            capabilities = capabilities,
            transition = { false },
        )
        host = binding
        view.allowsPictureInPicturePlayback = true
        val detach = backend.surfaces.attach(connect = { view.setPlayer(player = backend.avPlayer) }, disconnect = { view.setPlayer(player = null) })
        onDispose {
            detach()
            binding.detach()
        }
    }
    val session by controller.videoSession.collectAsState()
    val binding = host
    if (binding != null) DisposableEffect(key1 = binding, key2 = session) {
        val videoSession = session
        fun report(
            event: PictureInPictureHostEvent,
        ) = binding.report(event = event, videoSession = videoSession)
        val delegate = object : NSObject(), AVPlayerViewControllerDelegateProtocol {
            override fun playerViewControllerWillStartPictureInPicture(
                playerViewController: AVPlayerViewController,
            ) = report(event = PictureInPictureHostEvent.PresentationChanged(presentation = VideoPresentation.Entering))

            override fun playerViewControllerDidStartPictureInPicture(
                playerViewController: AVPlayerViewController,
            ) = report(event = PictureInPictureHostEvent.PresentationChanged(presentation = VideoPresentation.Active))

            override fun playerViewControllerDidStopPictureInPicture(
                playerViewController: AVPlayerViewController,
            ) = report(event = PictureInPictureHostEvent.PresentationChanged(presentation = VideoPresentation.Inline))

            override fun playerViewController(
                playerViewController: AVPlayerViewController,
                failedToStartPictureInPictureWithError: NSError,
            ) = report(event = PictureInPictureHostEvent.EntryFailed)

            override fun playerViewController(
                playerViewController: AVPlayerViewController,
                restoreUserInterfaceForPictureInPictureStopWithCompletionHandler: (Boolean) -> Unit,
            ) {
                if (!binding.isCurrent || controller.videoSession.value != videoSession) {
                    restoreUserInterfaceForPictureInPictureStopWithCompletionHandler(false)
                    return
                }
                report(event = PictureInPictureHostEvent.PresentationChanged(presentation = VideoPresentation.Restoring))
                latestRestore { restored ->
                    if (!restored) report(event = PictureInPictureHostEvent.RestoreFailed)
                    restoreUserInterfaceForPictureInPictureStopWithCompletionHandler(restored && binding.isCurrent && controller.videoSession.value == videoSession)
                }
            }
        }
        // Rate observations caused by buffering, backgrounding, and interruptions are
        // playback facts. Only explicit rate commands from AVKit can change intent.
        val center = NSNotificationCenter.defaultCenter
        val observer = AVPlayerRateDidChangeNotification?.let { name ->
            center.addObserverForName(name = name, `object` = backend.avPlayer, queue = NSOperationQueue.mainQueue) { note ->
                val state = player.state.value
                if (binding.isCurrent && controller.videoSession.value == videoSession && state.source != null && !state.details.suppressed &&
                    !state.details.preparing && note?.userInfo?.get(AVPlayerRateDidChangeReasonKey) == AVPlayerRateDidChangeReasonSetRateCalled &&
                    state.status in setOf(kplayer.core.state.PlaybackStatus.Playing, kplayer.core.state.PlaybackStatus.Paused,
                        kplayer.core.state.PlaybackStatus.Buffering, kplayer.core.state.PlaybackStatus.Ready)
                ) {
                    val playing = backend.avPlayer.rate != 0f
                    if (playing != state.playWhenReady) {
                        if (playing) player.play() else player.pause()
                    }
                }
            }
        }
        view.delegate = delegate
        onDispose {
            observer?.let { center.removeObserver(observer = it) }
            if (view.delegate === delegate) view.delegate = null
        }
    }
    val playback by player.state.collectAsState()
    val available = inline.surface != null && playback.source != null
    LaunchedEffect(key1 = binding, key2 = available, key3 = session) {
        binding?.report(
            event = PictureInPictureHostEvent.CapabilitiesChanged(capabilities = capabilities.copy(available = available)),
            videoSession = session,
        )
    }
    SideEffect { view.canStartPictureInPictureAutomaticallyFromInline = policy?.entersWhenPlaying(event = AppVisibility.Backgrounded) == true && playback.eligibleForVideoPresentation }
    CompositionLocalProvider(LocalPipPlayer provides inline, LocalNativePipControls provides player, content = content)
}
