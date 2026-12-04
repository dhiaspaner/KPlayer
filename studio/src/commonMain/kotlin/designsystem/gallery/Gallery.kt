package designsystem.gallery

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import designsystem.components.*
import designsystem.gallery.resources.Res
import designsystem.gallery.resources.ridgeline
import designsystem.theme.*
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt

@Composable
internal fun Caption(
    text: String,
    color: Color = StudioTheme.colors.textSecondary,
) {
    StudioText(text = text, style = StudioTextDefaults.monoStyle().copy(color = color))
}

@Composable
internal fun Heading(
    text: String,
    type: TextStyle = StudioTheme.typography.title,
) {
    StudioText(text = text, modifier = Modifier.semantics { heading() }, style = StudioTextDefaults.bodyStyle().copy(type = type))
}

@Composable
internal fun Panel(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    StudioSurface(modifier = modifier) {
        Column(modifier = Modifier.fillMaxWidth().padding(all = StudioTheme.spacing.lg), verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.md)) {
            Heading(text = title)
            content()
        }
    }
}

@Preview(widthDp = 1100, heightDp = 820)
@Preview(widthDp = 390, heightDp = 840)
@Composable
fun StudioGallery() = StudioTheme {
    val c = StudioTheme.colors
    var page by rememberSaveable { mutableStateOf(value = "Media components") }
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(color = c.background), contentAlignment = Alignment.TopCenter) {
        val compact = maxWidth < 760.dp
        Column(modifier = Modifier.widthIn(max = 1320.dp).fillMaxWidth().verticalScroll(state = rememberScrollState())
            .padding(horizontal = if (compact) 16.dp else 40.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(space = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 12.dp)) {
                StudioMark()
                StudioText(text = "KPlayer Studio", style = StudioTextDefaults.labelStyle())
                Spacer(modifier = Modifier.weight(weight = 1f))
                Caption(text = "DESIGN SYSTEM")
            }
            StudioDivider()
            if (page == "Media components") {
                Heading(text = "Obsidian Cyan")
            } else if (compact) {
                Intro()
                Artwork(modifier = Modifier.fillMaxWidth().height(height = 130.dp))
            } else Row(horizontalArrangement = Arrangement.spacedBy(space = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(weight = 1f)) { Intro() }
                Artwork(modifier = Modifier.weight(weight = 1.2f).height(height = 188.dp))
            }
            Row(modifier = Modifier.horizontalScroll(state = rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(space = 6.dp)) {
                listOf("Media components", "Components", "Palette", "Type & layout").forEach { name ->
                    StudioButton(onClick = { page = name }, selected = page == name, style = StudioButtonDefaults.ghostStyle()) {
                        StudioText(text = name, style = StudioTextDefaults.labelStyle())
                    }
                }
            }
            when (page) {
                "Media components" -> MediaGallery()
                "Components" -> Specimens(compact = compact)
                "Palette" -> Palette()
                else -> TypeAndLayout()
            }
        }
    }
}

@Composable
private fun Intro() {
    Column(verticalArrangement = Arrangement.spacedBy(space = 8.dp)) {
        Caption(text = "COMPONENT GALLERY", color = StudioTheme.colors.primaryHighlight)
        Heading(text = "Obsidian Cyan", type = StudioTheme.typography.display)
        StudioText(text = "A visual reference for the foundations and controls of KPlayer Studio.",
            modifier = Modifier.widthIn(max = 390.dp), style = StudioTextDefaults.bodyStyle().copy(color = StudioTheme.colors.textSecondary))
    }
}

@Composable
private fun Artwork(
    modifier: Modifier,
) {
    Box(modifier = modifier) {
        StudioArtwork(painter = painterResource(resource = Res.drawable.ridgeline), contentDescription = "Snow-streaked volcanic ridge emerging from low clouds", modifier = Modifier.fillMaxSize())
        Box(modifier = Modifier.align(alignment = Alignment.BottomStart).padding(all = 12.dp).background(color = StudioTheme.colors.background, shape = StudioTheme.shapes.small).padding(all = 6.dp)) {
            Caption(text = "ARTWORK  /  RIDGELINE", color = StudioTheme.colors.textPrimary)
        }
    }
}

@Composable
private fun Specimens(
    compact: Boolean,
) {
    var enabled by remember { mutableStateOf(value = true) }
    var result by remember { mutableStateOf(value = "Ready for input") }
    var position by remember { mutableFloatStateOf(value = .36f) }
    val buttons: @Composable (Modifier) -> Unit = { modifier ->
        Panel(title = "Button styles", modifier = modifier) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(space = 8.dp), verticalArrangement = Arrangement.spacedBy(space = 8.dp)) {
                listOf("Primary" to StudioButtonDefaults.primaryStyle(), "Secondary" to StudioButtonDefaults.secondaryStyle(),
                    "Ghost" to StudioButtonDefaults.ghostStyle(), "Destructive" to StudioButtonDefaults.destructiveStyle()).forEach { (label, style) ->
                    StudioButton(onClick = { result = "$label activated" }, enabled = enabled, style = style) { StudioText(text = label, style = StudioTextDefaults.labelStyle()) }
                }
            }
            StudioDivider()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(space = 12.dp), verticalArrangement = Arrangement.spacedBy(space = 8.dp)) {
                StudioButton(onClick = { enabled = !enabled }, style = StudioButtonDefaults.secondaryStyle()) {
                    StudioText(text = if (enabled) "Disable examples" else "Enable examples")
                }
                StudioIconButton(description = "Reset examples", onClick = { enabled = true; result = "Ready for input" }) {
                    StudioText(text = "↺", style = StudioTextDefaults.bodyStyle().copy(type = StudioTheme.typography.title))
                }
            }
            Caption(text = if (enabled) result else "Examples disabled")
        }
    }
    val levels: @Composable (Modifier) -> Unit = { modifier ->
        Panel(title = "Progress & seek", modifier = modifier) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Caption(text = "POSITION")
                Spacer(modifier = Modifier.weight(weight = 1f))
                Caption(text = "${(position * 100).roundToInt()} %", color = StudioTheme.colors.primaryHighlight)
            }
            StudioSeekBar(value = position, onValueChange = { position = it }, description = "Preview position")
            StudioDivider()
            Caption(text = "DETERMINATE PROGRESS")
            StudioProgressBar(value = position)
        }
    }
    if (compact) {
        buttons(Modifier.fillMaxWidth())
        levels(Modifier.fillMaxWidth())
    } else Row(modifier = Modifier.height(intrinsicSize = IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(space = 16.dp)) {
        buttons(Modifier.weight(weight = 1.15f).fillMaxHeight())
        levels(Modifier.weight(weight = 1f).fillMaxHeight())
    }
    Panel(title = "Status & feedback") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(space = 18.dp), verticalArrangement = Arrangement.spacedBy(space = 12.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            StudioLiveIndicator()
            StudioBadge { StudioText(text = "Neutral") }
            StudioBadge(style = StudioBadgeDefaults.successStyle()) { StudioText(text = "Ready") }
            StudioBadge(style = StudioBadgeDefaults.warningStyle()) { StudioText(text = "Awaiting confirmation") }
            StudioBadge(style = StudioBadgeDefaults.neutralStyle().copy(shape = StudioTheme.shapes.pill)) { StudioText(text = "Custom shape") }
            StudioLoadingIndicator()
            StudioSkeleton(modifier = Modifier.width(width = 76.dp))
        }
    }
}
