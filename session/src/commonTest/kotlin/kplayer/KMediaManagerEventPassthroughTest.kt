package kplayer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kplayer.engine.*
import kplayer.interruption.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kplayer.core.audio.AudioInterruption
import kplayer.core.audio.AudioSessionConfig
import kplayer.core.audio.AudioSessionMode
import kplayer.engine.AudioSessionCoordinator
import kplayer.engine.KMediaManager
import kplayer.core.event.PlaybackEvent
import kplayer.interruption.DefaultPlaybackInterruptionHandler
import kplayer.interruption.InterruptionConfig
import kplayer.core.player.EngineMediaPlayer
import kplayer.core.state.eligibleForVideoPresentation
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Does everything reach a caller holding only the manager?
 *
 * The whole stack is real here — a [FakeMediaEngine] standing in for the native
 * player, a real [EngineMediaPlayer] on top of it, a real [KMediaManager] wrapping
 * that — so an event has to survive two merges to be seen: the player's (engine
 * facts and its own events into one stream) and the manager's (the player's stream
 * and its own).
 *
 * Three sources feed the one stream a caller subscribes to:
 *  - the **engine**, reporting what the native player did;
 *  - the **player**, raising what it did itself (`LoadRequested`, `PositionSynced`);
 *  - the **manager**, describing what it refused to let happen at all.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KMediaManagerEventPassthroughTest {

    private val source = MediaSource.Url(value = "a.mp3")

    @Test
    fun `every fact the engine reports reaches the manager`() = runTest {
        withHarness { h ->
            // Loading first, so the engine reports into a player that is actually
            // waiting for it — the order a real backend produces.
            h.manager.load(source = source)
            assertEquals(expected = listOf(element = PlaybackEvent.LoadRequested(source = source)), actual = h.drain())

            // Ready clears the buffering that LoadRequested started, so two events
            // land for one engine report.
            h.engine.emitReady(durationMs = 60_000L)
            assertEquals(
                expected = listOf(PlaybackEvent.BufferingEnded, PlaybackEvent.Ready(durationMs = 60_000L)),
                actual = h.drain(),
            )

            // PlaybackStarted also starts the position loop, whose first tick is
            // immediate — a player-originated event riding on an engine fact.
            h.engine.emitPlaying(isPlaying = true)
            assertEquals(
                expected = listOf(PlaybackEvent.PlaybackStarted, PlaybackEvent.PositionSynced(positionMs = 0L)),
                actual = h.drain(),
            )

            h.engine.emitBuffering(isBuffering = true)
            assertEquals(expected = listOf(element = PlaybackEvent.BufferingStarted), actual = h.drain())

            h.engine.emitBuffering(isBuffering = false)
            assertEquals(expected = listOf(element = PlaybackEvent.BufferingEnded), actual = h.drain())

            h.engine.emitPlaying(isPlaying = false)
            assertEquals(expected = listOf(element = PlaybackEvent.PlaybackPaused), actual = h.drain())

            h.engine.emitCompleted()
            assertTrue(
                actual = PlaybackEvent.PlaybackCompleted in h.drain(),
                message = "the engine's completion did not reach the manager",
            )

            h.engine.emitError(error = PlaybackError.Unknown(message = "boom"))
            assertTrue(
                actual = h.drain().any { it is PlaybackEvent.Failure },
                message = "the engine's failure did not reach the manager",
            )
        }
    }

    /**
     * A fact outside the shared vocabulary — video's subtitle cues — rides the same
     * stream untouched. Nothing between the engine and the caller needs to know
     * what it means.
     */
    @Test
    fun `a medium-specific engine event reaches the manager unchanged`() = runTest {
        withHarness { h ->
            h.engine.emitCustom(event = PlaybackEvent.SubtitleCueChanged(text = "hello"))
            assertEquals(expected = listOf(element = PlaybackEvent.SubtitleCueChanged(text = "hello")), actual = h.drain())
        }
    }

    @Test
    fun `events the player raises itself reach the manager`() = runTest {
        withHarness { h ->
            h.manager.load(source = source)
            assertEquals(expected = listOf(element = PlaybackEvent.LoadRequested(source = source)), actual = h.drain())

            h.manager.seekTo(positionMs = 1_234L)
            assertEquals(expected = listOf(PlaybackEvent.SeekToStarted(positionMs = 1_234L), PlaybackEvent.PositionSynced(positionMs = 1_234L)), actual = h.drain())

            h.manager.setPlaybackSpeed(speed = 2f)
            assertEquals(expected = listOf(element = PlaybackEvent.SpeedChanged(speed = 2f)), actual = h.drain())

            // Clamped by the player on the way through, and reported as clamped.
            h.manager.setVolume(volume = 1.5f)
            assertEquals(expected = listOf(element = PlaybackEvent.VolumeChanged(volume = 1f)), actual = h.drain())

            h.manager.stop()
            assertEquals(expected = listOf(element = PlaybackEvent.StopRequested), actual = h.drain())
        }
    }

    /**
     * Order holds *within* a source but not across them, and the difference is real
     * rather than incidental: the manager describes a denied session synchronously,
     * on the calling thread, while the player's actions run on its own scope. There
     * is no moment at which those two are sequenced against each other, so the test
     * asserts what is actually promised — everything arrives, and each source's own
     * events stay in order.
     */
    @Test
    fun `all three sources arrive on the one stream`() = runTest {
        withHarness { h ->
            h.manager.load(source = source)                              // player
            runCurrent() // the fake must receive the source before its callbacks exist
            h.engine.emitReady(durationMs = 1_000L)                          // engine
            h.session.grantOwnership = false
            h.manager.play()                                    // manager

            val seen = h.drain()
            val denial = PlaybackEvent.Failure(error = PlaybackError.AudioSessionDenied)

            assertEquals(
                expected = setOf(
                    PlaybackEvent.LoadRequested(source = source),
                    PlaybackEvent.BufferingEnded,
                    PlaybackEvent.Ready(durationMs = 1_000L),
                    PlaybackEvent.SuppressionChanged(suppressed = true),
                    denial,
                ),
                actual = seen.toSet(),
            )
            assertEquals(
                expected = listOf(
                    PlaybackEvent.LoadRequested(source = source),
                    PlaybackEvent.BufferingEnded,
                    PlaybackEvent.Ready(durationMs = 1_000L),
                ),
                actual = seen.filterNot { it == denial || it is PlaybackEvent.SuppressionChanged },
                message = "the player's own events arrived out of order",
            )
        }
    }

    /**
     * The one engine report that is deliberately *not* passed on.
     *
     * `EngineMediaPlayer` collapses runs of buffering into one started/ended pair,
     * because ExoPlayer re-enters `STATE_BUFFERING` freely and iOS toggles
     * `playbackLikelyToKeepUp` on every hiccup. The manager sees what the player
     * accepted, which is also what `state` was computed from.
     */
    @Test
    fun `a repeated buffering report is collapsed before the manager sees it`() = runTest {
        withHarness { h ->
            h.manager.load(source = source)
            runCurrent()
            h.engine.emitReady(durationMs = 60_000L)
            h.engine.emitPlaying(isPlaying = true)
            h.drain()

            h.engine.emitBuffering(isBuffering = true)
            assertEquals(expected = listOf(element = PlaybackEvent.BufferingStarted), actual = h.drain())

            h.engine.emitBuffering(isBuffering = true)
            assertEquals(expected = emptyList(), actual = h.drain(), message = "a repeated stall should collapse")
        }
    }

    // ── Nothing is dropped under backpressure ─────────────────────────────────

    /**
     * The burst that a bounded buffer used to eat.
     *
     * Every event here is reported before the consumer runs even once, so the whole
     * run has to sit in the intake queue. With the old `MutableSharedFlow` +
     * `tryEmit` the 65th report onwards returned `false` and vanished, which is why
     * this count is well past any buffer size that was ever configured.
     */
    @Test
    fun `no engine event is dropped when the consumer is far behind`() = runTest {
        withHarness { h ->
            val burst = 1_000

            repeat(times = burst) { h.engine.emitCustom(event = PlaybackEvent.SubtitleCueChanged(text = "cue $it")) }
            val seen = h.drain()

            assertEquals(expected = burst, actual = seen.size, message = "events were dropped between engine and manager")
            assertEquals(expected = PlaybackEvent.SubtitleCueChanged(text = "cue 0"), actual = seen.first())
            assertEquals(expected = PlaybackEvent.SubtitleCueChanged(text = "cue ${burst - 1}"), actual = seen.last())
        }
    }

    /** The same guarantee for the events the manager describes itself. */
    @Test
    fun `no denial is dropped when a burst of commands is refused`() = runTest {
        withHarness { h ->
            val burst = 500
            h.session.grantOwnership = false

            repeat(times = burst) { h.manager.play() }
            val seen = h.drain()

            assertEquals(
                expected = List(size = burst) { PlaybackEvent.Failure(error = PlaybackError.AudioSessionDenied) },
                actual = seen,
            )
        }
    }

    @Test
    fun interruptionChainRespectsExplicitPauseDuringPreparation() = runTest {
        withHarness { h ->
            h.manager.load(source = source)
            h.session.emitInterruption(interruption = AudioInterruption.Began)
            h.drain()
            h.engine.emitReady(durationMs = 300)
            h.drain()
            assertTrue(actual = h.manager.state.value.details.suppressed)
            assertTrue(actual = h.manager.state.value.playWhenReady)
            h.manager.player.pause() // the installed policy also covers access through the backend
            h.session.emitInterruption(interruption = AudioInterruption.Ended(systemAllowsResume = true))
            h.drain()
            assertEquals(expected = false, actual = h.manager.state.value.playWhenReady)
            assertEquals(expected = false, actual = h.manager.state.value.details.suppressed)
            assertTrue(actual = "play" !in h.engine.calls)
        }
    }

    @Test
    fun deniedPlayDuringPreparationPreventsLaterAutoplay() = runTest {
        withHarness { h ->
            h.manager.load(source = source)
            h.drain()
            h.session.grantOwnership = false
            h.manager.play()
            h.drain()
            h.engine.emitReady(durationMs = 500)
            h.drain()
            assertTrue(actual = h.manager.state.value.details.suppressed)
            assertTrue(actual = "play" !in h.engine.calls)
            h.session.grantOwnership = true
            h.manager.play()
            h.drain()
            assertEquals(expected = 1, actual = h.engine.calls.count { it == "play" })
            assertEquals(expected = false, actual = h.manager.state.value.details.suppressed)
        }
    }

    @Test
    fun manualVolumeWhileDuckedBecomesTheRestoredVolume() = runTest {
        withHarness { h ->
            h.manager.playbackInterruptionHandler.onEvent(event = kplayer.interruption.InterruptionEvent.DuckBegan)
            h.manager.setVolume(volume = 0.6f)
            h.drain()
            assertEquals(expected = 0.2f, actual = h.manager.state.value.volume)
            h.manager.playbackInterruptionHandler.onEvent(event = kplayer.interruption.InterruptionEvent.DuckEnded)
            h.drain()
            assertEquals(expected = 0.6f, actual = h.manager.state.value.volume)
        }
    }

    private val pipConfig = InterruptionConfig.StrictManualResume.copy(videoPolicy = videoPlaybackPolicy {
        on(event = AppVisibility.Backgrounded, whenPlaying = true) {
            playback(decision = PlaybackDecision.Continue)
            presentation(decision = PresentationDecision.EnterPictureInPicture)
            ifPresentationUnavailable {
                playback(decision = PlaybackDecision.Pause)
                recovery(decision = ResumePolicy.Never)
            }
        }
    })

    private val capabilities = PictureInPictureState(
        kind = PictureInPictureKind.System,
        available = true,
        canEnter = true,
        canRestore = true,
    )

    @Test
    fun presentationKeepsPendingAndLatestPlaybackIntent() = runTest {
        withHarness(config = pipConfig) { h ->
            val controller = h.manager.pictureInPicture
            var transitions = 0
            val host = controller.bind(capabilities = capabilities, transition = { transitions++; true })
            h.manager.load(source = source)
            h.manager.play()
            h.drain()
            val before = h.engine.calls.toList()
            val first = async { controller.requestEnter() }
            val duplicate = async { controller.requestEnter() }
            h.drain()
            assertEquals(expected = 1, actual = transitions)
            host.report(presentation = VideoPresentation.Active)
            h.drain()
            assertEquals(expected = PictureInPictureResult.Completed, actual = first.await())
            assertEquals(expected = first.await(), actual = duplicate.await())
            assertTrue(actual = h.manager.state.value.playWhenReady)
            assertEquals(expected = before, actual = h.engine.calls)

            h.engine.emitReady(durationMs = 2000)
            h.engine.emitPlaying(isPlaying = true)
            h.drain()
            h.manager.seekTo(positionMs = 640)
            h.manager.setPlaybackSpeed(speed = 1.5f)
            h.manager.pause()
            h.engine.emitPlaying(isPlaying = false)
            h.drain()
            val paused = h.manager.state.value
            val restoring = async { controller.requestRestore() }
            h.drain()
            host.report(presentation = VideoPresentation.Inline)
            h.drain()
            assertEquals(expected = PictureInPictureResult.Completed, actual = restoring.await())
            assertEquals(expected = paused, actual = h.manager.state.value)
            assertEquals(expected = source, actual = paused.source)
            assertEquals(expected = 640L, actual = paused.positionMs)
            assertEquals(expected = false, actual = paused.playWhenReady)
            h.manager.playbackInterruptionHandler.onEvent(event = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded))
            h.drain()
            assertEquals(expected = 2, actual = transitions)
        }
    }

    @Test
    fun playingVideoRestoresWithThePauseMadeInPictureInPicture() = runTest {
        withHarness(config = pipConfig) { h ->
            val controller = h.manager.pictureInPicture
            val host = controller.bind(capabilities = capabilities, transition = { true })
            h.manager.load(source = source)
            h.drain()
            h.engine.emitReady(durationMs = 8000)
            h.engine.emitPlaying(isPlaying = true)
            h.drain()
            h.manager.seekTo(positionMs = 2500)
            h.manager.setPlaybackSpeed(speed = 1.5f)
            h.drain()
            val playing = h.manager.state.value
            val entered = async { controller.requestEnter() }
            h.drain()
            host.report(presentation = VideoPresentation.Active)
            h.drain()
            assertEquals(expected = PictureInPictureResult.Completed, actual = entered.await())
            assertEquals(expected = playing, actual = h.manager.state.value)
            h.manager.pause()
            h.engine.emitPlaying(isPlaying = false)
            h.drain()
            val playCount = h.engine.calls.count { it == "play" }
            val restored = async { controller.requestRestore() }
            h.drain()
            host.report(presentation = VideoPresentation.Inline)
            h.drain()
            assertEquals(expected = PictureInPictureResult.Completed, actual = restored.await())
            assertEquals(expected = PictureInPictureExit.Restored, actual = controller.state.value.lastExit)
            val inline = h.manager.state.value
            assertEquals(expected = false, actual = inline.playWhenReady)
            assertEquals(expected = playing.source, actual = inline.source)
            assertEquals(expected = 2500L, actual = inline.positionMs)
            assertEquals(expected = 1.5f, actual = inline.playbackSpeed)
            assertEquals(expected = playCount, actual = h.engine.calls.count { it == "play" })
            host.report(presentation = VideoPresentation.Active)
            host.report(presentation = VideoPresentation.Inline)
            h.drain()
            assertEquals(expected = PictureInPictureExit.Unknown, actual = controller.state.value.lastExit)
        }
    }

    @Test
    fun backgroundFailureHonorsVisibilityAndInterruptionOrdering() = runTest {
        val background = InterruptionCause.AppBackgrounded
        for (failureFirst in listOf(true, false)) {
            for (foreground in listOf(true, false)) withHarness(config = pipConfig) { h ->
                val controller = h.manager.pictureInPicture
                val host = controller.bind(capabilities = capabilities, transition = { true })
                h.manager.load(source = source)
                h.drain()
                h.engine.emitReady(durationMs = 2000)
                h.engine.emitPlaying(isPlaying = true)
                h.drain()
                val request = async { controller.requestEnter() }
                h.drain()
                if (failureFirst) host.failure()
                h.manager.playbackInterruptionHandler.onEvent(event = InterruptionEvent.Began(cause = background))
                if (foreground) h.manager.playbackInterruptionHandler.onEvent(event = InterruptionEvent.Ended(cause = background))
                if (!failureFirst) host.failure()
                h.drain()
                assertEquals(expected = PictureInPictureResult.Failed, actual = request.await())
                val pauses = if (failureFirst || !foreground) 1 else 0
                assertEquals(expected = pauses, actual = h.engine.calls.count { it == "pause" })
            }
        }
    }

    @Test
    fun retiredHostOrVideoSessionCannotFailTheCurrentEntry() = runTest {
        for (replaceHost in listOf(true, false)) withHarness(config = pipConfig) { h ->
            val controller = h.manager.pictureInPicture
            val old = controller.bind(capabilities = capabilities, transition = { true })
            h.manager.load(source = source)
            h.drain()
            val oldSession = controller.videoSession.value
            val abandoned = async { controller.requestEnter() }
            h.drain()

            val current = if (replaceHost) {
                controller.bind(capabilities = capabilities, transition = { true })
            } else {
                h.manager.load(source = source)
                old
            }
            h.drain()
            assertEquals(expected = PictureInPictureResult.Failed, actual = abandoned.await())
            val request = async { controller.requestEnter() }
            h.drain()
            val pausesBefore = h.engine.calls.count { it == "pause" }
            val background = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded)
            h.manager.playbackInterruptionHandler.onEvent(event = background)
            old.report(event = PictureInPictureHostEvent.EntryFailed, videoSession = oldSession)
            h.drain()
            assertEquals(expected = pausesBefore, actual = h.engine.calls.count { it == "pause" })
            assertEquals(expected = VideoPresentation.Entering, actual = controller.state.value.presentation)
            assertTrue(actual = h.manager.state.value.playWhenReady)

            repeat(times = 2) {
                current.report(event = PictureInPictureHostEvent.EntryFailed, videoSession = controller.videoSession.value)
                h.manager.playbackInterruptionHandler.onEvent(event = background)
            }
            h.drain()
            assertEquals(expected = PictureInPictureResult.Failed, actual = request.await())
            assertEquals(expected = pausesBefore + 1, actual = h.engine.calls.count { it == "pause" })
        }
    }

    @Test
    fun systemFailureBeforeEntryAndEntryTimeoutEachApplyFallbackOnce() = runTest {
        for (timeout in listOf(false, true)) withHarness(config = pipConfig) { h ->
            val controller = h.manager.pictureInPicture
            val host = controller.bind(capabilities = capabilities, transition = { true })
            h.manager.load(source = source)
            h.drain()
            val session = controller.videoSession.value
            if (!timeout) host.report(event = PictureInPictureHostEvent.EntryFailed, videoSession = session)
            h.manager.playbackInterruptionHandler.onEvent(
                event = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded),
            )
            h.drain()
            if (timeout) {
                assertEquals(expected = VideoPresentation.Entering, actual = controller.state.value.presentation)
                advanceTimeBy(delayTimeMillis = 3000)
                h.drain()
            }
            host.report(event = PictureInPictureHostEvent.EntryFailed, videoSession = session)
            h.drain()
            assertEquals(expected = 1, actual = h.engine.calls.count { it == "pause" })
            assertEquals(expected = VideoPresentation.Inline, actual = controller.state.value.presentation)
        }
    }

    @Test
    fun restoreFailureKeepsActivePresentationAndPlayback() = runTest {
        withHarness(config = pipConfig) { h ->
            val controller = h.manager.pictureInPicture
            val host = controller.bind(capabilities = capabilities, transition = { true })
            h.manager.load(source = source)
            h.drain()
            host.report(presentation = VideoPresentation.Active)
            val restore = async { controller.requestRestore() }
            h.drain()
            h.manager.playbackInterruptionHandler.onEvent(
                event = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded),
            )
            host.report(event = PictureInPictureHostEvent.RestoreFailed, videoSession = controller.videoSession.value)
            h.drain()
            assertEquals(expected = PictureInPictureResult.Failed, actual = restore.await())
            assertEquals(expected = VideoPresentation.Active, actual = controller.state.value.presentation)
            assertTrue(actual = "pause" !in h.engine.calls)
        }
    }

    @Test
    fun callDuringEntrySuppressesPlaybackAcrossNativeConfirmation() = runTest {
        for (callFirst in listOf(true, false)) withHarness(config = pipConfig) { h ->
            val host = h.manager.pictureInPicture.bind(capabilities = capabilities, transition = { true })
            h.manager.load(source = source)
            h.drain()
            host.report(presentation = VideoPresentation.Entering)
            val call = InterruptionEvent.Began(cause = InterruptionCause.AudioFocusLoss)
            if (callFirst) h.manager.playbackInterruptionHandler.onEvent(event = call)
            host.report(presentation = VideoPresentation.Active)
            if (!callFirst) h.manager.playbackInterruptionHandler.onEvent(event = call)
            h.drain()
            assertTrue(actual = h.manager.state.value.details.suppressed)
            assertEquals(expected = VideoPresentation.Active, actual = h.manager.pictureInPicture.state.value.presentation)
        }
    }

    @Test
    fun detachReplacementAndReleaseSettleWaiters() = runTest {
        withHarness { h ->
            val controller = h.manager.pictureInPicture
            assertEquals(expected = PictureInPictureKind.Unsupported, actual = controller.state.value.kind)
            assertEquals(expected = PictureInPictureResult.Unavailable, actual = controller.requestEnter())
            val old = controller.bind(capabilities = capabilities, transition = { true })
            h.drain()
            val abandoned = async { controller.requestEnter() }
            h.drain()
            controller.bind(capabilities = capabilities, transition = { true })
            old.report(presentation = VideoPresentation.Active)
            old.detach()
            h.drain()
            assertEquals(expected = PictureInPictureResult.Failed, actual = abandoned.await())
            assertEquals(expected = VideoPresentation.Inline, actual = controller.state.value.presentation)
            val pending = async { controller.requestEnter() }
            h.drain()
            h.manager.release()
            h.drain()
            assertEquals(expected = PictureInPictureResult.Failed, actual = pending.await())
            assertEquals(expected = PictureInPictureKind.Unsupported, actual = controller.state.value.kind)
        }
    }

    private val homePolicy = InterruptionConfig.StrictManualResume.copy(videoPolicy = videoPlaybackPolicy {
        on(event = AppVisibility.Backgrounded) { playback(decision = PlaybackDecision.Pause) }
        on(event = AppVisibility.UserLeftApp, whenPlaying = true) {
            presentation(decision = PresentationDecision.EnterPictureInPicture)
            ifPresentationUnavailable { playback(decision = PlaybackDecision.Pause) }
        }
    })

    @Test
    fun homeHintAndBackgroundUseOneEntryAndOneDecisionInEitherOrder() = runTest {
        for (engineBacked in listOf(true, false)) {
            for (hintFirst in listOf(true, false)) {
                for (success in listOf(true, false)) {
                    for (drainBetween in listOf(false, true)) {
                        withQueues(engineBacked = engineBacked, config = homePolicy) { queue ->
                            var entries = 0
                            val playsBefore = queue.plays()
                            val host = queue.manager.pictureInPicture.bind(
                                capabilities = capabilities,
                                transition = { entries++; true },
                            )
                            val background = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded)
                            fun reportBackground() = queue.manager.playbackInterruptionHandler.onEvent(event = background)
                            if (hintFirst) host.userLeftApp(requestEntry = true) else reportBackground()
                            if (drainBetween) runCurrent()
                            val genericCommitted = !hintFirst && drainBetween
                            assertEquals(expected = if (genericCommitted) 1 else 0, actual = queue.pauses())
                            if (hintFirst) reportBackground() else host.userLeftApp(requestEntry = true)
                            runCurrent()
                            assertEquals(expected = 1, actual = entries)
                            if (success) host.report(presentation = VideoPresentation.Active) else {
                                host.failure()
                                host.failure()
                            }
                            runCurrent()
                            assertEquals(expected = if (success && !genericCommitted) 0 else 1, actual = queue.pauses())
                            val resumed = if (success && genericCommitted) 1 else 0
                            assertEquals(expected = playsBefore + resumed, actual = queue.plays())
                            assertEquals(expected = success, actual = queue.playing())
                        }
                    }
                }
            }
        }
    }

    @Test
    fun lateHomeHintCannotUndoAnExplicitPauseOrStop() = runTest {
        for (engineBacked in listOf(true, false)) for (stop in listOf(false, true)) {
            withQueues(engineBacked = engineBacked, config = homePolicy) { queue ->
                var entries = 0
                val host = queue.manager.pictureInPicture.bind(capabilities = capabilities, transition = { entries++; true })
                queue.manager.playbackInterruptionHandler.onEvent(
                    event = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded),
                )
                runCurrent()
                if (stop) queue.manager.stop() else queue.manager.pause()
                host.userLeftApp(requestEntry = true)
                runCurrent()
                assertEquals(expected = 0, actual = entries)
                assertEquals(expected = false, actual = queue.playing())
            }
        }
    }

    @Test
    fun foregroundClosesTheGenericTransitionAndDiscardsLateFailures() = runTest {
        for (engineBacked in listOf(true, false)) {
            withQueues(engineBacked = engineBacked, config = homePolicy) { queue ->
                val lifecycle = queue.manager.playbackInterruptionHandler
                lifecycle.onEvent(event = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded))
                lifecycle.onEvent(event = InterruptionEvent.Ended(cause = InterruptionCause.AppBackgrounded))
                runCurrent()
                assertEquals(expected = 1, actual = queue.pauses())
                assertEquals(expected = false, actual = queue.playing())
            }
            withQueues(engineBacked = engineBacked, config = pipConfig) { queue ->
                var entries = 0
                val controller = queue.manager.pictureInPicture
                val host = controller.bind(capabilities = capabilities, transition = {
                    entries++
                    true
                })
                val lifecycle = queue.manager.playbackInterruptionHandler
                lifecycle.onEvent(event = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded))
                lifecycle.onEvent(event = InterruptionEvent.Ended(cause = InterruptionCause.AppBackgrounded))
                host.failure()
                host.failure()
                lifecycle.onEvent(event = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded))
                runCurrent()
                assertEquals(expected = 2, actual = entries)
                assertEquals(expected = 0, actual = queue.pauses())
            }
        }
    }

    @Test
    fun foregroundDuringReclassifiedEntryReleasesOnlyTheGenericPause() = runTest {
        for (engineBacked in listOf(true, false)) withQueues(engineBacked = engineBacked, config = homePolicy) { queue ->
            val host = queue.manager.pictureInPicture.bind(capabilities = capabilities, transition = { true })
            val lifecycle = queue.manager.playbackInterruptionHandler
            lifecycle.onEvent(event = InterruptionEvent.Began(cause = InterruptionCause.AppBackgrounded))
            runCurrent()
            host.userLeftApp(requestEntry = true)
            lifecycle.onEvent(event = InterruptionEvent.Ended(cause = InterruptionCause.AppBackgrounded))
            host.failure()
            runCurrent()
            assertEquals(expected = 1, actual = queue.pauses())
            assertTrue(actual = queue.playing())
        }
    }

    @Test
    fun bothQueuesSettleRequestsAtAndAfterAdmissionClosure() = runTest {
        for (engineBacked in listOf(true, false)) withQueues(engineBacked = engineBacked, config = pipConfig) { queue ->
            val controller = queue.manager.pictureInPicture
            val host = controller.bind(capabilities = capabilities, transition = { true })
            val entering = async(start = CoroutineStart.UNDISPATCHED) { controller.requestEnter() }
            runCurrent()
            assertEquals(expected = VideoPresentation.Entering, actual = controller.state.value.presentation)
            val admitted = async(start = CoroutineStart.UNDISPATCHED) { controller.requestEnter() }
            queue.manager.release()
            val rejected = async(start = CoroutineStart.UNDISPATCHED) { controller.requestRestore() }
            assertTrue(actual = rejected.isCompleted)
            assertEquals(expected = PictureInPictureResult.Unavailable, actual = rejected.await())
            host.report(presentation = VideoPresentation.Active)
            runCurrent()
            assertEquals(expected = PictureInPictureResult.Failed, actual = entering.await())
            assertEquals(expected = PictureInPictureResult.Failed, actual = admitted.await())
            assertEquals(expected = PictureInPictureResult.Unavailable, actual = controller.requestEnter())
            assertEquals(expected = PictureInPictureKind.Unsupported, actual = controller.state.value.kind)
        }
    }

    @Test
    fun failingPipWaiterCannotSkipAudioCleanupOrOwnerCancellation() = runTest {
        for (engineBacked in listOf(true, false)) withQueues(engineBacked = engineBacked, config = pipConfig) { queue ->
            val controller = queue.manager.pictureInPicture
            val failingWaiter = CompletableDeferred<PictureInPictureResult>()
            val pipFailure = IllegalStateException("PiP completion failed")
            val audioFailure = IllegalStateException("audio disposal failed")
            queue.audio.disposeFailure = audioFailure
            failingWaiter.invokeOnCompletion { throw pipFailure }
            lateinit var host: PictureInPictureController.Binding
            host = controller.bind(capabilities = capabilities, transition = {
                // Native transition runs on the queue. Join it with a completion handler that throws at shutdown.
                controller.process(message = PipMessage.Request(host = host, enter = true, result = failingWaiter))
                true
            })
            val errors = mutableListOf<PlaybackError>()
            val listener = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                queue.manager.events.collect { if (it is PlaybackEvent.Failure) errors += it.error }
            }
            val first = async { controller.requestEnter() }
            runCurrent()
            val last = async { controller.requestEnter() }
            runCurrent()
            queue.manager.release()
            runCurrent()
            assertEquals(expected = PictureInPictureResult.Failed, actual = first.await())
            assertEquals(expected = PictureInPictureResult.Failed, actual = last.await())
            assertEquals(expected = 1, actual = queue.audio.disposeCalls)
            assertEquals(expected = 0, actual = queue.audio.interruptionCollectors)
            val failure = checkNotNull(value = errors.single().cause)
            assertTrue(actual = failure === pipFailure || failure.cause === pipFailure)
            assertTrue(actual = audioFailure in failure.suppressedExceptions)
            listener.cancel()
        }
    }

    @Test
    fun terminalEventReachesManagerAfterNativeCleanup() = runTest {
            withHarness { h ->
                h.manager.release()

                assertEquals(expected = listOf(element = PlaybackEvent.ReleaseRequested), actual = h.drain())
                assertTrue(actual = "release" in h.engine.calls, message = "the engine was never released")
            }
        }
}

// ── Harness ───────────────────────────────────────────────────────────────────

private class Harness(
    val engine: FakeMediaEngine,
    val manager: KMediaManager<FakePlaybackState, EngineMediaPlayer<FakePlaybackState>>,
    val session: FakeAudioSession,
    private val seen: MutableList<PlaybackEvent>,
    private val advance: () -> Unit,
) {
    /**
     * Everything seen since the last call.
     *
     * Drains rather than accumulates so each step asserts on its own events; the
     * alternative is one growing expected-list per test, where a failure names the
     * whole history instead of the step that broke.
     */
    fun drain(): List<PlaybackEvent> {
        advance()
        val batch = seen.toList()
        seen.clear()
        return batch
    }
}

/**
 * Builds engine → player → manager and hands the body a recorder.
 *
 * The player gets its own scope, as it does in production: `KMediaManagerBuilder`
 * creates the manager's, while the backend brings its own. Sharing one here would
 * make `release()` cancel the player's in-flight actions too, which is not what
 * happens in a real app.
 *
 * Scopes are cancelled in a `finally`: the position-sync loop shares the test
 * scheduler, so a failed assertion that skipped this would leave `runTest`
 * advancing virtual time against an infinite `delay` — a hang instead of a failure.
 */
@OptIn(ExperimentalCoroutinesApi::class)
private inline fun TestScope.withHarness(
    config: InterruptionConfig = InterruptionConfig.MediaPlayerDefault,
    body: (Harness) -> Unit,
) {
    val engine = FakeMediaEngine()
    val session = FakeAudioSession()
    val playerScope = CoroutineScope(context = backgroundScope.coroutineContext + Job())
    val player = EngineMediaPlayer(engine = engine, initialState = FakePlaybackState(), scope = playerScope)
    val manager = KMediaManager(
        player = player,
        playbackInterruptionHandler = DefaultPlaybackInterruptionHandler(
            config = MutableStateFlow(value = config),
            player = player,
            audioSession = session,
        ),
        observers = emptyList(),
        audioSessionCoordinator = AudioSessionCoordinator(
            session = session,
            config = MutableStateFlow(value = AudioSessionConfig(mode = AudioSessionMode.Music)),
        ),
        scope = backgroundScope,
    )
    runCurrent()

    val seen = mutableListOf<PlaybackEvent>()
    backgroundScope.launch { manager.events.collect { seen += it } }
    runCurrent()

    try {
        // runCurrent, not advanceUntilIdle: as of coroutines 1.11 the latter does
        // not drive backgroundScope work, and every collector here lives there.
        body(Harness(engine = engine, manager = manager, session = session, seen = seen) { runCurrent() })
    } finally {
        playerScope.cancel()
    }
}

private class SessionQueueHarness(
    val manager: KMediaManager<FakePlaybackState, *>,
    val audio: FakeAudioSession,
    val plays: () -> Int,
    val pauses: () -> Int,
    val playing: () -> Boolean,
)

private inline fun TestScope.withQueues(
    engineBacked: Boolean,
    config: InterruptionConfig,
    body: (SessionQueueHarness) -> Unit,
) {
    if (engineBacked) withHarness(config = config) { h ->
        h.manager.load(source = MediaSource.Url(value = "home.mp4"))
        h.drain()
        h.engine.emitReady(durationMs = 1000)
        h.engine.emitPlaying(isPlaying = true)
        h.drain()
        body(SessionQueueHarness(
            manager = h.manager,
            audio = h.session,
            plays = { h.engine.calls.count { it == "play" } },
            pauses = { h.engine.calls.count { it == "pause" } },
            playing = { h.manager.state.value.eligibleForVideoPresentation },
        ))
    } else {
        val player = FakePlayer()
        val audio = FakeAudioSession()
        val manager = createManager(player = player, focusController = audio, config = config)
        player.loadAndPlay()
        try {
            body(SessionQueueHarness(
                manager = manager,
                audio = audio,
                plays = { player.playCallCount },
                pauses = { player.pauseCallCount },
                playing = { player.state.value.status == kplayer.core.state.PlaybackStatus.Playing },
            ))
        } finally {
            manager.release()
            runCurrent()
        }
    }
}
