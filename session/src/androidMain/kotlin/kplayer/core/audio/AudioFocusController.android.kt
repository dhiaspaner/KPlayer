package kplayer.core.audio

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.flow.Flow
import kplayer.appContext

actual fun createAudioSession(): AudioSession =
    AndroidAudioSession(context = appContext)

/**
 * Audio ownership on Android, expressed as an audio-focus request.
 *
 * Three separate mappings feed this, and keeping them separate is the point:
 *
 * - [AudioSessionMode] → `AudioAttributes` ([platformAudioAttributesFor])
 * - [AudioCoexistence] → focus gain ([focusPlanFor])
 * - focus callbacks → [AudioInterruption] ([FocusChangeTranslator])
 *
 * [AudioOutputPreference] has no mapping here on purpose. Android routes
 * playback to the loudspeaker already, for `USAGE_VOICE_COMMUNICATION` too; the
 * only way to force it is `AudioManager.setCommunicationDevice`, which mutates
 * device-wide routing that outlives this session. Honouring `Speaker` that way
 * would be a bigger side effect than the preference asks for, so the platform
 * ignores it — the same way desktop ignores [AudioCoexistence].
 */
internal class AndroidAudioSession(
    private val context: Context,
) : AudioSession {

    private val _interruptions = InterruptionInbox()
    override val interruptions: Flow<AudioInterruption> = _interruptions.events

    private val audioManager: AudioManager by lazy {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    private var focusRequest: AudioFocusRequest? = null
    private var lastRequestedConfig: AudioSessionConfig? = null

    private val focusChanges = FocusChangeTranslator()

    private var listener: AudioManager.OnAudioFocusChangeListener? = null
    private var registration = 0L
    private var hasFocus = false
    override var allowsManualReacquisition = true
        private set

    override fun reacquire(): Boolean = lastRequestedConfig?.let { acquire(config = it) } ?: false

    override fun acquire(
        config: AudioSessionConfig,
    ): Boolean {
        if (hasFocus && config == lastRequestedConfig) return true
        release()
        lastRequestedConfig = config
        val plan = focusPlanFor(coexistence = config.coexistence)
        if (!plan.requestsFocus) return true
        val token = ++registration
        val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
            if (token == registration) {
                allowsManualReacquisition = change == AudioManager.AUDIOFOCUS_LOSS
                hasFocus = change == AudioManager.AUDIOFOCUS_GAIN ||
                    change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
                focusChanges.translate(focusChange = change).forEach(action = _interruptions::report)
            }
        }
        listener = focusChangeListener
        hasFocus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(plan.focusGain)
                .setAudioAttributes(platformAudioAttributesFor(mode = config.mode))
                .setOnAudioFocusChangeListener(focusChangeListener)
                // Ask AudioManager to deliver duckable loss to our listener. With
                // automatic ducking it can change the mix without notifying KPlayer.
                .setWillPauseWhenDucked(true)
                .build()

            focusRequest = request
            audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                plan.focusGain,
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        allowsManualReacquisition = !hasFocus
        return hasFocus
    }

    override fun dispose() = _interruptions.close()

    override fun release() {
        registration++
        allowsManualReacquisition = true
        hasFocus = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            listener?.let(block = audioManager::abandonAudioFocus)
        }
        listener = null
        // We will get no further callbacks, so a duck in progress can never be
        // ended by one — close it here or the handler holds our volume down for
        // good and the next session's AUDIOFOCUS_GAIN reads as a stale duck end.
        focusChanges.endDuck().forEach(action = _interruptions::report)
    }
}
