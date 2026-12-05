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

@Composable internal fun Timeline(
    s: Session,
    act: (PlayerAction) -> Unit,
) =
    StudioPlaybackTimeline(positionMs = s.position, durationMs = if (s.live) null else s.duration, bufferedMs = s.bufferedMs, live = s.live,
        onSeek = if (s.canSeek) ({ _ -> }) else null, onSeekFinished = { act(PlayerAction.Seek(ms = it)) }, showTimestamps = !s.live)

@Composable internal fun ControlsStyle(
    layout: StudioControlLayout,
) = when (layout) {
    StudioControlLayout.Cinema -> StudioPlaybackControlsDefaults.cinemaStyle()
    StudioControlLayout.Broadcast -> StudioPlaybackControlsDefaults.broadcastStyle()
    StudioControlLayout.Classic -> StudioPlaybackControlsDefaults.classicStyle()
}

@Composable internal fun VideoScreen(
    s: Session,
    act: (PlayerAction) -> Unit,
    layout: StudioControlLayout,
    fullscreen: Boolean,
    onFullscreen: () -> Unit,
    onInspector: () -> Unit,
    minimize: () -> Unit,
    modifier: Modifier = Modifier,
    onPip: (() -> Unit)? = null,
    pipLabel: String = "Picture in picture",
    surface: @Composable () -> Unit,
) {
    var visible by rememberSaveable { mutableStateOf(value = true) }
    var options by remember { mutableStateOf(value = false) }
    val media = s.media
    val viewport: @Composable (Modifier) -> Unit = { bounds ->
        BoxWithConstraints(modifier = bounds) {
            val ratio = if (maxWidth < 540.dp) 1.4f else 2.25f
            Box(modifier = if (fullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(ratio = ratio), contentAlignment = Alignment.Center) {
                surface()
                val feedback = when (s.mode) {
                    Mode.Loading -> StudioFeedback.Loading
                    Mode.Buffering -> StudioFeedback.Buffering
                    Mode.Failure -> StudioFeedback.Failure
                    Mode.Completed -> StudioFeedback.Completed
                    else -> null
                }
                if (feedback != null) Box(modifier = Modifier.widthIn(max = 280.dp).padding(all = 12.dp)) {
                    StudioPlaybackFeedback(state = feedback, message = s.failureDetail, action = if (!s.canToggle) null else ({
                        Action(label = when (s.mode) { Mode.Failure -> "Retry"; else -> "Replay" }, onClick = { act(PlayerAction.Toggle) })
                    }))
                }
                StudioBadge(modifier = Modifier.align(alignment = Alignment.TopStart).padding(all = 12.dp)) {
                    StudioText(text = if (s.live) "Live · ${s.mode.name}" else s.mode.name, style = StudioTextDefaults.labelStyle())
                }
                Box(modifier = Modifier.align(alignment = Alignment.BottomEnd).padding(all = 8.dp)) {
                    Action(label = if (visible) "Hide controls" else "Show controls", onClick = { visible = !visible })
                }
            }
        }
    }
    val controls: @Composable () -> Unit = {
        StudioPlaybackControls(transport = {
            StudioPlayPauseButton(playing = s.playing, onClick = { act(PlayerAction.Toggle) }, enabled = s.canToggle, showLabel = layout == StudioControlLayout.Classic)
            if (s.canSeek && layout != StudioControlLayout.Cinema) StudioSeekButton(direction = StudioDirection.Forward, label = "Forward ten seconds",
                onClick = { act(PlayerAction.Seek(ms = s.position + 10000)) }, caption = "10 s")
        }, timeline = { Timeline(s = s, act = act) }, additional = {
            if (s.capabilities.fullscreen) StudioFullscreenButton(fullscreen = fullscreen, onClick = onFullscreen)
            onPip?.let { Action(label = pipLabel, onClick = it) }
            Action(label = "Options", onClick = { options = true })
            Action(label = "Inspector", onClick = onInspector)
        }, style = ControlsStyle(layout = layout), status = if (layout == StudioControlLayout.Broadcast) ({ Meta(text = "${s.mode.name.uppercase()}   /   ${media.kind.label.uppercase()}") }) else null)
    }
    val duration = StudioTheme.motion.feedbackMillis
    if (fullscreen) {
        MotionEntry(modifier = modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                viewport(Modifier.fillMaxWidth().weight(weight = 1f))
                AnimatedVisibility(visible = visible, enter = fadeIn(animationSpec = tween(durationMillis = duration)), exit = fadeOut(animationSpec = tween(durationMillis = duration))) {
                    Box(modifier = Modifier.widthIn(max = 960.dp).fillMaxWidth().padding(all = StudioTheme.spacing.sm)) { controls() }
                }
            }
        }
    } else PageColumn(modifier = modifier) {
        PlayerHeader(title = media.title, minimize = minimize)
        if (LocalShortPage.current && visible) Row(horizontalArrangement = Arrangement.spacedBy(space = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            viewport(Modifier.weight(weight = 1.5f))
            Box(modifier = Modifier.weight(weight = 1f)) { controls() }
        } else {
            viewport(Modifier.fillMaxWidth())
            AnimatedVisibility(visible = visible, enter = fadeIn(animationSpec = tween(durationMillis = duration)), exit = fadeOut(animationSpec = tween(durationMillis = duration))) { controls() }
        }
        Meta(text = "${media.kind.label.uppercase()}   /   ${media.maker.uppercase()}")
        Muted(text = media.description)
    }
    PlaybackOptions(visible = options, s = s, act = act) { options = false }
}

@Composable internal fun AudioScreen(
    s: Session,
    act: (PlayerAction) -> Unit,
    onInspector: () -> Unit,
    minimize: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val item = s.media
    val information: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.md)) {
            Meta(text = "${item.kind.label.uppercase()}   /   ${item.length.uppercase()}", accent = true)
            Title(text = item.title, display = true)
            Muted(text = "With ${item.maker}")
            if (item.parts.isNotEmpty()) StudioText(text = "${s.part + 1}. ${item.parts[s.part]}", style = StudioTextDefaults.labelStyle())
            when (s.mode) {
                Mode.Loading -> StudioPlaybackFeedback(state = StudioFeedback.Loading)
                Mode.Buffering -> StudioPlaybackFeedback(state = StudioFeedback.Buffering)
                Mode.Completed -> StudioPlaybackStatus(label = "Completed")
                else -> Unit
            }
            s.failureDetail?.let { StudioPlaybackFeedback(state = StudioFeedback.Failure, message = it, action = { Action(label = "Retry", onClick = { act(PlayerAction.Toggle) }) }) }
            Timeline(s = s, act = act)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(space = 8.dp), verticalArrangement = Arrangement.spacedBy(space = 8.dp)) {
                StudioSeekButton(direction = StudioDirection.Backward, label = "Back fifteen seconds", onClick = { act(PlayerAction.Seek(ms = s.position - 15000)) }, enabled = s.canSeek, caption = "15 s")
                StudioPlayPauseButton(playing = s.playing, onClick = { act(PlayerAction.Toggle) }, enabled = s.canToggle)
                StudioSeekButton(direction = StudioDirection.Forward, label = "Forward thirty seconds", onClick = { act(PlayerAction.Seek(ms = s.position + 30000)) }, enabled = s.canSeek, caption = "30 s")
            }
            Meta(text = "LISTENING SPEED")
            StudioPlaybackSpeedSelector(value = s.speed, options = Catalog.speeds, onSelect = { act(PlayerAction.SetSpeed(rate = it)) }, enabled = s.capabilities.speed)
            Action(label = "Playback Inspector", onClick = onInspector)
        }
    }
    PageColumn(modifier = modifier) {
        PlayerHeader(title = "Now listening", minimize = minimize)
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            if (maxWidth >= 660.dp) Row(horizontalArrangement = Arrangement.spacedBy(space = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                SessionArt(item = item, modifier = Modifier.weight(weight = .9f).aspectRatio(ratio = 1f))
                Box(modifier = Modifier.weight(weight = 1.2f)) { information() }
            } else Column(verticalArrangement = Arrangement.spacedBy(space = 16.dp)) {
                SessionArt(item = item, modifier = Modifier.align(alignment = Alignment.CenterHorizontally).widthIn(max = 260.dp).fillMaxWidth().aspectRatio(ratio = 1f))
                information()
            }
        }
        if (item.parts.isNotEmpty()) StudioDivider()
        if (item.parts.isNotEmpty()) Title(text = if (item.kind == Kind.Book) "Chapters" else "Episodes")
        item.parts.forEachIndexed { index, part ->
            StudioMediaListItem(artwork = { Art(item = item) }, title = { StudioText(text = part) }, metadata = { Meta(text = "Part ${index + 1}   ·   ${item.length}") },
                selected = s.part == index, onClick = { act(PlayerAction.SelectPart(index = index)) })
        }
    }
}

@Composable private fun PlayerHeader(
    title: String,
    minimize: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.md)) {
        StudioText(text = title, modifier = Modifier.weight(weight = 1f).semantics { heading() },
            style = StudioTextDefaults.bodyStyle().copy(type = StudioTheme.typography.title), maxLines = 2)
        Action(label = "Minimize", onClick = minimize)
    }
}

@Composable private fun PlaybackOptions(
    visible: Boolean,
    s: Session,
    act: (PlayerAction) -> Unit,
    close: () -> Unit,
) {
    PreviewDialog(visible = visible, dismiss = close) {
        StudioSurface(modifier = Modifier.widthIn(max = 470.dp)) {
            Column(modifier = Modifier.verticalScroll(state = rememberScrollState()).padding(all = StudioTheme.spacing.lg),
                verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.md)) {
                Title(text = "Playback options")
                StudioVolumeControl(value = s.volume, onChange = { act(PlayerAction.SetVolume(level = it)) }, enabled = s.capabilities.volume)
                Meta(text = "PLAYBACK SPEED")
                StudioPlaybackSpeedSelector(value = s.speed, options = Catalog.speeds, onSelect = { act(PlayerAction.SetSpeed(rate = it)) }, enabled = s.capabilities.speed)
                Action(label = "Done", onClick = close, primary = true)
            }
        }
    }
}

internal data class InspectorView(
    val filter: String = "All",
    val expanded: String? = null,
    val more: Boolean = false,
)

@Composable internal fun InspectorScreen(
    s: Session,
    prefs: Preferences,
    events: List<DiagnosticEvent>,
    view: InspectorView,
    onChange: (InspectorView) -> Unit,
    close: () -> Unit,
    copy: (String) -> Unit,
    clear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var copied by remember(key1 = s.id, key2 = view, key3 = prefs) { mutableStateOf(value = false) }
    val trace = if (!prefs.showEvents) emptyList() else events
    val shown = trace.asReversed().filter { view.filter == "All" || it.severity.name == view.filter }
    val values = listOf("Session" to s.id.toString(), "Media source" to s.media.sourceLabel(part = s.part),
        "Position" to "${timestamp(ms = s.position)} / ${if (s.live) "Live" else if (s.duration > 0) timestamp(ms = s.duration) else "Unknown"}",
        "Buffered to" to (s.bufferedMs?.let(block = ::timestamp) ?: "Unknown"), "Speed" to "${s.speed}×",
        "Interruption policy" to prefs.playbackPolicy.base.name, "Error details" to if (s.mode == Mode.Failure) s.failureDetail ?: "Playback failed" else "No active error")
    PageColumn(modifier = modifier.background(color = StudioTheme.colors.surface)) {
        Meta(text = "SESSION ${s.id}   /   KPLAYER", accent = true)
        Title(text = "Playback Inspector")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(space = 8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            StudioPlaybackStatus(label = s.mode.name)
            Action(label = "Close inspector", onClick = close)
        }
        StudioText(text = s.media.title, style = StudioTextDefaults.labelStyle())
        Column(verticalArrangement = Arrangement.spacedBy(space = 10.dp)) {
            values.filter { (label, _) -> view.more || label in listOf("Media source", "Position", "Interruption policy") || (label == "Error details" && s.mode == Mode.Failure) }.forEach { (label, value) ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
                    Box(modifier = Modifier.weight(weight = .85f)) { Meta(text = label) }
                    Box(modifier = Modifier.weight(weight = 1.15f)) { StudioText(text = value) }
                }
            }
        }
        Action(label = if (view.more) "Hide session details" else "Session details", onClick = { onChange(view.copy(more = !view.more)) })
        StudioDivider()
        Title(text = "Recent events")
        Choices(labels = listOf("All", "Warning", "Error"), current = view.filter, choose = { onChange(view.copy(filter = it)) })
        if (shown.isEmpty()) Muted(text = if (prefs.showEvents) "No events in this view." else "Event visibility is off in Settings.")
        else StudioEventTimeline(events = shown, key = { it.id }) { e ->
            StudioEventItem(timestamp = e.time, name = e.name, category = e.severity.name, severity = e.severity, expanded = view.expanded == e.id,
                onExpandedChange = { onChange(view.copy(expanded = if (it) e.id else null)) }, details = { StudioText(text = e.details) })
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(space = 8.dp), verticalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            Action(label = "Clear events", onClick = { clear(); onChange(view.copy(expanded = null)) }, enabled = trace.isNotEmpty())
            Action(label = if (copied) "Diagnostics copied" else "Copy diagnostics", onClick = {
                copy(buildString {
                    appendLine(value = "KPlayer Studio · Playback diagnostics")
                    appendLine(value = "${s.media.title} · ${s.mode}")
                    values.forEach { (key, value) -> appendLine(value = "$key: $value") }
                    shown.forEach { appendLine(value = "${it.time} ${it.severity} ${it.name} — ${it.details}") }
                })
                copied = true
            })
        }
    }
}
