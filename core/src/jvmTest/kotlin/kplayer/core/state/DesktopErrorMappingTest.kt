package kplayer.core.state

import kplayer.core.state.PlaybackError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * The desktop actual's three routes in, all testable on any host with no media.
 *
 * The Apple half is the interesting one: this asserts the very table iOS classifies
 * through, from `appleSharedMain`, which is exactly why that source set exists. What
 * `iosTest`'s `AppleErrorCodesTest` adds is the other guard — that the literals below
 * still equal the real `platform.*` constants.
 */
class DesktopErrorMappingTest {

    // ── Apple, reached through JNA ────────────────────────────────────────────

    @Test
    fun `a cancelled url load is an abort rather than a failure`() {
        assertIs<PlaybackError.Aborted>(value = apple(domain = "NSURLErrorDomain", code = -999L))
    }

    @Test
    fun `a timeout is a network failure`() {
        assertIs<PlaybackError.Network>(value = apple(domain = "NSURLErrorDomain", code = -1001L))
    }

    @Test
    fun `a missing file is a source failure`() {
        assertIs<PlaybackError.Source>(value = apple(domain = "NSURLErrorDomain", code = -1100L))
    }

    @Test
    fun `an unrecognised container is a decoder failure`() {
        assertIs<PlaybackError.Decoder>(value = apple(domain = "AVFoundationErrorDomain", code = -11828L))
    }

    /**
     * Deliberate, and the one case where `Unknown` is the *right* answer rather
     * than a shrug: media services resetting heals on its own, and `Unknown` is
     * the only variant the retry policies still retry.
     */
    @Test
    fun `a media services reset stays unknown so it keeps being retried`() {
        assertIs<PlaybackError.Unknown>(value = apple(domain = "AVFoundationErrorDomain", code = -11819L))
    }

    @Test
    fun `an unknown domain keeps the description`() {
        val error = apple(domain = "SomeOtherDomain", code = 7L, description = "went wrong")

        assertIs<PlaybackError.Unknown>(value = error)
        assertEquals(expected = "went wrong", actual = error.message)
    }

    @Test
    fun `a null description falls back to the domain and code`() {
        assertEquals(expected = "SomeOtherDomain error 7", actual = apple(domain = "SomeOtherDomain", code = 7L).message)
    }

    // ── GStreamer ─────────────────────────────────────────────────────────────

    @Test
    fun `gstreamer text separates transport from source from codec`() {
        assertIs<PlaybackError.Network>(value = gstreamer(code = 3, message = "Could not resolve server name."))
        assertIs<PlaybackError.Source>(value = gstreamer(code = 3, message = "Resource not found."))
        assertIs<PlaybackError.Decoder>(
            value = gstreamer(code = 5, message = "Your GStreamer installation is missing a plug-in: decoder")
        )
    }

    @Test
    fun `an unrecognised gstreamer message stays unknown and keeps the code`() {
        val error = gstreamer(code = 9, message = "Internal data stream error.")

        assertIs<PlaybackError.Unknown>(value = error)
        assertEquals(expected = "GStreamer error 9: Internal data stream error.", actual = error.message)
    }

    // ── Media Foundation ──────────────────────────────────────────────────────

    /**
     * `IMFMediaEngine` implements the HTML5 media element, so `MF_MEDIA_ENGINE_ERR`
     * *is* `MediaError` for codes 1..4. These assert the same four verdicts
     * `NativeError.wasmJs.kt` gives the browser, which is the point: one native
     * condition, one classification, whichever platform reported it.
     */
    @Test
    fun `media foundation codes classify as the html error model they copy`() {
        assertIs<PlaybackError.Aborted>(value = mediaFoundation(code = 1))
        assertIs<PlaybackError.Network>(value = mediaFoundation(code = 2))
        assertIs<PlaybackError.Decoder>(value = mediaFoundation(code = 3))
        assertIs<PlaybackError.Source>(value = mediaFoundation(code = 4))
    }

    @Test
    fun `an encrypted stream is a source failure, not a decode one`() {
        assertIs<PlaybackError.Source>(value = mediaFoundation(code = 5))
    }

    @Test
    fun `an unrecognised media foundation code stays unknown and keeps the code`() {
        val error = mediaFoundation(code = 99)

        assertIs<PlaybackError.Unknown>(value = error)
        assertEquals(expected = "Media Foundation error 99", actual = error.message)
    }

    // ── A plain throw, from a poll tick or any action ─────────────────────────

    @Test
    fun `a missing native library is not the media's fault`() {
        val error = NativeError(cause = UnsatisfiedLinkError("no gstreamer in java.library.path"))
            .toPlaybackError()

        assertIs<PlaybackError.Unknown>(value = error)
        assertEquals(
            expected = "Playback backend unavailable: no gstreamer in java.library.path",
            actual = error.message,
        )
    }

    /**
     * What every desktop poll loop does with a throw. The throwable is kept, not
     * flattened into a string: a caller that wants the stack that actually broke
     * still has it.
     */
    @Test
    fun `a throw from a poll tick keeps the throwable behind the description`() {
        val thrown = java.io.IOException("socket died mid-read")

        val error = NativeError(cause = thrown).toPlaybackError()

        assertIs<PlaybackError.Network>(value = error)
        assertEquals(expected = thrown, actual = error.cause)
    }

    private fun apple(
        domain: String,
        code: Long,
        description: String? = null,
    ): PlaybackError =
        NativeError.avError(domain = domain, code = code, description = description).toPlaybackError()

    private fun gstreamer(
        code: Int,
        message: String,
    ): PlaybackError =
        NativeError.gstreamer(code = code, message = message).toPlaybackError()

    private fun mediaFoundation(
        code: Int,
    ): PlaybackError =
        NativeError.mediaFoundation(code = code).toPlaybackError()
}
