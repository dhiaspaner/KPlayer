package studio

import android.app.Activity
import android.app.KeyguardManager
import android.content.*
import android.media.AudioManager
import android.os.*
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.*
import androidx.test.platform.app.InstrumentationRegistry
import kplayer.core.state.PlaybackStatus
import kplayer.engine.VideoPresentation
import kplayer.videoplayer.pictureInPicture
import org.junit.*
import org.junit.rules.TestName
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class Assisted

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
private annotation class DeviceCase(
    val policy: String,
    val initial: String,
    val trigger: String,
    val expected: String,
)

/** Compose semantics drive Studio, UiAutomation drives Android, StateFlow supplies the player oracle. */
class AndroidPolicyTest {
    @get:Rule val name = TestName()
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrument.targetContext
    private var previousMode: String? = null
    private lateinit var activity: PolicyTestActivity
    private val trace = mutableListOf<String>()
    private val session get() = requireNotNull(activity.owner.active.value)
    private val player get() = requireNotNull(session.engine.value)
    private val state get() = player.state.value
    private val presentation get() = player.pictureInPicture.state.value.presentation

    private fun shell(
        command: String,
    ): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }

    private fun record(
        message: String,
    ) {
        trace += message
        instrument.sendStatus(2, Bundle().apply { putString("policyTrace", message) })
    }

    private fun snapshot(): String {
        val engine = activity.owner.active.value?.engine?.value ?: return "no engine"
        val s = engine.state.value
        val rule = activity.owner.library.preferences.value.playbackPolicy.rules[PolicyEvent.Background]
        return "lifecycle=${activity.lifecycle.currentState} focus=${activity.hasWindowFocus()} rule=$rule " +
            "nativePip=${activity.isInPictureInPictureMode} presentation=${engine.pictureInPicture.state.value.presentation} " +
            "item=${session.item.id} error=${s.errorMessage} status=${s.status} suppressed=${s.details.suppressed} " +
            "position=${s.positionMs} volume=${s.volume}"
    }

    private fun await(
        label: String,
        check: () -> Boolean,
    ) {
        val until = SystemClock.elapsedRealtime() + 8000
        while (SystemClock.elapsedRealtime() < until) {
            if (check()) { record(message = "$label → ${snapshot()}"); return }
            SystemClock.sleep(50)
        }
        throw AssertionError("Expected $label; observed ${snapshot()}\n${trace.joinToString("\n")}")
    }

    private fun click(
        label: String,
        last: Boolean = false,
    ) {
        await(label = "click $label") {
            var clicked = false
            instrument.runOnMainSync {
                val matches = matchingButtons(view = activity.window.decorView, label = label)
                val match = if (last) matches.lastOrNull() else matches.firstOrNull()
                clicked = match?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
            }
            clicked
        }
        val frame = java.util.concurrent.CountDownLatch(1)
        instrument.runOnMainSync {
            android.view.Choreographer.getInstance().postFrameCallback {
                activity.window.decorView.post { frame.countDown() }
            }
        }
        check(frame.await(3, TimeUnit.SECONDS))
        instrument.waitForIdleSync()
    }

    private fun intent() = Intent(context, PolicyTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    @Before fun start() {
        fun describe(
            method: java.lang.reflect.Method,
            assisted: Boolean = false,
        ) {
            val spec = method.getAnnotation(DeviceCase::class.java)
            instrument.sendStatus(2, Bundle().apply {
                if (assisted) putString("assistedId", method.name)
                putString("policy", spec.policy)
                putString("initial", spec.initial)
                putString("trigger", spec.trigger)
                putString("expected", spec.expected)
            })
        }
        javaClass.methods.filter { it.isAnnotationPresent(Assisted::class.java) }.forEach { describe(method = it, assisted = true) }
        describe(method = javaClass.getMethod(name.methodName))
        Assume.assumeTrue("Requires API 26+", Build.VERSION.SDK_INT >= 26)
        Assume.assumeFalse("Unlock the device before running", context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
        val pkg = context.packageName
        val before = shell(command = "cmd appops get $pkg PICTURE_IN_PICTURE")
        previousMode = Regex("PICTURE_IN_PICTURE: (allow|deny|ignore|default|foreground)").find(before)?.groupValues?.get(1)
            ?: if ("No operations" in before) "default" else error("Unknown app-op: $before")
        shell(command = "cmd appops set $pkg PICTURE_IN_PICTURE allow")
        activity = instrument.startActivitySync(intent()) as PolicyTestActivity
        record(message = "initial Settings, isolated preferences, StrictManualResume + playing background PiP")
    }

    @After fun close() {
        try {
            if (::activity.isInitialized) instrument.runOnMainSync { activity.finishAndRemoveTask() }
        } finally {
            previousMode?.let { shell(command = "cmd appops set ${context.packageName} PICTURE_IN_PICTURE $it") }
        }
    }

    private fun load() {
        instrument.runOnMainSync { activity.owner.load(item = Catalog.ridge) }
        await(label = "bundled clip playing") { activity.owner.active.value?.engine?.value?.state?.value?.status == PlaybackStatus.Playing }
    }

    private fun home() {
        // WindowManager can discard a Home key during the pinned-to-fullscreen animation.
        // Retry the actual key only while Studio still owns the focused window.
        repeat(times = 3) {
            record(message = "HOME attempt ${it + 1}")
            shell(command = "input keyevent KEYCODE_HOME")
            val until = SystemClock.elapsedRealtime() + 1200
            while (SystemClock.elapsedRealtime() < until) {
                if (activity.isInPictureInPictureMode || !activity.hasWindowFocus()) return
                SystemClock.sleep(50)
            }
        }
        throw AssertionError("Home did not leave Studio: ${snapshot()}")
    }

    private fun restore() {
        record(message = "restore task")
        context.startActivity(intent())
        await(label = "foreground inline") { activity.lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED && activity.hasWindowFocus() && !activity.isInPictureInPictureMode && presentation == VideoPresentation.Inline }
    }

    private fun requirePip() {
        Assume.assumeTrue("PiP hardware feature unavailable", context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE))
        await(label = "PiP host bound and enabled") { player.pictureInPicture.state.value.canRequestEnter }
    }

    private fun active() {
        await(label = "Activity and controller active") { activity.isInPictureInPictureMode && presentation == VideoPresentation.Active }
        val position = state.positionMs
        await(label = "position advances in PiP") { state.positionMs > position && state.status == PlaybackStatus.Playing }
    }

    private fun staysPaused() {
        val position = state.positionMs
        repeat(times = 12) {
            SystemClock.sleep(100)
            Assert.assertFalse(snapshot(), activity.isInPictureInPictureMode)
            Assert.assertEquals(snapshot(), VideoPresentation.Inline, presentation)
            Assert.assertTrue(snapshot(), state.status == PlaybackStatus.Paused || state.details.suppressed)
            Assert.assertTrue(snapshot(), kotlin.math.abs(state.positionMs - position) < 350)
        }
        record(message = "paused across observation interval → ${snapshot()}")
    }

    @DeviceCase(
        policy = "Backgrounded: playing → PiP, then Pause / Never",
        initial = "playing bundled clip in mini-player",
        trigger = "Home, restore, edit Settings, Home, restore",
        expected = "Native PiP and advancing position first; same session/source and manual pause second",
    )
    @Test fun editMiniPolicyAcrossTwoHomeTransitions() {
        click(label = "Edit App backgrounded")
        click(label = "Keep current")
        click(label = "Enter PiP")
        click(label = "Pause", last = true)
        click(label = "Require explicit Play", last = true)
        val entry = activity.owner.library.preferences.value.playbackPolicy.rules.getValue(PolicyEvent.Background)
        Assert.assertEquals(kplayer.interruption.PlaybackDecision.Continue, entry.playback)
        Assert.assertTrue(entry.pip)
        Assert.assertEquals(kplayer.interruption.PlaybackDecision.Pause, entry.fallbackPlayback)
        Assert.assertEquals(kplayer.interruption.ResumePolicy.Never, entry.fallbackRecovery)
        click(label = "Library")
        click(label = Catalog.ridge.title)
        click(label = "Play film")
        await(label = "Library clip playing") { activity.owner.active.value?.engine?.value?.state?.value?.status == PlaybackStatus.Playing }
        click(label = "Minimize")
        requirePip()
        val engine = player
        val handle = session
        val source = state.source
        home()
        active()
        restore()
        // Restoration may retain Settings or reopen the full player.
        if (hasClickable(label = "Minimize")) click(label = "Minimize")
        click(label = "Settings")
        val before = state.positionMs
        // Route state can retain the expanded card across restoration.
        if (!hasClickable(label = "Keep current")) click(label = "Edit App backgrounded")
        click(label = "Keep current")
        click(label = "Pause")
        click(label = "Require explicit Play")
        val edited = activity.owner.library.preferences.value.playbackPolicy.rules.getValue(PolicyEvent.Background)
        Assert.assertEquals(kplayer.interruption.PlaybackDecision.Pause, edited.playback)
        Assert.assertEquals(kplayer.interruption.ResumePolicy.Never, edited.recovery)
        Assert.assertFalse(edited.pip)
        Assert.assertSame(handle, session)
        Assert.assertSame(engine, player)
        Assert.assertEquals(source, state.source)
        Assert.assertTrue(snapshot(), state.positionMs >= before)
        home()
        await(label = "background pause") { state.details.suppressed }
        staysPaused()
        restore()
        staysPaused()
    }

    private fun matchingButtons(
        view: View,
        label: String,
    ): List<SemanticsNode> = when (view) {
        is RootForTest -> view.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).filter { node ->
            val config = node.config
            config.getOrNull(SemanticsActions.OnClick) != null &&
                (config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                    config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true)
        }
        is ViewGroup -> (0 until view.childCount).flatMap { matchingButtons(view = view.getChildAt(it), label = label) }
        else -> emptyList()
    }

    private fun hasClickable(
        label: String,
    ): Boolean {
        var found = false
        instrument.runOnMainSync { found = matchingButtons(view = activity.window.decorView, label = label).isNotEmpty() }
        return found
    }

    @DeviceCase(
        policy = "Studio default",
        initial = "playing in full player",
        trigger = "press custom PiP control, restore task",
        expected = "native PiP, advancing position, then inline",
    )
    @Test fun manualEntryFromFullPlayer() {
        load()
        requirePip()
        click(label = "Open player  ↗")
        click(label = "Picture in picture")
        active()
        restore()
    }

    @DeviceCase(
        policy = "Playing-only PiP",
        initial = "explicitly paused",
        trigger = "Home, restore task",
        expected = "no PiP, motion or autoplay",
    )
    @Test fun homeWhilePaused() {
        load()
        requirePip()
        instrument.runOnMainSync { player.pause() }
        await(label = "explicit pause") { !state.playWhenReady && state.status == PlaybackStatus.Paused }
        home()
        staysPaused()
        restore()
        staysPaused()
    }

    @DeviceCase(
        policy = "Playing-only PiP",
        initial = "bundled clip launched from Playground",
        trigger = "Home, restore task",
        expected = "demo session reaches native PiP and keeps playing",
    )
    @Test fun playgroundHome() {
        click(label = "Playground")
        click(label = "Media sources")
        click(label = Catalog.ridge.title)
        click(label = "Load demo")
        await(label = "Playground video playing") { activity.owner.active.value?.demo == true && activity.owner.active.value?.engine?.value?.state?.value?.status == PlaybackStatus.Playing }
        requirePip()
        home()
        active()
        restore()
    }

    @DeviceCase(
        policy = "KeepState base, PiP fallback Pause / Never",
        initial = "playing, app-op disabled",
        trigger = "Home, restore task",
        expected = "pause without PiP and stay paused",
    )
    @Test fun disabledPipFallsBack() {
        click(label = "KeepState")
        val pkg = context.packageName
        val before = shell(command = "cmd appops get $pkg PICTURE_IN_PICTURE")
        val mode = Regex("PICTURE_IN_PICTURE: (allow|deny|ignore|default|foreground)").find(before)?.groupValues?.get(1)
            ?: if ("No operations" in before) "default" else error("Unknown app-op: $before")
        try {
            shell(command = "cmd appops set $pkg PICTURE_IN_PICTURE ignore")
            load()
            Assume.assumeTrue("Requires native PiP feature", context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE))
            await(label = "PiP bound but disabled") {
                val capabilities = player.pictureInPicture.state.value
                capabilities.kind == kplayer.engine.PictureInPictureKind.System && !capabilities.available
            }
            home()
            await(label = "fallback pause") { state.details.suppressed }
            restore()
            staysPaused()
        } finally {
            shell(command = "cmd appops set $pkg PICTURE_IN_PICTURE $mode")
        }
    }

    @DeviceCase(
        policy = "StrictManualResume",
        initial = "foreground, playing",
        trigger = "separate process acquires transient focus, then abandons",
        expected = "foreground player suppressed, stays paused",
    )
    @Test fun nativeFocusLoss() = focus(duck = false)
    @DeviceCase(
        policy = "LowerVolume(0.2)",
        initial = "foreground, playing at original volume",
        trigger = "separate process obtains MAY_DUCK, then abandons",
        expected = "SDK volume becomes 0.2 then returns to original level",
    )
    @Test fun nativeDucking() = focus(duck = true)

    @Assisted
    @DeviceCase(
        policy = "Background Continue, Home PiP, ScreenLocked Pause / Never",
        initial = "unlocked foreground with bundled clip",
        trigger = "Home, restore, then sleep until keyguard locks",
        expected = "Home enters PiP; recognized lock pauses inline without autoplay",
    )
    @Test fun recognizedLockVersusHome() {
        click(label = "Edit App backgrounded")
        click(label = "Keep current")
        click(label = "Edit User left app")
        click(label = "Override this event")
        click(label = "Enter PiP")
        click(label = "Edit Screen locked")
        click(label = "Override this event")
        click(label = "Pause")
        click(label = "Require explicit Play")
        load()
        requirePip()
        home()
        active()
        restore()
        val guard = context.getSystemService(KeyguardManager::class.java)
        try {
            shell(command = "input keyevent KEYCODE_SLEEP")
            val until = SystemClock.elapsedRealtime() + 6000
            while (!guard.isKeyguardLocked && SystemClock.elapsedRealtime() < until) SystemClock.sleep(100)
            Assume.assumeTrue("Keyguard did not lock during process stop", guard.isKeyguardLocked)
            await(label = "recognized lock pauses inline") { state.details.suppressed && !activity.isInPictureInPictureMode }
        } finally {
            shell(command = "input keyevent KEYCODE_WAKEUP")
            shell(command = "wm dismiss-keyguard")
        }
        val until = SystemClock.elapsedRealtime() + 30000
        while (guard.isKeyguardLocked && SystemClock.elapsedRealtime() < until) SystemClock.sleep(200)
        Assume.assumeFalse("Unlock required to verify recovery", guard.isKeyguardLocked)
        restore()
        staysPaused()
    }

    @Assisted
    @DeviceCase(
        policy = "Headphones Pause / Never",
        initial = "external headphone output connected before run",
        trigger = "physically disconnect headphones during playback",
        expected = "external device disappears, foreground player pauses and stays paused",
    )
    @Test fun physicalRouteDisconnect() {
        val audio = context.getSystemService(AudioManager::class.java)
        fun headphoneIds() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
            it.type in setOf(
                android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES, android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
                android.media.AudioDeviceInfo.TYPE_BLE_HEADSET,
            )
        }.map { it.id }.toSet()
        val connected = headphoneIds()
        Assume.assumeTrue("Connect a wired or Bluetooth headset before running", connected.isNotEmpty())
        load()
        await(label = "physical output removed") { (connected - headphoneIds()).isNotEmpty() }
        await(label = "headphone pause in foreground") { activity.hasWindowFocus() && state.details.suppressed }
        staysPaused()
    }

    private fun focus(
        duck: Boolean,
    ) {
        load()
        val result = ArrayBlockingQueue<Int>(1)
        val reply = Messenger(Handler(Looper.getMainLooper()) { message -> result.offer(message.what); true })
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                Messenger(binder).send(Message.obtain(null, if (duck) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).apply { replyTo = reply })
            }
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        val volume = state.volume
        check(context.bindService(Intent(context, FocusProbe::class.java), connection, Context.BIND_AUTO_CREATE))
        try {
            val grant = result.poll(5, TimeUnit.SECONDS)
            Assume.assumeTrue("Focus helper grant=$grant", grant == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            record(message = "focus granted, Studio foreground; OS output attenuation unmeasured")
            await(label = if (duck) "SDK duck volume" else "SDK focus suppression") {
                activity.hasWindowFocus() && if (duck) state.volume == .2f else state.details.suppressed
            }
        } finally {
            context.unbindService(connection)
        }
        if (duck) await(label = "duck volume restored") { state.volume == volume }
        else staysPaused()
    }
}
