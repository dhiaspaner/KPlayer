@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.dhiachemingui.kplayer.sample

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import androidx.compose.runtime.*
import org.w3c.dom.events.Event
import kotlinx.browser.document
import kotlinx.browser.window
import sample.SampleApp
import studio.StudioApplication
import studio.StudioPlayback

private fun browserFullscreen(
    value: Boolean,
): Unit = js(code = """{
    const element = document.documentElement;
    if (value) element.requestFullscreen?.()?.catch(() => {});
    else if (document.fullscreenElement) document.exitFullscreen?.()?.catch(() => {});
}""")
private fun isFullscreen(): Boolean = js(code = "!!document.fullscreenElement")

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    if (window.location.search == "?legacy") {
        ComposeViewport(viewportContainer = document.body!!) { SampleApp() }
    } else {
        val owner = StudioPlayback()
        window.addEventListener(type = "beforeunload", callback = { owner.close() })
        ComposeViewport(viewportContainer = document.body!!) {
            var fullscreen by remember { mutableStateOf(value = isFullscreen()) }
            DisposableEffect(key1 = Unit) {
                val changed: (Event) -> Unit = { fullscreen = isFullscreen() }
                document.addEventListener(type = "fullscreenchange", callback = changed)
                onDispose { document.removeEventListener(type = "fullscreenchange", callback = changed) }
            }
            StudioApplication(playback = owner, onFullscreen = ::browserFullscreen, hostFullscreen = fullscreen)
        }
    }
}
