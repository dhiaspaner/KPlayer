import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.mutableStateOf
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kplayer.initializeContext
import studio.StudioApplication
import studio.StudioPlayback

class StudioSessionModel : ViewModel() {
    val playback = StudioPlayback()
    override fun onCleared() = playback.close()
}

class MainActivity : ComponentActivity() {
    private val inPip = mutableStateOf(value = false)

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode = isInPictureInPictureMode, newConfig = newConfig)
        inPip.value = isInPictureInPictureMode
    }

    override fun onCreate(
        savedInstanceState: Bundle?,
    ) {
        super.onCreate(savedInstanceState = savedInstanceState)
        initializeContext(context = this)
        val owner = ViewModelProvider(owner = this)[StudioSessionModel::class.java].playback
        val pip: (() -> Unit)? = if (Build.VERSION.SDK_INT >= 26 &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) ({
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
            Unit
        }) else null
        setContent {
            Box(modifier = Modifier.safeDrawingPadding()) {
                StudioApplication(playback = owner, onFullscreen = { full ->
                    val bars = WindowCompat.getInsetsController(window, window.decorView)
                    if (full) bars.hide(WindowInsetsCompat.Type.systemBars()) else bars.show(WindowInsetsCompat.Type.systemBars())
                },
                    onPip = pip, inPip = inPip.value)
            }
        }
    }
}
