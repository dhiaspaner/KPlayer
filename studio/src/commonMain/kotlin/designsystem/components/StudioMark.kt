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
fun StudioMark(modifier: Modifier = Modifier) {
    val c = StudioTheme.colors
    Canvas(modifier.size(24.dp)) {
        for (i in 0..2) {
            val x = size.width * (.08f + i * .27f)
            drawLine(c.primary, Offset(x, size.height * .81f), Offset(x + size.width * .30f, size.height * .19f),
                size.width * .13f, StrokeCap.Butt)
        }
    }
}
