package studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import designsystem.components.*
import designsystem.gallery.StudioGallery
import designsystem.theme.StudioTheme

internal enum class StudioView(
    val label: String,
) {
    App(label = "App screens"), Gallery(label = "Design system")
}

@Composable
internal fun StudioViews(
    initial: StudioView,
    fullscreen: Boolean,
    appScreens: @Composable () -> Unit,
) {
    var view by rememberSaveable { mutableStateOf(value = initial) }
    val state = rememberSaveableStateHolder()
    Column(modifier = Modifier.fillMaxSize()) {
        if (!fullscreen) {
            Row(modifier = Modifier.fillMaxWidth().background(color = StudioTheme.colors.surface).padding(horizontal = StudioTheme.spacing.sm)) {
                ViewMenu(view = view) { view = it }
            }
            StudioDivider()
        }
        state.SaveableStateProvider(key = view.name) {
            when (view) {
                StudioView.App -> appScreens()
                StudioView.Gallery -> StudioGallery()
            }
        }
    }
}

@Composable
private fun ViewMenu(
    view: StudioView,
    choose: (StudioView) -> Unit,
) {
    var expanded by remember { mutableStateOf(value = false) }
    var height by remember { mutableIntStateOf(value = 0) }
    Box {
        StudioButton(onClick = { expanded = true }, modifier = Modifier.onSizeChanged { height = it.height }.semantics {
            contentDescription = "Choose Studio view"
            stateDescription = view.label
        }, style = StudioButtonDefaults.ghostStyle()) {
            StudioText(text = view.label, style = StudioTextDefaults.labelStyle())
            val ink = StudioTextDefaults.labelStyle().color
            val stroke = StudioTheme.borders.focus
            Canvas(modifier = Modifier.size(size = StudioTheme.spacing.sm)) {
                val middle = Offset(x = size.width / 2, y = size.height * .7f)
                drawLine(color = ink, start = Offset(x = 0f, y = size.height * .25f), end = middle, strokeWidth = stroke.toPx())
                drawLine(color = ink, start = middle, end = Offset(x = size.width, y = size.height * .25f), strokeWidth = stroke.toPx())
            }
        }
        if (expanded) Popup(alignment = Alignment.TopStart, offset = IntOffset(x = 0, y = height), onDismissRequest = { expanded = false },
            properties = PopupProperties(focusable = true)) {
            val focus = remember { FocusRequester() }
            StudioSurface(style = StudioSurfaceDefaults.elevatedStyle()) {
                Column(modifier = Modifier.width(intrinsicSize = IntrinsicSize.Max).selectableGroup().padding(all = StudioTheme.spacing.xs)) {
                    StudioView.entries.forEach { item ->
                        val selected = item == view
                        StudioButton(onClick = {
                            expanded = false
                            choose(item)
                        }, modifier = Modifier.fillMaxWidth().then(other = if (selected) Modifier.focusRequester(focusRequester = focus) else Modifier),
                            selected = selected, style = StudioButtonDefaults.ghostStyle()) {
                            StudioText(text = item.label, style = StudioTextDefaults.labelStyle())
                        }
                    }
                }
            }
            LaunchedEffect(key1 = Unit) { focus.requestFocus() }
        }
    }
}
