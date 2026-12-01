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
internal fun Caption(text: String, color: Color = StudioTheme.colors.textSecondary) {
    StudioText(text, style = StudioTextDefaults.monoStyle().copy(color = color))
}

@Composable
internal fun Heading(text: String, type: TextStyle = StudioTheme.typography.title) {
    StudioText(text, Modifier.semantics { heading() }, StudioTextDefaults.bodyStyle().copy(type = type))
}

@Composable
internal fun Panel(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    StudioSurface(modifier) {
        Column(Modifier.fillMaxWidth().padding(StudioTheme.spacing.lg), verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.md)) {
            Heading(title)
            content()
        }
    }
}

@Preview(widthDp = 1100, heightDp = 820)
@Preview(widthDp = 390, heightDp = 840)
@Composable
fun StudioGallery() = StudioTheme {
    val c = StudioTheme.colors
    var page by rememberSaveable { mutableStateOf("Media components") }
    BoxWithConstraints(Modifier.fillMaxSize().background(c.background), contentAlignment = Alignment.TopCenter) {
        val compact = maxWidth < 760.dp
        Column(Modifier.widthIn(max = 1320.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = if (compact) 16.dp else 40.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StudioMark()
                StudioText("KPlayer Studio", style = StudioTextDefaults.labelStyle())
                Spacer(Modifier.weight(1f))
                Caption("DESIGN SYSTEM")
            }
            StudioDivider()
            if (page == "Media components") {
                Heading("Obsidian Cyan")
            } else if (compact) {
                Intro()
                Artwork(Modifier.fillMaxWidth().height(130.dp))
            } else Row(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Intro() }
                Artwork(Modifier.weight(1.2f).height(188.dp))
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Media components", "Components", "Palette", "Type & layout").forEach { name ->
                    StudioButton({ page = name }, selected = page == name, style = StudioButtonDefaults.ghostStyle()) {
                        StudioText(name, style = StudioTextDefaults.labelStyle())
                    }
                }
            }
            when (page) {
                "Media components" -> MediaGallery()
                "Components" -> Specimens(compact)
                "Palette" -> Palette()
                else -> TypeAndLayout()
            }
        }
    }
}

@Composable
private fun Intro() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Caption("COMPONENT GALLERY", StudioTheme.colors.primaryHighlight)
        Heading("Obsidian Cyan", StudioTheme.typography.display)
        StudioText("A visual reference for the foundations and controls of KPlayer Studio.",
            Modifier.widthIn(max = 390.dp), StudioTextDefaults.bodyStyle().copy(color = StudioTheme.colors.textSecondary))
    }
}

@Composable
private fun Artwork(modifier: Modifier) {
    Box(modifier) {
        StudioArtwork(painterResource(Res.drawable.ridgeline), "Snow-streaked volcanic ridge emerging from low clouds", Modifier.fillMaxSize())
        Box(Modifier.align(Alignment.BottomStart).padding(12.dp).background(StudioTheme.colors.background, StudioTheme.shapes.small).padding(6.dp)) {
            Caption("ARTWORK  /  RIDGELINE", StudioTheme.colors.textPrimary)
        }
    }
}

@Composable
private fun Specimens(compact: Boolean) {
    var enabled by remember { mutableStateOf(true) }
    var result by remember { mutableStateOf("Ready for input") }
    var position by remember { mutableFloatStateOf(.36f) }
    val buttons: @Composable (Modifier) -> Unit = { modifier ->
        Panel("Button styles", modifier) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Primary" to StudioButtonDefaults.primaryStyle(), "Secondary" to StudioButtonDefaults.secondaryStyle(),
                    "Ghost" to StudioButtonDefaults.ghostStyle(), "Destructive" to StudioButtonDefaults.destructiveStyle()).forEach { (label, style) ->
                    StudioButton({ result = "$label activated" }, enabled = enabled, style = style) { StudioText(label, style = StudioTextDefaults.labelStyle()) }
                }
            }
            StudioDivider()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioButton({ enabled = !enabled }, style = StudioButtonDefaults.secondaryStyle()) {
                    StudioText(if (enabled) "Disable examples" else "Enable examples")
                }
                StudioIconButton("Reset examples", { enabled = true; result = "Ready for input" }) {
                    StudioText("↺", style = StudioTextDefaults.bodyStyle().copy(type = StudioTheme.typography.title))
                }
            }
            Caption(if (enabled) result else "Examples disabled")
        }
    }
    val levels: @Composable (Modifier) -> Unit = { modifier ->
        Panel("Progress & seek", modifier) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Caption("POSITION")
                Spacer(Modifier.weight(1f))
                Caption("${(position * 100).roundToInt()} %", StudioTheme.colors.primaryHighlight)
            }
            StudioSeekBar(position, { position = it }, "Preview position")
            StudioDivider()
            Caption("DETERMINATE PROGRESS")
            StudioProgressBar(position)
        }
    }
    if (compact) {
        buttons(Modifier.fillMaxWidth())
        levels(Modifier.fillMaxWidth())
    } else Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        buttons(Modifier.weight(1.15f).fillMaxHeight())
        levels(Modifier.weight(1f).fillMaxHeight())
    }
    Panel("Status & feedback") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            StudioLiveIndicator()
            StudioBadge { StudioText("Neutral") }
            StudioBadge(style = StudioBadgeDefaults.successStyle()) { StudioText("Ready") }
            StudioBadge(style = StudioBadgeDefaults.warningStyle()) { StudioText("Awaiting confirmation") }
            StudioBadge(style = StudioBadgeDefaults.neutralStyle().copy(shape = StudioTheme.shapes.pill)) { StudioText("Custom shape") }
            StudioLoadingIndicator()
            StudioSkeleton(Modifier.width(76.dp))
        }
    }
}
