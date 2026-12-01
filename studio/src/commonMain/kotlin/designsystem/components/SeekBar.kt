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
data class StudioSeekBarStyle(val active: Color, val track: Color, val thumb: Color, val thickness: Dp, val diameter: Dp,
    val buffered: Color = thumb)

object StudioSeekBarDefaults {
    @Composable fun standardStyle() = with(StudioTheme) {
        StudioSeekBarStyle(colors.primary, colors.outline, colors.primaryHighlight, dimensions.track, dimensions.thumb, colors.textSecondary)
    }
}

internal fun seekFraction(x: Float, width: Int, radius: Float, rtl: Boolean): Float {
    val span = width - 2 * radius
    val position = if (span > 0) fraction((x - radius) / span) else 0f
    return if (rtl) 1f - position else position
}

@Composable
fun StudioSeekBar(value: Float, onValueChange: (Float) -> Unit, description: String,
    modifier: Modifier = Modifier, enabled: Boolean = true, style: StudioSeekBarStyle = StudioSeekBarDefaults.standardStyle(),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    bufferedValue: Float? = null, onValueChangeStarted: () -> Unit = {},
    onValueChangeFinished: (Float) -> Unit = {}, keyboardStep: Float = .01f) {
    val progress = fraction(value)
    val callback by rememberUpdatedState(onValueChange)
    val startChange by rememberUpdatedState(onValueChangeStarted)
    val finishChange by rememberUpdatedState(onValueChangeFinished)
    fun changeOnce(next: Float) {
        startChange()
        callback(next)
        finishChange(next)
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val radius = with(LocalDensity.current) { style.diameter.toPx() / 2 }
    var width by remember { mutableIntStateOf(0) }
    var dragX by remember { mutableFloatStateOf(0f) }
    val drag = rememberDraggableState { delta ->
        dragX = (dragX + delta).coerceIn(0f, width.toFloat())
        callback(seekFraction(dragX, width, radius, rtl))
    }
    val dragged by interactionSource.collectIsDraggedAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val state = controlState(enabled, dragged || pressed, focused, hovered, false)
    val active by animateColorAsState(when (state) {
        ControlState.Disabled -> StudioTheme.colors.textSecondary
        ControlState.Pressed -> StudioTheme.colors.primaryPressed
        ControlState.Hovered, ControlState.Focused -> StudioTheme.colors.primaryHighlight
        else -> style.active
    }, tween(StudioTheme.motion.feedbackMillis))
    val focus = if (enabled && focused) Modifier.border(StudioTheme.borders.focus, StudioTheme.colors.primary, StudioTheme.shapes.small) else Modifier
    val tap = if (enabled) Modifier.pointerInput(rtl, radius, interactionSource) {
        detectTapGestures(onPress = { position ->
            val press = PressInteraction.Press(position)
            interactionSource.emit(press)
            var released = false
            try { released = tryAwaitRelease() } finally {
                interactionSource.tryEmit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
            }
        }, onTap = { changeOnce(seekFraction(it.x, size.width, radius, rtl)) })
    } else Modifier
    Canvas(modifier.fillMaxWidth().height(StudioTheme.dimensions.control).then(focus)
        .onSizeChanged { width = it.width }
        .semantics {
            contentDescription = description
            progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
            if (enabled) setProgress {
                val next = fraction(it)
                if (next != progress) changeOnce(next)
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
            changeOnce(fraction(next))
            true
        }
        .hoverable(interactionSource, enabled).focusable(enabled, interactionSource)
        .then(tap).draggable(drag, Orientation.Horizontal, enabled, interactionSource,
            onDragStarted = { dragX = it.x; startChange() },
            onDragStopped = { finishChange(seekFraction(dragX, width, radius, rtl)) })) {
        val r = radius.coerceAtMost(size.width / 2)
        val x = r + (size.width - 2 * r) * if (rtl) 1f - progress else progress
        val start = Offset(if (rtl) size.width - r else r, center.y)
        val end = Offset(if (rtl) r else size.width - r, center.y)
        drawLine(style.track, start, end, style.thickness.toPx(), StrokeCap.Round)
        bufferedValue?.let {
            val bufferedX = start.x + (end.x - start.x) * fraction(it)
            drawLine(style.buffered, start, Offset(bufferedX, center.y), style.thickness.toPx(), StrokeCap.Round)
        }
        drawLine(active, start, Offset(x, center.y), style.thickness.toPx(), StrokeCap.Round)
        drawCircle(if (enabled) style.thumb else active, r, Offset(x, center.y))
    }
}
