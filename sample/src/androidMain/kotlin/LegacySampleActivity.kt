package com.dhiachemingui.kplayer.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import kplayer.initializeContext
import sample.SampleApp

class LegacySampleActivity : ComponentActivity() {
    override fun onCreate(
        savedInstanceState: Bundle?,
    ) {
        super.onCreate(savedInstanceState = savedInstanceState)
        initializeContext(context = this)
        setContent { SampleApp() }
    }
}
