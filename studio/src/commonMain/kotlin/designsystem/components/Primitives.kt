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
data class StudioTextStyle(
    val type: TextStyle,
    val color: Color,
)

object StudioTextDefaults {
    @Composable fun bodyStyle() = StudioTextStyle(type = StudioTheme.typography.body, color = LocalInk.current.takeOrElsePrimary())
    @Composable fun labelStyle() = bodyStyle().copy(type = StudioTheme.typography.label)
    @Composable fun monoStyle() = StudioTextStyle(type = StudioTheme.typography.mono, color = StudioTheme.colors.textSecondary)
    @Composable private fun Color.takeOrElsePrimary() = if (this == Color.Unspecified) StudioTheme.colors.textPrimary else this
}

@Composable
fun StudioText(
    text: String,
    modifier: Modifier = Modifier,
    style: StudioTextStyle = StudioTextDefaults.bodyStyle(),
    maxLines: Int = Int.MAX_VALUE,
) {
    BasicText(text = text, modifier = modifier, style = style.type.copy(color = style.color), maxLines = maxLines,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

@Immutable
data class StudioSurfaceStyle(
    val fill: Color,
    val border: BorderStroke,
    val shape: Shape,
)

object StudioSurfaceDefaults {
    @Composable fun standardStyle() = StudioSurfaceStyle(fill = StudioTheme.colors.surface,
        border = BorderStroke(width = StudioTheme.borders.hairline, color = StudioTheme.colors.outline), shape = StudioTheme.shapes.panel)
    @Composable fun elevatedStyle() = standardStyle().copy(fill = StudioTheme.colors.surfaceElevated)
}

@Composable
fun StudioSurface(
    modifier: Modifier = Modifier,
    style: StudioSurfaceStyle = StudioSurfaceDefaults.standardStyle(),
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = modifier.clip(shape = style.shape).background(color = style.fill).border(border = style.border, shape = style.shape), content = content)
}

@Immutable
data class StudioDividerStyle(
    val color: Color,
    val thickness: Dp,
)

object StudioDividerDefaults {
    @Composable fun standardStyle() = StudioDividerStyle(color = StudioTheme.colors.outline, thickness = StudioTheme.borders.hairline)
}

@Composable
fun StudioDivider(
    modifier: Modifier = Modifier,
    style: StudioDividerStyle = StudioDividerDefaults.standardStyle(),
) {
    Spacer(modifier = modifier.fillMaxWidth().height(height = style.thickness).background(color = style.color))
}

@Immutable
data class StudioBadgeStyle(
    val fill: Color,
    val ink: Color,
    val shape: Shape,
)

object StudioBadgeDefaults {
    @Composable fun neutralStyle() = StudioBadgeStyle(fill = StudioTheme.colors.surfaceElevated, ink = StudioTheme.colors.textPrimary, shape = StudioTheme.shapes.small)
    @Composable fun successStyle() = neutralStyle().copy(fill = StudioTheme.colors.success.copy(alpha = .12f), ink = StudioTheme.colors.success)
    @Composable fun warningStyle() = neutralStyle().copy(fill = StudioTheme.colors.warning.copy(alpha = .12f), ink = StudioTheme.colors.warning)
}

@Composable
fun StudioBadge(
    modifier: Modifier = Modifier,
    style: StudioBadgeStyle = StudioBadgeDefaults.neutralStyle(),
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier.background(color = style.fill, shape = style.shape).padding(horizontal = StudioTheme.spacing.sm, vertical = StudioTheme.spacing.xs)) {
        CompositionLocalProvider(value = LocalInk provides style.ink, content = content)
    }
}

@Immutable
data class StudioArtworkStyle(
    val shape: Shape,
    val scale: ContentScale,
)

object StudioArtworkDefaults {
    @Composable fun coverStyle() = StudioArtworkStyle(shape = StudioTheme.shapes.panel, scale = ContentScale.Crop)
}

@Composable
fun StudioArtwork(
    painter: Painter,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    style: StudioArtworkStyle = StudioArtworkDefaults.coverStyle(),
) {
    Image(painter = painter, contentDescription = contentDescription, modifier = modifier.clip(shape = style.shape), contentScale = style.scale)
}
