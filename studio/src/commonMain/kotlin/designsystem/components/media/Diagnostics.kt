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
data class StudioPlaybackStatusStyle(
    val badge: StudioBadgeStyle,
    val accent: Color,
)
object StudioPlaybackStatusDefaults {
    @Composable fun style(
        severity: StudioSeverity = StudioSeverity.Neutral,
    ): StudioPlaybackStatusStyle {
        val color = when (severity) {
            StudioSeverity.Neutral -> StudioTheme.colors.textSecondary
            StudioSeverity.Success -> StudioTheme.colors.success
            StudioSeverity.Warning -> StudioTheme.colors.warning
            StudioSeverity.Error -> StudioTheme.colors.error
        }
        return StudioPlaybackStatusStyle(badge = StudioBadgeDefaults.neutralStyle(), accent = color)
    }
}

@Composable
fun StudioPlaybackStatus(
    label: String,
    modifier: Modifier = Modifier,
    icon: (@Composable () -> Unit)? = null,
    style: StudioPlaybackStatusStyle = StudioPlaybackStatusDefaults.style(),
) {
    StudioBadge(modifier = modifier, style = style.badge) {
        Row(horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) icon() else Spacer(modifier = Modifier.size(size = StudioTheme.spacing.sm).background(color = style.accent, shape = CircleShape))
            StudioText(text = label, style = StudioTextDefaults.labelStyle())
        }
    }
}

@Immutable
data class StudioMetricStyle(
    val value: StudioTextStyle,
    val label: StudioTextStyle,
)
object StudioMetricDefaults {
    @Composable fun standardStyle() = StudioMetricStyle(value = StudioTextDefaults.monoStyle().copy(
        color = StudioTheme.colors.textPrimary, type = StudioTheme.typography.mono.copy(fontSize = StudioTheme.typography.title.fontSize)),
        label = StudioTextDefaults.monoStyle())
}

@Composable
fun StudioMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    supporting: String? = null,
    style: StudioMetricStyle = StudioMetricDefaults.standardStyle(),
) {
    Column(modifier = modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.xs)) {
        StudioText(text = label, style = style.label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm), itemVerticalAlignment = Alignment.CenterVertically) {
            StudioText(text = value, style = style.value)
            unit?.let { StudioText(text = it, style = style.label) }
        }
        supporting?.let { StudioText(text = it) }
    }
}

@Immutable
data class StudioEventItemStyle(
    val timestamp: StudioTextStyle,
    val gap: Dp,
)
object StudioEventItemDefaults {
    @Composable fun standardStyle() = StudioEventItemStyle(timestamp = StudioTextDefaults.monoStyle(), gap = StudioTheme.spacing.sm)
}

@Composable
fun StudioEventItem(
    timestamp: String,
    name: String,
    category: String,
    modifier: Modifier = Modifier,
    severity: StudioSeverity = StudioSeverity.Neutral,
    expanded: Boolean = false,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    details: (@Composable () -> Unit)? = null,
    style: StudioEventItemStyle = StudioEventItemDefaults.standardStyle(),
) {
    Column(modifier = modifier.fillMaxWidth().padding(vertical = style.gap), verticalArrangement = Arrangement.spacedBy(space = style.gap)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(space = style.gap), verticalArrangement = Arrangement.spacedBy(space = style.gap),
            itemVerticalAlignment = Alignment.CenterVertically) {
            StudioText(text = timestamp, style = style.timestamp)
            StudioPlaybackStatus(label = category, style = StudioPlaybackStatusDefaults.style(severity = severity))
            StudioText(text = name, style = StudioTextDefaults.labelStyle())
            if (details != null && onExpandedChange != null) StudioButton(onClick = { onExpandedChange(!expanded) },
                style = StudioButtonDefaults.ghostStyle()) { StudioText(text = if (expanded) "Hide details" else "Show details") }
        }
        if (expanded) details?.invoke()
    }
}

@Immutable
data class StudioEventTimelineStyle(
    val maxHeight: Dp,
)
object StudioEventTimelineDefaults {
    @Composable fun standardStyle() = StudioEventTimelineStyle(maxHeight = 280.dp)
}

/** Supply events in display order. Keys keep item identity stable when events are inserted. */
@Composable
fun <T> StudioEventTimeline(
    events: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    style: StudioEventTimelineStyle = StudioEventTimelineDefaults.standardStyle(),
    event: @Composable (T) -> Unit,
) {
    LazyColumn(modifier = modifier.fillMaxWidth().heightIn(max = style.maxHeight)) {
        itemsIndexed(items = events, key = { _, item -> key(item) }) { index, item ->
            event(item)
            if (index < events.lastIndex) StudioDivider()
        }
    }
}

@Immutable
data class StudioPolicySelectorStyle(
    val surface: StudioSurfaceStyle,
    val accent: Color,
    val padding: Dp,
)
object StudioPolicySelectorDefaults {
    @Composable fun standardStyle() = StudioPolicySelectorStyle(surface = StudioSurfaceDefaults.standardStyle(),
        accent = StudioTheme.colors.primary, padding = StudioTheme.spacing.md)
}

/** Options can be identifiers or caller-owned models. Selection is owned by the caller. */
@Composable
fun <T> StudioPolicySelector(
    options: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    title: (T) -> String,
    description: (T) -> String,
    modifier: Modifier = Modifier,
    enabled: (T) -> Boolean = { true },
    style: StudioPolicySelectorStyle = StudioPolicySelectorDefaults.standardStyle(),
) {
    Column(modifier = modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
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
            }, border = if (available && (focused || checked)) BorderStroke(width = StudioTheme.borders.focus, color = style.accent) else style.surface.border)
            StudioSurface(modifier = Modifier.fillMaxWidth().selectable(selected = checked, interactionSource = source, indication = null, enabled = available, role = Role.RadioButton) { onSelect(option) }, style = surface) {
                Row(modifier = Modifier.padding(all = style.padding), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.md)) {
                    val ring = if (available && checked) style.accent else c.textSecondary
                    Box(modifier = Modifier.size(size = StudioTheme.dimensions.indicator).border(width = StudioTheme.borders.hairline, color = ring, shape = CircleShape),
                        contentAlignment = Alignment.Center) {
                        if (checked) Spacer(modifier = Modifier.size(size = StudioTheme.spacing.sm).background(color = ring, shape = CircleShape))
                    }
                    Column {
                        StudioText(text = title(option), style = StudioTextDefaults.labelStyle().copy(color = if (available) c.textPrimary else c.textSecondary))
                        StudioText(text = description(option), style = StudioTextDefaults.bodyStyle().copy(color = c.textSecondary))
                    }
                }
            }
        } }
    }
}
