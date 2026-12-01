package designsystem.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import designsystem.theme.*

@Immutable
data class StudioTextStyle(val type: TextStyle, val color: Color)

object StudioTextDefaults {
    @Composable fun bodyStyle() = StudioTextStyle(StudioTheme.typography.body, LocalInk.current.takeOrElsePrimary())
    @Composable fun labelStyle() = bodyStyle().copy(type = StudioTheme.typography.label)
    @Composable fun monoStyle() = StudioTextStyle(StudioTheme.typography.mono, StudioTheme.colors.textSecondary)
    @Composable private fun Color.takeOrElsePrimary() = if (this == Color.Unspecified) StudioTheme.colors.textPrimary else this
}

@Composable
fun StudioText(text: String, modifier: Modifier = Modifier, style: StudioTextStyle = StudioTextDefaults.bodyStyle(),
    maxLines: Int = Int.MAX_VALUE) {
    BasicText(text, modifier, style.type.copy(color = style.color), maxLines = maxLines,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

@Immutable
data class StudioSurfaceStyle(val fill: Color, val border: BorderStroke, val shape: Shape)

object StudioSurfaceDefaults {
    @Composable fun standardStyle() = StudioSurfaceStyle(StudioTheme.colors.surface,
        BorderStroke(StudioTheme.borders.hairline, StudioTheme.colors.outline), StudioTheme.shapes.panel)
    @Composable fun elevatedStyle() = standardStyle().copy(fill = StudioTheme.colors.surfaceElevated)
}

@Composable
fun StudioSurface(modifier: Modifier = Modifier, style: StudioSurfaceStyle = StudioSurfaceDefaults.standardStyle(),
    content: @Composable BoxScope.() -> Unit) {
    Box(modifier.clip(style.shape).background(style.fill).border(style.border, style.shape), content = content)
}

@Immutable
data class StudioDividerStyle(val color: Color, val thickness: Dp)

object StudioDividerDefaults {
    @Composable fun standardStyle() = StudioDividerStyle(StudioTheme.colors.outline, StudioTheme.borders.hairline)
}

@Composable
fun StudioDivider(modifier: Modifier = Modifier, style: StudioDividerStyle = StudioDividerDefaults.standardStyle()) {
    Spacer(modifier.fillMaxWidth().height(style.thickness).background(style.color))
}

@Immutable
data class StudioBadgeStyle(val fill: Color, val ink: Color, val shape: Shape)

object StudioBadgeDefaults {
    @Composable fun neutralStyle() = StudioBadgeStyle(StudioTheme.colors.surfaceElevated, StudioTheme.colors.textPrimary, StudioTheme.shapes.small)
    @Composable fun successStyle() = neutralStyle().copy(fill = StudioTheme.colors.success.copy(alpha = .12f), ink = StudioTheme.colors.success)
    @Composable fun warningStyle() = neutralStyle().copy(fill = StudioTheme.colors.warning.copy(alpha = .12f), ink = StudioTheme.colors.warning)
}

@Composable
fun StudioBadge(modifier: Modifier = Modifier, style: StudioBadgeStyle = StudioBadgeDefaults.neutralStyle(), content: @Composable () -> Unit) {
    Box(modifier.background(style.fill, style.shape).padding(horizontal = StudioTheme.spacing.sm, vertical = StudioTheme.spacing.xs)) {
        CompositionLocalProvider(LocalInk provides style.ink, content = content)
    }
}

@Immutable
data class StudioArtworkStyle(val shape: Shape, val scale: ContentScale)

object StudioArtworkDefaults {
    @Composable fun coverStyle() = StudioArtworkStyle(StudioTheme.shapes.panel, ContentScale.Crop)
}

@Composable
fun StudioArtwork(painter: Painter, contentDescription: String?, modifier: Modifier = Modifier,
    style: StudioArtworkStyle = StudioArtworkDefaults.coverStyle()) {
    Image(painter, contentDescription, modifier.clip(style.shape), contentScale = style.scale)
}
