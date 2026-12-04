package designsystem.gallery

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import designsystem.components.*
import designsystem.components.media.*
import designsystem.theme.StudioTheme

@Composable
internal fun FeedbackExamples() {
    var state by remember { mutableStateOf(value = StudioFeedback.Failure) }
    var action by remember { mutableStateOf<String?>(value = null) }
    StudioMediaSection(header = { Heading(text = "Playback feedback") }) {
        Choices(options = StudioFeedback.entries, selected = state, select = { state = it; action = null }) { it.name }
    }
    val verb = when (state) {
        StudioFeedback.Failure, StudioFeedback.Unavailable -> "Retry"
        StudioFeedback.Completed -> "Replay"
        StudioFeedback.Interrupted -> "Resume"
        else -> null
    }
    StudioPlaybackFeedback(state = state, message = when (state) {
        StudioFeedback.Failure -> "The sample decoder reported an unreadable frame."
        StudioFeedback.Interrupted -> "The sample session paused after an interruption."
        StudioFeedback.Unavailable -> "This sample item is unavailable."
        StudioFeedback.Completed -> "The sample chapter reached its end."
        StudioFeedback.Live -> "The sample feed is at its live edge."
        StudioFeedback.Loading -> "Preparing the sample item."
        StudioFeedback.Buffering -> "Waiting for the next sample segment."
    }, action = verb?.let { { SampleAction(label = it, onClick = { action = "$it requested" }) } })
    action?.let { Caption(text = it) }
}

private data class FixtureEvent(
    val time: String,
    val name: String,
    val severity: StudioSeverity,
    val details: String,
)
private val events = listOf(
    FixtureEvent(time = "09:41:00", name = "Item opened", severity = StudioSeverity.Neutral, details = "Item 04 · Ridgeline field recordings"),
    FixtureEvent(time = "09:41:01", name = "Buffer ready", severity = StudioSeverity.Success, details = "Three sample segments are available."),
    FixtureEvent(time = "09:42:17", name = "Output interrupted", severity = StudioSeverity.Warning, details = "The fixture represents a temporary output change."),
    FixtureEvent(time = "09:42:19", name = "Decode failed", severity = StudioSeverity.Error, details = "The sample decoder rejected frame 1864."),
    FixtureEvent(time = "09:42:21", name = "Retry completed", severity = StudioSeverity.Success, details = "A new sample frame is available.")
)

@Composable
internal fun DiagnosticExamples() {
    var open by remember { mutableStateOf<String?>(value = null) }
    var policy by remember { mutableStateOf(value = "Pause") }
    StudioMediaSection(header = { Heading(text = "Playback diagnostics") }, trailing = {
        StudioPlaybackStatus(label = "Paused", style = StudioPlaybackStatusDefaults.style(severity = StudioSeverity.Warning))
    }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.xl), verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.md)) {
            StudioMetric(label = "BUFFER", value = "12.4", unit = "s", supporting = "Available ahead")
            StudioMetric(label = "FRAME RATE", value = "23.98", unit = "fps")
            StudioMetric(label = "DROPPED", value = "02", unit = "frames", style = StudioMetricDefaults.standardStyle().let {
                it.copy(value = it.value.copy(color = StudioTheme.colors.warning))
            })
        }
    }
    Panel(title = "Event timeline") {
        StudioEventTimeline(events = events, key = { it.time }) { event ->
            StudioEventItem(timestamp = event.time, name = event.name, category = event.severity.name, severity = event.severity,
                expanded = open == event.time, onExpandedChange = { open = if (it) event.time else null },
                details = { StudioText(text = event.details) })
        }
    }
    Panel(title = "Interruption policy") {
        StudioPolicySelector(options = listOf("Pause", "Continue", "Hand off"), selected = policy, onSelect = { policy = it }, title = { it },
            description = { when (it) {
                "Pause" -> "Wait for a resume action."
                "Continue" -> "Keep the fixture active during the interruption."
                else -> "Requires a second output."
            } }, enabled = { it != "Hand off" })
    }
}
