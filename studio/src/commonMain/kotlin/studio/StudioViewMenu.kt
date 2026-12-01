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

internal enum class StudioView(val label: String) {
    App("App screens"), Gallery("Design system")
}

@Composable
internal fun StudioViews(initial: StudioView, fullscreen: Boolean, appScreens: @Composable () -> Unit) {
    var view by rememberSaveable { mutableStateOf(initial) }
    val state = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize()) {
        if (!fullscreen) {
            Row(Modifier.fillMaxWidth().background(StudioTheme.colors.surface).padding(horizontal = StudioTheme.spacing.sm)) {
                ViewMenu(view) { view = it }
            }
            StudioDivider()
        }
        state.SaveableStateProvider(view.name) {
            when (view) {
                StudioView.App -> appScreens()
                StudioView.Gallery -> StudioGallery()
            }
        }
    }
}

@Composable
private fun ViewMenu(view: StudioView, choose: (StudioView) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var height by remember { mutableIntStateOf(0) }
    Box {
        StudioButton({ expanded = true }, Modifier.onSizeChanged { height = it.height }.semantics {
            contentDescription = "Choose Studio view"
            stateDescription = view.label
        }, style = StudioButtonDefaults.ghostStyle()) {
            StudioText(view.label, style = StudioTextDefaults.labelStyle())
            val ink = StudioTextDefaults.labelStyle().color
            val stroke = StudioTheme.borders.focus
            Canvas(Modifier.size(StudioTheme.spacing.sm)) {
                val middle = Offset(size.width / 2, size.height * .7f)
                drawLine(ink, Offset(0f, size.height * .25f), middle, stroke.toPx())
                drawLine(ink, middle, Offset(size.width, size.height * .25f), stroke.toPx())
            }
        }
        if (expanded) Popup(Alignment.TopStart, IntOffset(0, height), onDismissRequest = { expanded = false },
            properties = PopupProperties(focusable = true)) {
            val focus = remember { FocusRequester() }
            StudioSurface(style = StudioSurfaceDefaults.elevatedStyle()) {
                Column(Modifier.width(IntrinsicSize.Max).selectableGroup().padding(StudioTheme.spacing.xs)) {
                    StudioView.entries.forEach { item ->
                        val selected = item == view
                        StudioButton({
                            expanded = false
                            choose(item)
                        }, Modifier.fillMaxWidth().then(if (selected) Modifier.focusRequester(focus) else Modifier),
                            selected = selected, style = StudioButtonDefaults.ghostStyle()) {
                            StudioText(item.label, style = StudioTextDefaults.labelStyle())
                        }
                    }
                }
            }
            LaunchedEffect(Unit) { focus.requestFocus() }
        }
    }
}
