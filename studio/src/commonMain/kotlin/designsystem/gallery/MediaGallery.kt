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

internal enum class MediaSpecimen(val label: String) {
    Presentation("Presentation"), Controls("Controls"), Timeline("Timeline"), Mini("Mini-player"), Feedback("Feedback"), Diagnostics("Diagnostics")
}

@Composable
internal fun MediaGallery() {
    var section by rememberSaveable { mutableStateOf(MediaSpecimen.Presentation) }
    Column(verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) {
        Caption("INTERACTIVE FIXTURES  /  SAMPLE DATA")
        Choices(MediaSpecimen.entries, section, { section = it }) { it.label }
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
internal fun <T> Choices(options: List<T>, selected: T, select: (T) -> Unit, label: (T) -> String) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.xs),
        verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.xs)) {
        options.forEach { option ->
            StudioButton({ select(option) }, selected = option == selected, style = StudioButtonDefaults.ghostStyle()) {
                StudioText(label(option), style = StudioTextDefaults.labelStyle())
            }
        }
    }
}

@Composable
internal fun Ridgeline() {
    StudioArtwork(painterResource(Res.drawable.ridgeline), null, Modifier.fillMaxSize())
}

@Composable
internal fun SampleAction(label: String, onClick: () -> Unit, primary: Boolean = false) {
    StudioButton(onClick, style = if (primary) StudioButtonDefaults.primaryStyle() else StudioButtonDefaults.secondaryStyle()) {
        StudioText(label, style = StudioTextDefaults.labelStyle())
    }
}

@Composable
private fun PresentationExamples() {
    var saved by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf(false) }
    StudioFeaturedMedia({ Ridgeline() }, title = { Heading("Above the cloud line") },
        metadata = { Caption("RIDGELINE   /   FIELD FILM", StudioTheme.colors.primaryHighlight) },
        description = { StudioText("A traverse along Iceland’s volcanic ridges, where the last snow holds above the cloud deck.") },
        primaryAction = { SampleAction(if (saved) "Remove bookmark" else "Bookmark", { saved = !saved }, true) },
        secondaryAction = { SampleAction(if (notes) "Hide notes" else "Field notes", { notes = !notes }) })
    if (notes) StudioText("Field note 04 · The cloud deck lifted just before the descent.")
    var choice by remember { mutableIntStateOf(0) }
    StudioMediaSection({ Heading("Artwork formats") }, supporting = { StudioText("Select a specimen to review its active outline.") }) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = StudioTheme.spacing.md
            val width = if (maxWidth < 540.dp) maxWidth else (maxWidth - gap * 2) / 3
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                val styles = listOf(StudioMediaCardDefaults.landscapeStyle(), StudioMediaCardDefaults.posterStyle(), StudioMediaCardDefaults.coverStyle())
                listOf("The traverse", "A winter crossing of the northern volcanic highlands", "Ridge studies").forEachIndexed { index, name ->
                    StudioMediaCard({ Ridgeline() }, { StudioText(name, style = StudioTextDefaults.labelStyle()) }, Modifier.width(width),
                        metadata = { Caption(listOf("Landscape", "Portrait poster", "Square cover")[index]) },
                        duration = if (index == 0) "12:48" else null, progress = if (index == 0) .38f else null,
                        overlay = if (index == 1) ({ StudioBadge(Modifier.align(Alignment.TopStart).padding(StudioTheme.spacing.sm)) { StudioText("Film") } }) else null,
                        selected = choice == index, onClick = { choice = index }, style = styles[index])
                }
            }
        }
    }
    StudioMediaCard({ Ridgeline() }, { StudioText("Notes from the summit") }, metadata = { Caption("Horizontal item  /  06:24") },
        badges = { StudioBadge { StudioText("Audio essay") } }, style = StudioMediaCardDefaults.horizontalStyle())
    StudioMediaListItem({ Ridgeline() }, { StudioText("Chapter four · The descent") }, metadata = { Caption("Playback history") },
        trailing = { StudioReplayButton({ choice = 3 }) }, selected = choice == 3, onClick = { choice = 3 })
}

@Composable
private fun ControlExamples() {
    var layout by remember { mutableStateOf(StudioControlLayout.Classic) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(104000) }
    var options by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    var volume by remember { mutableFloatStateOf(.6f) }
    var speed by remember { mutableFloatStateOf(1f) }
    var index by remember { mutableIntStateOf(0) }
    val duration = 768000L
    val clips = listOf("Ridgeline", "Cloud deck", "The descent")
    StudioMediaSection({ Heading("Playback controls") }) {
        Choices(StudioControlLayout.entries, layout, { layout = it }) { it.name }
    }
    StudioPlaybackControls(transport = {
        if (layout != StudioControlLayout.Cinema) StudioSkipButton(StudioDirection.Backward, { index--; position = 0 }, enabled = index > 0)
        StudioPlayPauseButton(playing, { playing = !playing }, showLabel = layout == StudioControlLayout.Classic)
        if (layout != StudioControlLayout.Cinema) StudioSkipButton(StudioDirection.Forward, { index++; position = 0 }, enabled = index < clips.lastIndex)
        if (layout == StudioControlLayout.Classic) {
            StudioSeekButton(StudioDirection.Backward, "Back ten seconds", { position = (position - 10000).coerceAtLeast(0) }, caption = "10 s")
            StudioSeekButton(StudioDirection.Forward, "Forward ten seconds", { position = (position + 10000).coerceAtMost(duration) }, caption = "10 s")
            StudioReplayButton({ position = 0 })
        }
    }, status = {
        if (layout == StudioControlLayout.Broadcast) FlowRow(horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.md),
            itemVerticalAlignment = Alignment.CenterVertically) {
            StudioPlaybackStatus("Fixture feed · ${clips[index]}", style = StudioPlaybackStatusDefaults.style(StudioSeverity.Success))
            Caption("23.98 FPS")
            Caption("STEREO")
        }
        else StudioText(clips[index], style = StudioTextDefaults.labelStyle())
    }, timeline = { StudioPlaybackTimeline(position, duration, bufferedMs = 490000, onSeek = { position = it }) },
        additional = {
            StudioFullscreenButton(fullscreen, { fullscreen = !fullscreen })
            StudioPlaybackOptionsButton({ options = !options })
        }, style = when (layout) {
            StudioControlLayout.Cinema -> StudioPlaybackControlsDefaults.cinemaStyle()
            StudioControlLayout.Broadcast -> StudioPlaybackControlsDefaults.broadcastStyle()
            StudioControlLayout.Classic -> StudioPlaybackControlsDefaults.classicStyle()
        })
    if (options) Panel("Playback options") {
        StudioVolumeControl(volume, { volume = it })
        StudioText("Playback speed")
        StudioPlaybackSpeedSelector(speed, listOf(.75f, 1f, 1.5f, 2f), { speed = it })
    }
}

@Composable
private fun TimelineExamples() {
    var mode by remember { mutableStateOf("Buffered") }
    var position by remember { mutableLongStateOf(78000) }
    var event by remember { mutableStateOf("Ready to scrub") }
    var labels by remember { mutableStateOf(true) }
    Panel("Playback timeline") {
        Choices(listOf("Buffered", "Unbuffered", "Disabled", "Unknown duration", "Live"), mode, { mode = it }) { it }
        StudioPlaybackTimeline(position, if (mode in listOf("Unknown duration", "Live")) null else 180000,
            bufferedMs = if (mode == "Buffered") 144000 else null, live = mode == "Live", enabled = mode != "Disabled",
            showTimestamps = labels, onSeekStart = { event = "Scrubbing" }, onSeek = { position = it },
            onSeekFinished = { event = "Seek completed" })
        Caption(event)
        SampleAction(if (labels) "Hide timestamps" else "Show timestamps", { labels = !labels })
    }
}

@Composable
private fun MiniExample() {
    var expanded by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(false) }
    var available by remember { mutableStateOf(true) }
    SampleAction(if (available) "Disable transport" else "Enable transport", { available = !available })
    StudioMediaSection({ Heading("Mini-player") }, supporting = { StudioText("Activate the artwork or title to change the layout.") }) {
        if (!visible) SampleAction("Restore mini-player", { visible = true }) else StudioMiniPlayer({ Ridgeline() },
            title = { StudioText("The long return through the highlands", style = StudioTextDefaults.labelStyle(), maxLines = 2) },
            subtitle = { Caption("Ridge studies   /   Chapter 04") }, playing = playing, onPlayPause = { playing = !playing },
            onExpand = { expanded = !expanded }, modifier = Modifier.widthIn(max = 620.dp), progress = .64f, playEnabled = available,
            onDismiss = { visible = false }, expandLabel = if (expanded) "Collapse" else "Expand",
            style = if (expanded) StudioMiniPlayerDefaults.expandedStyle() else StudioMiniPlayerDefaults.compactStyle())
    }
}
