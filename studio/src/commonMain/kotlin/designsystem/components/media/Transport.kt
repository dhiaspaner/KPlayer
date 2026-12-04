package designsystem.components.media

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import designsystem.components.*
import designsystem.theme.StudioTheme

// Filled silhouettes use one viewport so the glyph size and button hit area scale independently.
internal enum class MediaGlyph(
    val path: String,
) {
    Play(path = "M6 3 L21 12 L6 21 Z"),
    Pause(path = "M5 4 H10 V20 H5 Z M14 4 H19 V20 H14 Z"),
    Previous(path = "M4 5 H7 V19 H4 Z M20 5 L8 12 L20 19 Z"),
    Next(path = "M17 5 H20 V19 H17 Z M4 5 L16 12 L4 19 Z"),
    Forward(path = "M2 5 L12 12 L2 19 Z M12 5 L22 12 L12 19 Z"),
    Backward(path = "M12 5 L2 12 L12 19 Z M22 5 L12 12 L22 19 Z"),
    Replay(path = "M5 3 V7 A9 9 0 1 1 3 15 L6 14 A6 6 0 1 0 8 8 L12 8 V11 H2 V3 Z"),
    Fullscreen(path = "M3 3 H10 V6 H6 V10 H3 Z M14 3 H21 V10 H18 V6 H14 Z M3 14 H6 V18 H10 V21 H3 Z M18 14 H21 V21 H14 V18 H18 Z"),
    Restore(path = "M7 2 H10 V10 H2 V7 H7 Z M14 2 H17 V7 H22 V10 H14 Z M2 14 H10 V22 H7 V17 H2 Z M14 14 H22 V17 H17 V22 H14 Z"),
    Options(path = "M2 10 H6 V14 H2 Z M10 10 H14 V14 H10 Z M18 10 H22 V14 H18 Z"),
    Close(path = "M5 3 L12 10 L19 3 L21 5 L14 12 L21 19 L19 21 L12 14 L5 21 L3 19 L10 12 L3 5 Z")
}

@Composable
internal fun GlyphButton(
    glyph: MediaGlyph,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    style: StudioIconButtonStyle,
    caption: String? = null,
) {
    StudioIconButton(description = label, onClick = onClick, modifier = modifier, enabled = enabled, style = style) {
        val ink = StudioTextDefaults.labelStyle().color
        val path = remember(key1 = glyph) { PathParser().parsePathString(pathData = glyph.path).toPath() }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
            Canvas(modifier = Modifier.size(size = StudioTheme.dimensions.indicator)) {
                scale(scale = size.minDimension / 24f, pivot = Offset.Zero) { drawPath(path = path, color = ink) }
            }
            caption?.let { StudioText(text = it, style = StudioTextDefaults.labelStyle()) }
        }
    }
}

enum class StudioDirection { Backward, Forward }

object StudioPlayPauseButtonDefaults {
    @Composable fun primaryStyle() = StudioIconButtonDefaults.standardStyle().copy(
        button = StudioButtonDefaults.primaryStyle().copy(horizontalPadding = StudioTheme.spacing.xs))
}

@Composable
fun StudioPlayPauseButton(
    playing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: StudioIconButtonStyle = StudioPlayPauseButtonDefaults.primaryStyle(),
    showLabel: Boolean = false,
) =
    GlyphButton(glyph = if (playing) MediaGlyph.Pause else MediaGlyph.Play, label = if (playing) "Pause" else "Play", onClick = onClick, modifier = modifier, enabled = enabled, style = style,
        caption = if (showLabel) (if (playing) "Pause" else "Play") else null)

@Composable
fun StudioSkipButton(
    direction: StudioDirection,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: StudioIconButtonStyle = StudioIconButtonDefaults.standardStyle(),
) =
    GlyphButton(glyph = if (direction == StudioDirection.Forward) MediaGlyph.Next else MediaGlyph.Previous,
        label = if (direction == StudioDirection.Forward) "Next item" else "Previous item", onClick = onClick, modifier = modifier, enabled = enabled, style = style)

@Composable
fun StudioSeekButton(
    direction: StudioDirection,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: StudioIconButtonStyle = StudioIconButtonDefaults.standardStyle(),
    caption: String? = null,
) =
    GlyphButton(glyph = if (direction == StudioDirection.Forward) MediaGlyph.Forward else MediaGlyph.Backward, label = label, onClick = onClick, modifier = modifier, enabled = enabled, style = style, caption = caption)

@Composable
fun StudioReplayButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: StudioIconButtonStyle = StudioIconButtonDefaults.standardStyle(),
) =
    GlyphButton(glyph = MediaGlyph.Replay, label = "Replay", onClick = onClick, modifier = modifier, enabled = enabled, style = style)

@Composable
fun StudioFullscreenButton(
    fullscreen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: StudioIconButtonStyle = StudioIconButtonDefaults.standardStyle(),
) =
    GlyphButton(glyph = if (fullscreen) MediaGlyph.Restore else MediaGlyph.Fullscreen,
        label = if (fullscreen) "Exit fullscreen" else "Enter fullscreen", onClick = onClick, modifier = modifier, enabled = enabled, style = style)

@Composable
fun StudioPlaybackOptionsButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: StudioIconButtonStyle = StudioIconButtonDefaults.standardStyle(),
) =
    GlyphButton(glyph = MediaGlyph.Options, label = "Playback options", onClick = onClick, modifier = modifier, enabled = enabled, style = style)

@Immutable
data class StudioVolumeControlStyle(
    val bar: StudioSeekBarStyle,
    val width: Dp,
)
object StudioVolumeControlDefaults {
    @Composable fun standardStyle() = StudioVolumeControlStyle(bar = StudioSeekBarDefaults.standardStyle(), width = StudioTheme.dimensions.control * 4)
}

@Composable
fun StudioVolumeControl(
    value: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: StudioVolumeControlStyle = StudioVolumeControlDefaults.standardStyle(),
) {
    Column(modifier = modifier.widthIn(max = style.width)) {
        StudioText(text = "Volume", style = StudioTextDefaults.labelStyle())
        StudioSeekBar(value = value, onValueChange = onChange, description = "Volume", enabled = enabled, style = style.bar)
    }
}

@Immutable
data class StudioPlaybackSpeedSelectorStyle(
    val button: StudioButtonStyle,
    val gap: Dp,
)
object StudioPlaybackSpeedSelectorDefaults {
    @Composable fun standardStyle() = StudioPlaybackSpeedSelectorStyle(button = StudioButtonDefaults.secondaryStyle(), gap = StudioTheme.spacing.xs)
}

@Composable
fun StudioPlaybackSpeedSelector(
    value: Float,
    options: List<Float>,
    onSelect: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: StudioPlaybackSpeedSelectorStyle = StudioPlaybackSpeedSelectorDefaults.standardStyle(),
) {
    FlowRow(modifier = modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(space = style.gap),
        verticalArrangement = Arrangement.spacedBy(space = style.gap)) {
        options.forEach { speed ->
            StudioButton(onClick = { onSelect(speed) }, enabled = enabled, selected = value == speed, style = style.button) {
                StudioText(text = speed.toString().removeSuffix(suffix = ".0") + "×")
            }
        }
    }
}
