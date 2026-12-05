package kplayer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kplayer.core.audio.AudioInterruption
import kplayer.core.audio.AudioSession
import kplayer.core.audio.AudioSessionConfig
import kplayer.core.audio.AudioSessionMode
import kplayer.engine.AudioSessionCoordinator
import kplayer.engine.KMediaManager
import kplayer.interruption.DefaultPlaybackInterruptionHandler
import kplayer.interruption.InterruptionConfig
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackStatus
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class KMediaManagerAudioFocusTest {

    @Test
    fun `audio focus loss pauses playback`() = runTest {
        val focusController = FakeAudioSession()
        val player = FakePlayer()

        val manager = createManager(
            player = player,
            focusController = focusController
        )
        runCurrent()

        player.loadAndPlay()

        assertEquals(
            expected = PlaybackStatus.Playing,
            actual = player.state.value.status
        )

        focusController.emitInterruption(
            interruption = AudioInterruption.Began
        )
        runCurrent()

        assertEquals(
            expected = PlaybackStatus.Paused,
            actual = player.state.value.status
        )

        manager.release()
    }

    @Test
    fun `audio focus regain resumes playback`() = runTest {
        val focusController = FakeAudioSession()
        val player = FakePlayer()

        val manager = createManager(
            player = player,
            focusController = focusController
        )
        runCurrent()

        player.loadAndPlay()

        focusController.emitInterruption(
            interruption = AudioInterruption.Began
        )
        runCurrent()

        assertEquals(
            expected = PlaybackStatus.Paused,
            actual = player.state.value.status
        )

        focusController.emitInterruption(
            interruption = AudioInterruption.Ended(systemAllowsResume = true)
        )
        runCurrent()

        assertEquals(
            expected = PlaybackStatus.Playing,
            actual = player.state.value.status
        )

        manager.release()
    }

    @Test
    fun userPauseBeforeFocusReturnsKeepsCustomPlayerPaused() = runTest {
        val audioSession = FakeAudioSession()
        val player = FakePlayer()
        val manager = createManager(player = player, focusController = audioSession)
        player.loadAndPlay()

        audioSession.emitInterruption(interruption = AudioInterruption.Began)
        manager.pause()
        audioSession.emitInterruption(interruption = AudioInterruption.Ended(systemAllowsResume = true))
        runCurrent()

        assertEquals(expected = PlaybackStatus.Paused, actual = manager.state.value.status)
        assertEquals(expected = 1, actual = player.playCallCount)
        manager.release()
    }

    @Test
    fun customPlayerDrainsAcceptedCommandsBeforeRelease() = runTest {
        val player = FakePlayer()
        val manager = createManager(player = player, focusController = FakeAudioSession())
        manager.play()
        manager.seekTo(positionMs = 500)
        manager.release()
        manager.play()
        manager.seekTo(positionMs = 1000)
        manager.release()
        runCurrent()

        assertEquals(expected = 1, actual = player.playCallCount)
        assertEquals(expected = 500L, actual = manager.state.value.positionMs)
        assertEquals(expected = PlaybackStatus.Released, actual = manager.state.value.status)
    }

    @Test
    fun `transient audio focus loss pauses playback`() = runTest {
        val focusController = FakeAudioSession()
        val player = FakePlayer()

        val manager = createManager(
            player = player,
            focusController = focusController
        )
        runCurrent()

        player.loadAndPlay()

        focusController.emitInterruption(
            interruption = AudioInterruption.Began
        )
        runCurrent()

        assertEquals(
            expected = PlaybackStatus.Paused,
            actual = player.state.value.status
        )

        manager.release()
    }

    @Test
    fun `duck lowers volume without pausing and restores on end`() = runTest {
        val focusController = FakeAudioSession()
        val player = FakePlayer()

        val manager = createManager(
            player = player,
            focusController = focusController
        )
        runCurrent()

        player.loadAndPlay()

        // MediaPlayerDefault duckPolicy = LowerVolume(0.2)
        focusController.emitInterruption(interruption = AudioInterruption.DuckBegan)
        runCurrent()

        assertEquals(expected = PlaybackStatus.Playing, actual = player.state.value.status) // never pauses
        assertEquals(expected = 0.2f, actual = player.state.value.volume)

        focusController.emitInterruption(interruption = AudioInterruption.DuckEnded)
        runCurrent()

        assertEquals(expected = PlaybackStatus.Playing, actual = player.state.value.status)
        assertEquals(expected = 1f, actual = player.state.value.volume) // restored

        manager.release()
    }

}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.createManager(
    player: FakePlayer,
    focusController: AudioSession,
    config: InterruptionConfig = InterruptionConfig.MediaPlayerDefault,
): KMediaManager<FakePlaybackState, FakePlayer> {
    val manager = KMediaManager(
        player = player,
        playbackInterruptionHandler = DefaultPlaybackInterruptionHandler(
            config = MutableStateFlow(value = config),
            player = player,
            audioSession = focusController,
        ),
        observers = emptyList(),
        audioSessionCoordinator = AudioSessionCoordinator(
            session = focusController,
            config = MutableStateFlow(value = AudioSessionConfig(mode = AudioSessionMode.Music)),
        ),
        scope = backgroundScope,
    )
    // Run the freshly-launched collector until it actually subscribes to
    // focusChanges, otherwise an emit() before that point (unbuffered
    // MutableSharedFlow) is silently dropped.
    runCurrent()
    return manager
}