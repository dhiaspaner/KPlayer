package designsystem.components.media

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import designsystem.components.*
import designsystem.theme.StudioTheme

enum class StudioFeedback(
    val label: String,
) {
    Buffering(label = "Buffering"), Loading(label = "Loading media"), Interrupted(label = "Playback interrupted"),
    Unavailable(label = "Media unavailable"), Failure(label = "Playback failed"), Completed(label = "Playback completed"), Live(label = "Live playback")
}

@Immutable
data class StudioPlaybackFeedbackStyle(
    val surface: StudioSurfaceStyle,
    val gap: Dp,
)
object StudioPlaybackFeedbackDefaults {
    @Composable fun standardStyle() = StudioPlaybackFeedbackStyle(surface = StudioSurfaceDefaults.standardStyle(), gap = StudioTheme.spacing.md)
}

@Composable
fun StudioPlaybackFeedback(
    state: StudioFeedback,
    modifier: Modifier = Modifier,
    label: String = state.label,
    message: String? = null,
    action: (@Composable () -> Unit)? = null,
    style: StudioPlaybackFeedbackStyle = StudioPlaybackFeedbackDefaults.standardStyle(),
) {
    StudioSurface(modifier = modifier.fillMaxWidth(), style = style.surface) {
        Column(modifier = Modifier.padding(all = style.gap), verticalArrangement = Arrangement.spacedBy(space = style.gap)) {
            Box(modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                when (state) {
                    StudioFeedback.Live -> StudioLiveIndicator { StudioText(text = label) }
                    StudioFeedback.Buffering, StudioFeedback.Loading -> StudioPlaybackStatus(label = label, icon = { StudioLoadingIndicator() })
                    else -> StudioPlaybackStatus(label = label, style = StudioPlaybackStatusDefaults.style(severity = when (state) {
                        StudioFeedback.Failure -> StudioSeverity.Error
                        StudioFeedback.Completed -> StudioSeverity.Success
                        else -> StudioSeverity.Warning
                    }))
                }
            }
            message?.let { StudioText(text = it) }
            action?.invoke()
        }
    }
}
