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
        val enabled = mutableStateOf(true)
        var clicks = 0
        compose.setContent {
            StudioTheme {
                StudioButton({ clicks++ }, enabled = enabled.value) { StudioText("Apply") }
            }
        }
        val button = compose.onNodeWithText("Apply")
        button.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(1, clicks)
            enabled.value = false
        }
        button.assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test fun seekSupportsAccessibilityAndTouchInput() {
        var value by mutableFloatStateOf(.25f)
        compose.setContent {
            StudioTheme { StudioSeekBar(value, { value = it }, "Position", Modifier.testTag("seek")) }
        }
        val seek = compose.onNodeWithTag("seek")
        seek.performSemanticsAction(SemanticsActions.SetProgress) { it(.75f) }
        compose.runOnIdle { assertEquals(.75f, value) }
        seek.performTouchInput { click(center) }
        compose.runOnIdle { assertTrue(value in .49f.. .51f) }
    }
}
