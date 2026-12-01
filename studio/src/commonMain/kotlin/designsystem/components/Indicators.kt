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

internal fun fraction(value: Float) = if (value.isNaN()) 0f else value.coerceIn(0f, 1f)

@Immutable
data class StudioProgressBarStyle(val fill: Color, val track: Color, val height: Dp)

object StudioProgressBarDefaults {
    @Composable fun standardStyle() = StudioProgressBarStyle(StudioTheme.colors.primary, StudioTheme.colors.outline, StudioTheme.dimensions.track)
}

@Composable
fun StudioProgressBar(value: Float, modifier: Modifier = Modifier, style: StudioProgressBarStyle = StudioProgressBarDefaults.standardStyle()) {
    val progress = fraction(value)
    Box(modifier.progressSemantics(progress).fillMaxWidth().height(style.height).clip(StudioTheme.shapes.pill).background(style.track)) {
        Spacer(Modifier.fillMaxHeight().fillMaxWidth(progress).background(style.fill))
    }
}

@Immutable
data class StudioLoadingIndicatorStyle(val color: Color, val diameter: Dp, val stroke: Dp)

object StudioLoadingIndicatorDefaults {
    @Composable fun standardStyle() = StudioLoadingIndicatorStyle(StudioTheme.colors.primary, StudioTheme.dimensions.indicator, StudioTheme.borders.focus)
}

@Composable
fun StudioLoadingIndicator(modifier: Modifier = Modifier, style: StudioLoadingIndicatorStyle = StudioLoadingIndicatorDefaults.standardStyle()) {
    val angle = if (StudioTheme.motion.animateIndicators) rememberInfiniteTransition().animateFloat(0f, 360f, infiniteRepeatable(tween(StudioTheme.motion.cycleMillis, easing = LinearEasing))) else null
    Canvas(modifier.size(style.diameter).progressSemantics().padding(style.stroke / 2)) {
        drawArc(style.color, angle?.value ?: 0f, 250f, false, style = Stroke(style.stroke.toPx(), cap = StrokeCap.Round))
    }
}

@Immutable
data class StudioSkeletonStyle(val fill: Color, val shape: Shape, val height: Dp)

object StudioSkeletonDefaults {
    @Composable fun standardStyle() = StudioSkeletonStyle(StudioTheme.colors.outline, StudioTheme.shapes.small, StudioTheme.spacing.md)
}

@Composable
fun StudioSkeleton(modifier: Modifier = Modifier, style: StudioSkeletonStyle = StudioSkeletonDefaults.standardStyle()) {
    Spacer(modifier.fillMaxWidth().height(style.height).background(style.fill, style.shape))
}

@Immutable
data class StudioLiveIndicatorStyle(val dot: Color, val diameter: Dp)

object StudioLiveIndicatorDefaults {
    @Composable fun standardStyle() = StudioLiveIndicatorStyle(StudioTheme.colors.success, StudioTheme.spacing.sm)
}

@Composable
fun StudioLiveIndicator(modifier: Modifier = Modifier, style: StudioLiveIndicatorStyle = StudioLiveIndicatorDefaults.standardStyle(),
    label: @Composable () -> Unit = { StudioText("Live", style = StudioTextDefaults.labelStyle()) }) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) {
        Spacer(Modifier.size(style.diameter).background(style.dot, CircleShape))
        label()
    }
}
