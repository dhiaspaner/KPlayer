package kplayer.audioplayer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kplayer.core.event.PlaybackEvent
import kplayer.core.state.PlaybackActivity
import kplayer.core.player.EngineMediaPlayer
import kplayer.core.player.PlaybackRetryPolicy
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackError
import kplayer.core.state.PlaybackStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The backend contract, tested with no device and no media.
 *
 * [EngineMediaPlayer] holds everything the platform classes used to duplicate, so
 * these tests cover both Android and iOS behaviour: all that is left in
 * `ExoAudioEngine` / `AvAudioEngine` is native translation. The engine's events are
 * emitted by hand through [FakeMediaEngine]'s `emit…` calls, which also makes
 * orderings a real engine produces only rarely — a failure mid-buffer, a completion
 * straight after a pause — cheap to assert on.
 *
 * Both scopes use `UnconfinedTestDispatcher` so actions and transitions run inline;
 * the position-sync loop's `delay` still runs on virtual time, so [advanceTimeBy]
 * drives it.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class EngineMediaPlayerTest {

    private val source = MediaSource.Url(value = "episode.mp3")

    private class Fixture(
        val engine: FakeMediaEngine,
        val player: EngineMediaPlayer<AudioPlayerState>,
        private val source: MediaSource,
        private val scopes: List<CoroutineScope>,
    ) {
        val state get() = player.state.value

        fun close() = scopes.forEach { it.cancel() }

        /** Loads and reaches Playing, the way both real engines report it. */
        fun reachPlaying(
            durationMs: Long = 100_000L,
        ) {
            player.load(source = source)
            engine.emitReady(durationMs = durationMs)
            engine.emitPlaying(isPlaying = true)
        }
    }

    /**
     * Cleanup runs in a `finally` on purpose. The position-sync loop shares the
     * test scheduler, so a failed assertion that skipped cancellation would leave
     * `runTest` advancing virtual time against an infinite `delay` loop — the test
     * would hang instead of reporting the failure.
     */
    private fun withPlayer(
        rejectSources: Set<MediaSource> = emptySet(),
        retryPolicy: PlaybackRetryPolicy = PlaybackRetryPolicy.None,
        body: TestScope.(Fixture) -> Unit,
    ): TestResult = runTest(timeout = 10.seconds) {
        val engine = FakeMediaEngine(rejectSources = rejectSources)
        val actionScope = CoroutineScope(context = UnconfinedTestDispatcher(scheduler = testScheduler))
        val machineScope = CoroutineScope(context = UnconfinedTestDispatcher(scheduler = testScheduler))
        val fixture = Fixture(
            engine = engine,
            player = EngineMediaPlayer(
                engine = engine,
                initialState = AudioPlayerState(),
                scope = actionScope,
                retryPolicy = retryPolicy,
            ),
            source = source,
            scopes = listOf(actionScope, machineScope),
        )
        try {
            body(fixture)
        } finally {
            fixture.close()
        }
    }

    // ── Wiring ────────────────────────────────────────────────────────────────

    @Test
    fun anEventReportedBeforeTheFirstCommandIsNotLost() = withPlayer { f ->
        // The engine's flow does not replay, so the player has to be subscribed by
        // the time its constructor returns. A subscription merely scheduled on the
        // action scope would drop this — and with it any fault a native player
        // reports while it is still being built.
        f.engine.emitError(message = "engine died on construction")

        assertEquals(expected = PlaybackStatus.Error, actual = f.state.status)
        assertEquals(expected = emptyList(), actual = f.engine.calls)
    }

    // ── Load ──────────────────────────────────────────────────────────────────

    @Test
    fun loadSetsTheSourceThenPrepares() = withPlayer { f ->
        f.player.load(source = source)

        assertEquals(expected = listOf("setSource($source)", "prepare"), actual = f.engine.calls)
        assertEquals(expected = PlaybackStatus.Buffering, actual = f.state.status)
        assertEquals(expected = source, actual = f.state.source)
    }

    @Test
    fun aSourceTheEngineRejectsFailsInsteadOfHangingInBuffering() =
        withPlayer(rejectSources = setOf(element = source)) { f ->
            f.player.load(source = source)

            // The regression this guards: announcing LoadRequested before validating
            // would strand the player in Buffering with nothing to complete it.
            assertEquals(expected = PlaybackStatus.Error, actual = f.state.status)
            assertEquals(expected = "Invalid source: $source", actual = f.state.errorMessage)
            // A source the engine cannot represent is a bad source, not a mystery:
            // the classification is what stops a retry policy from trying again.
            assertIs<PlaybackError.Source>(value = f.state.error)
            assertEquals(expected = 0, actual = f.engine.prepareCount)
        }

    // ── Auto-play ─────────────────────────────────────────────────────────────

    @Test
    fun readyAutoPlaysWhenPlayWhenReadyAndRecordsDuration() = withPlayer { f ->
        f.player.load(source = source)
        f.engine.emitReady(durationMs = 100_000)

        assertTrue(actual = f.state.playWhenReady)
        assertEquals(expected = 1, actual = f.engine.playCount)
        assertEquals(expected = 100_000L, actual = f.state.durationMs)
        // Still Ready, not Playing: status follows the engine's confirmation, never
        // the command we issued.
        assertEquals(expected = PlaybackStatus.Ready, actual = f.state.status)

        f.engine.emitPlaying(isPlaying = true)
        assertEquals(expected = PlaybackStatus.Playing, actual = f.state.status)
    }

    @Test
    fun aLiveStreamReportsZeroDurationWithoutFailing() = withPlayer { f ->
        f.player.load(source = source)
        f.engine.emitReady(durationMs = 0)

        assertEquals(expected = PlaybackStatus.Ready, actual = f.state.status)
        assertEquals(expected = 0L, actual = f.state.durationMs)
    }

    // ── Buffering ─────────────────────────────────────────────────────────────

    @Test
    fun repeatedBufferingReportsAreInert() = withPlayer { f ->
        f.reachPlaying()

        f.engine.emitBuffering(isBuffering = true)
        val afterFirst = f.state
        assertEquals(expected = PlaybackStatus.Buffering, actual = afterFirst.status)

        // A real engine re-enters buffering freely; only the first report may move
        // us, and the rest must not produce a second BufferingStarted.
        f.engine.emitBuffering(isBuffering = true)
        f.engine.emitBuffering(isBuffering = true)

        assertEquals(expected = afterFirst, actual = f.state)
    }

    @Test
    fun readyAfterAStallResumesAtTheSamePosition() = withPlayer { f ->
        f.reachPlaying()
        f.engine.positionMs = 50_000
        advanceTimeBy(delayTimeMillis = 600)

        f.engine.emitBuffering(isBuffering = true)
        assertEquals(expected = PlaybackStatus.Buffering, actual = f.state.status)

        f.engine.emitReady(durationMs = 100_000)
        f.engine.emitPlaying(isPlaying = true)

        assertEquals(expected = PlaybackStatus.Playing, actual = f.state.status)
        assertEquals(expected = 50_000L, actual = f.state.positionMs)
    }

    // ── Position sync ─────────────────────────────────────────────────────────

    @Test
    fun positionSyncsFromTheEngineWhilePlayingAndStopsOnPause() = withPlayer { f ->
        f.reachPlaying()

        f.engine.positionMs = 1_000
        advanceTimeBy(delayTimeMillis = 600)
        assertEquals(expected = 1_000L, actual = f.state.positionMs)

        f.engine.positionMs = 2_000
        advanceTimeBy(delayTimeMillis = 500)
        assertEquals(expected = 2_000L, actual = f.state.positionMs)

        f.engine.emitPlaying(isPlaying = false)
        assertEquals(expected = PlaybackStatus.Paused, actual = f.state.status)

        // Loop cancelled: further engine movement is no longer picked up.
        f.engine.positionMs = 9_000
        advanceTimeBy(delayTimeMillis = 2_000)
        assertEquals(expected = 2_000L, actual = f.state.positionMs)
    }

    @Test
    fun positionSyncStopsAtCompletion() = withPlayer { f ->
        f.reachPlaying()

        f.engine.emitCompleted()
        assertEquals(expected = PlaybackStatus.Completed, actual = f.state.status)
        // Completion is the end of the media by definition, so the position says
        // so rather than keeping wherever the polling interval last landed.
        assertEquals(expected = 100_000L, actual = f.state.positionMs)

        // Loop cancelled: the engine moving on its own is no longer picked up.
        f.engine.positionMs = 99_000
        advanceTimeBy(delayTimeMillis = 2_000)
        assertEquals(expected = 100_000L, actual = f.state.positionMs)
    }

    @Test
    fun restartingAfterCompletionRewindsAndPlaysAgain() = withPlayer { f ->
        f.reachPlaying()
        f.engine.emitCompleted()
        assertEquals(expected = 100_000L, actual = f.state.positionMs)

        // What a Restart button does. The regression this guards: Completed
        // accepted nothing but a reload, so the seek was dropped and the seek bar
        // stayed pinned at the end while the media played from the beginning.
        f.player.seekTo(positionMs = 0)
        assertEquals(expected = 0L, actual = f.state.positionMs)

        f.player.play()
        f.engine.emitPlaying(isPlaying = true)
        assertEquals(expected = PlaybackStatus.Playing, actual = f.state.status)

        f.engine.positionMs = 3_000
        advanceTimeBy(delayTimeMillis = 600)
        assertEquals(expected = 3_000L, actual = f.state.positionMs)
    }

    @Test
    fun seekReportsTheTargetImmediately() = withPlayer { f ->
        f.reachPlaying()

        f.player.seekTo(positionMs = 42_000)

        assertEquals(expected = 42_000L, actual = f.engine.lastSeekMs)
        assertEquals(expected = 42_000L, actual = f.state.positionMs)
    }

    // ── Transport ─────────────────────────────────────────────────────────────

    @Test
    fun stopPausesAndRewindsAndResetsPosition() = withPlayer { f ->
        f.reachPlaying()
        f.engine.positionMs = 30_000
        advanceTimeBy(delayTimeMillis = 600)
        assertEquals(expected = 30_000L, actual = f.state.positionMs)

        f.player.stop()

        assertEquals(expected = PlaybackStatus.Stopped, actual = f.state.status)
        assertEquals(expected = 0L, actual = f.state.positionMs)
        assertEquals(expected = 0L, actual = f.engine.lastSeekMs)
        assertEquals(expected = 1, actual = f.engine.pauseCount)
    }

    @Test
    fun releasePausesThenReleasesTheEngine() = withPlayer { f ->
        f.reachPlaying()

        f.player.release()

        assertTrue(actual = f.engine.released)
        assertEquals(expected = PlaybackStatus.Released, actual = f.state.status)
        // Paused before released, so the engine never tears down mid-playback.
        assertTrue(actual = f.engine.calls.indexOf(element = "pause") < f.engine.calls.indexOf(element = "release"))
    }

    @Test
    fun volumeIsClampedBeforeReachingTheEngine() = withPlayer { f ->
        f.player.setVolume(volume = 2f)
        assertEquals(expected = 1f, actual = f.engine.volume)
        assertEquals(expected = 1f, actual = f.state.volume)

        f.player.setVolume(volume = -1f)
        assertEquals(expected = 0f, actual = f.engine.volume)
        assertEquals(expected = 0f, actual = f.state.volume)
    }

    @Test
    fun speedReachesTheEngineAndTheState() = withPlayer { f ->
        f.player.setPlaybackSpeed(speed = 1.5f)

        assertEquals(expected = 1.5f, actual = f.engine.speed)
        assertEquals(expected = 1.5f, actual = f.state.playbackSpeed)
    }

    // ── Failure ───────────────────────────────────────────────────────────────

    @Test
    fun anErrorMidBufferSurfacesAndStopsSyncing() = withPlayer { f ->
        f.reachPlaying()
        f.engine.emitBuffering(isBuffering = true)

        f.engine.emitError(message = "Network died")

        assertEquals(expected = PlaybackStatus.Error, actual = f.state.status)
        assertEquals(expected = "Network died", actual = f.state.errorMessage)

        f.engine.positionMs = 77_000
        advanceTimeBy(delayTimeMillis = 2_000)
        assertEquals(expected = 0L, actual = f.state.positionMs)
    }

    @Test
    fun completionStraightAfterAPauseStillCompletes() = withPlayer { f ->
        f.reachPlaying()

        // The ordering ExoAudioEngine suppresses and AvAudioEngine can still
        // produce: not-playing immediately followed by end-of-media.
        f.engine.emitPlaying(isPlaying = false)
        f.engine.emitCompleted()

        assertEquals(expected = PlaybackStatus.Completed, actual = f.state.status)
    }

    @Test
    fun loadingAgainAfterAnErrorClearsIt() = withPlayer { f ->
        f.player.load(source = source)
        f.engine.emitError(message = "Network died")

        val next = MediaSource.Url(value = "next.mp3")
        f.player.load(source = next)

        assertEquals(expected = PlaybackStatus.Buffering, actual = f.state.status)
        assertNull(actual = f.state.errorMessage)
        assertEquals(expected = next, actual = f.state.source)
        assertFalse(actual = f.engine.released)
    }

    // ── The error boundary ────────────────────────────────────────────────────

    @Test
    fun anActionThatThrowsBecomesADescribedFailureInsteadOfEscaping() =
        withPlayer { f ->
            f.engine.throwingCalls += "play"

            f.player.play()

            // Uncaught, this would have died inside the action scope and left the
            // player silently stuck in Ready.
            assertEquals(expected = PlaybackStatus.Error, actual = f.state.status)
            assertIs<PlaybackError.Unknown>(value = f.state.error)
            assertEquals(expected = "play failed", actual = f.state.errorMessage)
        }

    @Test
    fun aCancellationIsNotMistakenForAPlaybackFailure() = withPlayer { f ->
        f.engine.throwingCalls += "play"
        f.engine.throwableFor = { CancellationException(it) }

        f.player.play()

        // The regression `runCatching` invites: it catches CancellationException
        // like any other throwable, which would report an Error nobody hit and stop
        // release() from tearing the player down.
        assertEquals(expected = PlaybackStatus.Idle, actual = f.state.status)
        assertNull(actual = f.state.error)
    }

    @Test
    fun theBoundarySurvivesTheFailureAndKeepsTakingActions() = withPlayer { f ->
        f.engine.throwingCalls += "play"
        f.player.play()

        f.engine.throwingCalls -= "play"
        f.player.load(source = source)

        // The action scope was not cancelled by the throw, so the next command runs.
        assertEquals(expected = PlaybackStatus.Buffering, actual = f.state.status)
        assertNull(actual = f.state.error)
    }

    /**
     * What the injectable `errorMapper` used to be asked to preserve, now that
     * classification is `Throwable.toPlaybackError()` and no caller configures it:
     * the description keeps the throwable that produced it, so a caller still has
     * the stack that actually broke rather than a string copied out of it.
     */
    @Test
    fun aDescribedFailureCarriesTheThrowableItCameFrom() = withPlayer { f ->
        val thrown = IllegalStateException("codec went away")
        f.engine.throwingCalls += "setVolume"
        f.engine.throwableFor = { thrown }

        f.player.setVolume(volume = 0.4f)

        assertIs<PlaybackError.Unknown>(value = f.state.error)
        assertSame(expected = thrown, actual = f.state.error?.cause)
    }

    // ── Retry ─────────────────────────────────────────────────────────────────

    @Test
    fun byDefaultNothingIsRetried() = withPlayer { f ->
        f.engine.throwingCalls += "prepare"

        f.player.load(source = source)
        advanceTimeBy(delayTimeMillis = 60_000)

        assertEquals(expected = PlaybackStatus.Error, actual = f.state.status)
        assertEquals(expected = 1, actual = f.engine.calls.count { it == "prepare" })
    }

    @Test
    fun releaseCancelsAnEarlierCommandsPendingNativeRetry() = withPlayer(
        retryPolicy = PlaybackRetryPolicy.transient(maxAttempts = 3, initialDelay = 500.milliseconds),
    ) { f ->
        f.engine.throwingCalls += "seekTo"
        f.player.seekTo(positionMs = 42000L)
        f.player.release()
        advanceTimeBy(delayTimeMillis = 2000)
        assertEquals(expected = listOf(element = 42000L), actual = f.engine.calls.seeks())
        assertEquals(expected = PlaybackStatus.Released, actual = f.state.status)
    }

    @Test
    fun aRetryReExecutesTheVeryActionThatFailed() = withPlayer(
        retryPolicy = PlaybackRetryPolicy.transient(maxAttempts = 3, initialDelay = 500.milliseconds),
    ) { f ->
        f.engine.throwingCalls += "seekTo"

        f.player.seekTo(positionMs = 42_000)
        assertEquals(expected = listOf(element = 42_000L), actual = f.engine.calls.seeks())

        // Same action, same argument — the policy never had to know how to rebuild it.
        advanceTimeBy(delayTimeMillis = 600)
        assertEquals(expected = listOf(42_000L, 42_000L), actual = f.engine.calls.seeks())
    }

    @Test
    fun aRetryBudgetIsSpentAndThenTheFailureStands() = withPlayer(
        retryPolicy = PlaybackRetryPolicy.transient(maxAttempts = 3, initialDelay = 500.milliseconds),
    ) { f ->
        f.engine.throwingCalls += "play"

        f.player.play()
        assertEquals(expected = 1, actual = f.engine.calls.count { it == "play" })

        advanceTimeBy(delayTimeMillis = 600)
        assertEquals(expected = 2, actual = f.engine.calls.count { it == "play" })

        // Backoff doubles, so the second wait is 1000ms.
        advanceTimeBy(delayTimeMillis = 1_100)
        assertEquals(expected = 3, actual = f.engine.calls.count { it == "play" })

        advanceTimeBy(delayTimeMillis = 60_000)
        assertEquals(expected = 3, actual = f.engine.calls.count { it == "play" })
        assertEquals(expected = PlaybackStatus.Error, actual = f.state.status)
    }

    @Test
    fun aRetryThatWorksLeavesNoTraceOfTheFailure() = withPlayer(
        retryPolicy = PlaybackRetryPolicy.transient(initialDelay = 500.milliseconds),
    ) { f ->
        f.engine.throwingCalls += "prepare"
        f.player.load(source = source)
        assertEquals(expected = PlaybackStatus.Error, actual = f.state.status)

        f.engine.throwingCalls -= "prepare"
        advanceTimeBy(delayTimeMillis = 600)
        assertEquals(expected = PlaybackStatus.Buffering, actual = f.state.status)

        f.engine.emitReady(durationMs = 100_000)
        assertEquals(expected = PlaybackStatus.Ready, actual = f.state.status)
        assertNull(actual = f.state.error)
    }

    @Test
    fun explicitPlayAfterARejectedReplacementCannotStartTheOutgoingItem() = withPlayer(
        rejectSources = setOf(element = MediaSource.Url(value = "invalid")),
    ) { f ->
        f.reachPlaying()
        val oldPlayCount = f.engine.playCount
        val rejected = MediaSource.Url(value = "invalid")
        f.player.load(source = rejected)
        f.player.play()
        assertEquals(expected = rejected, actual = f.state.source)
        assertEquals(expected = PlaybackStatus.Error, actual = f.state.status)
        assertEquals(expected = oldPlayCount, actual = f.engine.playCount)
        assertEquals(expected = 2, actual = f.engine.calls.count { it == "setSource($rejected)" })
    }

    @Test
    fun recoveryUsesTheLiveEdgeForDvrAndRestoresVodPosition() = withPlayer(
        retryPolicy = PlaybackRetryPolicy.transient(initialDelay = 500.milliseconds),
    ) { f ->
        for (live in listOf(true, false)) {
            f.player.load(source = source)
            f.engine.reporter.reportReady(durationMs = 60_000, isLive = live)
            f.engine.positionMs = 24_000
            f.engine.emitPlaying(isPlaying = true)
            assertEquals(expected = 24_000L, actual = f.state.positionMs)
            f.engine.emitError(error = PlaybackError.Network(message = "lost connection"))
            advanceTimeBy(delayTimeMillis = 600)
            f.engine.reporter.reportReady(durationMs = 60_000, isLive = live)
            assertEquals(expected = live, actual = f.state.details.isLive)
            assertEquals(expected = if (live) null else 24_000L, actual = f.engine.lastSeekMs)
        }
    }

    @Test
    fun explicitSeekDuringLiveRecoveryIsAppliedToTheNewWindow() = withPlayer(
        retryPolicy = PlaybackRetryPolicy.transient(initialDelay = 500.milliseconds),
    ) { f ->
        f.player.load(source = source)
        f.engine.reporter.reportReady(durationMs = 60_000, isLive = true)
        f.engine.emitError(error = PlaybackError.Network(message = "lost connection"))
        f.player.seekTo(positionMs = 8_000)
        advanceTimeBy(delayTimeMillis = 600)
        f.engine.reporter.reportReady(durationMs = 60_000, isLive = true)
        assertEquals(expected = 8_000L, actual = f.engine.lastSeekMs)
    }

    @Test
    fun nativeWaitingRetainsItsReasonAndDoesNotImplyBufferStarvation() = withPlayer { f ->
        f.reachPlaying()
        f.engine.reporter.report(event = PlaybackEvent.NativeWaiting(reason = "coordinated playback"))
        assertTrue(actual = f.state.playWhenReady)
        assertFalse(actual = f.state.details.buffering)
        assertEquals(expected = PlaybackActivity.Waiting, actual = f.state.details.activity)
        f.engine.emitBuffering(isBuffering = true)
        f.engine.reporter.report(event = PlaybackEvent.NativeWaiting(reason = "minimizing stalls"))
        f.engine.emitBuffering(isBuffering = false)
        assertEquals(expected = PlaybackActivity.Waiting, actual = f.state.details.activity)
        assertEquals(expected = "minimizing stalls", actual = f.state.details.waitingReason)
        f.engine.emitPlaying(isPlaying = true)
        assertNull(actual = f.state.details.waitingReason)
        assertEquals(expected = PlaybackActivity.Advancing, actual = f.state.details.activity)
    }

    @Test
    fun aFailureThePolicyCallsPermanentIsNotRetried() = withPlayer(
        rejectSources = setOf(element = source),
        retryPolicy = PlaybackRetryPolicy.transient(initialDelay = 500.milliseconds),
    ) { f ->
        f.player.load(source = source)
        advanceTimeBy(delayTimeMillis = 60_000)

        // PlaybackError.Source: the same URL will be just as invalid in 500ms.
        assertEquals(expected = 1, actual = f.engine.calls.count { it.startsWith(prefix = "setSource") })
        assertEquals(expected = PlaybackStatus.Error, actual = f.state.status)
    }

    @Test
    fun anEngineFaultTakesTheSameRouteAsAThrownOne() = withPlayer(
        retryPolicy = PlaybackRetryPolicy.transient(maxAttempts = 2, initialDelay = 500.milliseconds),
    ) { f ->
        f.reachPlaying()

        f.engine.emitError(error = PlaybackError.Network(message = "connection reset"))

        assertEquals(expected = PlaybackStatus.Error, actual = f.state.status)
        assertIs<PlaybackError.Network>(value = f.state.error)

        // A faulted engine has thrown its prepared item away, so recovery is a
        // reload rather than a repeat of whatever was last commanded.
        advanceTimeBy(delayTimeMillis = 600)
        assertEquals(expected = PlaybackStatus.Buffering, actual = f.state.status)
        assertEquals(expected = 2, actual = f.engine.prepareCount)

        // Budget of 2 spent across the original fault and its one retry.
        f.engine.emitError(error = PlaybackError.Network(message = "connection reset"))
        advanceTimeBy(delayTimeMillis = 60_000)
        assertEquals(expected = 2, actual = f.engine.prepareCount)
    }

    @Test
    fun reachingTheEngineAgainStartsAFreshRetryBudget() = withPlayer(
        retryPolicy = PlaybackRetryPolicy.transient(maxAttempts = 2, initialDelay = 500.milliseconds),
    ) { f ->
        f.reachPlaying()
        f.engine.emitError(error = PlaybackError.Network(message = "first drop"))
        advanceTimeBy(delayTimeMillis = 600)
        assertEquals(expected = 2, actual = f.engine.prepareCount)

        // The reload works this time; an outage ten minutes later is a new incident,
        // not the tail of the old one, so it gets its own attempt.
        f.engine.emitReady(durationMs = 100_000)
        f.engine.emitPlaying(isPlaying = true)
        f.engine.emitError(error = PlaybackError.Network(message = "second drop"))
        advanceTimeBy(delayTimeMillis = 600)

        assertEquals(expected = 3, actual = f.engine.prepareCount)
    }

    @Test
    fun blockedAutoplayCanPlayThePreparedItemAfterAGesture() = withPlayer { f ->
        f.player.load(source = source)
        f.engine.emitReady(durationMs = 300)
        f.engine.emitError(error = PlaybackError.PlaybackBlocked(message = "gesture required"))
        assertEquals(expected = PlaybackStatus.Ready, actual = f.state.status)
        assertIs<PlaybackError.PlaybackBlocked>(value = f.state.error)
        f.player.play()
        f.engine.emitPlaying(isPlaying = true)
        assertEquals(expected = PlaybackStatus.Playing, actual = f.state.status)
        assertNull(actual = f.state.error)
        assertEquals(expected = 1, actual = f.engine.prepareCount)
    }

    @Test
    fun anAbortedCurrentPreparationInvalidatesFurtherCallbacks() = withPlayer { f ->
        f.player.load(source = source)
        f.engine.emitError(error = PlaybackError.Aborted())
        f.engine.emitReady(durationMs = 100)
        assertEquals(expected = PlaybackStatus.Stopped, actual = f.state.status)
        assertNull(actual = f.state.error)
        assertEquals(expected = 0, actual = f.engine.playCount)
    }

    @Test
    fun playAfterCompletionRewindsUnlessTheUserAlreadySought() = withPlayer { f ->
        f.reachPlaying()
        f.engine.emitCompleted()
        f.player.play()
        assertEquals(expected = 0L, actual = f.engine.lastSeekMs)
        f.engine.emitPlaying(isPlaying = true)
        f.engine.emitCompleted()
        f.player.seekTo(positionMs = 700)
        f.player.play()
        assertEquals(expected = 700L, actual = f.engine.lastSeekMs)
    }

    @Test
    fun focusMayResumeWhilePreparedItemIsStillBuffering() = withPlayer { f ->
        f.reachPlaying()
        f.engine.emitBuffering(isBuffering = true)
        f.player.dispatchSession { it.suppress(value = true) }
        val before = f.engine.playCount
        f.player.dispatchSession { it.suppress(value = false, resume = true) }
        assertEquals(expected = before + 1, actual = f.engine.playCount)
        f.engine.emitBuffering(isBuffering = false)
        f.engine.emitPlaying(isPlaying = true)
        assertEquals(expected = PlaybackStatus.Playing, actual = f.state.status)
    }

    @Test
    fun pauseDuringPreparationVetoesAutoplay() = withPlayer { f ->
        f.player.load(source = source)
        f.player.pause()
        f.engine.emitReady(durationMs = 300)
        assertFalse(actual = f.state.playWhenReady)
        assertEquals(expected = 0, actual = f.engine.playCount)
    }

    @Test
    fun loadReplacesPlayingSource() = withPlayer { f ->
        f.reachPlaying()
        val next = MediaSource.Url(value = "b")
        f.player.load(source = next)
        assertEquals(expected = next, actual = f.state.source)
        assertEquals(expected = PlaybackStatus.Buffering, actual = f.state.status)
    }

    @Test
    fun pauseSupersedesARetryingSeekWithoutStrandingTheStateInError() = withPlayer(
        retryPolicy = PlaybackRetryPolicy.transient(initialDelay = 500.milliseconds),
    ) { f ->
        f.reachPlaying()
        f.engine.throwingCalls += "seekTo"
        f.player.seekTo(positionMs = 17)
        f.player.pause()
        f.engine.emitPlaying(isPlaying = false)
        advanceTimeBy(delayTimeMillis = 1000)
        assertEquals(expected = PlaybackStatus.Paused, actual = f.state.status)
        assertFalse(actual = f.state.details.recovering)
        assertEquals(expected = listOf(element = 17L), actual = f.engine.calls.seeks())
    }

    @Test
    fun replacementCancelsFailedSourceRetry() = withPlayer(
        retryPolicy = PlaybackRetryPolicy.transient(initialDelay = 500.milliseconds),
    ) { f ->
        f.player.load(source = source)
        f.engine.emitError(error = PlaybackError.Network(message = "reset"))
        val next = MediaSource.Url(value = "b")
        f.player.load(source = next)
        advanceTimeBy(delayTimeMillis = 1000)
        assertEquals(expected = next, actual = f.engine.source)
        assertEquals(expected = 2, actual = f.engine.prepareCount)
    }

    @Test
    fun failingPauseCannotSkipTerminalRelease() = withPlayer { f ->
        f.engine.throwingCalls += "pause"
        f.player.release()
        f.player.release()
        f.player.play()
        assertEquals(expected = PlaybackStatus.Released, actual = f.state.status)
        assertEquals(expected = 1, actual = f.engine.calls.count { it == "release" })
        assertEquals(expected = 0, actual = f.engine.playCount)
    }

    @Test
    fun reentrantPrepareAndSupersededCallbacksHaveSourceIdentity() = withPlayer { f ->
        f.engine.onNativeCall = { if (it == "prepare") f.engine.emitReady(durationMs = 800) }
        f.player.load(source = source)
        val old = f.engine.reporter
        f.player.load(source = source)
        assertEquals(expected = PlaybackStatus.Ready, actual = f.state.status)
        old.reportEngineFault(message = "stale")
        old.reportCompleted()
        old.reportReady(durationMs = 1)
        assertEquals(expected = 800, actual = f.state.durationMs)
        assertEquals(expected = 2, actual = f.state.details.generation)
        assertEquals(expected = PlaybackStatus.Ready, actual = f.state.status)
    }

    @Test
    fun stoppedGenerationCannotRestartOrScheduleRecovery() = withPlayer { f ->
        f.reachPlaying()
        val registration = f.engine.reporter
        f.player.stop()
        registration.reportEngineFault(message = "late failure")
        registration.reportReady(durationMs = 1)
        registration.reportPlaying(isPlaying = true)
        assertEquals(expected = PlaybackStatus.Stopped, actual = f.state.status)
        assertFalse(actual = f.state.playWhenReady)
    }

    @Test
    fun onlyLatestSeekCompletionCanRefreshPosition() = withPlayer { f ->
        f.reachPlaying()
        f.engine.deferSeeks = true
        f.player.seekTo(positionMs = 100)
        f.player.seekTo(positionMs = 200)
        f.engine.positionMs = 50
        f.engine.completions.first().invoke(true)
        assertEquals(expected = 0L, actual = f.state.positionMs)
        assertEquals(expected = 200L, actual = f.state.details.pendingSeekMs)
        f.engine.positionMs = 203
        f.engine.completions.last().invoke(true)
        assertNull(actual = f.state.details.pendingSeekMs)
        assertEquals(expected = 203, actual = f.state.positionMs)
        f.player.seekTo(positionMs = 250)
        f.engine.completions.last().invoke(false)
        assertNull(actual = f.state.details.pendingSeekMs)
        assertEquals(expected = 203, actual = f.state.positionMs)
        f.player.seekTo(positionMs = 300)
        f.player.load(source = source)
        f.engine.completions.last().invoke(true)
        assertNull(actual = f.state.details.pendingSeekMs)
        assertEquals(expected = 0, actual = f.state.positionMs)
    }

    @Test
    fun randomCommandsAndCallbacksPreserveSourceAndIntent() = withPlayer { f ->
        val random = kotlin.random.Random(seed = 30497)
        val old = mutableListOf<kplayer.core.player.MediaEventReporter>()
        var intent = true
        var expectedSource: MediaSource? = null
        repeat(times = 1500) {
            when (random.nextInt(until = 10)) {
                0, 1 -> {
                    old += f.engine.reporter
                    expectedSource = MediaSource.Url(value = random.nextInt(until = 3).toString())
                    f.player.load(source = expectedSource!!)
                }
                2 -> { f.player.pause(); intent = false }
                3 -> { f.player.play(); intent = true }
                4 -> { f.player.stop(); intent = false }
                5 -> f.engine.emitReady(durationMs = 100)
                6 -> f.engine.emitPlaying(isPlaying = random.nextBoolean())
                7 -> f.engine.emitBuffering(isBuffering = random.nextBoolean())
                8 -> f.player.seekTo(positionMs = random.nextLong(until = 100))
                else -> {
                    val before = f.state
                    old.randomOrNull(random = random)?.reportEngineFault(message = "stale")
                    assertEquals(expected = before, actual = f.state)
                }
            }
            assertEquals(expected = expectedSource, actual = f.state.source)
            assertEquals(expected = intent, actual = f.state.playWhenReady)
        }
        f.player.release()
        val released = f.state
        old.forEach { it.reportPlaying(isPlaying = true) }
        f.engine.emitError(message = "late")
        assertEquals(expected = released, actual = f.state)
    }

    /** The positions of the `seekTo(...)` entries in a call log, in order. */
    private fun List<String>.seeks(): List<Long> =
        filter { it.startsWith(prefix = "seekTo(") }
            .map { it.removePrefix(prefix = "seekTo(").removeSuffix(suffix = ")").toLong() }
}
