package designsystem.components

import androidx.compose.ui.graphics.luminance
import kotlin.test.*

class ControlsTest {
    @Test fun interactionPrecedence() {
        assertEquals(expected = ControlState.Disabled, actual = controlState(enabled = false, pressed = true, focused = true, hovered = true, selected = true))
        assertEquals(expected = ControlState.Pressed, actual = controlState(enabled = true, pressed = true, focused = true, hovered = true, selected = true))
        assertEquals(expected = ControlState.Focused, actual = controlState(enabled = true, pressed = false, focused = true, hovered = true, selected = true))
        assertEquals(expected = ControlState.Hovered, actual = controlState(enabled = true, pressed = false, focused = false, hovered = true, selected = true))
        assertEquals(expected = ControlState.Selected, actual = controlState(enabled = true, pressed = false, focused = false, hovered = false, selected = true))
        assertEquals(expected = ControlState.Rest, actual = controlState(enabled = true, pressed = false, focused = false, hovered = false, selected = false))
    }

    @Test fun seekAccountsForThumbInsetsAndDirection() {
        assertEquals(expected = .25f, actual = seekFraction(x = 30f, width = 110, radius = 5f, rtl = false))
        assertEquals(expected = .75f, actual = seekFraction(x = 30f, width = 110, radius = 5f, rtl = true))
        assertEquals(expected = 0f, actual = seekFraction(x = -8f, width = 110, radius = 5f, rtl = false))
        assertEquals(expected = 1f, actual = seekFraction(x = 118f, width = 110, radius = 5f, rtl = false))
        assertEquals(expected = 0f, actual = seekFraction(x = 0f, width = 0, radius = 5f, rtl = false))
        assertEquals(expected = 0f, actual = fraction(value = Float.NaN))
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
            assertTrue(actual = (maxOf(a = a, b = b) + .05f) / (minOf(a = a, b = b) + .05f) >= 4.5f, message = "$ink on $fill")
        }
    }
}
