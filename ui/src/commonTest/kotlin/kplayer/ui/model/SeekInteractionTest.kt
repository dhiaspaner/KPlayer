package kplayer.ui.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The scrub rule, tested with no Compose, no coroutines and no player — which is
 * the point of it being a value in `kplayer.ui.model` rather than behaviour welded
 * into a state holder.
 */
class SeekInteractionTest {

    @Test
    fun idle_shows_the_engine_position() {
        assertEquals(expected = 1_000L, actual = SeekInteraction.Idle.displayPosition(enginePositionMs = 1_000L))
        assertFalse(actual = SeekInteraction.Idle.isScrubbing)
    }

    @Test
    fun drag_wins_over_the_engine_and_issues_no_seek() {
        val dragging = SeekInteraction.Idle.onDrag(positionMs = 42_000L).onDrag(positionMs = 43_000L)

        assertTrue(actual = dragging.isScrubbing)
        assertEquals(expected = 43_000L, actual = dragging.displayPosition(enginePositionMs = 1_000L))
        assertNull(actual = dragging.pendingSeekMs)
    }

    @Test
    fun release_commits_exactly_one_seek_and_holds_the_target() {
        val (state, seekToMs) = SeekInteraction.Idle.onDrag(positionMs = 42_000L).onDragEnd()

        assertEquals(expected = 42_000L, actual = seekToMs)
        assertFalse(actual = state.isScrubbing)
        // Still the target, not the engine's stale position — no rubber-band.
        assertEquals(expected = 42_000L, actual = state.displayPosition(enginePositionMs = 1_000L))
    }

    @Test
    fun release_without_a_drag_commits_nothing() {
        val (state, seekToMs) = SeekInteraction.Idle.onDragEnd()

        assertNull(actual = seekToMs)
        assertEquals(expected = SeekInteraction.Idle, actual = state)
    }

    @Test
    fun engine_within_tolerance_counts_as_caught_up() {
        val pending = SeekInteraction.Idle.onDrag(positionMs = 42_000L).onDragEnd().state

        assertTrue(actual = pending.hasCaughtUp(enginePositionMs = 42_000L + SeekInteractionDefaults.SETTLE_TOLERANCE_MS))
        assertTrue(actual = pending.hasCaughtUp(enginePositionMs = 42_000L - SeekInteractionDefaults.SETTLE_TOLERANCE_MS))
        assertFalse(actual = pending.hasCaughtUp(enginePositionMs = 42_000L + SeekInteractionDefaults.SETTLE_TOLERANCE_MS + 1))
    }

    @Test
    fun nothing_pending_never_reports_caught_up() {
        assertFalse(actual = SeekInteraction.Idle.hasCaughtUp(enginePositionMs = 0L))
    }

    @Test
    fun settling_hands_the_thumb_back_to_the_engine() {
        val settled = SeekInteraction.Idle.onDrag(positionMs = 42_000L).onDragEnd().state.settled()

        assertNull(actual = settled.pendingSeekMs)
        assertEquals(expected = 1_000L, actual = settled.displayPosition(enginePositionMs = 1_000L))
    }

    @Test
    fun a_drag_started_while_a_seek_is_pending_wins() {
        val pending = SeekInteraction.Idle.onDrag(positionMs = 42_000L).onDragEnd().state

        assertEquals(expected = 60_000L, actual = pending.onDrag(positionMs = 60_000L).displayPosition(enginePositionMs = 1_000L))
    }
}
