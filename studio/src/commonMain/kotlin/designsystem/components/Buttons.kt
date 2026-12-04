package designsystem.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import designsystem.theme.*

internal enum class ControlState { Disabled, Pressed, Focused, Hovered, Selected, Rest }

// A focused control keeps its independent outline even during a press.
internal fun controlState(
    enabled: Boolean,
    pressed: Boolean,
    focused: Boolean,
    hovered: Boolean,
    selected: Boolean,
) =
    when {
        !enabled -> ControlState.Disabled
        pressed -> ControlState.Pressed
        focused -> ControlState.Focused
        hovered -> ControlState.Hovered
        selected -> ControlState.Selected
        else -> ControlState.Rest
    }

@Immutable
data class StudioButtonStyle(
    val fill: Color,
    val ink: Color,
    val border: Color,
    val pressedFill: Color,
    val hoverFill: Color,
    val shape: Shape,
    val horizontalPadding: Dp,
)

object StudioButtonDefaults {
    @Composable
    fun primaryStyle() = with(receiver = StudioTheme.colors) {
        StudioButtonStyle(
            fill = primary, ink = onPrimary, border = Color.Transparent, pressedFill = primaryPressed, hoverFill = primaryHighlight,
            shape = StudioTheme.shapes.small, horizontalPadding = StudioTheme.spacing.md
        )
    }

    @Composable
    fun secondaryStyle() = with(receiver = StudioTheme.colors) {
        primaryStyle().copy(
            fill = surfaceElevated,
            ink = textPrimary,
            border = outline,
            pressedFill = background,
            hoverFill = outline
        )
    }

    @Composable
    fun ghostStyle() = secondaryStyle().copy(fill = Color.Transparent, border = Color.Transparent)
    @Composable
    fun destructiveStyle() = ghostStyle().copy(
        ink = StudioTheme.colors.error,
        pressedFill = StudioTheme.colors.error.copy(alpha = .22f),
        hoverFill = StudioTheme.colors.error.copy(alpha = .12f)
    )
}

@Composable
fun StudioButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean? = null,
    style: StudioButtonStyle = StudioButtonDefaults.primaryStyle(),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    content: @Composable RowScope.() -> Unit,
) {
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val state = controlState(enabled = enabled, pressed = pressed, focused = focused, hovered = hovered, selected = selected == true)
    val colors = StudioTheme.colors
    val fill by animateColorAsState(
        targetValue = when (state) {
            ControlState.Disabled -> colors.surfaceElevated
            ControlState.Pressed -> style.pressedFill
            ControlState.Focused, ControlState.Hovered -> style.hoverFill
            ControlState.Selected -> colors.primary
            ControlState.Rest -> style.fill
        }, animationSpec = tween(durationMillis = StudioTheme.motion.feedbackMillis)
    )
    val ink = when (state) {
        ControlState.Disabled -> colors.textSecondary
        ControlState.Selected -> colors.onPrimary
        else -> style.ink
    }
    val action = if (selected == null) Modifier.clickable(
        interactionSource = interactionSource,
        indication = null,
        enabled = enabled,
        role = Role.Button,
        onClick = onClick
    )
    else Modifier.selectable(selected = selected, interactionSource = interactionSource, indication = null, enabled = enabled, role = Role.Tab, onClick = onClick)
    val outlined = enabled && (focused || selected == true)
    Row(
        modifier = modifier
            .clip(shape = style.shape).background(color = fill)
            .border(
                width = if (outlined) StudioTheme.borders.focus else StudioTheme.borders.hairline,
                color = if (outlined) colors.primary else style.border, shape = style.shape
            )
            .then(other = action).defaultMinSize(minHeight = StudioTheme.dimensions.control)
            .padding(horizontal = style.horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm, alignment = Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(value = LocalInk provides ink) { content() }
    }
}

@Immutable
data class StudioIconButtonStyle(
    val button: StudioButtonStyle,
    val size: Dp,
)

object StudioIconButtonDefaults {
    @Composable
    fun standardStyle() = StudioIconButtonStyle(
        button = StudioButtonDefaults.secondaryStyle().copy(horizontalPadding = StudioTheme.spacing.xs),
        size = StudioTheme.dimensions.control
    )
}

@Composable
fun StudioIconButton(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: StudioIconButtonStyle = StudioIconButtonDefaults.standardStyle(),
    content: @Composable () -> Unit,
) {
    StudioButton(
        onClick = onClick,
        modifier = modifier.sizeIn(minWidth = style.size, minHeight = style.size),
        enabled = enabled,
        style = style.button
    ) {
        Box(modifier = Modifier.clearAndSetSemantics { contentDescription = description }) { content() }
    }
}
