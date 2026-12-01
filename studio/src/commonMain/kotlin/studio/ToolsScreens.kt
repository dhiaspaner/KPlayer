package studio

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import designsystem.components.*
import designsystem.components.media.*
import designsystem.theme.StudioTheme
import kplayer.core.state.MediaSource
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher

internal enum class Demo(val title: String) {
    Lifecycle("Playback lifecycle"), Interruptions("Audio interruptions"), Sources("Media sources"),
    Errors("Error handling"), Appearance("Player customization")
}

@Composable internal fun PlaygroundScreen(playback: StudioPlayback, active: ActiveSession?, prefs: Preferences,
    inspect: () -> Unit, modifier: Modifier = Modifier) {
    var demo by rememberSaveable { mutableStateOf(Demo.Lifecycle) }
    var item by remember { mutableStateOf(Catalog.ridge) }
    var layout by rememberSaveable { mutableStateOf(prefs.layout) }
    var policy by rememberSaveable { mutableStateOf(prefs.policy) }
    val custom = remember {
        val url = Catalog.book.sources.first() as MediaSource.Url
        Catalog.book.copy(id = "custom-chapter", title = "Custom URL source", parts = emptyList(),
            sources = listOf(MediaSource.Custom("https", url.value)))
    }
    val picker = rememberFilePickerLauncher(type = FileKitType.File(*mediaExtensions)) { file ->
        if (file != null) {
            item = pickedMedia(file)
            playback.own(item.sources.first())
        }
    }
    val archived by playback.lastDemo.collectAsStateWithLifecycle()
    val session = active?.takeIf { it.demo }
    DisposableEffect(playback) { onDispose { if (playback.active.value?.demo == true) playback.release() } }
    PageColumn(modifier) {
        Meta("DEVELOPER TOOLS", true)
        Title("Playground", true)
        Choices(Demo.entries.map { it.title }, demo.title, { name -> demo = Demo.entries.first { it.title == name } })
        StudioDivider()
        Title(demo.title)
        when (demo) {
            Demo.Lifecycle -> Muted("Load the twelve-second ridge film. Let it finish to observe completion, or seek near the end.")
            Demo.Interruptions -> {
                Choices(Catalog.policies.keys.toList(), policy, { policy = it; session?.setPolicy(it) })
                Muted("Start playback, switch to another app and return. On a phone, try a call or disconnect headphones. Compare the observed pause and resume events.")
            }
            Demo.Sources -> {
                val choices = listOf(Catalog.ridge, Catalog.river, Catalog.book, Catalog.trailer, custom) + if (supportsHls) listOf(Catalog.adaptive, Catalog.live) else emptyList()
                Choices(choices.map { it.title }, item.title, { name -> item = choices.first { it.title == name } })
                Action("Choose device file", { picker.launch() })
                if (item !in choices) Muted(item.title)
            }
            Demo.Errors -> Muted("Load a deliberately missing media file and inspect the backend failure. Recover by loading the bundled film.")
            Demo.Appearance -> Choices(StudioControlLayout.entries.map { it.name }, layout.name, { layout = StudioControlLayout.valueOf(it) })
        }
        val target = when (demo) {
            Demo.Errors -> Catalog.ridge.copy(id = "missing", title = "Missing local media", bundled = null,
                sources = listOf(kplayer.core.state.MediaSource.FilePath("/kplayer-studio/missing-example.mp4")))
            Demo.Sources -> item
            else -> Catalog.ridge
        }
        if (active != null && !active.demo) Muted("Starting this demo ends the current media session.")
        Action(if (active != null && !active.demo) "End current session and load demo" else "Load demo",
            { playback.load(target, demo = true, replace = true, policy = policy) }, true)
        if (session != null) {
            val s by session.state.collectAsStateWithLifecycle()
            Title(s.media.title)
            StudioPlaybackStatus(s.mode.name)
            if (!s.media.kind.audio) Box(Modifier.fillMaxWidth().heightIn(max = 270.dp).aspectRatio(16f / 9f)) { VideoSurface(session) }
            s.failureDetail?.let { Muted(it) }
            SessionControls(session, layout, playback::action)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) {
                Action("Stop", { playback.stop(session) }, enabled = s.canSeek || s.playing)
                Action("Release", playback::release)
                Action("Inspect events", inspect)
                if (demo == Demo.Errors) Action("Load working source", { playback.load(Catalog.ridge, demo = true, replace = true, policy = policy) })
            }
        }
        if (session == null && archived != null) {
            val previous by archived!!.state.collectAsStateWithLifecycle()
            StudioPlaybackStatus("Last demo · ${previous.mode.name}")
            Action("Inspect last demo", inspect)
        }
        StudioDivider()
        Meta("KOTLIN")
        val code = when (demo) {
            Demo.Lifecycle -> "player.load(source)\nplayer.pause()\nplayer.play()\nplayer.seekTo(8_000L)\nplayer.stop()\nplayer.release()"
            Demo.Interruptions -> when (policy) {
                "StrictManualResume" -> "policy.value = InterruptionConfig.StrictManualResume"
                "AutoResuming" -> "policy.value = InterruptionConfig.AutoPlay"
                else -> "policy.value = InterruptionConfig(\n    backgroundPolicy = BackgroundPolicy.${policy}\n)"
            }
            Demo.Sources -> "val source = " + when {
                target.bundled != null -> "bundledSource(\"${target.bundled}\")"
                target.sources.firstOrNull() is MediaSource.Custom -> "MediaSource.Custom(\"https\", chapterUrl)"
                target.sources.firstOrNull() is MediaSource.AndroidUriString -> "MediaSource.AndroidUriString(uri.toString())"
                target.sources.firstOrNull() is MediaSource.FilePath -> "MediaSource.FilePath(localPath)"
                else -> "MediaSource.Url(mediaUrl)"
            } + "\nplayer.load(source)"
            Demo.Errors -> "player.events.collect { event ->\n    if (event is PlaybackEvent.Failure) {\n        showError(event.error)\n    }\n}"
            Demo.Appearance -> "NativeVideoSurface(player, config, Modifier.fillMaxSize())\n// All three layouts forward to the same player.\nplayer.setPlaybackSpeed(1.25f)"
        }
        StudioText(code, style = StudioTextDefaults.monoStyle())
    }
}

@Composable private fun SessionControls(handle: ActiveSession, layout: StudioControlLayout, act: (ActiveSession, PlayerAction) -> Unit) {
    val s by handle.state.collectAsStateWithLifecycle()
    StudioPlaybackControls(transport = { StudioPlayPauseButton(s.playing, { act(handle, PlayerAction.Toggle) }, enabled = s.canToggle,
        showLabel = layout == StudioControlLayout.Classic) }, timeline = { Timeline(s) { act(handle, it) } },
        status = if (layout == StudioControlLayout.Broadcast) ({ Meta(s.mode.name.uppercase()) }) else null, style = ControlsStyle(layout))
}

@Composable internal fun SettingsScreen(prefs: Preferences, change: (Preferences) -> Unit, session: ActiveSession?, act: (ActiveSession, PlayerAction) -> Unit, modifier: Modifier = Modifier) {
    PageColumn(modifier) {
        Title("Settings", true)
        Muted("Playback preferences are saved on this device.")
        StudioMediaSection({ Title("Player appearance") }, supporting = { Muted("Choose the control composition for video.") }) {
            Choices(StudioControlLayout.entries.map { it.name }, prefs.layout.name, { change(prefs.copy(layout = StudioControlLayout.valueOf(it))) })
        }
        var preview by rememberSaveable { mutableStateOf(false) }
        Action(if (preview) "Hide controls preview" else "Preview controls", { preview = !preview })
        if (preview) {
            if (session != null) SessionControls(session, prefs.layout, act)
            else Muted("Open a media item to try these controls.")
        }
        StudioText("Interface motion", style = StudioTextDefaults.labelStyle())
        Choices(listOf("Standard", "Reduced"), if (prefs.reduceMotion) "Reduced" else "Standard",
            { change(prefs.copy(reduceMotion = it == "Reduced")) })
        StudioDivider()
        StudioMediaSection({ Title("Playback preferences") }, supporting = { Muted("Starting speed for newly opened items.") }) {
            StudioPlaybackSpeedSelector(prefs.speed, Catalog.speeds, { change(prefs.copy(speed = it)) })
        }
        StudioMediaSection({ Title("Default interruption policy") }) {
            StudioPolicySelector(Catalog.policies.keys.toList(), prefs.policy, { change(prefs.copy(policy = it)) }, title = { it }, description = {
                when (it) {
                    "StrictManualResume" -> "Manual resume"
                    "AutoResuming" -> "Automatic resume"
                    "PauseAndRestore" -> "Restore the prior state"
                    "PauseAndStayPaused" -> "Remain paused"
                    else -> "Preserve the current state"
                }
            })
        }
        StudioDivider()
        Title("Diagnostics")
        Choices(listOf("Show playback events", "Hide playback events"), if (prefs.showEvents) "Show playback events" else "Hide playback events",
            { change(prefs.copy(showEvents = it == "Show playback events")) })
        Title("Platform capabilities")
        Muted(platformDescription)
        Title("About KPlayer")
        Muted("KPlayer is a multiplatform media SDK. Studio brings its media surfaces and developer tools together with native playback.")
        Meta("KPLAYER STUDIO   /   PHASE 5")
    }
}
