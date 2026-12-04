package kplayer.core.state

import platform.AVFoundation.AVErrorContentIsNotAuthorized
import platform.AVFoundation.AVErrorContentIsUnavailable
import platform.AVFoundation.AVErrorDecodeFailed
import platform.AVFoundation.AVErrorDecoderNotFound
import platform.AVFoundation.AVErrorFailedToLoadMediaData
import platform.AVFoundation.AVErrorFileFailedToParse
import platform.AVFoundation.AVErrorFileFormatNotRecognized
import platform.AVFoundation.AVErrorFormatUnsupported
import platform.AVFoundation.AVErrorMediaServicesWereReset
import platform.AVFoundation.AVErrorNoLongerPlayable
import platform.AVFoundation.AVErrorServerIncorrectlyConfigured
import platform.AVFoundation.AVErrorUndecodableMediaData
import platform.AVFoundation.AVFoundationErrorDomain
import platform.Foundation.NSURLErrorBadURL
import platform.Foundation.NSURLErrorCancelled
import platform.Foundation.NSURLErrorCannotDecodeContentData
import platform.Foundation.NSURLErrorCannotDecodeRawData
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorFileDoesNotExist
import platform.Foundation.NSURLErrorFileIsDirectory
import platform.Foundation.NSURLErrorNoPermissionsToReadFile
import platform.Foundation.NSURLErrorResourceUnavailable
import platform.Foundation.NSURLErrorUnsupportedURL
import platform.Foundation.NSURLErrorZeroByteResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * `appleErrorPlaybackError` lives in `appleSharedMain`, which compiles for the JVM
 * as well, so it spells Apple's error codes as literals — the desktop AVFoundation
 * engine reaches the same table through JNA and has no Objective-C constants to
 * import.
 *
 * This is the guard on that. Every literal in the table is asserted against the real
 * `platform.*` constant here, so a wrong or drifted code fails the build instead of
 * silently classifying a decode failure as a network blip for the rest of time.
 *
 * If you add a code to the table, add it here too.
 */
class AppleErrorCodesTest {

    @Test
    fun `the domain names match Foundation`() {
        assertEquals(expected = NSURLErrorDomain, actual = NS_URL_ERROR_DOMAIN)
        assertEquals(expected = AVFoundationErrorDomain, actual = AV_FOUNDATION_ERROR_DOMAIN)
    }

    @Test
    fun `NSURLError codes classify through the real constants`() {
        assertIs<PlaybackError.Aborted>(value = url(code = NSURLErrorCancelled))

        assertIs<PlaybackError.Source>(value = url(code = NSURLErrorBadURL))
        assertIs<PlaybackError.Source>(value = url(code = NSURLErrorUnsupportedURL))
        assertIs<PlaybackError.Source>(value = url(code = NSURLErrorFileDoesNotExist))
        assertIs<PlaybackError.Source>(value = url(code = NSURLErrorFileIsDirectory))
        assertIs<PlaybackError.Source>(value = url(code = NSURLErrorNoPermissionsToReadFile))
        assertIs<PlaybackError.Source>(value = url(code = NSURLErrorZeroByteResource))
        assertIs<PlaybackError.Source>(value = url(code = NSURLErrorResourceUnavailable))

        assertIs<PlaybackError.Decoder>(value = url(code = NSURLErrorCannotDecodeRawData))
        assertIs<PlaybackError.Decoder>(value = url(code = NSURLErrorCannotDecodeContentData))
    }

    @Test
    fun `AVError codes classify through the real constants`() {
        assertIs<PlaybackError.Decoder>(value = av(code = AVErrorDecodeFailed))
        assertIs<PlaybackError.Decoder>(value = av(code = AVErrorFileFormatNotRecognized))
        assertIs<PlaybackError.Decoder>(value = av(code = AVErrorFileFailedToParse))
        assertIs<PlaybackError.Decoder>(value = av(code = AVErrorDecoderNotFound))
        assertIs<PlaybackError.Decoder>(value = av(code = AVErrorUndecodableMediaData))
        assertIs<PlaybackError.Decoder>(value = av(code = AVErrorFormatUnsupported))

        assertIs<PlaybackError.Source>(value = av(code = AVErrorContentIsNotAuthorized))
        assertIs<PlaybackError.Source>(value = av(code = AVErrorContentIsUnavailable))
        assertIs<PlaybackError.Source>(value = av(code = AVErrorNoLongerPlayable))
        assertIs<PlaybackError.Source>(value = av(code = AVErrorServerIncorrectlyConfigured))

        assertIs<PlaybackError.Network>(value = av(code = AVErrorFailedToLoadMediaData))

        // Transient, and Unknown is the only variant our retry policies retry.
        assertIs<PlaybackError.Unknown>(value = av(code = AVErrorMediaServicesWereReset))
    }

    private fun url(
        code: Long,
    ) = appleErrorPlaybackError(domain = NSURLErrorDomain, code = code)

    private fun av(
        code: Long,
    ) = appleErrorPlaybackError(domain = AVFoundationErrorDomain, code = code)
}
