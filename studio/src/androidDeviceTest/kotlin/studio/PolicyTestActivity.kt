package studio

import android.app.Service
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import kplayer.initializeContext

/** All state belongs to this test APK. The production Studio screen and engine are unchanged. */
class PolicyTestActivity : ComponentActivity() {
    internal lateinit var owner: StudioPlayback

    override fun onCreate(
        savedInstanceState: Bundle?,
    ) {
        super.onCreate(savedInstanceState)
        initializeContext(context = this)
        val values = mutableMapOf("history" to Catalog.ridge.id)
        owner = StudioPlayback(library = StudioLibrary(read = values::get, write = values::set))
        setContent { StudioContent(playback = owner, initial = Location(destination = Destination.Settings)) }
    }

    override fun onDestroy() {
        owner.close()
        super.onDestroy()
    }
}

/** A separate audio-focus client without another foreground activity. */
class FocusProbe : Service() {
    private var request: AudioFocusRequest? = null
    private val audio get() = getSystemService(AudioManager::class.java)
    private val endpoint by lazy {
        Messenger(Handler(Looper.getMainLooper()) { message ->
            request?.let { audio.abandonAudioFocusRequest(it) }
            val next = AudioFocusRequest.Builder(message.what).setOnAudioFocusChangeListener { }.build()
            request = next
            message.replyTo.send(Message.obtain(null, audio.requestAudioFocus(next)))
            true
        })
    }
    override fun onBind(
        intent: Intent,
    ): IBinder = endpoint.binder
    override fun onDestroy() {
        request?.let { audio.abandonAudioFocusRequest(it) }
        super.onDestroy()
    }
}
