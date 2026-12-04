package designsystem.theme

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import designsystem.tokens.*

@Immutable
data class StudioTokens(
    val colors: StudioColors = StudioColors(),
    val typography: StudioTypography = StudioTypography(),
    val spacing: StudioSpacing = StudioSpacing(),
    val shapes: StudioShapes = StudioShapes(),
    val dimensions: StudioDimensions = StudioDimensions(),
    val borders: StudioBorders = StudioBorders(),
    val motion: StudioMotion = StudioMotion(),
)

private val LocalStudio = staticCompositionLocalOf { StudioTokens() }
internal val LocalInk = compositionLocalOf { Color.Unspecified }

object StudioTheme {
    val colors @Composable get() = LocalStudio.current.colors
    val typography @Composable get() = LocalStudio.current.typography
    val spacing @Composable get() = LocalStudio.current.spacing
    val shapes @Composable get() = LocalStudio.current.shapes
    val dimensions @Composable get() = LocalStudio.current.dimensions
    val borders @Composable get() = LocalStudio.current.borders
    val motion @Composable get() = LocalStudio.current.motion
}

@Composable
fun StudioTheme(
    tokens: StudioTokens = StudioTokens(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalStudio provides tokens, LocalInk provides tokens.colors.textPrimary, content = content)
}
