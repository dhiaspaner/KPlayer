package kplayer.core.player

import kplayer.core.event.PlaybackAction
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * The policy [EngineMediaPlayer] actually ships with.
 *
 * Worth its own file rather than another `EngineMediaPlayerTest` case: this is the
 * far end of the error path, where a `PlaybackError` produced by one of five platform
 * tables becomes a decision, and the interesting cases are exactly the ones no backend
 * test can reach — every combination of action and error kind, without a player.
 *
 * The distinction the whole thing turns on is what a **missing HTTP status** means.
 * For [PlaybackError.Network] it means "nothing came back", which is what a timeout
 * looks like, so it is retried. For [PlaybackError.Source] it usually means the
 * failure was never an HTTP transaction — a container that will not parse, a codec
 * the device lacks, a file that is not there — and none of those heal by waiting.
 * Almost every `Source` the platform tables produce has no status at all, so getting
 * this backwards retries every permanent content failure on every platform.
 */
class ActionAwareRetryPolicyTest {

    private val policy = ActionAwareRetryPolicy(
        maxAttempts = 3,
        initialDelay = 500.milliseconds,
        focusRetryDelay = 300.milliseconds,
    )

    private val load = PlaybackAction.Load(source = MediaSource.Url(value = "episode.mp3"))

    // ── Source: only an explicit 5xx is worth another attempt ─────────────────

    @Test
    fun `a source failure with no status is permanent and not retried`() {
        assertIs<RetryDecision.GiveUp>(
            value = policy.decide(action = load, error = PlaybackError.Source(message = "malformed manifest"), attempt = 1)
        )
    }

    @Test
    fun `a 404 source failure is not retried`() {
        assertIs<RetryDecision.GiveUp>(
            value = policy.decide(action = load, error = PlaybackError.Source(message = "not found", httpStatusCode = 404), attempt = 1)
        )
    }

    @Test
    fun `a 503 source failure is retried because the server is what failed`() {
        assertIs<RetryDecision.RetryAfter>(
            value = policy.decide(action = load, error = PlaybackError.Source(message = "unavailable", httpStatusCode = 503), attempt = 1)
        )
    }

    // ── Network: a missing status reads as a timeout ──────────────────────────

    @Test
    fun `a network failure with no status is retried as a probable timeout`() {
        assertIs<RetryDecision.RetryAfter>(
            value = policy.decide(action = load, error = PlaybackError.Network(message = "timed out"), attempt = 1)
        )
    }

    @Test
    fun `a 403 network failure is not retried`() {
        assertIs<RetryDecision.GiveUp>(
            value = policy.decide(action = load, error = PlaybackError.Network(message = "forbidden", httpStatusCode = 403), attempt = 1)
        )
    }

    @Test
    fun `a 500 network failure is retried`() {
        assertIs<RetryDecision.RetryAfter>(
            value = policy.decide(action = load, error = PlaybackError.Network(message = "boom", httpStatusCode = 500), attempt = 1)
        )
    }

    // ── The kinds that never depend on a status ───────────────────────────────

    @Test
    fun `a decoder failure is never retried`() {
        assertIs<RetryDecision.GiveUp>(
            value = policy.decide(action = load, error = PlaybackError.Decoder(message = "no decoder for video/av01"), attempt = 1)
        )
    }

    @Test
    fun `an unknown failure gets the benefit of the doubt`() {
        assertIs<RetryDecision.RetryAfter>(
            value = policy.decide(action = load, error = PlaybackError.Unknown(message = "media services were reset"), attempt = 1)
        )
    }

    @Test
    fun `blocked playback waits for a gesture rather than a retry`() {
        assertIs<RetryDecision.GiveUp>(
            value = policy.decide(action = load, error = PlaybackError.PlaybackBlocked(message = "needs a tap"), attempt = 1)
        )
    }

    @Test
    fun `an abort is not a fault and is not retried`() {
        assertIs<RetryDecision.GiveUp>(
            value = policy.decide(action = load, error = PlaybackError.Aborted(message = "cancelled"), attempt = 1)
        )
    }

    @Test
    fun `a denied audio session retries on the shorter focus cadence`() {
        val decision = policy.decide(action = load, error = PlaybackError.AudioSessionDenied, attempt = 1)

        assertEquals(expected = RetryDecision.RetryAfter(delay = 300.milliseconds), actual = decision)
    }

    // ── The action half ───────────────────────────────────────────────────────

    @Test
    fun `local state transitions are never retried whatever failed`() {
        val alwaysRetryable = PlaybackError.Unknown(message = "transient")

        for (action in listOf(
            PlaybackAction.Release,
            PlaybackAction.Stop,
            PlaybackAction.Pause,
            PlaybackAction.SetPlaybackSpeed(speed = 1.5f),
            PlaybackAction.SetVolume(volume = 0.5f),
        )) {
            assertIs<RetryDecision.GiveUp>(
                value = policy.decide(action = action, error = alwaysRetryable, attempt = 1),
                message = "$action should never be retried",
            )
        }
    }

    @Test
    fun `a seek retries a flaky range request but nothing else`() {
        val seek = PlaybackAction.SeekTo(positionMs = 30_000L)

        assertIs<RetryDecision.RetryAfter>(
            value = policy.decide(action = seek, error = PlaybackError.Network(message = "reset"), attempt = 1)
        )
        // Repeating the seek cannot conjure a decoder or free the audio session.
        assertIs<RetryDecision.GiveUp>(
            value = policy.decide(action = seek, error = PlaybackError.Unknown(message = "something"), attempt = 1)
        )
        assertIs<RetryDecision.GiveUp>(
            value = policy.decide(action = seek, error = PlaybackError.AudioSessionDenied, attempt = 1)
        )
    }

    // ── Budget and backoff ────────────────────────────────────────────────────

    @Test
    fun `the attempt ceiling applies before any per-error rule`() {
        val retryable = PlaybackError.Unknown(message = "transient")

        assertIs<RetryDecision.RetryAfter>(value = policy.decide(action = load, error = retryable, attempt = 2))
        assertIs<RetryDecision.GiveUp>(value = policy.decide(action = load, error = retryable, attempt = 3))
    }

    @Test
    fun `the delay doubles per attempt`() {
        val retryable = PlaybackError.Unknown(message = "transient")

        assertEquals(
            expected = RetryDecision.RetryAfter(delay = 500.milliseconds),
            actual = policy.decide(action = load, error = retryable, attempt = 1),
        )
        assertEquals(
            expected = RetryDecision.RetryAfter(delay = 1000.milliseconds),
            actual = policy.decide(action = load, error = retryable, attempt = 2),
        )
    }

    @Test
    fun `backoff is capped rather than overflowing on a long budget`() {
        val patient = ActionAwareRetryPolicy(
            maxAttempts = 64,
            initialDelay = 500.milliseconds,
            maxDelay = 30.minutes,
        )

        val decision = patient.decide(action = load, error = PlaybackError.Unknown(message = "transient"), attempt = 60)

        assertIs<RetryDecision.RetryAfter>(value = decision)
        assertTrue(actual = decision.delay <= 30.minutes, message = "delay ${decision.delay} exceeded the cap")
    }
}
