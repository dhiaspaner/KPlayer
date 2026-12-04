package designsystem.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import designsystem.theme.*

@Immutable
data class StudioSeekBarStyle(
    val active: Color,
    val track: Color,
    val thumb: Color,
    val thickness: Dp,
    val diameter: Dp,
    val buffered: Color = thumb,
)

object StudioSeekBarDefaults {
    @Composable fun standardStyle() = with(receiver = StudioTheme) {
        StudioSeekBarStyle(active = colors.primary, track = colors.outline, thumb = colors.primaryHighlight, thickness = dimensions.track, diameter = dimensions.thumb, buffered = colors.textSecondary)
    }
}

internal fun seekFraction(
    x: Float,
    width: Int,
    radius: Float,
    rtl: Boolean,
): Float {
    val span = width - 2 * radius
    val position = if (span > 0) fraction(value = (x - radius) / span) else 0f
    return if (rtl) 1f - position else position
}

@Composable
fun StudioSeekBar(
    value: Float,
    onValueChange: (Float) -> Unit,
    description: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: StudioSeekBarStyle = StudioSeekBarDefaults.standardStyle(),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    bufferedValue: Float? = null,
    onValueChangeStarted: () -> Unit = {},
    onValueChangeFinished: (Float) -> Unit = {},
    keyboardStep: Float = .01f,
) {
    val progress = fraction(value = value)
    val callback by rememberUpdatedState(newValue = onValueChange)
    val startChange by rememberUpdatedState(newValue = onValueChangeStarted)
    val finishChange by rememberUpdatedState(newValue = onValueChangeFinished)
    fun changeOnce(
        next: Float,
    ) {
        startChange()
        callback(next)
        finishChange(next)
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val radius = with(receiver = LocalDensity.current) { style.diameter.toPx() / 2 }
    var width by remember { mutableIntStateOf(value = 0) }
    var dragX by remember { mutableFloatStateOf(value = 0f) }
    val drag = rememberDraggableState { delta ->
        dragX = (dragX + delta).coerceIn(minimumValue = 0f, maximumValue = width.toFloat())
        callback(seekFraction(x = dragX, width = width, radius = radius, rtl = rtl))
    }
    val dragged by interactionSource.collectIsDraggedAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val state = controlState(enabled = enabled, pressed = dragged || pressed, focused = focused, hovered = hovered, selected = false)
    val active by animateColorAsState(targetValue = when (state) {
        ControlState.Disabled -> StudioTheme.colors.textSecondary
        ControlState.Pressed -> StudioTheme.colors.primaryPressed
        ControlState.Hovered, ControlState.Focused -> StudioTheme.colors.primaryHighlight
        else -> style.active
    }, animationSpec = tween(durationMillis = StudioTheme.motion.feedbackMillis))
    val focus = if (enabled && focused) Modifier.border(width = StudioTheme.borders.focus, color = StudioTheme.colors.primary, shape = StudioTheme.shapes.small) else Modifier
    val tap = if (enabled) Modifier.pointerInput(rtl, radius, interactionSource) {
        detectTapGestures(onPress = { position ->
            val press = PressInteraction.Press(pressPosition = position)
            interactionSource.emit(interaction = press)
            var released = false
            try { released = tryAwaitRelease() } finally {
                interactionSource.tryEmit(interaction = if (released) PressInteraction.Release(press = press) else PressInteraction.Cancel(press = press))
            }
        }, onTap = { changeOnce(next = seekFraction(x = it.x, width = size.width, radius = radius, rtl = rtl)) })
    } else Modifier
    Canvas(modifier = modifier.fillMaxWidth().height(height = StudioTheme.dimensions.control).then(other = focus)
        .onSizeChanged { width = it.width }
        .semantics {
            contentDescription = description
            progressBarRangeInfo = ProgressBarRangeInfo(current = progress, range = 0f..1f)
            if (enabled) setProgress {
                val next = fraction(value = it)
                if (next != progress) changeOnce(next = next)
                next != progress
            } else disabled()
        }
        .onKeyEvent {
            if (!enabled || it.type != KeyEventType.KeyDown) return@onKeyEvent false
            val next = when (it.key) {
                Key.DirectionLeft -> progress + if (rtl) keyboardStep else -keyboardStep
                Key.DirectionRight -> progress + if (rtl) -keyboardStep else keyboardStep
                Key.DirectionDown -> progress - keyboardStep
                Key.DirectionUp -> progress + keyboardStep
                Key.MoveHome -> 0f
                Key.MoveEnd -> 1f
                else -> return@onKeyEvent false
            }
            changeOnce(next = fraction(value = next))
            true
        }
        .hoverable(interactionSource = interactionSource, enabled = enabled).focusable(enabled = enabled, interactionSource = interactionSource)
        .then(other = tap).draggable(state = drag, orientation = Orientation.Horizontal, enabled = enabled, interactionSource = interactionSource,
            onDragStarted = { dragX = it.x; startChange() },
            onDragStopped = { finishChange(seekFraction(x = dragX, width = width, radius = radius, rtl = rtl)) })) {
        val r = radius.coerceAtMost(maximumValue = size.width / 2)
        val x = r + (size.width - 2 * r) * if (rtl) 1f - progress else progress
        val start = Offset(x = if (rtl) size.width - r else r, y = center.y)
        val end = Offset(x = if (rtl) r else size.width - r, y = center.y)
        drawLine(color = style.track, start = start, end = end, strokeWidth = style.thickness.toPx(), cap = StrokeCap.Round)
        bufferedValue?.let {
            val bufferedX = start.x + (end.x - start.x) * fraction(value = it)
            drawLine(color = style.buffered, start = start, end = Offset(x = bufferedX, y = center.y), strokeWidth = style.thickness.toPx(), cap = StrokeCap.Round)
        }
        drawLine(color = active, start = start, end = Offset(x = x, y = center.y), strokeWidth = style.thickness.toPx(), cap = StrokeCap.Round)
        drawCircle(color = if (enabled) style.thumb else active, radius = r, center = Offset(x = x, y = center.y))
    }
}
