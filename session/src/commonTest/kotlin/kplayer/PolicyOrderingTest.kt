package kplayer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kplayer.core.audio.AudioSessionConfig
import kplayer.core.audio.AudioSessionMode
import kplayer.core.player.EngineMediaPlayer
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackStatus
import kplayer.engine.*
import kplayer.interruption.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class PolicyOrderingTest {
    private val source = MediaSource.Url(value = "fixture.mp4")
    private val pip = InterruptionConfig.MediaPlayerDefault.copy(videoPolicy = videoPlaybackPolicy {
        on(event = AppVisibility.Backgrounded, whenPlaying = true) {
            playback(decision = PlaybackDecision.Continue)
            presentation(decision = PresentationDecision.EnterPictureInPicture)
            ifPresentationUnavailable { playback(decision = PlaybackDecision.Pause) }
        }
    })
    private val capabilities = PictureInPictureState(kind = PictureInPictureKind.System, available = true, canEnter = true)

    private class Fixture(
        val manager: KMediaManager<FakePlaybackState, EngineMediaPlayer<FakePlaybackState>>,
        val engine: FakeMediaEngine,
        val config: MutableStateFlow<InterruptionConfig>,
    ) {
        fun event(
            event: InterruptionEvent,
        ) = manager.playbackInterruptionHandler.onEvent(event = event)
    }

    private fun TestScope.fixture(
        status: PlaybackStatus = PlaybackStatus.Playing,
        intent: Boolean = true,
        policy: InterruptionConfig = pip,
    ): Fixture {
        val config = MutableStateFlow(value = policy)
        val engine = FakeMediaEngine()
        val audio = FakeAudioSession()
        val player = EngineMediaPlayer(
            engine = engine,
            initialState = FakePlaybackState(status = status, source = source, playWhenReady = intent, positionMs = 4200),
            scope = backgroundScope,
        )
        val manager = KMediaManager(
            player = player,
            playbackInterruptionHandler = DefaultPlaybackInterruptionHandler(config = config, player = player, audioSession = audio),
            observers = emptyList(),
            audioSessionCoordinator = AudioSessionCoordinator(session = audio, config = { AudioSessionConfig(mode = AudioSessionMode.Movie) }),
            scope = backgroundScope,
        )
        runCurrent()
        return Fixture(manager = manager, engine = engine, config = config)
    }

    private fun verifySequence(
        scenario: String,
        policy: String,
        initial: String,
        trigger: String,
        expected: List<String>,
        actual: List<String>,
    ) {
        println(listOf("POLICY_SEQUENCE", scenario, policy, initial, trigger, expected, actual).joinToString(separator = "\t"))
        assertEquals(expected = expected, actual = actual, message = "$policy / $initial → $trigger")
    }

    @Test
    fun playingGuardChecksTimelineAndPendingIntentWithoutTransportCommands() = runTest {
        for (status in PlaybackStatus.entries) for (intent in listOf(false, true)) {
            val f = fixture(status = status, intent = intent)
            f.manager.pictureInPicture.bind(capabilities = capabilities, transition = { f.engine.calls += "enter"; true })
            f.event(event = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded))
            runCurrent()
            val eligible = intent && status in setOf(PlaybackStatus.Playing, PlaybackStatus.Buffering, PlaybackStatus.Ready)
            verifySequence(
                scenario = "playingGuardChecksTimelineAndPendingIntentWithoutTransportCommands",
                policy = "Playing-only PiP", initial = "$status / playWhenReady=$intent", trigger = "generic background",
                expected = if (eligible) listOf("enter") else emptyList(), actual = f.engine.calls,
            )
            f.manager.release()
            runCurrent()
        }
    }

    @Test
    fun genericAliasAndSpecificOverrideReplaceEntireRule() = runTest {
        for (aliasLast in listOf(true, false)) {
            val policy = videoPlaybackPolicy {
                if (aliasLast) on(event = AppVisibility.Backgrounded) { presentation(decision = PresentationDecision.EnterPictureInPicture) }
                on(event = InterruptionCause.AppBackgrounded) { playback(decision = PlaybackDecision.Continue) }
                if (!aliasLast) on(event = AppVisibility.Backgrounded) { presentation(decision = PresentationDecision.EnterPictureInPicture) }
                on(event = AppVisibility.ScreenLocked) {}
            }
            assertEquals(expected = !aliasLast, actual = policy.entersWhenPlaying(event = AppVisibility.UserLeftApp))
            val f = fixture(policy = InterruptionConfig.StrictManualResume.copy(videoPolicy = policy))
            f.event(event = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded, visibility = AppVisibility.ScreenLocked))
            runCurrent()
            f.event(event = InterruptionEvent.Ended(cause = InterruptionCause.AppBackgrounded))
            runCurrent()
            verifySequence(
                scenario = "genericAliasAndSpecificOverrideReplaceEntireRule", policy = "StrictManualResume / empty lock override",
                initial = "Playing", trigger = "ScreenLocked → foreground / alias last=$aliasLast",
                expected = listOf("pause"), actual = f.engine.calls,
            )
            assertTrue(actual = f.manager.state.value.details.suppressed)
            f.manager.release()
            runCurrent()
        }
    }

    @Test
    fun routeAndFocusRecoveryWaitForBothEndsAndHonorExplicitPause() = runTest {
        val focus = InterruptionCause.AudioFocusLoss
        val route = InterruptionCause.HeadphonesDisconnected
        for (last in listOf(focus, route)) for (manual in listOf(false, true)) for (restrict in listOf(false, true)) {
            val f = fixture(policy = if (restrict) InterruptionConfig.MediaPlayerDefault else InterruptionConfig.VideoLesson)
            f.event(event = InterruptionEvent.Began(cause = focus))
            f.event(event = InterruptionEvent.Began(cause = route))
            runCurrent()
            if (manual) f.manager.pause()
            runCurrent()
            val before = if (manual) listOf("pause", "pause") else listOf("pause")
            assertEquals(expected = before, actual = f.engine.calls, message = "overlap / explicitPause=$manual")
            f.event(event = InterruptionEvent.Ended(cause = if (last == focus) route else focus))
            runCurrent()
            assertEquals(expected = before, actual = f.engine.calls)
            f.event(event = InterruptionEvent.Ended(cause = last))
            runCurrent()
            verifySequence(
                scenario = "routeAndFocusRecoveryWaitForBothEndsAndHonorExplicitPause",
                policy = if (restrict) "MediaPlayerDefault" else "VideoLesson", initial = "Playing",
                trigger = "focus loss → route loss → explicitPause=$manual → last end=$last",
                expected = if (restrict || manual) before else before + "play", actual = f.engine.calls,
            )
            f.manager.release()
            runCurrent()
        }
    }

    @Test
    fun editingActiveFocusPolicyNeverIssuesAnImmediateTransportCommand() = runTest {
        val f = fixture(policy = InterruptionConfig.VideoLesson)
        f.event(event = InterruptionEvent.Began(cause = InterruptionCause.AudioFocusLoss))
        runCurrent()
        val before = f.manager.state.value
        f.config.value = InterruptionConfig.StrictManualResume
        runCurrent()
        assertEquals(expected = before, actual = f.manager.state.value)
        verifySequence(
            scenario = "editingActiveFocusPolicyNeverIssuesAnImmediateTransportCommand", policy = "VideoLesson → StrictManualResume",
            initial = "Playing", trigger = "focus loss → edit while suppressed", expected = listOf("pause"), actual = f.engine.calls,
        )
        f.manager.release()
    }

    @Test
    fun pendingEntrySettlesAcrossUserCommandsWithoutResurrectingPlay() = runTest {
        for (command in listOf("pause", "stop", "load", "release")) {
            val f = fixture()
            val controller = f.manager.pictureInPicture
            val binding = controller.bind(capabilities = capabilities, transition = { true })
            val generation = controller.videoSession.value
            val request = async { controller.requestEnter() }
            runCurrent()
            assertFalse(actual = request.isCompleted)
            when (command) {
                "pause" -> f.manager.pause()
                "stop" -> f.manager.stop()
                "load" -> f.manager.load(source = MediaSource.Url(value = "replacement.mp4"))
                "release" -> f.manager.release()
            }
            runCurrent()
            val commands = when (command) {
                "pause" -> listOf("pause")
                "stop" -> listOf("pause", "seekTo(0)")
                "load" -> listOf("pause", "setSource(${MediaSource.Url(value = "replacement.mp4")})", "prepare")
                else -> listOf("pause", "release")
            }
            assertEquals(expected = commands, actual = f.engine.calls, message = "entry → $command")
            binding.report(event = PictureInPictureHostEvent.EntryFailed, videoSession = generation)
            advanceTimeBy(delayTimeMillis = 5000)
            runCurrent()
            assertTrue(actual = request.isCompleted, message = "unsettled after $command")
            assertEquals(expected = PictureInPictureResult.Failed, actual = request.await())
            verifySequence(
                scenario = "pendingEntrySettlesAcrossUserCommandsWithoutResurrectingPlay", policy = "Playing-only PiP",
                initial = "Playing", trigger = "request entry → $command → late failure → timeout",
                expected = commands, actual = f.engine.calls,
            )
            f.manager.release()
            runCurrent()
        }
    }

    @Test
    fun manualIntentDuringPendingRecoverySurvivesFocusGain() = runTest {
        for (command in listOf("pause", "stop", "load-paused", "release")) {
            val f = fixture(policy = InterruptionConfig.VideoLesson)
            f.event(event = InterruptionEvent.Began(cause = InterruptionCause.AudioFocusLoss))
            runCurrent()
            when (command) {
                "pause" -> f.manager.pause()
                "stop" -> f.manager.stop()
                "load-paused" -> {
                    f.manager.pause()
                    f.manager.load(source = MediaSource.Url(value = "replacement.mp4"))
                }
                else -> f.manager.release()
            }
            runCurrent()
            val before = f.engine.calls.toList()
            assertFalse(actual = "play" in before, message = "$command before focus gain: $before")
            f.event(event = InterruptionEvent.Ended(cause = InterruptionCause.AudioFocusLoss))
            runCurrent()
            verifySequence(
                scenario = "manualIntentDuringPendingRecoverySurvivesFocusGain", policy = "VideoLesson",
                initial = "Playing", trigger = "focus loss → $command → focus gain",
                expected = before, actual = f.engine.calls,
            )
            f.manager.release()
            runCurrent()
        }
    }

    @Test
    fun volumeChangesDuringRepeatedDuckSignalsRestoreOnlyLatestVolume() = runTest {
        val f = fixture()
        repeat(times = 2) { f.event(event = InterruptionEvent.DuckBegan) }
        f.manager.setVolume(volume = 0.8f)
        f.manager.setVolume(volume = 0.6f)
        runCurrent()
        assertEquals(expected = listOf("setVolume(0.2)"), actual = f.engine.calls)
        assertEquals(expected = 0.2f, actual = f.manager.state.value.volume)
        repeat(times = 2) { f.event(event = InterruptionEvent.DuckEnded) }
        runCurrent()
        verifySequence(
            scenario = "volumeChangesDuringRepeatedDuckSignalsRestoreOnlyLatestVolume", policy = "LowerVolume(0.2)",
            initial = "Playing / volume 1", trigger = "duck twice → user volume 0.8 then 0.6 → end twice",
            expected = listOf("setVolume(0.2)", "setVolume(0.6)"), actual = f.engine.calls,
        )
        assertEquals(expected = 0.6f, actual = f.manager.state.value.volume)
        f.manager.release()
    }

    @Test
    fun repeatedSystemReportsAndSuspensionPreservePausedSession() = runTest {
        val f = fixture(status = PlaybackStatus.Paused, intent = false)
        val controller = f.manager.pictureInPicture
        val before = f.manager.state.value
        val host = controller.bind(capabilities = capabilities, transition = { error("Unexpected app request") })
        for (state in listOf(VideoPresentation.Active, VideoPresentation.Suspended, VideoPresentation.Active, VideoPresentation.Inline)) {
            repeat(times = 2) { host.report(presentation = state) }
            runCurrent()
            assertEquals(expected = state, actual = controller.state.value.presentation)
            assertEquals(expected = before, actual = f.manager.state.value)
        }
        verifySequence(
            scenario = "repeatedSystemReportsAndSuspensionPreservePausedSession", policy = "Playing-only PiP",
            initial = "Paused / no Play", trigger = "native start → suspend → active → inline, each reported twice",
            expected = emptyList(), actual = f.engine.calls,
        )
        f.manager.release()
    }

    @Test
    fun rejectedEntryAndDuplicateFailureApplyFallbackExactlyOnce() = runTest {
        val f = fixture()
        val host = f.manager.pictureInPicture.bind(capabilities = capabilities, transition = { f.engine.calls += "enter"; false })
        f.event(event = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded))
        runCurrent()
        repeat(times = 2) { host.failure() }
        runCurrent()
        verifySequence(
            scenario = "rejectedEntryAndDuplicateFailureApplyFallbackExactlyOnce", policy = "Playing-only PiP / fallback Pause",
            initial = "Playing", trigger = "background → host rejects → two failure reports",
            expected = listOf("enter", "pause"), actual = f.engine.calls,
        )
        f.manager.release()
    }
}
