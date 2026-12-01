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
    private fun start(page: Location = Location(), view: StudioView = StudioView.App) {
        ui.setContent { Box(Modifier.width(390.dp)) { StudioContent(h.owner, view, page) } }
    }
    private fun click(label: String) = ui.onNode(hasText(label) and hasClickAction()).performScrollTo().performClick()
    @Test fun viewMenuPreservesLibraryFiltersAndGallerySelection() {
        start(Location(Destination.Library), StudioView.Gallery)
        fun switch(label: String) {
            ui.onNodeWithContentDescription("Choose Studio view").performClick()
            ui.onNode(hasText(label) and hasAnyAncestor(isPopup())).performClick()
        }
        click("Palette")
        switch("App screens")
        ui.onNodeWithContentDescription("Search library").performTextInput("river")
        switch("Design system")
        ui.onNodeWithText("Palette").assertIsSelected()
        switch("App screens")
        ui.onNodeWithContentDescription("Search library").assertTextContains("river")
    }

    @Test fun oneEngineAcrossDetailsInspectorMiniAndFullscreen() {
        start()
        click("View details")
        click("Play film")
        ui.runOnIdle { h.engines.single().ready(6000) }
        click("Inspector")
        ui.onNodeWithText("Playback Inspector").assertExists()
        click("Close inspector")
        ui.onNodeWithContentDescription("Enter fullscreen").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Exit fullscreen").performClick()
        click("Minimize")
        ui.onNodeWithContentDescription("Pause").performClick()
        assertEquals("pause", h.engines.single().calls.last())
        ui.onNodeWithText("Open player  ↗").performClick()
        ui.onNodeWithText("0:06").assertExists()
        click("Minimize")
        ui.onNodeWithContentDescription("Dismiss").performClick()
        assertEquals("release", h.engines.single().calls.last())
    }

    @Test fun urlValidationAndSearchUseLocalPresentationState() {
        start(Location(Destination.Library))
        click("Custom URLs")
        click("Add media URL")
        ui.onNodeWithText("Add to library").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Media URL").performTextInput("https://example.org/a.mp3?token=private")
        click("Audio")
        click("Add to library")
        ui.onNodeWithText("Custom audio").assertExists()
        ui.onNodeWithContentDescription("Search library").performTextInput("unmatched")
        ui.onNodeWithText("No titles match your filters.").assertExists()
        click("Clear search and filters")
        ui.onNodeWithText("Custom audio").assertExists()
    }
    @Test fun selectedChapterLoadsItsOwnSource() {
        start(Location(details = Catalog.book))
        click("The Open Road")
        assertEquals(Catalog.book.sources[1], h.engines.single().state.value.source)
        ui.onNodeWithText("2. The Open Road").assertExists()
    }
    @Test fun playgroundFiltersAndClearsOnlyObservedErrors() {
        start(Location(Destination.Playground))
        click("Error handling")
        click("Load demo")
        ui.runOnIdle { h.engines.single().events.tryEmit(PlaybackEvent.Failure(PlaybackError.Source("secret"))) }
        click("Inspect events")
        click("Error")
        click("Show details")
        click("Clear events")
        ui.onNodeWithText("No events in this view.").assertExists()
        click("Close inspector")
        click("Load working source")
        assertEquals(Catalog.ridge, h.active.item)
    }
    @Test fun settingsChangesSurviveNavigation() {
        start(Location(Destination.Settings))
        click("Broadcast")
        click("Preview controls")
        ui.onNodeWithText("Open a media item to try these controls.").assertExists()
        ui.onNodeWithText("Library").performClick()
        ui.onNodeWithText("Settings").performClick()
        ui.onNodeWithText("Broadcast").assertIsSelected()
        assertEquals("Broadcast", h.storage["layout"])
    }
}
