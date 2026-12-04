package designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import designsystem.theme.StudioTheme

@Composable
fun StudioMark(
    modifier: Modifier = Modifier,
) {
    val c = StudioTheme.colors
    Canvas(modifier = modifier.size(size = 24.dp)) {
        for (i in 0..2) {
            val x = size.width * (.08f + i * .27f)
            drawLine(color = c.primary, start = Offset(x = x, y = size.height * .81f), end = Offset(x = x + size.width * .30f, y = size.height * .19f),
                strokeWidth = size.width * .13f, cap = StrokeCap.Butt)
        }
    }
}
