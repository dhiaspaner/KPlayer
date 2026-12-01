package designsystem.gallery

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import designsystem.components.*
import designsystem.theme.*

@Composable
internal fun Palette() {
    val c = StudioTheme.colors
    Panel("Semantic colors") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf("background" to c.background, "surface" to c.surface, "surfaceElevated" to c.surfaceElevated,
                "outline" to c.outline, "primary" to c.primary, "onPrimary" to c.onPrimary, "primaryPressed" to c.primaryPressed,
                "primaryHighlight" to c.primaryHighlight, "textPrimary" to c.textPrimary, "textSecondary" to c.textSecondary,
                "success" to c.success, "warning" to c.warning, "error" to c.error).forEach { (name, color) ->
                Column(Modifier.width(140.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Spacer(Modifier.fillMaxWidth().height(44.dp).background(color, StudioTheme.shapes.small)
                        .border(StudioTheme.borders.hairline, c.outline, StudioTheme.shapes.small))
                    StudioText(name, style = StudioTextDefaults.labelStyle())
                    Caption("#" + color.toArgb().toUInt().toString(16).takeLast(6).uppercase())
                }
            }
        }
    }
}

@Composable
internal fun TypeAndLayout() {
    val type = StudioTheme.typography
    Panel("Typography") {
        listOf("Display" to type.display, "Section title" to type.title, "Body copy for longer descriptions" to type.body,
            "Control label" to type.label, "00:12:48.096" to type.mono).forEach { (sample, style) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Caption("${style.fontSize.value.toInt()} SP")
                StudioText(sample, style = StudioTextDefaults.bodyStyle().copy(type = style))
            }
        }
    }
    Panel("Spacing & shapes") {
        val s = StudioTheme.spacing
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(s.xs, s.sm, s.md, s.lg, s.xl).forEach { space ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.height(s.xl), contentAlignment = Alignment.BottomStart) {
                        Spacer(Modifier.size(space).background(StudioTheme.colors.textSecondary))
                    }
                    Caption("${space.value.toInt()} DP")
                }
            }
        }
        StudioDivider()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Small" to StudioTheme.shapes.small, "Panel" to StudioTheme.shapes.panel, "Pill" to StudioTheme.shapes.pill).forEach { (label, shape) ->
                StudioBadge(style = StudioBadgeDefaults.neutralStyle().copy(shape = shape)) { StudioText(label) }
            }
        }
    }
}
