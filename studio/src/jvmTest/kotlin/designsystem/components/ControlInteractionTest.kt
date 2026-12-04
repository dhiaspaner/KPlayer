package designsystem.components

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import designsystem.theme.StudioTheme
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertTrue
import kotlin.test.assertEquals

class ControlInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun buttonHonorsHoistedEnabledState() {
        val enabled = mutableStateOf(value = true)
        var clicks = 0
        compose.setContent {
            StudioTheme {
                StudioButton(onClick = { clicks++ }, enabled = enabled.value) { StudioText(text = "Apply") }
            }
        }
        val button = compose.onNodeWithText(text = "Apply")
        button.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(expected = 1, actual = clicks)
            enabled.value = false
        }
        button.assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(expected = 1, actual = clicks) }
    }

    @Test fun seekSupportsAccessibilityAndTouchInput() {
        var value by mutableFloatStateOf(value = .25f)
        compose.setContent {
            StudioTheme { StudioSeekBar(value = value, onValueChange = { value = it }, description = "Position", modifier = Modifier.testTag(tag = "seek")) }
        }
        val seek = compose.onNodeWithTag(testTag = "seek")
        seek.performSemanticsAction(key = SemanticsActions.SetProgress) { it(.75f) }
        compose.runOnIdle { assertEquals(expected = .75f, actual = value) }
        seek.performTouchInput { click(position = center) }
        compose.runOnIdle { assertTrue(actual = value in .49f.. .51f) }
    }
}
