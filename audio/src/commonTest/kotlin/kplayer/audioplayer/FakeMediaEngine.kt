package kplayer.audioplayer

import kotlinx.coroutines.flow.Flow
import kplayer.core.event.PlaybackEvent
import kplayer.core.player.MediaEngine
import kplayer.core.player.MediaEventReporter
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackError

/**
 * A [MediaEngine] with no media behind it.
 *
 * Records what [EngineMediaPlayer] asked of it, and lets a test play the native
 * player's part through the `emit…` calls below. That is the whole point: the
 * backend's sequencing is exercised on the JVM, with facts arriving in whatever
 * order the test wants — including orders a real engine produces only rarely,
 * like a failure mid-buffer.
 *
 * @param rejectSources sources this engine claims it cannot represent, so the
 *   "invalid source" path is reachable without an unparseable URL.
 */
internal class FakeMediaEngine(
    private val rejectSources: Set<MediaSource> = emptySet(),
) : MediaEngine {

    private val rootReporter = MediaEventReporter()
    var reporter = rootReporter
        private set
    override val events: Flow<PlaybackEvent> = reporter.events

    /** Every call made on this engine, in order, as a readable name. */
    val calls = mutableListOf<String>()

    var source: MediaSource? = null
        private set
    var prepareCount = 0
        private set
    var playCount = 0
        private set
    var pauseCount = 0
        private set
    var released = false
        private set
    var speed: Float = 1f
        private set
    var volume: Float = 1f
        private set
    var lastSeekMs: Long? = null
        private set

    /** What [currentPositionMs] reports; a test moves this as playback "advances". */
    var positionMs: Long = 0L

    /**
     * Method names — `"play"`, `"prepare"`, `"setSource"` … — that throw instead of
     * succeeding, which is how a real native player fails synchronously: a released
     * `MediaCodec`, an `AVPlayer` touched after teardown. Mutable during a test so a
     * retry can be made to succeed on its second attempt.
     */
    val throwingCalls = mutableSetOf<String>()

    /**
     * What an armed call throws, given its name. Replaceable so a test can raise
     * something the boundary must treat differently — a `CancellationException`,
     * which is not a playback failure however much it looks like one to
     * `runCatching`.
     */
    var throwableFor: (String) -> Throwable = { IllegalStateException("$it failed") }

    /** Records the attempt in [calls] first, so a failed call is still visible there. */
    var onNativeCall: (String) -> Unit = {}

    private fun failIfArmed(
        call: String,
    ) {
        onNativeCall(call)
        if (call in throwingCalls) throw throwableFor(call)
    }

    // ── The native player's part, played by the test ──────────────────────────
    //
    // Public wrappers over the `report…` calls a real engine makes from its native
    // callbacks: same events, same route, chosen by the test instead of by
    // ExoPlayer or AVFoundation.

    fun emitPlaying(
        isPlaying: Boolean,
    ) = reporter.reportPlaying(isPlaying = isPlaying)

    fun emitBuffering(
        isBuffering: Boolean,
    ) = reporter.reportBuffering(isBuffering = isBuffering)

    fun emitReady(
        durationMs: Long,
    ) = reporter.reportReady(durationMs = durationMs)

    fun emitCompleted() = reporter.reportCompleted()

    /**
     * A failure already in `:core`'s vocabulary, so a test can aim at one variant
     * without going through a platform table it has no access to in `commonTest`.
     * A real engine reaches this event through `reportError(NativeError)` instead —
     * the classification that produces is what the per-platform mapping tests cover.
     */
    fun emitError(
        error: PlaybackError,
    ) = reporter.reportEngineFault(error = error)

    fun emitError(
        message: String,
    ) = reporter.reportEngineFault(message = message)

    // ── MediaEngine ───────────────────────────────────────────────────────────

    override fun setSource(
        source: MediaSource,
        generation: Long,
    ): Boolean {
        reporter = rootReporter.forGeneration(generation = generation)
        calls += "setSource($source)"
        failIfArmed(call = "setSource")
        if (source in rejectSources) return false
        this.source = source
        return true
    }

    override fun prepare() {
        calls += "prepare"
        failIfArmed(call = "prepare")
        prepareCount++
    }

    override fun play() {
        calls += "play"
        failIfArmed(call = "play")
        playCount++
    }

    override fun pause() {
        calls += "pause"
        failIfArmed(call = "pause")
        pauseCount++
    }

    override fun seekTo(
        positionMs: Long,
    ) {
        calls += "seekTo($positionMs)"
        failIfArmed(call = "seekTo")
        lastSeekMs = positionMs
        this.positionMs = positionMs
    }

    var deferSeeks = false
    val completions = mutableListOf<(Boolean) -> Unit>()
    override fun seekTo(
        positionMs: Long,
        settled: (Boolean) -> Unit,
    ): Boolean {
        if (!deferSeeks) return super.seekTo(positionMs = positionMs, settled = settled)
        calls += "seekTo($positionMs)"
        completions += settled
        return true
    }

    override fun setSpeed(
        speed: Float,
    ) {
        calls += "setSpeed($speed)"
        failIfArmed(call = "setSpeed")
        this.speed = speed
    }

    override fun setVolume(
        volume: Float,
    ) {
        calls += "setVolume($volume)"
        failIfArmed(call = "setVolume")
        this.volume = volume
    }

    override fun currentPositionMs(): Long = positionMs

    override fun release() {
        calls += "release"
        failIfArmed(call = "release")
        released = true
    }
}
