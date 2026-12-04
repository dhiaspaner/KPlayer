package kplayer.audioplayer

import kplayer.core.event.PlaybackEvent
import kplayer.core.player.PlaybackStateMachine
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The audio counterpart of `:video`'s `PlaybackStateMachineTest`.
 *
 * These run on a plain JVM test runtime with no `Dispatchers.setMain()`, and with no
 * dispatcher configured on the machine at all: transitions run inline on the calling
 * thread under the graph's re-entrant lock. Every assertion reads `state.value` on the
 * line after `onEvent`, so they also pin down that `onEvent` is synchronous.
 */
class AudioPlayerStateMachineTest {

    private val source = MediaSource.Url(value = "episode.mp3")

    private fun playingMachine(
        durationMs: Long = 100_000L,
    ) =
        PlaybackStateMachine(initialState = AudioPlayerState()).apply {
            onEvent(event = PlaybackEvent.LoadRequested(source = source))
            onEvent(event = PlaybackEvent.Ready(durationMs = durationMs))
            onEvent(event = PlaybackEvent.PlaybackStarted)
        }

    @Test
    fun startsIdle() {
        assertEquals(expected = PlaybackStatus.Idle, actual = PlaybackStateMachine(initialState = AudioPlayerState()).state.value.status)
    }

    @Test
    fun loadFromIdleEntersBufferingAndRecordsTheSource() {
        val machine = PlaybackStateMachine(initialState = AudioPlayerState())

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = source))

        val state = machine.state.value
        assertEquals(expected = PlaybackStatus.Buffering, actual = state.status)
        assertEquals(expected = source, actual = state.source)
        assertEquals(expected = 0L, actual = state.positionMs)
    }

    @Test
    fun readyAfterBufferingEntersReadyAndRecordsDuration() {
        val machine = PlaybackStateMachine(initialState = AudioPlayerState())

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = source))
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))

        val state = machine.state.value
        // Lands on Ready; the platform drives the subsequent play() call.
        assertEquals(expected = PlaybackStatus.Ready, actual = state.status)
        assertEquals(expected = 100_000L, actual = state.durationMs)
    }

    @Test
    fun platformPlayAfterReadyEntersPlaying() {
        assertEquals(expected = PlaybackStatus.Playing, actual = playingMachine().state.value.status)
    }

    @Test
    fun remoteBufferingEndsWithoutASecondReadyOrPlayingNotification() {
        val machine = playingMachine()
        machine.onEvent(event = PlaybackEvent.BufferingStarted)
        assertEquals(expected = PlaybackStatus.Buffering, actual = machine.state.value.status)
        machine.onEvent(event = PlaybackEvent.BufferingEnded)
        assertEquals(expected = PlaybackStatus.Playing, actual = machine.state.value.status)
        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 1250))
        assertEquals(expected = 1250L, actual = machine.state.value.positionMs)
        machine.onEvent(event = PlaybackEvent.BufferingStarted)
        machine.onEvent(event = PlaybackEvent.PlaybackPaused)
        machine.onEvent(event = PlaybackEvent.BufferingEnded)
        assertEquals(expected = PlaybackStatus.Paused, actual = machine.state.value.status)
        machine.onEvent(event = PlaybackEvent.LoadRequested(source = source))
        machine.onEvent(event = PlaybackEvent.BufferingEnded)
        assertEquals(expected = PlaybackStatus.Buffering, actual = machine.state.value.status)
    }

    @Test
    fun pauseWhilePlayingEntersPaused() {
        val machine = playingMachine()

        machine.onEvent(event = PlaybackEvent.PlaybackPaused)

        assertEquals(expected = PlaybackStatus.Paused, actual = machine.state.value.status)
    }

    @Test
    fun playWhilePausedResumesPlayback() {
        val machine = playingMachine()

        machine.onEvent(event = PlaybackEvent.PlaybackPaused)
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)

        assertEquals(expected = PlaybackStatus.Playing, actual = machine.state.value.status)
    }

    @Test
    fun stopResetsPosition() {
        val machine = playingMachine()

        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 5_000))
        machine.onEvent(event = PlaybackEvent.StopRequested)

        val state = machine.state.value
        assertEquals(expected = PlaybackStatus.Stopped, actual = state.status)
        assertEquals(expected = 0L, actual = state.positionMs)
    }

    @Test
    fun positionAppliesWhilePlayingOrPausedButNotWhileBufferingALoad() {
        val machine = PlaybackStateMachine(initialState = AudioPlayerState())

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = source))
        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 5_000))
        assertEquals(expected = 0L, actual = machine.state.value.positionMs)

        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)
        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 5_000))
        assertEquals(expected = 5_000L, actual = machine.state.value.positionMs)

        // Still applied while paused, so a seek made from a paused player shows up.
        machine.onEvent(event = PlaybackEvent.PlaybackPaused)
        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 7_000))
        assertEquals(expected = 7_000L, actual = machine.state.value.positionMs)
    }

    @Test
    fun bufferingMidPlaybackKeepsThePosition() {
        val machine = playingMachine()

        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 50_000))
        machine.onEvent(event = PlaybackEvent.BufferingStarted)

        val state = machine.state.value
        assertEquals(expected = PlaybackStatus.Buffering, actual = state.status)
        assertEquals(expected = 50_000L, actual = state.positionMs)
    }

    @Test
    fun recoveringFromAMidPlaybackStallResumesAtTheSamePosition() {
        val machine = playingMachine()

        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 50_000))
        machine.onEvent(event = PlaybackEvent.BufferingStarted)
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)

        val state = machine.state.value
        assertEquals(expected = PlaybackStatus.Playing, actual = state.status)
        assertEquals(expected = 50_000L, actual = state.positionMs)
    }

    @Test
    fun playbackCompletedEntersCompleted() {
        val machine = playingMachine()

        machine.onEvent(event = PlaybackEvent.PlaybackCompleted)

        assertEquals(expected = PlaybackStatus.Completed, actual = machine.state.value.status)
    }

    @Test
    fun completionArrivingAfterAPauseAtEndOfMediaStillEntersCompleted() {
        val machine = playingMachine()

        // Native players flip to "not playing" before signalling completion; the
        // pause must not strand us in Paused.
        machine.onEvent(event = PlaybackEvent.PlaybackPaused)
        machine.onEvent(event = PlaybackEvent.PlaybackCompleted)

        assertEquals(expected = PlaybackStatus.Completed, actual = machine.state.value.status)
    }

    @Test
    fun completionSnapsThePositionToTheEndOfTheMedia() {
        val machine = playingMachine(durationMs = 100_000)

        // Where a 500ms sync loop typically leaves it: just short of the end.
        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 99_600))
        machine.onEvent(event = PlaybackEvent.PlaybackCompleted)

        assertEquals(expected = 100_000L, actual = machine.state.value.positionMs)
    }

    @Test
    fun completionLeavesALiveStreamPositionAlone() {
        val machine = playingMachine(durationMs = 0)

        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 99_600))
        machine.onEvent(event = PlaybackEvent.PlaybackCompleted)

        // No duration means no end to snap to.
        assertEquals(expected = 99_600L, actual = machine.state.value.positionMs)
    }

    @Test
    fun seekingBackFromCompletedMovesThePosition() {
        val machine = playingMachine()

        machine.onEvent(event = PlaybackEvent.PlaybackCompleted)
        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 0))

        // Dropping this is what left the seek bar pinned at the end after a restart.
        assertEquals(expected = 0L, actual = machine.state.value.positionMs)
        assertEquals(expected = PlaybackStatus.Completed, actual = machine.state.value.status)
    }

    @Test
    fun playingAgainFromCompletedReEntersPlaying() {
        val machine = playingMachine()

        machine.onEvent(event = PlaybackEvent.PlaybackCompleted)
        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 0))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)

        assertEquals(expected = PlaybackStatus.Playing, actual = machine.state.value.status)

        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 3_000))
        assertEquals(expected = 3_000L, actual = machine.state.value.positionMs)
    }

    @Test
    fun rebufferingAReplayFromCompletedEntersBuffering() {
        val machine = playingMachine()

        machine.onEvent(event = PlaybackEvent.PlaybackCompleted)
        machine.onEvent(event = PlaybackEvent.BufferingStarted)

        assertEquals(expected = PlaybackStatus.Buffering, actual = machine.state.value.status)
    }

    @Test
    fun failureEntersErrorAndRecordsTheMessage() {
        val machine = PlaybackStateMachine(initialState = AudioPlayerState())

        machine.onEvent(event = PlaybackEvent.Failure(message = "Network error"))

        val state = machine.state.value
        assertEquals(expected = PlaybackStatus.Error, actual = state.status)
        assertEquals(expected = "Network error", actual = state.errorMessage)
    }

    @Test
    fun failureIsAcceptedFromAnyState() {
        val machine = playingMachine()

        machine.onEvent(event = PlaybackEvent.Failure(message = "Decoder died"))

        assertEquals(expected = PlaybackStatus.Error, actual = machine.state.value.status)
    }

    @Test
    fun loadingAgainClearsAPreviousError() {
        val machine = PlaybackStateMachine(initialState = AudioPlayerState())

        machine.onEvent(event = PlaybackEvent.Failure(message = "Network error"))
        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "other.mp3")))

        val state = machine.state.value
        assertEquals(expected = PlaybackStatus.Buffering, actual = state.status)
        assertNull(actual = state.errorMessage)
        assertEquals(expected = MediaSource.Url(value = "other.mp3"), actual = state.source)
    }

    @Test
    fun releaseEntersReleasedFromAnyState() {
        val machine = playingMachine()

        machine.onEvent(event = PlaybackEvent.ReleaseRequested)

        assertEquals(expected = PlaybackStatus.Released, actual = machine.state.value.status)
    }

    @Test
    fun speedAndVolumeAreRecordedWithoutChangingStatus() {
        val machine = playingMachine()

        machine.onEvent(event = PlaybackEvent.SpeedChanged(speed = 1.5f))
        machine.onEvent(event = PlaybackEvent.VolumeChanged(volume = 0.25f))

        val state = machine.state.value
        assertEquals(expected = PlaybackStatus.Playing, actual = state.status)
        assertEquals(expected = 1.5f, actual = state.playbackSpeed)
        assertEquals(expected = 0.25f, actual = state.volume)
    }

    @Test
    fun subtitleCuesAreAbsorbedRatherThanDispatched() {
        val machine = playingMachine()

        // Cannot happen without a surface, but the event type is shared with video
        // — it must not disturb the graph if something does emit it.
        machine.onEvent(event = PlaybackEvent.SubtitleCueChanged(text = "unexpected"))

        assertEquals(expected = PlaybackStatus.Playing, actual = machine.state.value.status)
    }

    // ── Synchrony ─────────────────────────────────────────────────────────────

    /**
     * What the injected-scope tests here used to guard, now that there is no scope to
     * inject: the machine takes no dispatcher at all, so no dispatcher choice can
     * defer a transition or leave `state.value` stale behind one.
     */
    @Test
    fun everyEventAppliesBeforeOnEventReturns() {
        val machine = PlaybackStateMachine(initialState = AudioPlayerState())

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = source))
        assertEquals(expected = PlaybackStatus.Buffering, actual = machine.state.value.status)

        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        assertEquals(expected = PlaybackStatus.Ready, actual = machine.state.value.status)

        machine.onEvent(event = PlaybackEvent.PlaybackStarted)
        assertEquals(expected = PlaybackStatus.Playing, actual = machine.state.value.status)

        machine.onEvent(event = PlaybackEvent.PlaybackCompleted)
        assertEquals(expected = PlaybackStatus.Completed, actual = machine.state.value.status)
    }

}
