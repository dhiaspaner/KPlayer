package kplayer

import kplayer.core.event.PlaybackEvent
import kplayer.core.state.PlaybackStatus
import kplayer.videoplayer.VideoPlayerStateMachine
import kplayer.core.state.MediaSource

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackStateMachineTest {

    @Test
    fun `load from idle enters buffering`() {
        val machine = VideoPlayerStateMachine()

        val source = MediaSource.Url(value = "video.mp4")

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = source))

        val state = machine.state.value

        assertEquals(expected = PlaybackStatus.Buffering, actual = state.status)
        assertEquals(expected = source, actual = state.source)
        assertEquals(expected = 0L, actual = state.positionMs)
    }

    @Test
    fun `ready after buffering enters ready and records duration`() {
        val machine = VideoPlayerStateMachine()

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "video.mp4")))
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))

        val state = machine.state.value

        // State machine lands on Ready; platform drives the subsequent play() call
        assertEquals(expected = PlaybackStatus.Ready, actual = state.status)
        assertEquals(expected = 100_000, actual = state.durationMs)
    }

    @Test
    fun `platform play after ready enters playing`() {
        val machine = VideoPlayerStateMachine()

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "video.mp4")))
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)

        assertEquals(expected = PlaybackStatus.Playing, actual = machine.state.value.status)
    }

    @Test
    fun `pause while playing enters paused`() {
        val machine = VideoPlayerStateMachine()

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "video.mp4")))
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)
        machine.onEvent(event = PlaybackEvent.PlaybackPaused)

        assertEquals(expected = PlaybackStatus.Paused, actual = machine.state.value.status)
    }

    @Test
    fun `play while paused resumes playback`() {
        val machine = VideoPlayerStateMachine()

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "video.mp4")))
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)
        machine.onEvent(event = PlaybackEvent.PlaybackPaused)
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)

        assertEquals(expected = PlaybackStatus.Playing, actual = machine.state.value.status)
    }

    @Test
    fun `stop resets position`() {
        val machine = VideoPlayerStateMachine()

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "video.mp4")))
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)
        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 5000))
        machine.onEvent(event = PlaybackEvent.StopRequested)

        val state = machine.state.value

        assertEquals(expected = PlaybackStatus.Stopped, actual = state.status)
        assertEquals(expected = 0L, actual = state.positionMs)
    }

    @Test
    fun `position changes only while playing`() {
        val machine = VideoPlayerStateMachine()

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "video.mp4")))
        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 5000))

        assertEquals(expected = 0L, actual = machine.state.value.positionMs)

        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)
        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 5000))

        assertEquals(expected = 5000L, actual = machine.state.value.positionMs)
    }

    @Test
    fun `playback completed enters completed state`() {
        val machine = VideoPlayerStateMachine()

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "video.mp4")))
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)
        machine.onEvent(event = PlaybackEvent.PlaybackCompleted)

        assertEquals(expected = PlaybackStatus.Completed, actual = machine.state.value.status)
    }

    @Test
    fun `completion arriving after a pause at end of media still enters completed`() {
        val machine = VideoPlayerStateMachine()

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "video.mp4")))
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)

        // Native players flip to "not playing" before signalling completion; the
        // pause must not strand us in Paused.
        machine.onEvent(event = PlaybackEvent.PlaybackPaused)
        machine.onEvent(event = PlaybackEvent.PlaybackCompleted)

        assertEquals(expected = PlaybackStatus.Completed, actual = machine.state.value.status)
    }

    @Test
    fun `failure enters error state`() {
        val machine = VideoPlayerStateMachine()

        machine.onEvent(event = PlaybackEvent.Failure(message = "Network error"))

        val state = machine.state.value

        assertEquals(expected = PlaybackStatus.Error, actual = state.status)
        assertEquals(expected = "Network error", actual = state.errorMessage)
    }

    @Test
    fun `release enters released state`() {
        val machine = VideoPlayerStateMachine()

        machine.onEvent(event = PlaybackEvent.ReleaseRequested)

        assertEquals(expected = PlaybackStatus.Released, actual = machine.state.value.status)
    }

    @Test
    fun `buffering interrupts playback in middle`() {
        val machine = VideoPlayerStateMachine()

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "video.mp4")))
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)
        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 50_000))
        machine.onEvent(event = PlaybackEvent.BufferingStarted)

        val state = machine.state.value

        assertEquals(expected = PlaybackStatus.Buffering, actual = state.status)
        assertEquals(expected = 50_000, actual = state.positionMs)
    }

    @Test
    fun `buffering resumes playback in middle`() {
        val machine = VideoPlayerStateMachine()

        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "video.mp4")))
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)
        machine.onEvent(event = PlaybackEvent.PositionSynced(positionMs = 50_000))

        machine.onEvent(event = PlaybackEvent.BufferingStarted)
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)

        val state = machine.state.value

        assertEquals(expected = PlaybackStatus.Playing, actual = state.status)
        assertEquals(expected = 50_000, actual = state.positionMs)
    }

    @Test
    fun `policy pauses on background when playing`() {
        val machine = VideoPlayerStateMachine()
        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "video.mp4")))
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)

        // PolicyController calls pause() → PlaybackPaused arrives at state machine
        machine.onEvent(event = PlaybackEvent.PlaybackPaused)

        assertEquals(expected = PlaybackStatus.Paused, actual = machine.state.value.status)
    }

    @Test
    fun `policy resumes after background if was playing`() {
        val machine = VideoPlayerStateMachine()
        machine.onEvent(event = PlaybackEvent.LoadRequested(source = MediaSource.Url(value = "video.mp4")))
        machine.onEvent(event = PlaybackEvent.Ready(durationMs = 100_000))
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)

        // Background → policy pauses
        machine.onEvent(event = PlaybackEvent.PlaybackPaused)
        assertEquals(expected = PlaybackStatus.Paused, actual = machine.state.value.status)

        // Foreground → policy plays → native fires PlaybackStarted
        machine.onEvent(event = PlaybackEvent.PlaybackStarted)
        assertEquals(expected = PlaybackStatus.Playing, actual = machine.state.value.status)
    }
}
