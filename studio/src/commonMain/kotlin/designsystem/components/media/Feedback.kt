package designsystem.components.media

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import designsystem.components.*
import designsystem.theme.StudioTheme

enum class StudioFeedback(val label: String) {
    Buffering("Buffering"), Loading("Loading media"), Interrupted("Playback interrupted"),
    Unavailable("Media unavailable"), Failure("Playback failed"), Completed("Playback completed"), Live("Live playback")
}

@Immutable
data class StudioPlaybackFeedbackStyle(val surface: StudioSurfaceStyle, val gap: Dp)
object StudioPlaybackFeedbackDefaults {
    @Composable fun standardStyle() = StudioPlaybackFeedbackStyle(StudioSurfaceDefaults.standardStyle(), StudioTheme.spacing.md)
}

@Composable
fun StudioPlaybackFeedback(state: StudioFeedback, modifier: Modifier = Modifier, label: String = state.label,
    message: String? = null, action: (@Composable () -> Unit)? = null,
    style: StudioPlaybackFeedbackStyle = StudioPlaybackFeedbackDefaults.standardStyle()) {
    StudioSurface(modifier.fillMaxWidth(), style.surface) {
        Column(Modifier.padding(style.gap), verticalArrangement = Arrangement.spacedBy(style.gap)) {
            Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                when (state) {
                    StudioFeedback.Live -> StudioLiveIndicator { StudioText(label) }
                    StudioFeedback.Buffering, StudioFeedback.Loading -> StudioPlaybackStatus(label, icon = { StudioLoadingIndicator() })
                    else -> StudioPlaybackStatus(label, style = StudioPlaybackStatusDefaults.style(when (state) {
                        StudioFeedback.Failure -> StudioSeverity.Error
                        StudioFeedback.Completed -> StudioSeverity.Success
                        else -> StudioSeverity.Warning
                    }))
                }
            }
            message?.let { StudioText(it) }
            action?.invoke()
        }
    }
}
