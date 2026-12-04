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
    val surface: StudioSurfaceStyle,
    val artworkRatio: Float,
    val horizontal: Boolean,
    val thumbnailWidth: Dp,
    val padding: Dp,
    val disabledAlpha: Float = .6f,
)

object StudioMediaCardDefaults {
    @Composable fun landscapeStyle() = StudioMediaCardStyle(surface = StudioSurfaceDefaults.standardStyle(),
        artworkRatio = 16f / 9f, horizontal = false, thumbnailWidth = 96.dp, padding = StudioTheme.spacing.md)
    @Composable fun posterStyle() = landscapeStyle().copy(artworkRatio = 2f / 3f)
    @Composable fun coverStyle() = landscapeStyle().copy(artworkRatio = 1f)
    @Composable fun horizontalStyle() = coverStyle().copy(horizontal = true, padding = StudioTheme.spacing.sm)
}

@Composable
fun StudioMediaCard(
    artwork: @Composable () -> Unit,
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    metadata: (@Composable () -> Unit)? = null,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
    badges: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    progress: Float? = null,
    duration: String? = null,
    selected: Boolean? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    style: StudioMediaCardStyle = StudioMediaCardDefaults.landscapeStyle(),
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
        border = if (outline) BorderStroke(width = StudioTheme.borders.focus, color = colors.primary) else style.surface.border
    )
    val action = if (onClick == null) Modifier else Modifier.clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
    StudioSurface(modifier = modifier.alpha(alpha = if (enabled) 1f else style.disabledAlpha).clip(shape = surface.shape).then(other = action).semantics { if (selected != null) this.selected = selected }, style = surface) {
        val image: @Composable (Modifier) -> Unit = { bounds ->
            Box(modifier = bounds.aspectRatio(ratio = style.artworkRatio)) {
                Box(modifier = Modifier.matchParentSize(), propagateMinConstraints = true) { artwork() }
                overlay?.invoke(this)
                if (duration != null) StudioBadge(modifier = Modifier.align(alignment = Alignment.BottomEnd).padding(all = StudioTheme.spacing.sm)) {
                    StudioText(text = duration, style = StudioTextDefaults.monoStyle().copy(color = colors.textPrimary))
                }
                if (progress != null) StudioProgressBar(value = progress, modifier = Modifier.align(alignment = Alignment.BottomStart))
            }
        }
        val details: @Composable ColumnScope.() -> Unit = {
            badges?.invoke()
            title()
            metadata?.invoke()
        }
        val info: @Composable (Modifier) -> Unit = { bounds ->
            Row(modifier = bounds.padding(all = style.padding), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
                Column(modifier = Modifier.weight(weight = 1f), verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.xs), content = details)
                trailing?.invoke()
            }
        }
        if (style.horizontal) BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(all = StudioTheme.spacing.xs)) {
            val thumbnail = minOf(a = maxWidth / 3, b = style.thumbnailWidth)
            Row(verticalAlignment = Alignment.CenterVertically) {
                image(Modifier.width(width = thumbnail))
                info(Modifier.weight(weight = 1f))
            }
        } else Column { image(Modifier.fillMaxWidth()); info(Modifier.fillMaxWidth()) }
    }
}

@Immutable
data class StudioMediaListItemStyle(
    val card: StudioMediaCardStyle,
)

object StudioMediaListItemDefaults {
    @Composable fun compactStyle() = StudioMediaListItemStyle(card = StudioMediaCardDefaults.horizontalStyle()
        .copy(thumbnailWidth = StudioTheme.dimensions.control + StudioTheme.spacing.md))
}

@Composable
fun StudioMediaListItem(
    artwork: @Composable () -> Unit,
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    metadata: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    progress: Float? = null,
    selected: Boolean? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    style: StudioMediaListItemStyle = StudioMediaListItemDefaults.compactStyle(),
) {
    StudioMediaCard(artwork = artwork, title = title, modifier = modifier, metadata = metadata, trailing = trailing, progress = progress,
        selected = selected, onClick = onClick, enabled = enabled, style = style.card.copy(horizontal = true))
}

@Immutable
data class StudioFeaturedMediaStyle(
    val minimumHeight: Dp,
    val contentWidth: Dp,
    val scrim: Color,
    val padding: Dp,
    val compactArtworkRatio: Float? = null,
)

object StudioFeaturedMediaDefaults {
    @Composable fun cinematicStyle() = StudioFeaturedMediaStyle(minimumHeight = 300.dp, contentWidth = 440.dp,
        scrim = StudioTheme.colors.background.copy(alpha = .92f), padding = StudioTheme.spacing.lg)
}

@Composable
fun StudioFeaturedMedia(
    artwork: @Composable () -> Unit,
    title: @Composable () -> Unit,
    description: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    metadata: (@Composable () -> Unit)? = null,
    primaryAction: (@Composable () -> Unit)? = null,
    secondaryAction: (@Composable () -> Unit)? = null,
    style: StudioFeaturedMediaStyle = StudioFeaturedMediaDefaults.cinematicStyle(),
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth().clip(shape = StudioTheme.shapes.panel)) {
        val availableWidth = maxWidth
        val compact = availableWidth <= style.contentWidth
        Box(modifier = Modifier.fillMaxWidth().heightIn(min = style.minimumHeight), contentAlignment = Alignment.BottomStart) {
            if (!compact || style.compactArtworkRatio == null) Box(modifier = Modifier.matchParentSize(), propagateMinConstraints = true) { artwork() }
            val clear = style.scrim.copy(alpha = 0f)
            if (!compact) {
                val edge = (style.contentWidth / availableWidth).coerceIn(minimumValue = 0f, maximumValue = 1f)
                Box(modifier = Modifier.matchParentSize().background(brush = Brush.horizontalGradient(
                    0f to style.scrim, edge to style.scrim, 1f to clear)))
            }
            Column(modifier = Modifier.widthIn(max = style.contentWidth)) {
                if (compact && style.compactArtworkRatio != null) Box(modifier = Modifier.fillMaxWidth().aspectRatio(ratio = style.compactArtworkRatio)) {
                    Box(modifier = Modifier.matchParentSize(), propagateMinConstraints = true) { artwork() }
                    Spacer(modifier = Modifier.align(alignment = Alignment.BottomCenter).fillMaxWidth().height(height = style.padding)
                        .background(brush = Brush.verticalGradient(colors = listOf(clear, style.scrim))))
                } else if (compact) Spacer(modifier = Modifier.fillMaxWidth().height(height = style.minimumHeight / 3)
                    .background(brush = Brush.verticalGradient(colors = listOf(clear, style.scrim))))
                val backing = if (compact) Modifier.background(color = style.scrim) else Modifier
                Column(modifier = Modifier.then(other = backing).padding(all = style.padding), verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
                    metadata?.invoke()
                    title()
                    description()
                    if (primaryAction != null || secondaryAction != null) FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
                        primaryAction?.invoke()
                        secondaryAction?.invoke()
                    }
                }
            }
        }
    }
}

@Immutable
data class StudioMediaSectionStyle(
    val gap: Dp,
)

object StudioMediaSectionDefaults {
    @Composable fun standardStyle() = StudioMediaSectionStyle(gap = StudioTheme.spacing.md)
}

@Composable
fun StudioMediaSection(
    header: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    supporting: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    style: StudioMediaSectionStyle = StudioMediaSectionDefaults.standardStyle(),
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(space = style.gap)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = style.gap)) {
            Column(modifier = Modifier.weight(weight = 1f), verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.xs)) {
                Box(modifier = Modifier.semantics { heading() }) { header() }
                supporting?.invoke()
            }
            trailing?.invoke()
        }
        content()
    }
}
