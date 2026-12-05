package com.dhiachemingui.kplayer.sample

import android.os.Bundle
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
    override fun onCreate(
        savedInstanceState: Bundle?,
    ) {
        super.onCreate(savedInstanceState = savedInstanceState)
        initializeContext(context = this)
        val owner = ViewModelProvider(owner = this)[StudioSessionModel::class.java].playback
        setContent {
            Box(modifier = Modifier.safeDrawingPadding()) {
                StudioApplication(
                    playback = owner,
                    onFullscreen = { full ->
                        val bars = WindowCompat.getInsetsController(window, window.decorView)
                        if (full) bars.hide(WindowInsetsCompat.Type.systemBars()) else bars.show(WindowInsetsCompat.Type.systemBars())
                    },
                )
            }
        }
    }
}
