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

internal enum class Demo(
    val title: String,
) {
    Lifecycle(title = "Playback lifecycle"), Interruptions(title = "Audio interruptions"), Sources(title = "Media sources"),
    Errors(title = "Error handling"), Appearance(title = "Player customization")
}

@Composable internal fun PlaygroundScreen(
    playback: StudioPlayback,
    active: ActiveSession?,
    prefs: Preferences,
    inspect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var demo by rememberSaveable { mutableStateOf(value = Demo.Lifecycle) }
    var item by remember { mutableStateOf(value = Catalog.ridge) }
    var layout by rememberSaveable { mutableStateOf(value = prefs.layout) }
    var policy by rememberSaveable { mutableStateOf(value = prefs.policy) }
    val custom = remember {
        val url = Catalog.book.sources.first() as MediaSource.Url
        Catalog.book.copy(id = "custom-chapter", title = "Custom URL source", parts = emptyList(),
            sources = listOf(element = MediaSource.Custom(kind = "https", value = url.value)))
    }
    val picker = rememberFilePickerLauncher(type = FileKitType.File(*mediaExtensions)) { file ->
        if (file != null) {
            item = pickedMedia(file = file)
            playback.own(source = item.sources.first())
        }
    }
    val archived by playback.lastDemo.collectAsStateWithLifecycle()
    val session = active?.takeIf { it.demo }
    DisposableEffect(key1 = playback) { onDispose { if (playback.active.value?.demo == true) playback.release() } }
    PageColumn(modifier = modifier) {
        Meta(text = "DEVELOPER TOOLS", accent = true)
        Title(text = "Playground", display = true)
        Choices(labels = Demo.entries.map { it.title }, current = demo.title, choose = { name -> demo = Demo.entries.first { it.title == name } })
        StudioDivider()
        Title(text = demo.title)
        when (demo) {
            Demo.Lifecycle -> Muted(text = "Load the twelve-second ridge film. Let it finish to observe completion, or seek near the end.")
            Demo.Interruptions -> {
                Choices(labels = Catalog.policies.keys.toList(), current = policy, choose = { policy = it; session?.setPolicy(name = it) })
                Muted(text = "Start playback, switch to another app and return. On a phone, try a call or disconnect headphones. Compare the observed pause and resume events.")
            }
            Demo.Sources -> {
                val choices = listOf(Catalog.ridge, Catalog.river, Catalog.book, Catalog.trailer, custom) + if (supportsHls) listOf(Catalog.adaptive, Catalog.live) else emptyList()
                Choices(labels = choices.map { it.title }, current = item.title, choose = { name -> item = choices.first { it.title == name } })
                Action(label = "Choose device file", onClick = { picker.launch() })
                if (item !in choices) Muted(text = item.title)
            }
            Demo.Errors -> Muted(text = "Load a deliberately missing media file and inspect the backend failure. Recover by loading the bundled film.")
            Demo.Appearance -> Choices(labels = StudioControlLayout.entries.map { it.name }, current = layout.name, choose = { layout = StudioControlLayout.valueOf(value = it) })
        }
        val target = when (demo) {
            Demo.Errors -> Catalog.ridge.copy(id = "missing", title = "Missing local media", bundled = null,
                sources = listOf(element = kplayer.core.state.MediaSource.FilePath(path = "/kplayer-studio/missing-example.mp4")))
            Demo.Sources -> item
            else -> Catalog.ridge
        }
        if (active != null && !active.demo) Muted(text = "Starting this demo ends the current media session.")
        Action(label = if (active != null && !active.demo) "End current session and load demo" else "Load demo",
            onClick = { playback.load(item = target, demo = true, replace = true, policy = policy) }, primary = true)
        if (session != null) {
            val s by session.state.collectAsStateWithLifecycle()
            Title(text = s.media.title)
            StudioPlaybackStatus(label = s.mode.name)
            if (!s.media.kind.audio) Box(modifier = Modifier.fillMaxWidth().heightIn(max = 270.dp).aspectRatio(ratio = 16f / 9f)) { VideoSurface(handle = session) }
            s.failureDetail?.let { Muted(text = it) }
            SessionControls(handle = session, layout = layout, act = playback::action)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
                Action(label = "Stop", onClick = { playback.stop(h = session) }, enabled = s.canSeek || s.playing)
                Action(label = "Release", onClick = playback::release)
                Action(label = "Inspect events", onClick = inspect)
                if (demo == Demo.Errors) Action(label = "Load working source", onClick = { playback.load(item = Catalog.ridge, demo = true, replace = true, policy = policy) })
            }
        }
        if (session == null) {
            archived?.let { lastDemo ->
                val previous by lastDemo.state.collectAsStateWithLifecycle()
                StudioPlaybackStatus(label = "Last demo · ${previous.mode.name}")
                Action(label = "Inspect last demo", onClick = inspect)
            }
        }
        StudioDivider()
        Meta(text = "KOTLIN")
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
        StudioText(text = code, style = StudioTextDefaults.monoStyle())
    }
}

@Composable private fun SessionControls(
    handle: ActiveSession,
    layout: StudioControlLayout,
    act: (ActiveSession, PlayerAction) -> Unit,
) {
    val s by handle.state.collectAsStateWithLifecycle()
    StudioPlaybackControls(transport = { StudioPlayPauseButton(playing = s.playing, onClick = { act(handle, PlayerAction.Toggle) }, enabled = s.canToggle,
        showLabel = layout == StudioControlLayout.Classic) }, timeline = { Timeline(s = s) { act(handle, it) } },
        status = if (layout == StudioControlLayout.Broadcast) ({ Meta(text = s.mode.name.uppercase()) }) else null, style = ControlsStyle(layout = layout))
}

@Composable internal fun SettingsScreen(
    prefs: Preferences,
    change: (Preferences) -> Unit,
    session: ActiveSession?,
    act: (ActiveSession, PlayerAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    PageColumn(modifier = modifier) {
        Title(text = "Settings", display = true)
        Muted(text = "Playback preferences are saved on this device.")
        StudioMediaSection(header = { Title(text = "Player appearance") }, supporting = { Muted(text = "Choose the control composition for video.") }) {
            Choices(labels = StudioControlLayout.entries.map { it.name }, current = prefs.layout.name, choose = { change(prefs.copy(layout = StudioControlLayout.valueOf(value = it))) })
        }
        var preview by rememberSaveable { mutableStateOf(value = false) }
        Action(label = if (preview) "Hide controls preview" else "Preview controls", onClick = { preview = !preview })
        if (preview) {
            if (session != null) SessionControls(handle = session, layout = prefs.layout, act = act)
            else Muted(text = "Open a media item to try these controls.")
        }
        StudioText(text = "Interface motion", style = StudioTextDefaults.labelStyle())
        Choices(labels = listOf("Standard", "Reduced"), current = if (prefs.reduceMotion) "Reduced" else "Standard",
            choose = { change(prefs.copy(reduceMotion = it == "Reduced")) })
        StudioDivider()
        StudioMediaSection(header = { Title(text = "Playback preferences") }, supporting = { Muted(text = "Starting speed for newly opened items.") }) {
            StudioPlaybackSpeedSelector(value = prefs.speed, options = Catalog.speeds, onSelect = { change(prefs.copy(speed = it)) })
        }
        StudioMediaSection(header = { Title(text = "Default interruption policy") }) {
            StudioPolicySelector(options = Catalog.policies.keys.toList(), selected = prefs.policy, onSelect = { change(prefs.copy(policy = it)) }, title = { it }, description = {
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
        Title(text = "Diagnostics")
        Choices(labels = listOf("Show playback events", "Hide playback events"), current = if (prefs.showEvents) "Show playback events" else "Hide playback events",
            choose = { change(prefs.copy(showEvents = it == "Show playback events")) })
        Title(text = "Platform capabilities")
        Muted(text = platformDescription)
        Title(text = "About KPlayer")
        Muted(text = "KPlayer is a multiplatform media SDK. Studio brings its media surfaces and developer tools together with native playback.")
        Meta(text = "KPLAYER STUDIO   /   PHASE 5")
    }
}
