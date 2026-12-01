package designsystem.components

import androidx.compose.ui.graphics.luminance
import kotlin.test.*

class ControlsTest {
    @Test fun interactionPrecedence() {
        assertEquals(ControlState.Disabled, controlState(false, true, true, true, true))
        assertEquals(ControlState.Pressed, controlState(true, true, true, true, true))
        assertEquals(ControlState.Focused, controlState(true, false, true, true, true))
        assertEquals(ControlState.Hovered, controlState(true, false, false, true, true))
        assertEquals(ControlState.Selected, controlState(true, false, false, false, true))
        assertEquals(ControlState.Rest, controlState(true, false, false, false, false))
    }

    @Test fun seekAccountsForThumbInsetsAndDirection() {
        assertEquals(.25f, seekFraction(30f, 110, 5f, false))
        assertEquals(.75f, seekFraction(30f, 110, 5f, true))
        assertEquals(0f, seekFraction(-8f, 110, 5f, false))
        assertEquals(1f, seekFraction(118f, 110, 5f, false))
        assertEquals(0f, seekFraction(0f, 0, 5f, false))
        assertEquals(0f, fraction(Float.NaN))
    }
}

class ContrastTest {
    @Test fun textAndControlLabelsMeetNormalTextContrast() {
        val c = designsystem.tokens.StudioColors()
        val pairs = listOf(c.textPrimary to c.surface, c.textSecondary to c.surfaceElevated,
            c.onPrimary to c.primary, c.onPrimary to c.primaryPressed, c.error to c.surface)
        pairs.forEach { (ink, fill) ->
            val a = ink.luminance()
            val b = fill.luminance()
            assertTrue((maxOf(a, b) + .05f) / (minOf(a, b) + .05f) >= 4.5f, "$ink on $fill")
        }
    }
}
