package designsystem.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import designsystem.theme.*

internal fun fraction(
    value: Float,
) = if (value.isNaN()) 0f else value.coerceIn(minimumValue = 0f, maximumValue = 1f)

@Immutable
data class StudioProgressBarStyle(
    val fill: Color,
    val track: Color,
    val height: Dp,
)

object StudioProgressBarDefaults {
    @Composable fun standardStyle() = StudioProgressBarStyle(fill = StudioTheme.colors.primary, track = StudioTheme.colors.outline, height = StudioTheme.dimensions.track)
}

@Composable
fun StudioProgressBar(
    value: Float,
    modifier: Modifier = Modifier,
    style: StudioProgressBarStyle = StudioProgressBarDefaults.standardStyle(),
) {
    val progress = fraction(value = value)
    Box(modifier = modifier.progressSemantics(value = progress).fillMaxWidth().height(height = style.height).clip(shape = StudioTheme.shapes.pill).background(color = style.track)) {
        Spacer(modifier = Modifier.fillMaxHeight().fillMaxWidth(fraction = progress).background(color = style.fill))
    }
}

@Immutable
data class StudioLoadingIndicatorStyle(
    val color: Color,
    val diameter: Dp,
    val stroke: Dp,
)

object StudioLoadingIndicatorDefaults {
    @Composable fun standardStyle() = StudioLoadingIndicatorStyle(color = StudioTheme.colors.primary, diameter = StudioTheme.dimensions.indicator, stroke = StudioTheme.borders.focus)
}

@Composable
fun StudioLoadingIndicator(
    modifier: Modifier = Modifier,
    style: StudioLoadingIndicatorStyle = StudioLoadingIndicatorDefaults.standardStyle(),
) {
    val angle = if (StudioTheme.motion.animateIndicators) rememberInfiniteTransition().animateFloat(initialValue = 0f, targetValue = 360f, animationSpec = infiniteRepeatable(animation = tween(durationMillis = StudioTheme.motion.cycleMillis, easing = LinearEasing))) else null
    Canvas(modifier = modifier.size(size = style.diameter).progressSemantics().padding(all = style.stroke / 2)) {
        drawArc(color = style.color, startAngle = angle?.value ?: 0f, sweepAngle = 250f, useCenter = false, style = Stroke(width = style.stroke.toPx(), cap = StrokeCap.Round))
    }
}

@Immutable
data class StudioSkeletonStyle(
    val fill: Color,
    val shape: Shape,
    val height: Dp,
)

object StudioSkeletonDefaults {
    @Composable fun standardStyle() = StudioSkeletonStyle(fill = StudioTheme.colors.outline, shape = StudioTheme.shapes.small, height = StudioTheme.spacing.md)
}

@Composable
fun StudioSkeleton(
    modifier: Modifier = Modifier,
    style: StudioSkeletonStyle = StudioSkeletonDefaults.standardStyle(),
) {
    Spacer(modifier = modifier.fillMaxWidth().height(height = style.height).background(color = style.fill, shape = style.shape))
}

@Immutable
data class StudioLiveIndicatorStyle(
    val dot: Color,
    val diameter: Dp,
)

object StudioLiveIndicatorDefaults {
    @Composable fun standardStyle() = StudioLiveIndicatorStyle(dot = StudioTheme.colors.success, diameter = StudioTheme.spacing.sm)
}

@Composable
fun StudioLiveIndicator(
    modifier: Modifier = Modifier,
    style: StudioLiveIndicatorStyle = StudioLiveIndicatorDefaults.standardStyle(),
    label: @Composable () -> Unit = { StudioText(text = "Live", style = StudioTextDefaults.labelStyle()) },
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
        Spacer(modifier = Modifier.size(size = style.diameter).background(color = style.dot, shape = CircleShape))
        label()
    }
}
