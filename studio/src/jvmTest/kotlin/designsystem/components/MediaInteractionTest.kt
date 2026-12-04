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
        var canSeek by mutableStateOf(value = true)
        val calls = mutableListOf<String>()
        compose.setContent {
            StudioTheme {
                StudioPlaybackTimeline(positionMs = 0, durationMs = 8000, onSeek = if (canSeek) ({ calls += "update $it" }) else null,
                    onSeekStart = { calls += "start" }, onSeekFinished = { calls += "end $it" })
            }
        }
        val bar = compose.onNodeWithContentDescription(label = "Playback position")
        bar.performSemanticsAction(key = SemanticsActions.SetProgress) { it(.375f) }
        compose.runOnIdle {
            assertEquals(expected = listOf("start", "update 3000", "end 3000"), actual = calls)
            canSeek = false
        }
        bar.assertIsNotEnabled()
        bar.assert(matcher = SemanticsMatcher.keyNotDefined(key = SemanticsActions.SetProgress))
    }

    @Test fun draggingPreviewsTimeUntilTheCallerCommits() {
        var position by mutableLongStateOf(value = 0)
        var starts = 0
        var finishes = 0
        var updates = 0
        compose.setContent {
            StudioTheme {
                StudioPlaybackTimeline(positionMs = position, durationMs = 100000, onSeek = { updates++ }, onSeekStart = { starts++ },
                    onSeekFinished = { position = it; finishes++ })
            }
        }
        val bar = compose.onNodeWithContentDescription(label = "Playback position")
        bar.performTouchInput { swipeRight() }
        compose.runOnIdle {
            assertEquals(expected = 1, actual = starts)
            assertEquals(expected = 1, actual = finishes)
            assertTrue(actual = updates > 0)
            assertTrue(actual = position > 70000)
        }
    }

    @Test fun miniPlayerActionsAreIndependent() {
        var expanded = 0
        var dismissed = 0
        var playing by mutableStateOf(value = false)
        compose.setContent {
            StudioTheme {
                StudioMiniPlayer(artwork = {}, title = { StudioText(text = "Ridge") }, subtitle = {}, playing = playing, onPlayPause = { playing = !playing },
                    onExpand = { expanded++ }, onDismiss = { dismissed++ })
            }
        }
        compose.onNodeWithContentDescription(label = "Play").performClick()
        compose.onNodeWithContentDescription(label = "Pause").assertExists()
        compose.onNodeWithContentDescription(label = "Dismiss").performClick()
        compose.runOnIdle { assertEquals(expected = 0, actual = expanded); assertEquals(expected = 1, actual = dismissed) }
        compose.onNodeWithText(text = "Ridge").performClick()
        compose.runOnIdle { assertEquals(expected = 1, actual = expanded) }
    }

    @Test fun policySelectionExcludesDisabledOptions() {
        var selected by mutableStateOf(value = "A")
        compose.setContent {
            StudioTheme {
                StudioPolicySelector(options = listOf("A", "B", "C"), selected = selected, onSelect = { selected = it },
                    title = { it }, description = { "Option $it" }, enabled = { it != "C" })
            }
        }
        compose.onNodeWithText(text = "B").performClick().assertIsSelected()
        compose.onNodeWithText(text = "A").assertIsNotSelected()
        compose.onNodeWithText(text = "C").assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(expected = "B", actual = selected) }
    }
}
