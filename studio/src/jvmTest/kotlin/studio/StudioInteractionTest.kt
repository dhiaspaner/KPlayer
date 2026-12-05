package studio

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kplayer.core.event.PlaybackEvent
import kplayer.core.state.PlaybackError
import org.junit.After
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

class StudioInteractionTest {
    @get:Rule val ui = createComposeRule()
    private val h = StudioHarness()
    @After fun close() = h.owner.close()
    private fun start(
        page: Location = Location(),
        view: StudioView = StudioView.App,
    ) {
        ui.setContent { Box(modifier = Modifier.width(width = 390.dp)) { StudioContent(playback = h.owner, initialView = view, initial = page) } }
    }
    private fun click(
        label: String,
    ) = ui.onNode(matcher = hasText(text = label) and hasClickAction()).performScrollTo().performClick()
    @Test fun viewMenuPreservesLibraryFiltersAndGallerySelection() {
        start(page = Location(destination = Destination.Library), view = StudioView.Gallery)
        fun switch(
            label: String,
        ) {
            ui.onNodeWithContentDescription(label = "Choose Studio view").performClick()
            ui.onNode(matcher = hasText(text = label) and hasAnyAncestor(matcher = isPopup())).performClick()
        }
        click(label = "Palette")
        switch(label = "App screens")
        ui.onNodeWithContentDescription(label = "Search library").performTextInput(text = "river")
        switch(label = "Design system")
        ui.onNodeWithText(text = "Palette").assertIsSelected()
        switch(label = "App screens")
        ui.onNodeWithContentDescription(label = "Search library").assertTextContains(value = "river")
    }

    @Test fun oneEngineAcrossDetailsInspectorMiniAndFullscreen() {
        start()
        click(label = "View details")
        click(label = "Play film")
        ui.runOnIdle { h.engines.single().ready(position = 6000) }
        click(label = "Inspector")
        ui.onNodeWithText(text = "Playback Inspector").assertExists()
        click(label = "Close inspector")
        ui.onNodeWithContentDescription(label = "Enter fullscreen").performScrollTo().performClick()
        ui.onNodeWithContentDescription(label = "Exit fullscreen").performClick()
        click(label = "Minimize")
        ui.onNodeWithContentDescription(label = "Pause").performClick()
        assertEquals(expected = "pause", actual = h.engines.single().calls.last())
        ui.onNodeWithText(text = "Open player  ↗").performClick()
        ui.onNodeWithText(text = "0:06").assertExists()
        click(label = "Minimize")
        ui.onNodeWithContentDescription(label = "Dismiss").performClick()
        assertEquals(expected = "release", actual = h.engines.single().calls.last())
    }

    @Test fun urlValidationAndSearchUseLocalPresentationState() {
        start(page = Location(destination = Destination.Library))
        click(label = "Custom URLs")
        click(label = "Add media URL")
        ui.onNodeWithText(text = "Add to library").assertIsNotEnabled()
        ui.onNodeWithContentDescription(label = "Media URL").performTextInput(text = "https://example.org/a.mp3?token=private")
        click(label = "Audio")
        click(label = "Add to library")
        ui.onNodeWithText(text = "Custom audio").assertExists()
        ui.onNodeWithContentDescription(label = "Search library").performTextInput(text = "unmatched")
        ui.onNodeWithText(text = "No titles match your filters.").assertExists()
        click(label = "Clear search and filters")
        ui.onNodeWithText(text = "Custom audio").assertExists()
    }
    @Test fun selectedChapterLoadsItsOwnSource() {
        start(page = Location(details = Catalog.book))
        click(label = "The Open Road")
        assertEquals(expected = Catalog.book.sources[1], actual = h.engines.single().state.value.source)
        ui.onNodeWithText(text = "2. The Open Road").assertExists()
    }
    @Test fun playgroundFiltersAndClearsOnlyObservedErrors() {
        start(page = Location(destination = Destination.Playground))
        click(label = "Error handling")
        click(label = "Load demo")
        ui.runOnIdle { h.engines.single().events.tryEmit(value = PlaybackEvent.Failure(error = PlaybackError.Source(message = "secret"))) }
        click(label = "Inspect events")
        click(label = "Error")
        click(label = "Show details")
        click(label = "Clear events")
        ui.onNodeWithText(text = "No events in this view.").assertExists()
        click(label = "Close inspector")
        click(label = "Load working source")
        assertEquals(expected = Catalog.trailer, actual = h.active.item)
    }
    @Test fun editorLimitsPresentationAndRemovesSpecificOverrides() {
        start(page = Location(destination = Destination.Settings))
        click(label = "Edit Screen locked")
        click(label = "Override this event")
        click(label = "Enter PiP")
        ui.onNodeWithText(text = "Fallback recovery").assertExists()
        click(label = "Keep current")
        ui.onNodeWithText(text = "Fallback recovery").assertDoesNotExist()
        click(label = "Use inherited rule")
        assertEquals(expected = null, actual = h.owner.library.preferences.value.playbackPolicy.rules[PolicyEvent.Lock])
        click(label = "Edit Headphones disconnected")
        click(label = "Override this event")
        ui.onNodeWithText(text = "Enter PiP").assertDoesNotExist()
        click(label = "Require explicit Play")
        assertEquals(expected = kplayer.interruption.ResumePolicy.Never,
            actual = h.owner.library.preferences.value.playbackPolicy.rules[PolicyEvent.Headphones]?.recovery)
        click(label = "Edit Audio ducking")
        click(label = "Lower volume")
        ui.onNodeWithContentDescription(label = "Ducked volume").assertExists()
        click(label = "Copy Kotlin")
    }
    @Test fun settingsChangesSurviveNavigation() {
        start(page = Location(destination = Destination.Settings))
        click(label = "Broadcast")
        click(label = "Preview controls")
        ui.onNodeWithText(text = "Open a media item to try these controls.").assertExists()
        ui.onNodeWithText(text = "Library").performClick()
        ui.onNodeWithText(text = "Settings").performClick()
        ui.onNodeWithText(text = "Broadcast").assertIsSelected()
        assertEquals(expected = "Broadcast", actual = h.storage["layout"])
    }
}
