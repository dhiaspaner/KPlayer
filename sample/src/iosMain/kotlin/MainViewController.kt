package com.dhiachemingui.kplayer.sample

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeUIViewController
import studio.StudioApplication
import studio.StudioPlayback

/** A standalone controller owns playback for the lifetime of its composition. */
fun MainViewController() = ComposeUIViewController {
    val owner = remember { StudioPlayback() }
    DisposableEffect(key1 = owner) { onDispose(onDisposeEffect = owner::close) }
    StudioApplication(playback = owner)
}

/** The SwiftUI coordinator owns this session across view updates and closes it on dismantle. */
class StudioHost {
    private val owner = StudioPlayback()
    fun controller() = ComposeUIViewController { StudioApplication(playback = owner) }
    fun close() = owner.close()
}
