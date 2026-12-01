package studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import designsystem.components.*
import designsystem.components.media.*
import designsystem.theme.StudioTheme

@Composable internal fun Timeline(s: Session, act: (PlayerAction) -> Unit) =
    StudioPlaybackTimeline(s.position, if (s.live) null else s.duration, bufferedMs = s.bufferedMs, live = s.live,
        onSeek = if (s.canSeek) ({ _ -> }) else null, onSeekFinished = { act(PlayerAction.Seek(it)) }, showTimestamps = !s.live)

@Composable internal fun ControlsStyle(layout: StudioControlLayout) = when (layout) {
    StudioControlLayout.Cinema -> StudioPlaybackControlsDefaults.cinemaStyle()
    StudioControlLayout.Broadcast -> StudioPlaybackControlsDefaults.broadcastStyle()
    StudioControlLayout.Classic -> StudioPlaybackControlsDefaults.classicStyle()
}

@Composable internal fun VideoScreen(s: Session, act: (PlayerAction) -> Unit, layout: StudioControlLayout, fullscreen: Boolean,
    onFullscreen: () -> Unit, onInspector: () -> Unit, minimize: () -> Unit, modifier: Modifier = Modifier, onPip: (() -> Unit)? = null, surface: @Composable () -> Unit) {
    var visible by rememberSaveable { mutableStateOf(true) }
    var options by remember { mutableStateOf(false) }
    val media = s.media
    val viewport: @Composable (Modifier) -> Unit = { bounds ->
        BoxWithConstraints(bounds) {
            val ratio = if (maxWidth < 540.dp) 1.4f else 2.25f
            Box(if (fullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(ratio), contentAlignment = Alignment.Center) {
                surface()
                val feedback = when (s.mode) {
                    Mode.Loading -> StudioFeedback.Loading
                    Mode.Buffering -> StudioFeedback.Buffering
                    Mode.Failure -> StudioFeedback.Failure
                    Mode.Completed -> StudioFeedback.Completed
                    else -> null
                }
                if (feedback != null) Box(Modifier.widthIn(max = 280.dp).padding(12.dp)) {
                    StudioPlaybackFeedback(feedback, message = s.failureDetail, action = if (!s.canToggle) null else ({
                        Action(when (s.mode) { Mode.Failure -> "Retry"; else -> "Replay" }, { act(PlayerAction.Toggle) })
                    }))
                }
                StudioBadge(Modifier.align(Alignment.TopStart).padding(12.dp)) {
                    StudioText(if (s.live) "Live · ${s.mode.name}" else s.mode.name, style = StudioTextDefaults.labelStyle())
                }
                Box(Modifier.align(Alignment.BottomEnd).padding(8.dp)) {
                    Action(if (visible) "Hide controls" else "Show controls", { visible = !visible })
                }
            }
        }
    }
    val controls: @Composable () -> Unit = {
        StudioPlaybackControls(transport = {
            StudioPlayPauseButton(s.playing, { act(PlayerAction.Toggle) }, enabled = s.canToggle, showLabel = layout == StudioControlLayout.Classic)
            if (s.canSeek && layout != StudioControlLayout.Cinema) StudioSeekButton(StudioDirection.Forward, "Forward ten seconds",
                { act(PlayerAction.Seek(s.position + 10000)) }, caption = "10 s")
        }, timeline = { Timeline(s, act) }, additional = {
            if (s.capabilities.fullscreen) StudioFullscreenButton(fullscreen, onFullscreen)
            onPip?.let { Action("Picture in picture", it) }
            Action("Options", { options = true })
            Action("Inspector", onInspector)
        }, style = ControlsStyle(layout), status = if (layout == StudioControlLayout.Broadcast) ({ Meta("${s.mode.name.uppercase()}   /   ${media.kind.label.uppercase()}") }) else null)
    }
    val duration = StudioTheme.motion.feedbackMillis
    if (fullscreen) {
        MotionEntry(modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                viewport(Modifier.fillMaxWidth().weight(1f))
                AnimatedVisibility(visible, enter = fadeIn(tween(duration)), exit = fadeOut(tween(duration))) {
                    Box(Modifier.widthIn(max = 960.dp).fillMaxWidth().padding(StudioTheme.spacing.sm)) { controls() }
                }
            }
        }
    } else PageColumn(modifier) {
        PlayerHeader(media.title, minimize)
        if (LocalShortPage.current && visible) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            viewport(Modifier.weight(1.5f))
            Box(Modifier.weight(1f)) { controls() }
        } else {
            viewport(Modifier.fillMaxWidth())
            AnimatedVisibility(visible, enter = fadeIn(tween(duration)), exit = fadeOut(tween(duration))) { controls() }
        }
        Meta("${media.kind.label.uppercase()}   /   ${media.maker.uppercase()}")
        Muted(media.description)
    }
    PlaybackOptions(options, s, act) { options = false }
}

@Composable internal fun AudioScreen(s: Session, act: (PlayerAction) -> Unit, onInspector: () -> Unit,
    minimize: () -> Unit, modifier: Modifier = Modifier) {
    val item = s.media
    val information: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.md)) {
            Meta("${item.kind.label.uppercase()}   /   ${item.length.uppercase()}", true)
            Title(item.title, true)
            Muted("With ${item.maker}")
            if (item.parts.isNotEmpty()) StudioText("${s.part + 1}. ${item.parts[s.part]}", style = StudioTextDefaults.labelStyle())
            when (s.mode) {
                Mode.Loading -> StudioPlaybackFeedback(StudioFeedback.Loading)
                Mode.Buffering -> StudioPlaybackFeedback(StudioFeedback.Buffering)
                Mode.Completed -> StudioPlaybackStatus("Completed")
                else -> Unit
            }
            s.failureDetail?.let { StudioPlaybackFeedback(StudioFeedback.Failure, message = it, action = { Action("Retry", { act(PlayerAction.Toggle) }) }) }
            Timeline(s, act)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioSeekButton(StudioDirection.Backward, "Back fifteen seconds", { act(PlayerAction.Seek(s.position - 15000)) }, enabled = s.canSeek, caption = "15 s")
                StudioPlayPauseButton(s.playing, { act(PlayerAction.Toggle) }, enabled = s.canToggle)
                StudioSeekButton(StudioDirection.Forward, "Forward thirty seconds", { act(PlayerAction.Seek(s.position + 30000)) }, enabled = s.canSeek, caption = "30 s")
            }
            Meta("LISTENING SPEED")
            StudioPlaybackSpeedSelector(s.speed, Catalog.speeds, { act(PlayerAction.SetSpeed(it)) }, enabled = s.capabilities.speed)
            Action("Playback Inspector", onInspector)
        }
    }
    PageColumn(modifier) {
        PlayerHeader("Now listening", minimize)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 660.dp) Row(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                SessionArt(item, Modifier.weight(.9f).aspectRatio(1f))
                Box(Modifier.weight(1.2f)) { information() }
            } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                SessionArt(item, Modifier.align(Alignment.CenterHorizontally).widthIn(max = 260.dp).fillMaxWidth().aspectRatio(1f))
                information()
            }
        }
        if (item.parts.isNotEmpty()) StudioDivider()
        if (item.parts.isNotEmpty()) Title(if (item.kind == Kind.Book) "Chapters" else "Episodes")
        item.parts.forEachIndexed { index, part ->
            StudioMediaListItem({ Art(item) }, { StudioText(part) }, metadata = { Meta("Part ${index + 1}   ·   ${item.length}") },
                selected = s.part == index, onClick = { act(PlayerAction.SelectPart(index)) })
        }
    }
}

@Composable private fun PlayerHeader(title: String, minimize: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.md)) {
        StudioText(title, Modifier.weight(1f).semantics { heading() },
            StudioTextDefaults.bodyStyle().copy(type = StudioTheme.typography.title), maxLines = 2)
        Action("Minimize", minimize)
    }
}

@Composable private fun PlaybackOptions(visible: Boolean, s: Session, act: (PlayerAction) -> Unit, close: () -> Unit) {
    PreviewDialog(visible, close) {
        StudioSurface(Modifier.widthIn(max = 470.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(StudioTheme.spacing.lg),
                verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.md)) {
                Title("Playback options")
                StudioVolumeControl(s.volume, { act(PlayerAction.SetVolume(it)) }, enabled = s.capabilities.volume)
                Meta("PLAYBACK SPEED")
                StudioPlaybackSpeedSelector(s.speed, Catalog.speeds, { act(PlayerAction.SetSpeed(it)) }, enabled = s.capabilities.speed)
                Action("Done", close, true)
            }
        }
    }
}

internal data class InspectorView(val filter: String = "All", val expanded: String? = null, val more: Boolean = false)

@Composable internal fun InspectorScreen(s: Session, prefs: Preferences, events: List<DiagnosticEvent>, view: InspectorView,
    onChange: (InspectorView) -> Unit, close: () -> Unit, copy: (String) -> Unit, clear: () -> Unit, modifier: Modifier = Modifier) {
    var copied by remember(s.id, view, prefs) { mutableStateOf(false) }
    val trace = if (!prefs.showEvents) emptyList() else events
    val shown = trace.asReversed().filter { view.filter == "All" || it.severity.name == view.filter }
    val values = listOf("Session" to s.id.toString(), "Media source" to s.media.sourceLabel(s.part),
        "Position" to "${timestamp(s.position)} / ${if (s.live) "Live" else if (s.duration > 0) timestamp(s.duration) else "Unknown"}",
        "Buffered to" to (s.bufferedMs?.let(::timestamp) ?: "Unknown"), "Speed" to "${s.speed}×",
        "Interruption policy" to prefs.policy, "Error details" to if (s.mode == Mode.Failure) s.failureDetail ?: "Playback failed" else "No active error")
    PageColumn(modifier.background(StudioTheme.colors.surface)) {
        Meta("SESSION ${s.id}   /   KPLAYER", true)
        Title("Playback Inspector")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            StudioPlaybackStatus(s.mode.name)
            Action("Close inspector", close)
        }
        StudioText(s.media.title, style = StudioTextDefaults.labelStyle())
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            values.filter { (label, _) -> view.more || label in listOf("Media source", "Position", "Interruption policy") || (label == "Error details" && s.mode == Mode.Failure) }.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(.85f)) { Meta(label) }
                    Box(Modifier.weight(1.15f)) { StudioText(value) }
                }
            }
        }
        Action(if (view.more) "Hide session details" else "Session details", { onChange(view.copy(more = !view.more)) })
        StudioDivider()
        Title("Recent events")
        Choices(listOf("All", "Warning", "Error"), view.filter, { onChange(view.copy(filter = it)) })
        if (shown.isEmpty()) Muted(if (prefs.showEvents) "No events in this view." else "Event visibility is off in Settings.")
        else StudioEventTimeline(shown, key = { it.id }) { e ->
            StudioEventItem(e.time, e.name, e.severity.name, severity = e.severity, expanded = view.expanded == e.id,
                onExpandedChange = { onChange(view.copy(expanded = if (it) e.id else null)) }, details = { StudioText(e.details) })
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Action("Clear events", { clear(); onChange(view.copy(expanded = null)) }, enabled = trace.isNotEmpty())
            Action(if (copied) "Diagnostics copied" else "Copy diagnostics", {
                copy(buildString {
                    appendLine("KPlayer Studio · Playback diagnostics")
                    appendLine("${s.media.title} · ${s.mode}")
                    values.forEach { (key, value) -> appendLine("$key: $value") }
                    shown.forEach { appendLine("${it.time} ${it.severity} ${it.name} — ${it.details}") }
                })
                copied = true
            })
        }
    }
}
