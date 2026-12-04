package designsystem.gallery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import designsystem.components.*
import designsystem.components.media.*
import designsystem.gallery.resources.*
import designsystem.theme.StudioTheme
import org.jetbrains.compose.resources.painterResource

internal enum class MediaSpecimen(
    val label: String,
) {
    Presentation(label = "Presentation"), Controls(label = "Controls"), Timeline(label = "Timeline"), Mini(label = "Mini-player"), Feedback(label = "Feedback"), Diagnostics(label = "Diagnostics")
}

@Composable
internal fun MediaGallery() {
    var section by rememberSaveable { mutableStateOf(value = MediaSpecimen.Presentation) }
    Column(verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
        Caption(text = "INTERACTIVE FIXTURES  /  SAMPLE DATA")
        Choices(options = MediaSpecimen.entries, selected = section, select = { section = it }) { it.label }
    }
    when (section) {
        MediaSpecimen.Presentation -> PresentationExamples()
        MediaSpecimen.Controls -> ControlExamples()
        MediaSpecimen.Timeline -> TimelineExamples()
        MediaSpecimen.Mini -> MiniExample()
        MediaSpecimen.Feedback -> FeedbackExamples()
        MediaSpecimen.Diagnostics -> DiagnosticExamples()
    }
}

@Composable
internal fun <T> Choices(
    options: List<T>,
    selected: T,
    select: (T) -> Unit,
    label: (T) -> String,
) {
    FlowRow(modifier = Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.xs),
        verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.xs)) {
        options.forEach { option ->
            StudioButton(onClick = { select(option) }, selected = option == selected, style = StudioButtonDefaults.ghostStyle()) {
                StudioText(text = label(option), style = StudioTextDefaults.labelStyle())
            }
        }
    }
}

@Composable
internal fun Ridgeline() {
    StudioArtwork(painter = painterResource(resource = Res.drawable.ridgeline), contentDescription = null, modifier = Modifier.fillMaxSize())
}

@Composable
internal fun SampleAction(
    label: String,
    onClick: () -> Unit,
    primary: Boolean = false,
) {
    StudioButton(onClick = onClick, style = if (primary) StudioButtonDefaults.primaryStyle() else StudioButtonDefaults.secondaryStyle()) {
        StudioText(text = label, style = StudioTextDefaults.labelStyle())
    }
}

@Composable
private fun PresentationExamples() {
    var saved by remember { mutableStateOf(value = false) }
    var notes by remember { mutableStateOf(value = false) }
    StudioFeaturedMedia(artwork = { Ridgeline() }, title = { Heading(text = "Above the cloud line") },
        metadata = { Caption(text = "RIDGELINE   /   FIELD FILM", color = StudioTheme.colors.primaryHighlight) },
        description = { StudioText(text = "A traverse along Iceland’s volcanic ridges, where the last snow holds above the cloud deck.") },
        primaryAction = { SampleAction(label = if (saved) "Remove bookmark" else "Bookmark", onClick = { saved = !saved }, primary = true) },
        secondaryAction = { SampleAction(label = if (notes) "Hide notes" else "Field notes", onClick = { notes = !notes }) })
    if (notes) StudioText(text = "Field note 04 · The cloud deck lifted just before the descent.")
    var choice by remember { mutableIntStateOf(value = 0) }
    StudioMediaSection(header = { Heading(text = "Artwork formats") }, supporting = { StudioText(text = "Select a specimen to review its active outline.") }) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val gap = StudioTheme.spacing.md
            val width = if (maxWidth < 540.dp) maxWidth else (maxWidth - gap * 2) / 3
            FlowRow(horizontalArrangement = Arrangement.spacedBy(space = gap), verticalArrangement = Arrangement.spacedBy(space = gap)) {
                val styles = listOf(StudioMediaCardDefaults.landscapeStyle(), StudioMediaCardDefaults.posterStyle(), StudioMediaCardDefaults.coverStyle())
                listOf("The traverse", "A winter crossing of the northern volcanic highlands", "Ridge studies").forEachIndexed { index, name ->
                    StudioMediaCard(artwork = { Ridgeline() }, title = { StudioText(text = name, style = StudioTextDefaults.labelStyle()) }, modifier = Modifier.width(width = width),
                        metadata = { Caption(text = listOf("Landscape", "Portrait poster", "Square cover")[index]) },
                        duration = if (index == 0) "12:48" else null, progress = if (index == 0) .38f else null,
                        overlay = if (index == 1) ({ StudioBadge(modifier = Modifier.align(alignment = Alignment.TopStart).padding(all = StudioTheme.spacing.sm)) { StudioText(text = "Film") } }) else null,
                        selected = choice == index, onClick = { choice = index }, style = styles[index])
                }
            }
        }
    }
    StudioMediaCard(artwork = { Ridgeline() }, title = { StudioText(text = "Notes from the summit") }, metadata = { Caption(text = "Horizontal item  /  06:24") },
        badges = { StudioBadge { StudioText(text = "Audio essay") } }, style = StudioMediaCardDefaults.horizontalStyle())
    StudioMediaListItem(artwork = { Ridgeline() }, title = { StudioText(text = "Chapter four · The descent") }, metadata = { Caption(text = "Playback history") },
        trailing = { StudioReplayButton(onClick = { choice = 3 }) }, selected = choice == 3, onClick = { choice = 3 })
}

@Composable
private fun ControlExamples() {
    var layout by remember { mutableStateOf(value = StudioControlLayout.Classic) }
    var playing by remember { mutableStateOf(value = false) }
    var position by remember { mutableLongStateOf(value = 104000) }
    var options by remember { mutableStateOf(value = false) }
    var fullscreen by remember { mutableStateOf(value = false) }
    var volume by remember { mutableFloatStateOf(value = .6f) }
    var speed by remember { mutableFloatStateOf(value = 1f) }
    var index by remember { mutableIntStateOf(value = 0) }
    val duration = 768000L
    val clips = listOf("Ridgeline", "Cloud deck", "The descent")
    StudioMediaSection(header = { Heading(text = "Playback controls") }) {
        Choices(options = StudioControlLayout.entries, selected = layout, select = { layout = it }) { it.name }
    }
    StudioPlaybackControls(transport = {
        if (layout != StudioControlLayout.Cinema) StudioSkipButton(direction = StudioDirection.Backward, onClick = { index--; position = 0 }, enabled = index > 0)
        StudioPlayPauseButton(playing = playing, onClick = { playing = !playing }, showLabel = layout == StudioControlLayout.Classic)
        if (layout != StudioControlLayout.Cinema) StudioSkipButton(direction = StudioDirection.Forward, onClick = { index++; position = 0 }, enabled = index < clips.lastIndex)
        if (layout == StudioControlLayout.Classic) {
            StudioSeekButton(direction = StudioDirection.Backward, label = "Back ten seconds", onClick = { position = (position - 10000).coerceAtLeast(minimumValue = 0) }, caption = "10 s")
            StudioSeekButton(direction = StudioDirection.Forward, label = "Forward ten seconds", onClick = { position = (position + 10000).coerceAtMost(maximumValue = duration) }, caption = "10 s")
            StudioReplayButton(onClick = { position = 0 })
        }
    }, status = {
        if (layout == StudioControlLayout.Broadcast) FlowRow(horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.md),
            itemVerticalAlignment = Alignment.CenterVertically) {
            StudioPlaybackStatus(label = "Fixture feed · ${clips[index]}", style = StudioPlaybackStatusDefaults.style(severity = StudioSeverity.Success))
            Caption(text = "23.98 FPS")
            Caption(text = "STEREO")
        }
        else StudioText(text = clips[index], style = StudioTextDefaults.labelStyle())
    }, timeline = { StudioPlaybackTimeline(positionMs = position, durationMs = duration, bufferedMs = 490000, onSeek = { position = it }) },
        additional = {
            StudioFullscreenButton(fullscreen = fullscreen, onClick = { fullscreen = !fullscreen })
            StudioPlaybackOptionsButton(onClick = { options = !options })
        }, style = when (layout) {
            StudioControlLayout.Cinema -> StudioPlaybackControlsDefaults.cinemaStyle()
            StudioControlLayout.Broadcast -> StudioPlaybackControlsDefaults.broadcastStyle()
            StudioControlLayout.Classic -> StudioPlaybackControlsDefaults.classicStyle()
        })
    if (options) Panel(title = "Playback options") {
        StudioVolumeControl(value = volume, onChange = { volume = it })
        StudioText(text = "Playback speed")
        StudioPlaybackSpeedSelector(value = speed, options = listOf(.75f, 1f, 1.5f, 2f), onSelect = { speed = it })
    }
}

@Composable
private fun TimelineExamples() {
    var mode by remember { mutableStateOf(value = "Buffered") }
    var position by remember { mutableLongStateOf(value = 78000) }
    var event by remember { mutableStateOf(value = "Ready to scrub") }
    var labels by remember { mutableStateOf(value = true) }
    Panel(title = "Playback timeline") {
        Choices(options = listOf("Buffered", "Unbuffered", "Disabled", "Unknown duration", "Live"), selected = mode, select = { mode = it }) { it }
        StudioPlaybackTimeline(positionMs = position, durationMs = if (mode in listOf("Unknown duration", "Live")) null else 180000,
            bufferedMs = if (mode == "Buffered") 144000 else null, live = mode == "Live", enabled = mode != "Disabled",
            showTimestamps = labels, onSeekStart = { event = "Scrubbing" }, onSeek = { position = it },
            onSeekFinished = { event = "Seek completed" })
        Caption(text = event)
        SampleAction(label = if (labels) "Hide timestamps" else "Show timestamps", onClick = { labels = !labels })
    }
}

@Composable
private fun MiniExample() {
    var expanded by remember { mutableStateOf(value = false) }
    var visible by remember { mutableStateOf(value = true) }
    var playing by remember { mutableStateOf(value = false) }
    var available by remember { mutableStateOf(value = true) }
    SampleAction(label = if (available) "Disable transport" else "Enable transport", onClick = { available = !available })
    StudioMediaSection(header = { Heading(text = "Mini-player") }, supporting = { StudioText(text = "Activate the artwork or title to change the layout.") }) {
        if (!visible) SampleAction(label = "Restore mini-player", onClick = { visible = true }) else StudioMiniPlayer(artwork = { Ridgeline() },
            title = { StudioText(text = "The long return through the highlands", style = StudioTextDefaults.labelStyle(), maxLines = 2) },
            subtitle = { Caption(text = "Ridge studies   /   Chapter 04") }, playing = playing, onPlayPause = { playing = !playing },
            onExpand = { expanded = !expanded }, modifier = Modifier.widthIn(max = 620.dp), progress = .64f, playEnabled = available,
            onDismiss = { visible = false }, expandLabel = if (expanded) "Collapse" else "Expand",
            style = if (expanded) StudioMiniPlayerDefaults.expandedStyle() else StudioMiniPlayerDefaults.compactStyle())
    }
}
