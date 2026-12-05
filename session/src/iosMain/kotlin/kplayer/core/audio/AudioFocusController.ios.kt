package kplayer.core.audio

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.flow.Flow
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.Foundation.NSError
import platform.Foundation.NSLog
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue

actual fun createAudioSession(): AudioSession = IosAudioSession()

/**
 * Audio ownership on iOS, expressed as an `AVAudioSession` category + activation.
 *
 * Two separations are load-bearing here.
 *
 * **Configuration vs. coexistence vs. routing.** What to apply is decided by the
 * pure [toAvSettings] mapping; this class only applies it. Nothing below reads
 * [AudioSessionConfig] field by field.
 *
 * **Reactivation vs. interruption lifecycle.** Getting the session active again
 * is a recovery action and says nothing about whether an interruption ended.
 * [reacquire] therefore emits nothing at all, and only a real
 * `AVAudioSessionInterruptionNotification` — or the Siri fallback below, which
 * needs a `Began` we actually saw — can produce an [AudioInterruption].
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosAudioSession : AudioSession {

    private val session = AVAudioSession.sharedInstance()

    private val _interruptions = InterruptionInbox()
    override val interruptions: Flow<AudioInterruption> = _interruptions.events

    private var lastRequestedConfig: AudioSessionConfig? = null

    override val allowsManualReacquisition get() = true

    // AVAudioSession is process-wide. Managed players acquire on the main thread.
    private companion object {
        val owners = linkedSetOf<IosAudioSession>()
    }

    @OptIn(BetaInteropApi::class)
    override fun acquire(
        config: AudioSessionConfig,
    ): Boolean {
        lastRequestedConfig = config
        if (!applyAndActivate(config = config)) return false
        owners.remove(element = this)
        owners.add(element = this)
        return true
    }

    /**
     * Re-applies the last configuration and reactivates.
     *
     * Emits nothing. This used to be reached only from the interruption path,
     * where the caller emitted on its behalf; it is now also the recovery used by
     * the foreground observer, and conflating the two is precisely what made
     * foregrounding look like an interruption ending.
     */
    override fun reacquire(): Boolean =
        lastRequestedConfig?.let(block = ::acquire) ?: false

    @OptIn(BetaInteropApi::class)
    override fun release() {
        val wasCurrent = owners.lastOrNull() === this
        if (!owners.remove(element = this) || !wasCurrent) return
        val remaining = owners.lastOrNull()
        if (remaining != null) {
            remaining.reacquire()
            return
        }
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            val deactivated = session.setActive(
                active = false,
                withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation,
                error = error.ptr,
            )
            if (!deactivated) {
                NSLog(format = "IosAudioSession: failed to deactivate session: ${error.value}")
            }
        }
    }

    @OptIn(BetaInteropApi::class)
    private fun applyAndActivate(
        config: AudioSessionConfig,
    ): Boolean = memScoped {
        val settings = config.toAvSettings()

        val categoryError = alloc<ObjCObjectVar<NSError?>>()
        val categoryApplied = session.setCategory(
            category = settings.category,
            mode = settings.mode,
            options = settings.options,
            error = categoryError.ptr,
        )
        if (!categoryApplied) {
            NSLog(format = "IosAudioSession: failed to set category: ${categoryError.value}")
            return@memScoped false
        }

        val activeError = alloc<ObjCObjectVar<NSError?>>()
        val activated = session.setActive(active = true, error = activeError.ptr)
        if (!activated) {
            NSLog(format = "IosAudioSession: failed to activate session: ${activeError.value}")
        }
        activated
    }

    private val interruptionObserver = NSNotificationCenter.defaultCenter.addObserverForName(
        name = AVAudioSessionInterruptionNotification,
        `object` = session,
        queue = NSOperationQueue.mainQueue,
    ) { notification ->
        val userInfo = notification?.userInfo ?: return@addObserverForName
        val type = (userInfo[AVAudioSessionInterruptionTypeKey] as? NSNumber)?.unsignedLongValue
            ?: return@addObserverForName

        when (type) {
            AVAudioSessionInterruptionTypeBegan -> {
                _interruptions.report(event = AudioInterruption.Began)
            }

            AVAudioSessionInterruptionTypeEnded -> {

                // The OS tells us whether resuming is appropriate via the
                // .shouldResume option; absent means another app took over, so
                // we should not barge back in. This is what distinguishes
                // RestoreIfPlayingBefore (honors it) from AlwaysResume (ignores it).
                val options = (userInfo[AVAudioSessionInterruptionOptionKey] as? NSNumber)
                    ?.unsignedLongValue ?: 0uL
                val shouldResume = options and AVAudioSessionInterruptionOptionShouldResume != 0uL

                _interruptions.report(event = AudioInterruption.Ended(systemAllowsResume = shouldResume && this in owners))
            }
        }
    }
    // Deliberately *not* observed here: AVAudioSessionRouteChangeNotification.
    //
    // A headphone disconnect is a hardware event with its own cause
    // (InterruptionCause.HeadphonesDisconnected) and its own policy, and
    // IosHardwareObserver already reports it as one. Emitting it from here as
    // well made the same unplug arrive twice — once correctly, and once as
    // AudioInterruption.Began, which KMediaManager can only read as
    // AudioFocusLoss. The focus policy pauses by default, so it paused playback
    // over the top of a headphonesPolicy that said Ignore, and the invented loss
    // had no matching Ended, leaving AudioFocusLoss in the handler's active set
    // for good — blocking every later auto-resume. This session reports what the
    // *session* knows: interruptions, and nothing else.

    override fun dispose() {
        kplayer.core.player.closeResources(
            ::release,
            _interruptions::close,
            { NSNotificationCenter.defaultCenter.removeObserver(observer = interruptionObserver) },
        )
    }
}
