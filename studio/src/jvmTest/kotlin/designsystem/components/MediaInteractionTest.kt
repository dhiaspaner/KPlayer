package designsystem.components

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import designsystem.components.media.*
import designsystem.theme.StudioTheme
import org.junit.Rule
import org.junit.Test
import kotlin.test.*

class MediaInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun accessibleSeekDeliversOneCompleteGestureAndHonorsCapabilities() {
        var canSeek by mutableStateOf(true)
        val calls = mutableListOf<String>()
        compose.setContent {
            StudioTheme {
                StudioPlaybackTimeline(0, 8000, onSeek = if (canSeek) ({ calls += "update $it" }) else null,
                    onSeekStart = { calls += "start" }, onSeekFinished = { calls += "end $it" })
            }
        }
        val bar = compose.onNodeWithContentDescription("Playback position")
        bar.performSemanticsAction(SemanticsActions.SetProgress) { it(.375f) }
        compose.runOnIdle {
            assertEquals(listOf("start", "update 3000", "end 3000"), calls)
            canSeek = false
        }
        bar.assertIsNotEnabled()
        bar.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetProgress))
    }

    @Test fun draggingPreviewsTimeUntilTheCallerCommits() {
        var position by mutableLongStateOf(0)
        var starts = 0
        var finishes = 0
        var updates = 0
        compose.setContent {
            StudioTheme {
                StudioPlaybackTimeline(position, 100000, onSeek = { updates++ }, onSeekStart = { starts++ },
                    onSeekFinished = { position = it; finishes++ })
            }
        }
        val bar = compose.onNodeWithContentDescription("Playback position")
        bar.performTouchInput { swipeRight() }
        compose.runOnIdle {
            assertEquals(1, starts)
            assertEquals(1, finishes)
            assertTrue(updates > 0)
            assertTrue(position > 70000)
        }
    }

    @Test fun miniPlayerActionsAreIndependent() {
        var expanded = 0
        var dismissed = 0
        var playing by mutableStateOf(false)
        compose.setContent {
            StudioTheme {
                StudioMiniPlayer({}, { StudioText("Ridge") }, {}, playing, { playing = !playing },
                    { expanded++ }, onDismiss = { dismissed++ })
            }
        }
        compose.onNodeWithContentDescription("Play").performClick()
        compose.onNodeWithContentDescription("Pause").assertExists()
        compose.onNodeWithContentDescription("Dismiss").performClick()
        compose.runOnIdle { assertEquals(0, expanded); assertEquals(1, dismissed) }
        compose.onNodeWithText("Ridge").performClick()
        compose.runOnIdle { assertEquals(1, expanded) }
    }

    @Test fun policySelectionExcludesDisabledOptions() {
        var selected by mutableStateOf("A")
        compose.setContent {
            StudioTheme {
                StudioPolicySelector(listOf("A", "B", "C"), selected, { selected = it },
                    title = { it }, description = { "Option $it" }, enabled = { it != "C" })
            }
        }
        compose.onNodeWithText("B").performClick().assertIsSelected()
        compose.onNodeWithText("A").assertIsNotSelected()
        compose.onNodeWithText("C").assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals("B", selected) }
    }
}
