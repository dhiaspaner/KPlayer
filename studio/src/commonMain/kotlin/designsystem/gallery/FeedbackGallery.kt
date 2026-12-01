package designsystem.gallery

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import designsystem.components.*
import designsystem.components.media.*
import designsystem.theme.StudioTheme

@Composable
internal fun FeedbackExamples() {
    var state by remember { mutableStateOf(StudioFeedback.Failure) }
    var action by remember { mutableStateOf<String?>(null) }
    StudioMediaSection({ Heading("Playback feedback") }) {
        Choices(StudioFeedback.entries, state, { state = it; action = null }) { it.name }
    }
    val verb = when (state) {
        StudioFeedback.Failure, StudioFeedback.Unavailable -> "Retry"
        StudioFeedback.Completed -> "Replay"
        StudioFeedback.Interrupted -> "Resume"
        else -> null
    }
    StudioPlaybackFeedback(state, message = when (state) {
        StudioFeedback.Failure -> "The sample decoder reported an unreadable frame."
        StudioFeedback.Interrupted -> "The sample session paused after an interruption."
        StudioFeedback.Unavailable -> "This sample item is unavailable."
        StudioFeedback.Completed -> "The sample chapter reached its end."
        StudioFeedback.Live -> "The sample feed is at its live edge."
        StudioFeedback.Loading -> "Preparing the sample item."
        StudioFeedback.Buffering -> "Waiting for the next sample segment."
    }, action = verb?.let { { SampleAction(it, { action = "$it requested" }) } })
    action?.let { Caption(it) }
}

private data class FixtureEvent(val time: String, val name: String, val severity: StudioSeverity, val details: String)
private val events = listOf(
    FixtureEvent("09:41:00", "Item opened", StudioSeverity.Neutral, "Item 04 · Ridgeline field recordings"),
    FixtureEvent("09:41:01", "Buffer ready", StudioSeverity.Success, "Three sample segments are available."),
    FixtureEvent("09:42:17", "Output interrupted", StudioSeverity.Warning, "The fixture represents a temporary output change."),
    FixtureEvent("09:42:19", "Decode failed", StudioSeverity.Error, "The sample decoder rejected frame 1864."),
    FixtureEvent("09:42:21", "Retry completed", StudioSeverity.Success, "A new sample frame is available.")
)

@Composable
internal fun DiagnosticExamples() {
    var open by remember { mutableStateOf<String?>(null) }
    var policy by remember { mutableStateOf("Pause") }
    StudioMediaSection(header = { Heading("Playback diagnostics") }, trailing = {
        StudioPlaybackStatus("Paused", style = StudioPlaybackStatusDefaults.style(StudioSeverity.Warning))
    }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.xl), verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.md)) {
            StudioMetric("BUFFER", "12.4", unit = "s", supporting = "Available ahead")
            StudioMetric("FRAME RATE", "23.98", unit = "fps")
            StudioMetric("DROPPED", "02", unit = "frames", style = StudioMetricDefaults.standardStyle().let {
                it.copy(value = it.value.copy(color = StudioTheme.colors.warning))
            })
        }
    }
    Panel("Event timeline") {
        StudioEventTimeline(events, key = { it.time }) { event ->
            StudioEventItem(event.time, event.name, event.severity.name, severity = event.severity,
                expanded = open == event.time, onExpandedChange = { open = if (it) event.time else null },
                details = { StudioText(event.details) })
        }
    }
    Panel("Interruption policy") {
        StudioPolicySelector(listOf("Pause", "Continue", "Hand off"), policy, { policy = it }, title = { it },
            description = { when (it) {
                "Pause" -> "Wait for a resume action."
                "Continue" -> "Keep the fixture active during the interruption."
                else -> "Requires a second output."
            } }, enabled = { it != "Hand off" })
    }
}
