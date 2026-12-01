package kplayer.core.player

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kplayer.core.event.PlaybackEvent
import kplayer.core.state.NativeError
import kplayer.core.state.PlaybackError
import kplayer.core.state.toPlaybackError

/**
 * The event half of a [MediaEngine], so no engine has to build it again.
 *
 * Every engine reports the same handful of facts from a native callback that is
 * neither suspending nor coroutine-aware — a `Player.Listener`, a KVO observer, a
 * poll thread, a DOM event. This class turns those into the [events] flow the seam
 * asks for, and names each fact so the mapping stays legible at the call site:
 * `reportBuffering(true)` says what the engine observed, not which event type
 * encodes it.
 *
 * The `report…` calls are safe from any thread — that is the point of the flow —
 * and never suspend, so an engine can call them straight from a native callback.
 *
 * ### Failures are classified here, not by the engine
 *
 * [reportError] takes the platform's own account of a failure — a [NativeError] — and
 * runs [toPlaybackError] on it before anything downstream sees it. That is what keeps
 * classification in one place for asynchronous faults, exactly as
 * [EngineMediaPlayer]'s action boundary keeps it in one place for synchronous throws.
 * Both routes end in the same tables, so the same native failure produces the same
 * [PlaybackError] — and therefore the same retry verdict — whichever direction it
 * arrived from.
 *
 * An engine that builds a [PlaybackError] itself has silently taken over that job,
 * which is how the Windows and macOS desktop engines had already drifted apart on the
 * identical failure. [reportEngineFault] is the one deliberate exception, named so it
 * stands out: it is for a failure with no native vocabulary to classify at all.
 *
 * ### Nothing an engine reports is dropped
 *
 * The intake is an unbounded [Channel], so the enqueue behind every `report…` always
 * succeeds: a native callback can neither suspend nor be told "no room". Delivery is
 * then a suspending receive by the one consumer, so a slow [EngineMediaPlayer] makes
 * the queue grow rather than makes facts disappear.
 *
 * A [MutableSharedFlow] cannot offer that. `tryEmit` — the only emission a
 * non-suspending callback can make — returns `false` and discards the event once a
 * subscriber falls behind the buffer, which is exactly the stall during which the
 * events matter most.
 *
 * Two consequences worth knowing:
 *  - **Single consumer.** A channel hands each event to one receiver, and
 *    [EngineMediaPlayer] is the only one the seam allows. A second collector would
 *    not mirror the stream, it would steal from it.
 *  - **Nothing is lost before collection starts.** Events reported before anyone
 *    subscribes sit in the queue instead of vanishing, so an engine that faults on
 *    its very first native call is still heard.
 */
class MediaEventReporter {

    private val intake = Channel<PlaybackEvent>(Channel.UNLIMITED)

    val events: Flow<PlaybackEvent> = intake.receiveAsFlow()

    /**
     * Report a fact the shared vocabulary does not name — video's
     * [PlaybackEvent.SubtitleCueChanged] is the only one today. It lands in the
     * state machine, where the medium's `reduceCustom` hook interprets it.
     */
    fun report(event: PlaybackEvent) {
        // Cannot fail: an UNLIMITED channel has no capacity to run out of, and the
        // channel is closed only when the engine is done for good.
        intake.trySend(event)
    }

    /**
     * Playback actually started or actually stopped.
     *
     * Must **not** be called for the "stopped" that accompanies reaching the end of
     * the media — that is [reportCompleted]'s job, and reporting both makes the
     * player visibly flash through `Paused` on its way to `Completed`.
     */
    fun reportPlaying(isPlaying: Boolean) = report(
        if (isPlaying) PlaybackEvent.PlaybackStarted else PlaybackEvent.PlaybackPaused
    )

    /**
     * The owning engine started or stopped waiting for data. Safe to call repeatedly
     * with the same value; [EngineMediaPlayer] collapses runs into one started/ended
     * pair.
     */
    fun reportBuffering(isBuffering: Boolean) = report(
        if (isBuffering) PlaybackEvent.BufferingStarted else PlaybackEvent.BufferingEnded
    )

    /**
     * The source is loaded and playable. [durationMs] is `0` when unknown, as for a
     * live stream.
     */
    fun reportReady(durationMs: Long) = report(PlaybackEvent.Ready(durationMs))

    /** Played through to the end. */
    fun reportCompleted() = report(PlaybackEvent.PlaybackCompleted)

    // ── Failures ──────────────────────────────────────────────────────────────
    //
    // Three calls, and every engine on every platform uses exactly these. See
    // MediaEngine's class doc for the steps.

    /**
     * The platform faulted and said so in its own vocabulary.
     *
     * **The call every native failure path uses.** Extract whatever the platform
     * handed you — a media3 `errorCode`, an `NSError`'s domain and code, a GStreamer
     * bus code, a `MediaError` code, an `IMFMediaEngine` error code — into a
     * [NativeError] with your target's factory and pass it here. Classification then
     * happens once, in the table that lives beside that factory in `:core`, so an
     * upgrade to it fixes every backend at the same time and a retry policy sees the
     * same verdict for the same failure on every platform.
     */
    fun reportError(native: NativeError) = report(PlaybackEvent.Failure(native.toPlaybackError()))

    /**
     * Something threw on a thread this engine owns — a poll tick, a native callback
     * wrapped in `runCatching`, a JNA call into a library that is not there.
     *
     * The same classification an action's throw gets at [EngineMediaPlayer]'s
     * boundary, reached from a thread that boundary cannot see. An exception left to
     * escape a scheduled tick silently cancels every later tick, so a poll loop that
     * does not funnel through here stops updating with nothing logged.
     */
    fun reportError(cause: Throwable) = reportError(NativeError(cause))

    /**
     * A failure the *engine itself* found, with no native error to classify.
     *
     * A factory returned null, a URL would not parse, a source string was blank:
     * nothing threw and the platform never described anything, so there is nothing for
     * [toPlaybackError] to work with and the engine is the only one who knows what
     * went wrong. Deliberately not called `reportError`, so the handful of places that
     * bypass classification stay greppable and stay small.
     *
     * If you are reaching for this holding a native error code or object,
     * [reportError] is the call you want — building a [PlaybackError] from a native
     * code here puts a copy of `:core`'s table inside a backend, which is how two
     * engines end up disagreeing about the same failure.
     */
    fun reportEngineFault(error: PlaybackError) = report(PlaybackEvent.Failure(error))

    /**
     * Shorthand for an engine whose native stack offers nothing better than a string
     * — the [PlaybackError.Unknown] spelling of [reportEngineFault].
     */
    fun reportEngineFault(message: String) = reportEngineFault(PlaybackError.Unknown(message))
}
