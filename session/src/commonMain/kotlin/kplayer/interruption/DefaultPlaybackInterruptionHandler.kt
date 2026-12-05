package kplayer.interruption

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kplayer.core.event.PlaybackAction
import kplayer.core.player.PlaybackSessionControl
import kplayer.core.MediaPlayer
import kplayer.core.audio.AudioSession
import kplayer.core.state.MediaSource
import kplayer.core.state.PlaybackState
import kplayer.core.state.PlaybackStatus
import kplayer.core.state.eligibleForVideoPresentation
import kplayer.core.state.isPlaying

/**
 * Decides whether to pause/resume in response to interruptions, driven entirely
 * by the configured policies and the set of currently-active interruptions.
 *
 * The whole engine is two rules:
 *  - **Began**: if the cause's policy pauses, record it as active and pause.
 *  - **Ended**: drop it; auto-resume only once *no* interruption remains active,
 *    the player was playing when the chain started, and the (strictest) policy
 *    in the chain permits it.
 *
 * That single "resume only when the active set empties" rule is what makes
 * stacked interruptions correct: a call that ends while the app is still
 * backgrounded will not resume, because backgrounding is still active.
 *
 * There is a third rule for one case only — see [keepPlayingThrough], which
 * holds playback open across a headphone disconnect the policy said to ignore
 * on the platforms that pause anyway.
 *
 * @param scope where that recovery runs, and the only asynchronous thing this
 *   class does. `null` disables it: the handler then behaves exactly as its two
 *   rules describe, which is what a test not exercising the recovery wants.
 * @param keepPlayingWindowMs how long a headphone disconnect is allowed to be
 *   followed by a platform pause and still be recovered from. Short on purpose:
 *   a pause arriving later is far more likely to be the user's than the OS's,
 *   and undoing a deliberate pause is worse than leaving one route change
 *   unhandled.
 */
class DefaultPlaybackInterruptionHandler<S : PlaybackState>(
    internal val config: StateFlow<InterruptionConfig> = MutableStateFlow(value = InterruptionConfig.StrictManualResume),
    private val player: MediaPlayer<MediaSource, S>,
    private val interruptions: InterruptionManager = InterruptionManager(),
    private val audioSession: AudioSession,
    private var scope: CoroutineScope? = null,
    private val keepPlayingWindowMs: Long = 500L,
) : PlaybackInterruptionHandler {

    internal val isInterrupted get() = interruptions.active.value.isNotEmpty()
    internal var acquireOnResume: () -> Boolean = audioSession::reacquire
    private var wantsResume = false
    private var systemPermits = true
    private var revision = 0L
    private var manualResumeRequired = false
    internal var dispatchRecovery: (Long) -> Unit = ::recover
    internal var control: PlaybackSessionControl? = null

    internal fun mayRequestFocusManually(
        action: PlaybackAction,
    ) =
        action == PlaybackAction.Play && InterruptionCause.AudioFocusLoss in interruptions.active.value &&
            interruptions.active.value.all { it == InterruptionCause.AudioFocusLoss || it == InterruptionCause.HeadphonesDisconnected }

    internal fun focusAcquiredManually() {
        interruptions.end(cause = InterruptionCause.AudioFocusLoss)
        if (!isInterrupted) {
            manualResumeRequired = false
            control?.suppress(value = false)
        }
    }

    internal fun needsAudioSession(
        action: PlaybackAction,
    ): Boolean {
        val active = interruptions.active.value
        return active.isEmpty() || (action == PlaybackAction.Play &&
            active == setOf(element = InterruptionCause.HeadphonesDisconnected))
    }

    internal fun onCommand(
        action: PlaybackAction,
    ): PlaybackAction? {
        when (action) {
            PlaybackAction.Play -> {
                // A manual play explicitly accepts the current output route.
                if (InterruptionCause.HeadphonesDisconnected in interruptions.active.value) {
                    interruptions.end(cause = InterruptionCause.HeadphonesDisconnected)
                    if (!isInterrupted) {
                        manualResumeRequired = false
                        control?.suppress(value = false)
                    }
                }
                wantsResume = true
                if (interruptions.active.value.isEmpty() && manualResumeRequired) {
                    manualResumeRequired = false
                    control?.suppress(value = false)
                }
                if (interruptions.active.value.isNotEmpty() && control == null) return null
            }
            PlaybackAction.Stop, PlaybackAction.Pause -> wantsResume = false
            is PlaybackAction.Load -> wantsResume = player.state.value.playWhenReady
            is PlaybackAction.SetVolume -> if (volumeBeforeDuck != null) {
                volumeBeforeDuck = action.volume.coerceIn(minimumValue = 0f, maximumValue = 1f)
                return null
            }
            PlaybackAction.Release, is PlaybackAction.SeekTo, is PlaybackAction.SetPlaybackSpeed -> return action
        }
        revision++
        keepPlayingJob?.cancel()
        return action
    }

    internal fun bindScope(
        owner: CoroutineScope,
    ) {
        if (scope != null) scope = owner
    }

    internal fun focusDenied() {
        if (player.state.value.source != null) {
            manualResumeRequired = true
            control?.suppress(value = true)
        }
    }

    internal fun close() {
        revision++
        keepPlayingJob?.cancel()
        control = null
    }

    /** Strictest resume policy seen across the current chain; reset when it clears. */
    private val chainResume = mutableMapOf<InterruptionCause, ResumePolicy>()

    private fun rememberRecovery(
        cause: InterruptionCause,
        resume: ResumePolicy,
    ) {
        chainResume[cause] = maxOf(a = chainResume[cause] ?: ResumePolicy.Always, b = resume)
    }

    internal val onlyBackgroundInterrupts: Boolean
        get() = interruptions.active.value == setOf(element = InterruptionCause.AppBackgrounded)

    /** Replace the provisional background decision while retaining restrictions from other causes. */
    internal fun reclassifyBackground(
        replacement: InterruptionResponse?,
    ) {
        val cause = InterruptionCause.AppBackgrounded
        if (cause !in interruptions.active.value) return
        if (replacement?.pausesPlayback == true) {
            chainResume[cause] = replacement.resume
        } else {
            chainResume.remove(key = cause)
            beganWithConfig.remove(key = cause)
            finishInterruption(cause = cause)
        }
    }
    private val beganWithConfig = mutableMapOf<InterruptionCause, InterruptionConfig>()

    /** Volume captured when ducking began, restored when it ends; null when not ducked. */
    private var volumeBeforeDuck: Float? = null

    /** The in-flight [keepPlayingThrough] watch, if any. At most one runs at a time. */
    private var keepPlayingJob: Job? = null

    override fun onEvent(
        event: InterruptionEvent,
    ) {
        when (event) {
            is InterruptionEvent.Began -> onBegan(cause = event.cause)
            is InterruptionEvent.Ended -> onEnded(cause = event.cause, systemAllowsResume = event.systemAllowsResume)
            InterruptionEvent.DuckBegan -> onDuckBegan()
            InterruptionEvent.DuckEnded -> onDuckEnded()
        }
    }

    private fun onDuckBegan() {
        val policy = config.value.duckPolicy
        // Ducking lowers volume; it never pauses and never touches the active set.
        if (policy is DuckPolicy.LowerVolume && volumeBeforeDuck == null) {
            volumeBeforeDuck = player.state.value.volume
            control?.systemVolume(value = policy.level) ?: player.setVolume(volume = policy.level)
        }
    }

    private fun onDuckEnded() {
        volumeBeforeDuck?.let { control?.systemVolume(value = it) ?: player.setVolume(volume = it) }
        volumeBeforeDuck = null
    }

    internal fun onBegan(
        cause: InterruptionCause,
        rule: VideoEventPolicy? = config.value.videoPolicy?.rules?.get(cause)?.takeIf {
            !it.whenPlaying || player.state.value.eligibleForVideoPresentation
        },
    ) {
        val base = config.value.responseFor(cause = cause)
        val response = rule?.resolve(base = base) ?: base
        if (cause in interruptions.active.value) {
            if (response.pausesPlayback) rememberRecovery(cause = cause, resume = response.resume)
            return
        }
        if (!response.pausesPlayback) { // e.g. Ignore / KeepState / ContinuePlayback
            keepPlayingThrough(cause = cause)
            return
        }

        // This pause is ours and intended; nothing may undo it.
        keepPlayingJob?.cancel()

        if (interruptions.active.value.isEmpty()) {
            // First interruption of a new chain — capture the intent to restore.
            wantsResume = if (control != null) !manualResumeRequired && player.state.value.playWhenReady &&
                player.state.value.status !in setOf(PlaybackStatus.Stopped, PlaybackStatus.Completed, PlaybackStatus.Released)
            else player.isPlaying
            systemPermits = true
            chainResume.clear()
        }
        beganWithConfig[cause] = config.value
        interruptions.begin(cause = cause)
        // Stacked interruptions tighten the chain to the most restrictive policy.
        rememberRecovery(cause = cause, resume = response.resume)

        if (control != null) control?.suppress(value = true) else if (player.isPlaying) player.pause()
    }

    private fun onEnded(
        cause: InterruptionCause,
        systemAllowsResume: Boolean,
    ) {
        if (cause !in interruptions.active.value) return // never began, or already ended
        val base = config.value.responseFor(cause = cause)
        val currentPolicy = config.value.videoPolicy?.rules?.get(cause)?.takeUnless { it.whenPlaying }?.resolve(base = base) ?: base
        if (beganWithConfig.remove(key = cause) != config.value && currentPolicy.pausesPlayback) rememberRecovery(cause = cause, resume = currentPolicy.resume)
        systemPermits = systemPermits && systemAllowsResume
        finishInterruption(cause = cause)
    }

    private fun finishInterruption(
        cause: InterruptionCause,
    ) {
        interruptions.end(cause = cause)
        if (interruptions.active.value.isNotEmpty()) return // something else still holds us paused

        val resume = wantsResume && when (chainResume.values.maxOrNull() ?: ResumePolicy.Always) {
            ResumePolicy.Never -> false
            ResumePolicy.WhenSystemAllows -> systemPermits
            ResumePolicy.Always -> true
        }
        // Re-acquire audio ownership first; if it's denied, stay paused.
        val acquired = resume && acquireOnResume()
        manualResumeRequired = wantsResume && !acquired
        if (control != null) {
            if (!manualResumeRequired) control?.suppress(value = false, resume = acquired)
            if (resume && !acquired) control?.denied()
        } else if (acquired) player.play()
    }

    /**
     * Keeps playback going across an interruption the policy chose to ignore,
     * on a platform that pauses regardless of what the policy says.
     *
     * `Ignore` and `ContinuePlayback` are answered by *not* pausing, which is
     * enough wherever the library is the only thing that would have paused —
     * Android's becoming-noisy broadcast and the web's route change are pure
     * notifications. iOS is not like that: `AVPlayer` stops itself when the
     * output device it was playing to disappears, so the policy's decision is
     * overruled a moment later by AVFoundation and the player lands in `Paused`
     * with no library call involved. This waits briefly for exactly that pause
     * and undoes it.
     *
     * Deliberately limited to [InterruptionCause.HeadphonesDisconnected]:
     *
     * - **`AudioFocusLoss`** — a pause there is another app or the OS taking the
     *   output, and playing over it is both rude and usually futile.
     * - **`AppBackgrounded`** — a pause there is the OS enforcing that the app
     *   may not play in the background, which no policy can overrule.
     *
     * Only a disconnect leaves the app genuinely able to keep playing, out of
     * the speaker, which is precisely what `ContinuePlayback` asks for.
     *
     * Nothing is issued if the platform does not pause: the window simply
     * expires. The audio session is not re-acquired either — a route change
     * never took it away, and re-activating it would add a second glitch to the
     * one the route switch already caused.
     */
    private fun keepPlayingThrough(
        cause: InterruptionCause,
    ) {
        if (cause != InterruptionCause.HeadphonesDisconnected) return
        val scope = scope ?: return
        // Nothing to hold open — a player that was not playing must not be
        // started by an interruption.
        if (!player.isPlaying) return

        keepPlayingJob?.cancel()
        val expectedRevision = revision
        keepPlayingJob = scope.launch {
            val platformPaused = withTimeoutOrNull(timeMillis = keepPlayingWindowMs) {
                player.state.first { it.status == PlaybackStatus.Paused }
            } != null

            // Something that *should* hold us paused arrived in the meantime —
            // a call, a backgrounding. That pause outranks this one.
            if (platformPaused) dispatchRecovery(expectedRevision)
        }
    }

    internal fun recover(
        expectedRevision: Long,
    ) {
        if (expectedRevision == revision && interruptions.active.value.isEmpty()) {
            control?.resume() ?: player.play()
        }
    }
}
