package designsystem.components.media

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import designsystem.components.*
import designsystem.theme.StudioTheme

enum class StudioSeverity { Neutral, Success, Warning, Error }

@Immutable
data class StudioPlaybackStatusStyle(val badge: StudioBadgeStyle, val accent: Color)
object StudioPlaybackStatusDefaults {
    @Composable fun style(severity: StudioSeverity = StudioSeverity.Neutral): StudioPlaybackStatusStyle {
        val color = when (severity) {
            StudioSeverity.Neutral -> StudioTheme.colors.textSecondary
            StudioSeverity.Success -> StudioTheme.colors.success
            StudioSeverity.Warning -> StudioTheme.colors.warning
            StudioSeverity.Error -> StudioTheme.colors.error
        }
        return StudioPlaybackStatusStyle(StudioBadgeDefaults.neutralStyle(), color)
    }
}

@Composable
fun StudioPlaybackStatus(label: String, modifier: Modifier = Modifier, icon: (@Composable () -> Unit)? = null,
    style: StudioPlaybackStatusStyle = StudioPlaybackStatusDefaults.style()) {
    StudioBadge(modifier, style.badge) {
        Row(horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) icon() else Spacer(Modifier.size(StudioTheme.spacing.sm).background(style.accent, CircleShape))
            StudioText(label, style = StudioTextDefaults.labelStyle())
        }
    }
}

@Immutable
data class StudioMetricStyle(val value: StudioTextStyle, val label: StudioTextStyle)
object StudioMetricDefaults {
    @Composable fun standardStyle() = StudioMetricStyle(StudioTextDefaults.monoStyle().copy(
        color = StudioTheme.colors.textPrimary, type = StudioTheme.typography.mono.copy(fontSize = StudioTheme.typography.title.fontSize)),
        StudioTextDefaults.monoStyle())
}

@Composable
fun StudioMetric(label: String, value: String, modifier: Modifier = Modifier, unit: String? = null,
    supporting: String? = null, style: StudioMetricStyle = StudioMetricDefaults.standardStyle()) {
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.xs)) {
        StudioText(label, style = style.label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm), itemVerticalAlignment = Alignment.CenterVertically) {
            StudioText(value, style = style.value)
            unit?.let { StudioText(it, style = style.label) }
        }
        supporting?.let { StudioText(it) }
    }
}

@Immutable
data class StudioEventItemStyle(val timestamp: StudioTextStyle, val gap: Dp)
object StudioEventItemDefaults {
    @Composable fun standardStyle() = StudioEventItemStyle(StudioTextDefaults.monoStyle(), StudioTheme.spacing.sm)
}

@Composable
fun StudioEventItem(timestamp: String, name: String, category: String, modifier: Modifier = Modifier,
    severity: StudioSeverity = StudioSeverity.Neutral, expanded: Boolean = false,
    onExpandedChange: ((Boolean) -> Unit)? = null, details: (@Composable () -> Unit)? = null,
    style: StudioEventItemStyle = StudioEventItemDefaults.standardStyle()) {
    Column(modifier.fillMaxWidth().padding(vertical = style.gap), verticalArrangement = Arrangement.spacedBy(style.gap)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(style.gap), verticalArrangement = Arrangement.spacedBy(style.gap),
            itemVerticalAlignment = Alignment.CenterVertically) {
            StudioText(timestamp, style = style.timestamp)
            StudioPlaybackStatus(category, style = StudioPlaybackStatusDefaults.style(severity))
            StudioText(name, style = StudioTextDefaults.labelStyle())
            if (details != null && onExpandedChange != null) StudioButton({ onExpandedChange(!expanded) },
                style = StudioButtonDefaults.ghostStyle()) { StudioText(if (expanded) "Hide details" else "Show details") }
        }
        if (expanded) details?.invoke()
    }
}

@Immutable
data class StudioEventTimelineStyle(val maxHeight: Dp)
object StudioEventTimelineDefaults {
    @Composable fun standardStyle() = StudioEventTimelineStyle(280.dp)
}

/** Supply events in display order. Keys keep item identity stable when events are inserted. */
@Composable
fun <T> StudioEventTimeline(events: List<T>, key: (T) -> Any, modifier: Modifier = Modifier,
    style: StudioEventTimelineStyle = StudioEventTimelineDefaults.standardStyle(), event: @Composable (T) -> Unit) {
    LazyColumn(modifier.fillMaxWidth().heightIn(max = style.maxHeight)) {
        itemsIndexed(events, key = { _, item -> key(item) }) { index, item ->
            event(item)
            if (index < events.lastIndex) StudioDivider()
        }
    }
}

@Immutable
data class StudioPolicySelectorStyle(val surface: StudioSurfaceStyle, val accent: Color, val padding: Dp)
object StudioPolicySelectorDefaults {
    @Composable fun standardStyle() = StudioPolicySelectorStyle(StudioSurfaceDefaults.standardStyle(),
        StudioTheme.colors.primary, StudioTheme.spacing.md)
}

/** Options can be identifiers or caller-owned models. Selection is owned by the caller. */
@Composable
fun <T> StudioPolicySelector(options: List<T>, selected: T?, onSelect: (T) -> Unit,
    title: (T) -> String, description: (T) -> String, modifier: Modifier = Modifier,
    enabled: (T) -> Boolean = { true }, style: StudioPolicySelectorStyle = StudioPolicySelectorDefaults.standardStyle()) {
    Column(modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) {
        options.forEach { option -> key(option) {
            val checked = selected == option
            val available = enabled(option)
            val source = remember { MutableInteractionSource() }
            val pressed by source.collectIsPressedAsState()
            val hovered by source.collectIsHoveredAsState()
            val focused by source.collectIsFocusedAsState()
            val c = StudioTheme.colors
            val surface = style.surface.copy(fill = when {
                available && pressed -> c.outline
                available && (focused || hovered) -> c.surfaceElevated
                else -> style.surface.fill
            }, border = if (available && (focused || checked)) BorderStroke(StudioTheme.borders.focus, style.accent) else style.surface.border)
            StudioSurface(Modifier.fillMaxWidth().selectable(checked, source, null, available, Role.RadioButton) { onSelect(option) }, surface) {
                Row(Modifier.padding(style.padding), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.md)) {
                    val ring = if (available && checked) style.accent else c.textSecondary
                    Box(Modifier.size(StudioTheme.dimensions.indicator).border(StudioTheme.borders.hairline, ring, CircleShape),
                        contentAlignment = Alignment.Center) {
                        if (checked) Spacer(Modifier.size(StudioTheme.spacing.sm).background(ring, CircleShape))
                    }
                    Column {
                        StudioText(title(option), style = StudioTextDefaults.labelStyle().copy(color = if (available) c.textPrimary else c.textSecondary))
                        StudioText(description(option), style = StudioTextDefaults.bodyStyle().copy(color = c.textSecondary))
                    }
                }
            }
        } }
    }
}
