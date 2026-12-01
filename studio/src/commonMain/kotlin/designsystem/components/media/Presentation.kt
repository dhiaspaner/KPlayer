package designsystem.components.media

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import designsystem.components.*
import designsystem.theme.StudioTheme

@Immutable
data class StudioMediaCardStyle(
    val surface: StudioSurfaceStyle, val artworkRatio: Float, val horizontal: Boolean,
    val thumbnailWidth: Dp, val padding: Dp, val disabledAlpha: Float = .6f
)

object StudioMediaCardDefaults {
    @Composable fun landscapeStyle() = StudioMediaCardStyle(StudioSurfaceDefaults.standardStyle(),
        16f / 9f, false, 96.dp, StudioTheme.spacing.md)
    @Composable fun posterStyle() = landscapeStyle().copy(artworkRatio = 2f / 3f)
    @Composable fun coverStyle() = landscapeStyle().copy(artworkRatio = 1f)
    @Composable fun horizontalStyle() = coverStyle().copy(horizontal = true, padding = StudioTheme.spacing.sm)
}

@Composable
fun StudioMediaCard(
    artwork: @Composable () -> Unit, title: @Composable () -> Unit,
    modifier: Modifier = Modifier, metadata: (@Composable () -> Unit)? = null,
    overlay: (@Composable BoxScope.() -> Unit)? = null, badges: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null, progress: Float? = null, duration: String? = null,
    selected: Boolean? = null, onClick: (() -> Unit)? = null, enabled: Boolean = true,
    style: StudioMediaCardStyle = StudioMediaCardDefaults.landscapeStyle()
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val colors = StudioTheme.colors
    val outline = selected == true || (focused && enabled)
    val surface = style.surface.copy(
        fill = when {
            !enabled -> style.surface.fill
            pressed -> colors.outline
            hovered || focused -> colors.surfaceElevated
            else -> style.surface.fill
        },
        border = if (outline) BorderStroke(StudioTheme.borders.focus, colors.primary) else style.surface.border
    )
    val action = if (onClick == null) Modifier else Modifier.clickable(source, null, enabled, role = Role.Button, onClick = onClick)
    StudioSurface(modifier.alpha(if (enabled) 1f else style.disabledAlpha).clip(surface.shape).then(action).semantics { if (selected != null) this.selected = selected }, surface) {
        val image: @Composable (Modifier) -> Unit = { bounds ->
            Box(bounds.aspectRatio(style.artworkRatio)) {
                Box(Modifier.matchParentSize(), propagateMinConstraints = true) { artwork() }
                overlay?.invoke(this)
                if (duration != null) StudioBadge(Modifier.align(Alignment.BottomEnd).padding(StudioTheme.spacing.sm)) {
                    StudioText(duration, style = StudioTextDefaults.monoStyle().copy(color = colors.textPrimary))
                }
                if (progress != null) StudioProgressBar(progress, Modifier.align(Alignment.BottomStart))
            }
        }
        val details: @Composable ColumnScope.() -> Unit = {
            badges?.invoke()
            title()
            metadata?.invoke()
        }
        val info: @Composable (Modifier) -> Unit = { bounds ->
            Row(bounds.padding(style.padding), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.xs), content = details)
                trailing?.invoke()
            }
        }
        if (style.horizontal) BoxWithConstraints(Modifier.fillMaxWidth().padding(StudioTheme.spacing.xs)) {
            val thumbnail = minOf(maxWidth / 3, style.thumbnailWidth)
            Row(verticalAlignment = Alignment.CenterVertically) {
                image(Modifier.width(thumbnail))
                info(Modifier.weight(1f))
            }
        } else Column { image(Modifier.fillMaxWidth()); info(Modifier.fillMaxWidth()) }
    }
}

@Immutable
data class StudioMediaListItemStyle(val card: StudioMediaCardStyle)

object StudioMediaListItemDefaults {
    @Composable fun compactStyle() = StudioMediaListItemStyle(StudioMediaCardDefaults.horizontalStyle()
        .copy(thumbnailWidth = StudioTheme.dimensions.control + StudioTheme.spacing.md))
}

@Composable
fun StudioMediaListItem(artwork: @Composable () -> Unit, title: @Composable () -> Unit, modifier: Modifier = Modifier,
    metadata: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
    progress: Float? = null, selected: Boolean? = null, onClick: (() -> Unit)? = null, enabled: Boolean = true,
    style: StudioMediaListItemStyle = StudioMediaListItemDefaults.compactStyle()) {
    StudioMediaCard(artwork, title, modifier, metadata = metadata, trailing = trailing, progress = progress,
        selected = selected, onClick = onClick, enabled = enabled, style = style.card.copy(horizontal = true))
}

@Immutable
data class StudioFeaturedMediaStyle(val minimumHeight: Dp, val contentWidth: Dp, val scrim: Color, val padding: Dp,
    val compactArtworkRatio: Float? = null)

object StudioFeaturedMediaDefaults {
    @Composable fun cinematicStyle() = StudioFeaturedMediaStyle(300.dp, 440.dp,
        StudioTheme.colors.background.copy(alpha = .92f), StudioTheme.spacing.lg)
}

@Composable
fun StudioFeaturedMedia(artwork: @Composable () -> Unit, title: @Composable () -> Unit, description: @Composable () -> Unit,
    modifier: Modifier = Modifier, metadata: (@Composable () -> Unit)? = null, primaryAction: (@Composable () -> Unit)? = null,
    secondaryAction: (@Composable () -> Unit)? = null, style: StudioFeaturedMediaStyle = StudioFeaturedMediaDefaults.cinematicStyle()) {
    BoxWithConstraints(modifier.fillMaxWidth().clip(StudioTheme.shapes.panel)) {
        val availableWidth = maxWidth
        val compact = availableWidth <= style.contentWidth
        Box(Modifier.fillMaxWidth().heightIn(min = style.minimumHeight), contentAlignment = Alignment.BottomStart) {
            if (!compact || style.compactArtworkRatio == null) Box(Modifier.matchParentSize(), propagateMinConstraints = true) { artwork() }
            val clear = style.scrim.copy(alpha = 0f)
            if (!compact) {
                val edge = (style.contentWidth / availableWidth).coerceIn(0f, 1f)
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                    0f to style.scrim, edge to style.scrim, 1f to clear)))
            }
            Column(Modifier.widthIn(max = style.contentWidth)) {
                if (compact && style.compactArtworkRatio != null) Box(Modifier.fillMaxWidth().aspectRatio(style.compactArtworkRatio)) {
                    Box(Modifier.matchParentSize(), propagateMinConstraints = true) { artwork() }
                    Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(style.padding)
                        .background(Brush.verticalGradient(listOf(clear, style.scrim))))
                } else if (compact) Spacer(Modifier.fillMaxWidth().height(style.minimumHeight / 3)
                    .background(Brush.verticalGradient(listOf(clear, style.scrim))))
                val backing = if (compact) Modifier.background(style.scrim) else Modifier
                Column(Modifier.then(backing).padding(style.padding), verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) {
                    metadata?.invoke()
                    title()
                    description()
                    if (primaryAction != null || secondaryAction != null) FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) {
                        primaryAction?.invoke()
                        secondaryAction?.invoke()
                    }
                }
            }
        }
    }
}

@Immutable
data class StudioMediaSectionStyle(val gap: Dp)

object StudioMediaSectionDefaults {
    @Composable fun standardStyle() = StudioMediaSectionStyle(StudioTheme.spacing.md)
}

@Composable
fun StudioMediaSection(header: @Composable () -> Unit, modifier: Modifier = Modifier,
    supporting: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
    style: StudioMediaSectionStyle = StudioMediaSectionDefaults.standardStyle(), content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(style.gap)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(style.gap)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.xs)) {
                Box(Modifier.semantics { heading() }) { header() }
                supporting?.invoke()
            }
            trailing?.invoke()
        }
        content()
    }
}
