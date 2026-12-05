package studio

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import kplayer.interruption.*
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

class PolicyEditorInventoryTest {
    @get:Rule val ui = createComposeRule()

    private fun click(
        label: String,
    ) {
        ui.onNode(matcher = hasText(text = label) and hasClickAction()).performScrollTo().performClick()
    }

    @Test
    fun generatedDuckingOnlyConfigurationCompilesAndOmitsVideoRules() {
        val settings = StudioPolicy(base = StudioBase.AutoResuming, rules = emptyMap(), duck = DuckPolicy.Ignore)
        val fixture = java.io.File("src/jvmTest/kotlin/studio/examples/duck/GeneratedDuckOnly.kt").readText()
        assertEquals(expected = fixture.substringAfter(delimiter = "\n\n").trimEnd(), actual = settings.kotlin())
        assertEquals(expected = studio.examples.duck.config, actual = settings.config())
    }

    @Test
    fun everyCardOpensWithoutWritingAndExposesItsSdkChoices() {
        val h = StudioHarness()
        try {
            val inherited = StudioPolicy(rules = emptyMap())
            h.owner.preferences(p = h.owner.library.preferences.value.copy(playbackPolicy = inherited))
            ui.setContent { StudioContent(playback = h.owner, initial = Location(destination = Destination.Settings)) }
            for (base in StudioBase.entries) ui.onNodeWithText(text = base.name).assertExists()
            for (event in PolicyEvent.entries) {
                val before = h.storage.toMap()
                click(label = "Edit ${event.title}")
                ui.onNodeWithText(text = "Use inherited rule").assertIsSelected()
                assertEquals(expected = before, actual = h.storage)
                if (event == PolicyEvent.Duck) {
                    click(label = "Lower volume")
                    ui.onNodeWithContentDescription(label = "Ducked volume").assertExists()
                    click(label = "Keep volume")
                    assertEquals(expected = DuckPolicy.Ignore, actual = h.owner.library.preferences.value.playbackPolicy.duck)
                } else {
                    click(label = "Override this event")
                    for (option in PlaybackDecision.entries) ui.onNodeWithText(text = option.name).assertExists()
                    for (option in ResumePolicy.entries) {
                        val label = when (option) {
                            ResumePolicy.Always -> "Resume when clear"
                            ResumePolicy.WhenSystemAllows -> "Resume if system allows"
                            ResumePolicy.Never -> "Require explicit Play"
                        }
                        ui.onNodeWithText(text = label).assertExists()
                    }
                    for (option in PresentationDecision.entries) {
                        val label = when (option) {
                            PresentationDecision.EnterPictureInPicture -> "Enter PiP"
                            PresentationDecision.KeepCurrent -> "Keep current"
                        }
                        val node = ui.onNodeWithText(text = label)
                        if (event.visibility != null) node.assertExists() else node.assertDoesNotExist()
                    }
                    click(label = "Playing")
                    click(label = "Pause")
                    click(label = "Require explicit Play")
                    val persisted = StudioPolicy.load(read = h.storage::get)
                    assertEquals(
                        expected = EventRule(playing = true, playback = PlaybackDecision.Pause, recovery = ResumePolicy.Never),
                        actual = persisted.rules[event],
                    )
                }
                click(label = "Use inherited rule")
                assertEquals(expected = inherited, actual = StudioPolicy.load(read = h.storage::get))
            }
        } finally {
            h.owner.close()
        }
    }
}
