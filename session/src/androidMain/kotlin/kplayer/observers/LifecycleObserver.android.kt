package kplayer.observers

import android.app.KeyguardManager
import kplayer.appContext
import kplayer.interruption.AppVisibility
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kplayer.interruption.InterruptionCause
import kplayer.interruption.InterruptionEvent
import kplayer.interruption.PlaybackInterruptionHandler

actual fun createLifecycleObserver(
    handler: PlaybackInterruptionHandler,
): LifecycleObserver =
    AndroidLifecycleObserver(handler = handler)

internal class AndroidLifecycleObserver(
    private val handler: PlaybackInterruptionHandler,
) : LifecycleObserver {

    private var observer: DefaultLifecycleObserver? = null

    override fun start() {
        observer = object : DefaultLifecycleObserver {
            override fun onStop(
                owner: LifecycleOwner,
            ) {
                val locked = appContext.getSystemService(KeyguardManager::class.java).isKeyguardLocked
                handler.onEvent(event = InterruptionEvent.Began(
                    cause = InterruptionCause.AppBackgrounded,
                    visibility = if (locked) AppVisibility.ScreenLocked else AppVisibility.Backgrounded,
                ))
            }

            override fun onStart(
                owner: LifecycleOwner,
            ) =
                handler.onEvent(event = InterruptionEvent.Ended(cause = InterruptionCause.AppBackgrounded))
        }.also { ProcessLifecycleOwner.get().lifecycle.addObserver(observer = it) }
    }

    override fun stop() {
        observer?.let { ProcessLifecycleOwner.get().lifecycle.removeObserver(observer = it) }
        observer = null
    }
}
