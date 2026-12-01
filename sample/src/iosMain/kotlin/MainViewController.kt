package com.dhiachemingui.kplayer.sample

import androidx.compose.ui.window.ComposeUIViewController
import sample.SampleApp

fun MainViewController() = ComposeUIViewController { SampleApp() }


class StudioHost {
    private val owner = studio.StudioPlayback()
    fun controller() = ComposeUIViewController { studio.StudioApplication(owner) }
    fun close() = owner.close()
}
