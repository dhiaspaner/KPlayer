package kplayer.core.state

import kplayer.core.state.PlaybackError

/**
 * Three desktop vocabularies behind one seam.
 *
 * The JVM is the one target with more than one backend: GStreamer everywhere,
 * AVFoundation through JNA on macOS, Media Foundation on Windows — and each fails in
 * its own terms. A bus `ERROR` carries a code and a message, a failed `AVPlayerItem`
 * carries an `NSError` domain and code, an `IMFMediaEngine` carries an
 * `MF_MEDIA_ENGINE_ERR` code, and any of the three can simply throw. Whichever one an
 * engine has, it builds a [NativeError] and the classification is the same call.
 *
 * The Apple half classifies through `appleErrorPlaybackError` in `appleSharedMain` —
 * the same table iOS uses, reached here from a completely different interop.
 */
actual class NativeError private constructor(
    internal val cause: Throwable?,
    internal val message: String?,
    internal val gstreamerCode: Int?,
    internal val appleDomain: String?,
    internal val appleCode: Long?,
    internal val mediaFoundationCode: Int?,
) {
    /** What a call into a desktop backend threw — including a poll tick. */
    actual constructor(
        cause: Throwable?,
    ) : this(cause = cause, message = cause?.message, gstreamerCode = null, appleDomain = null, appleCode = null, mediaFoundationCode = null)

    companion object {
        /**
         * A GStreamer bus `ERROR`.
         *
         * Only a code and a message, because that is all `gst1-java-core` hands the
         * `Bus.ERROR` callback — see [gstreamerPlaybackError] for why that forces
         * classification onto the text.
         */
        fun gstreamer(
            code: Int,
            message: String,
        ): NativeError =
            NativeError(cause = null, message = message, gstreamerCode = code, appleDomain = null, appleCode = null, mediaFoundationCode = null)

        /**
         * An `NSError` read off AVFoundation by `objc_msgSend`.
         *
         * The JNA route to exactly the fields `AvAudioEngine` gets for free from
         * Kotlin/Native interop, and from here on the two are indistinguishable.
         */
        fun avError(
            domain: String?,
            code: Long,
            description: String? = null,
        ): NativeError =
            NativeError(cause = null, message = description, gstreamerCode = null, appleDomain = domain, appleCode = code, mediaFoundationCode = null)

        /**
         * An `IMFMediaEngine`'s error code, from `IMFMediaError::GetErrorCode`.
         *
         * @param code an `MF_MEDIA_ENGINE_ERR_*` value. Callers pass whatever the
         *   engine reported; `0` (`NOERROR`) is not a failure and is only ever seen
         *   here if a caller reports one, in which case it stays
         *   [PlaybackError.Unknown] rather than inventing a fault.
         */
        fun mediaFoundation(
            code: Int,
            message: String? = null,
        ): NativeError =
            NativeError(cause = null, message = message, gstreamerCode = null, appleDomain = null, appleCode = null, mediaFoundationCode = code)
    }
}

actual fun NativeError.toPlaybackError(): PlaybackError = when {
    gstreamerCode != null -> gstreamerPlaybackError(code = gstreamerCode, message = message.orEmpty())
    appleCode != null -> appleErrorPlaybackError(domain = appleDomain, code = appleCode, description = message, cause = cause)
    mediaFoundationCode != null -> mediaFoundationPlaybackError(code = mediaFoundationCode, message = message)
    else -> cause?.jdkPlaybackError() ?: PlaybackError.Unknown(message = message)
}

/**
 * An `MF_MEDIA_ENGINE_ERR` code in [PlaybackError]'s terms.
 *
 * The cleanest table of the three desktop backends, and not by luck: `IMFMediaEngine`
 * implements the HTML5 media element, so its error codes *are* `MediaError`'s —
 * `ABORTED`, `NETWORK`, `DECODE`, `SRC_NOT_SUPPORTED` at the same four values the
 * browser uses, plus `ENCRYPTED`. The wasmJs actual classifies the same four
 * identically; keeping the two in step is deliberate.
 */
private fun mediaFoundationPlaybackError(
    code: Int,
    message: String?,
): PlaybackError {
    val detail = message ?: "Media Foundation error $code"
    return when (code) {
        MF_ERR_ABORTED -> PlaybackError.Aborted(message = detail)
        MF_ERR_NETWORK -> PlaybackError.Network(message = detail)
        MF_ERR_DECODE -> PlaybackError.Decoder(message = detail)
        MF_ERR_SRC_NOT_SUPPORTED -> PlaybackError.Source(message = detail)

        // A licence this machine cannot use is unusable on the next attempt too,
        // which is the treatment media3's DRM range gets as well.
        MF_ERR_ENCRYPTED -> PlaybackError.Source(message = detail)

        else -> PlaybackError.Unknown(message = detail)
    }
}

/**
 * A GStreamer bus `ERROR` in [PlaybackError]'s terms.
 *
 * Classified on the message text, which is not a choice: `gst1-java-core`'s
 * `Bus.ERROR` callback hands over the `GError` code and message but **drops the
 * domain**, and the code alone is ambiguous — `GST_RESOURCE_ERROR_NOT_FOUND` and
 * `GST_STREAM_ERROR_DECODE` are both `3`. Without a domain the text is the only
 * thing that separates "server not found" from "no decoder", so the match runs on
 * the stable fragments of GStreamer's own English strings and falls back to
 * [PlaybackError.Unknown] — which stays retryable — whenever nothing matches.
 *
 * If the binding ever exposes the domain, replace all of this with a code lookup.
 */
private fun gstreamerPlaybackError(
    code: Int,
    message: String,
): PlaybackError {
    val detail = "GStreamer error $code: $message"
    val text = message.lowercase()
    return when {
        text.containsAny("resolve", "not connect", "connection", "network", "timed out", "timeout") ->
            PlaybackError.Network(message = detail)

        text.containsAny("not found", "open resource", "does not exist", "no such file", "not authorized") ->
            PlaybackError.Source(message = detail)

        text.containsAny("decode", "decoder", "not-negotiated", "codec", "no suitable plugins", "stream format") ->
            PlaybackError.Decoder(message = detail)

        else -> PlaybackError.Unknown(message = detail)
    }
}

private fun String.containsAny(
    vararg needles: String,
): Boolean = needles.any { it in this }

// MF_MEDIA_ENGINE_ERR, spelled out because :core has no Media Foundation binding.
// Values 1..4 are the HTML5 MediaError codes verbatim; 5 is Media Foundation's own.
private const val MF_ERR_ABORTED = 1
private const val MF_ERR_NETWORK = 2
private const val MF_ERR_DECODE = 3
private const val MF_ERR_SRC_NOT_SUPPORTED = 4
private const val MF_ERR_ENCRYPTED = 5
