package studio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.animation.*
import androidx.compose.ui.Alignment
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import designsystem.theme.StudioTheme

/** Entrance only: the outgoing route releases input and accessibility ownership immediately. */
@Composable
internal fun MotionEntry(
    modifier: Modifier = Modifier,
    rise: Boolean = false,
    content: @Composable () -> Unit,
) {
    val duration = StudioTheme.motion.transitionMillis
    val entry = remember { Animatable(initialValue = if (duration == 0) 1f else 0f) }
    val distance = StudioTheme.spacing.sm
    LaunchedEffect(key1 = duration) { entry.animateTo(targetValue = 1f, animationSpec = tween(durationMillis = duration)) }
    Box(modifier = modifier.graphicsLayer {
        alpha = entry.value
        if (rise) translationY = distance.toPx() * (1f - entry.value)
    }) { content() }
}

private const val InspectorSheetFraction = .86f

@Composable
internal fun PreviewDialog(
    visible: Boolean,
    dismiss: () -> Unit,
    sheet: Boolean = false,
    content: @Composable () -> Unit,
) {
    val transition = remember { androidx.compose.animation.core.MutableTransitionState(initialState = false) }
    transition.targetState = visible
    if (!transition.currentState && !transition.targetState) return
    val duration = StudioTheme.motion.transitionMillis
    androidx.compose.ui.window.Dialog(onDismissRequest = dismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = !sheet)) {
        Box(modifier = if (sheet) Modifier.fillMaxSize() else Modifier, contentAlignment = Alignment.BottomCenter) {
            if (sheet) Box(modifier = Modifier.align(alignment = Alignment.TopCenter).fillMaxWidth().fillMaxHeight(fraction = 1f - InspectorSheetFraction).clickable(interactionSource = null, indication = null,
                onClickLabel = "Dismiss inspector", onClick = dismiss))
            androidx.compose.animation.AnimatedVisibility(visibleState = transition,
                enter = fadeIn(animationSpec = tween(durationMillis = duration)) + slideInVertically(animationSpec = tween(durationMillis = duration)) { it / 12 },
                exit = fadeOut(animationSpec = tween(durationMillis = duration)) + slideOutVertically(animationSpec = tween(durationMillis = duration)) { it / 12 }) {
                Box(modifier = if (sheet) Modifier.fillMaxWidth().fillMaxHeight(fraction = InspectorSheetFraction) else Modifier) { content() }
            }
        }
    }
}

internal val LocalArtworkTransition = staticCompositionLocalOf<SharedTransitionScope?> { null }

@Composable
internal fun SessionArt(
    item: Media,
    modifier: Modifier = Modifier.fillMaxSize(),
    visible: Boolean = true,
) {
    val scope = LocalArtworkTransition.current
    val duration = StudioTheme.motion.transitionMillis
    val artwork = if (scope == null) modifier else with(receiver = scope) {
        modifier.sharedElementWithCallerManagedVisibility(
            sharedContentState = rememberSharedContentState(key = item), visible = visible,
            boundsTransform = { _, _ -> tween(durationMillis = duration) }
        )
    }
    Art(item = item, modifier = artwork)
}
