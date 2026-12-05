package kplayer.ui

import android.app.PendingIntent
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.graphics.drawable.Icon
import androidx.core.content.ContextCompat
import java.util.UUID
import android.app.AppOpsManager
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Process
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.*
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kplayer.core.state.eligibleForVideoPresentation
import kplayer.videoplayer.pictureInPicture
import kplayer.interruption.AppVisibility
import kplayer.interruption.VideoPlaybackPolicy
import kplayer.core.MediaPlayer
import kplayer.engine.*

internal val LocalVideoBounds = staticCompositionLocalOf<(Rect) -> Unit> { {} }

@Composable
internal actual fun PlatformPictureInPictureHost(
    player: MediaPlayer<*, *>,
    policy: VideoPlaybackPolicy?,
    restore: ((Boolean) -> Unit) -> Unit,
    content: @Composable () -> Unit,
) {
    val activity = LocalActivity.current as? ComponentActivity
    val controller = player.pictureInPicture
    if (Build.VERSION.SDK_INT < 26 || activity == null ||
        !activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    ) {
        content()
        return
    }
    // Activity validates the manifest opt-in here even on devices with the hardware feature.
    val configured = remember(key1 = activity) {
        runCatching { activity.setPictureInPictureParams(PictureInPictureParams.Builder().build()) }.isSuccess
    }
    if (!configured) {
        content()
        return
    }
    val transport = remember(key1 = controller) { "${activity.packageName}.pip.${UUID.randomUUID()}" }
    val playback by player.state.collectAsState()
    var bounds by remember(key1 = player) { mutableStateOf(value = Rect()) }
    val eligible = policy?.entersWhenPlaying(event = AppVisibility.UserLeftApp) == true && playback.eligibleForVideoPresentation
    val pause = playback.eligibleForVideoPresentation
    val params = remember(bounds, eligible, pause, transport) {
        PictureInPictureParams.Builder().apply {
            val command = if (pause) "Pause" else "Play"
            val icon = if (pause) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
            val intent = Intent("$transport.$command").setPackage(activity.packageName)
            setActions(listOf(element = RemoteAction(
                Icon.createWithResource(activity, icon), command, command,
                PendingIntent.getBroadcast(activity, 0, intent, PendingIntent.FLAG_IMMUTABLE),
            )))
            if (!bounds.isEmpty) {
                setSourceRectHint(bounds)
                val ratio = (bounds.width().toDouble() / bounds.height()).coerceIn(minimumValue = 0.42, maximumValue = 2.38)
                setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
            }
            if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(eligible)
        }.build()
    }
    val latest by rememberUpdatedState(newValue = params)
    val enterOnLeave by rememberUpdatedState(newValue = eligible)
    val videoSession = controller.videoSession.collectAsState().value
    val intent = remember(key1 = activity) {
        Intent("android.settings.PICTURE_IN_PICTURE_SETTINGS", Uri.parse("package:${activity.packageName}"))
    }
    fun capabilities(): PictureInPictureState {
        val ops = activity.getSystemService(AppOpsManager::class.java)
        val enabled = ops.checkOpNoThrow(AppOpsManager.OPSTR_PICTURE_IN_PICTURE, Process.myUid(), activity.packageName) == AppOpsManager.MODE_ALLOWED
        return PictureInPictureState(
            kind = PictureInPictureKind.System,
            available = enabled,
            canEnter = enabled,
            systemAutoEntry = Build.VERSION.SDK_INT >= 31,
            presentsWholeActivity = true,
            canOpenSettings = !enabled && intent.resolveActivity(activity.packageManager) != null,
            presentation = if (activity.isInPictureInPictureMode) VideoPresentation.Active else VideoPresentation.Inline,
        )
    }
    var host by remember(activity, controller) { mutableStateOf<PictureInPictureController.Binding?>(value = null) }
    DisposableEffect(key1 = activity, key2 = controller) {
        val binding = controller.bind(
            capabilities = capabilities(),
            transition = { enter -> enter && activity.enterPictureInPictureMode(latest) },
            openSettings = { activity.startActivity(intent) },
        )
        host = binding
        onDispose {
            if (Build.VERSION.SDK_INT >= 31) activity.setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(false).build())
            binding.detach()
        }
    }
    val binding = host
    if (binding != null) DisposableEffect(key1 = binding, key2 = videoSession) {
        val listener = Consumer<PictureInPictureModeChangedInfo> {
            binding.report(
                event = PictureInPictureHostEvent.PresentationChanged(
                    presentation = if (it.isInPictureInPictureMode) VideoPresentation.Active else VideoPresentation.Inline,
                ),
                videoSession = videoSession,
            )
        }
        val leave = Runnable {
            binding.report(
                event = PictureInPictureHostEvent.UserLeftApp(requestEntry = Build.VERSION.SDK_INT < 31 && enterOnLeave),
                videoSession = videoSession,
            )
        }
        val lifecycle = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) binding.report(
                event = PictureInPictureHostEvent.CapabilitiesChanged(capabilities = capabilities()),
                videoSession = videoSession,
            )
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                if (!binding.isCurrent || controller.videoSession.value != videoSession) return
                if (intent.action == "$transport.Pause") player.pause() else player.play()
            }
        }
        val filter = IntentFilter("$transport.Play").apply { addAction("$transport.Pause") }
        ContextCompat.registerReceiver(activity, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        activity.lifecycle.addObserver(lifecycle)
        activity.addOnUserLeaveHintListener(leave)
        activity.addOnPictureInPictureModeChangedListener(listener)
        onDispose {
            activity.unregisterReceiver(receiver)
            activity.removeOnPictureInPictureModeChangedListener(listener)
            activity.removeOnUserLeaveHintListener(leave)
            activity.lifecycle.removeObserver(lifecycle)
        }
    }
    DisposableEffect(key1 = activity, key2 = params) {
        activity.setPictureInPictureParams(params)
        onDispose {}
    }
    CompositionLocalProvider(LocalVideoBounds provides { bounds = it }, content = content)
}
