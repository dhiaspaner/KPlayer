package studio

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kplayer.core.audio.AudioSessionConfig
import kplayer.core.audio.AudioSessionMode
import kplayer.core.audio.createAudioSession
import kplayer.engine.AudioSessionCoordinator
import kplayer.engine.KMediaManager
import kplayer.interruption.*
import kotlin.test.*

class StudioPolicyTest {
    @Test
    fun coversSdkEventsAndOnlyVisibilityAcceptsPresentation() {
        assertEquals(expected = AppVisibility.entries, actual = PolicyEvent.entries.mapNotNull { it.visibility })
        val causes = InterruptionCause::class.java.declaredClasses
            .filter { InterruptionCause::class.java.isAssignableFrom(it) }
            .map { it.getField("INSTANCE").get(null) }.toSet()
        assertEquals(expected = causes, actual = PolicyEvent.entries.mapNotNull { it.cause }.toSet() + InterruptionCause.AppBackgrounded)
        for (event in listOf(PolicyEvent.Focus, PolicyEvent.Headphones, PolicyEvent.Duck)) {
            assertFailsWith<IllegalArgumentException> { StudioPolicy().withRule(event = event, rule = EventRule(pip = true)) }
        }
        assertFailsWith<IllegalArgumentException> { EventRule(fallbackRecovery = ResumePolicy.Never) }
    }

    @Test
    fun specificRuleReplacesGenericAndRemovalRestoresInheritance() {
        val initial = StudioPolicy()
        val override = initial.withRule(event = PolicyEvent.Lock, rule = EventRule())
        fun enters(
            settings: StudioPolicy,
        ) = settings.config().videoPolicy?.entersWhenPlaying(event = AppVisibility.ScreenLocked)
        assertEquals(expected = true, actual = enters(settings = initial))
        assertEquals(expected = false, actual = enters(settings = override))
        assertEquals(expected = true, actual = enters(settings = override.withRule(event = PolicyEvent.Lock, rule = null)))
        val empty = initial.withRule(event = PolicyEvent.Background, rule = null)
        assertNull(actual = empty.config().videoPolicy)
        val saved = mutableMapOf<String, String>()
        empty.save(write = saved::set)
        assertEquals(expected = empty, actual = StudioPolicy.load(read = saved::get))
        assertEquals(expected = StudioBase.AutoResuming, actual = StudioPolicy.load(read = mapOf("policy" to "AutoResuming")::get).base)
    }

    @Test
    fun generatedExampleCompilesAndMatchesLiveBehavior() {
        val settings = StudioPolicy(duck = DuckPolicy.LowerVolume(level = .35f))
            .withRule(event = PolicyEvent.Lock, rule = EventRule())
            .withRule(event = PolicyEvent.Focus, rule = EventRule(playback = PlaybackDecision.Pause, recovery = ResumePolicy.WhenSystemAllows))
        val compiledSource = File("src/jvmTest/kotlin/studio/examples/GeneratedPolicyExample.kt")
            .readText().substringAfter(delimiter = "package studio.examples\n\n").trimEnd()
        assertEquals(expected = compiledSource, actual = settings.kotlin())
        val compiled = studio.examples.config
        val live = settings.config()
        assertEquals(expected = compiled.copy(videoPolicy = null), actual = live.copy(videoPolicy = null))
        for (visibility in AppVisibility.entries) {
            assertEquals(expected = compiled.videoPolicy?.entersWhenPlaying(event = visibility), actual = live.videoPolicy?.entersWhenPlaying(event = visibility))
        }
        fun observe(
            config: InterruptionConfig,
        ): List<String> {
            val player = TestPlayer()
            val audio = createAudioSession()
            val manager = KMediaManager(
                player = player,
                playbackInterruptionHandler = DefaultPlaybackInterruptionHandler(
                    config = MutableStateFlow(value = config), player = player, audioSession = audio,
                ),
                observers = emptyList(),
                audioSessionCoordinator = AudioSessionCoordinator(session = audio, config = { AudioSessionConfig(mode = AudioSessionMode.Movie) }),
                scope = CoroutineScope(context = Dispatchers.Unconfined),
            )
            manager.load(source = Catalog.trailer.sources.first())
            player.ready(position = 5000)
            val handler = manager.playbackInterruptionHandler
            for (cause in listOf(InterruptionCause.AudioFocusLoss, InterruptionCause.AppBackgrounded)) {
                handler.onEvent(event = InterruptionEvent.Began(cause = cause))
                handler.onEvent(event = InterruptionEvent.Ended(cause = cause))
            }
            handler.onEvent(event = InterruptionEvent.DuckBegan)
            handler.onEvent(event = InterruptionEvent.DuckEnded)
            manager.release()
            return player.calls
        }
        val calls = observe(config = live)
        assertEquals(expected = observe(config = compiled), actual = calls)
        assertEquals(expected = 2, actual = calls.count { it == "pause" })
        assertEquals(expected = 1, actual = calls.count { it == "play" })
        assertTrue(actual = "volume 0.35" in calls)
    }

    @Test
    fun liveEditsPreserveEngineSourceAndPositionAndReachFutureDemos() = with(receiver = StudioHarness()) {
        owner.load(item = Catalog.ridge)
        val session = active
        val engine = engines.single()
        engine.ready(position = 4000)
        val state = engine.state.value
        val commands = engine.calls.toList()
        val prefs = owner.library.preferences.value
        val settings = prefs.playbackPolicy.copy(base = StudioBase.AutoResuming, duck = DuckPolicy.Ignore)
        owner.preferences(p = prefs.copy(playbackPolicy = settings))
        assertSame(expected = session, actual = active)
        assertSame(expected = engine, actual = active.engine.value)
        assertEquals(expected = commands, actual = engine.calls)
        assertEquals(expected = state, actual = engine.state.value)
        assertSame(expected = session.config, actual = configs.single())
        assertEquals(expected = DuckPolicy.Ignore, actual = configs.single().value.duckPolicy)
        owner.load(item = Catalog.trailer, demo = true, replace = true)
        assertEquals(expected = DuckPolicy.Ignore, actual = active.config.value.duckPolicy)
        assertTrue(actual = active.config.value.videoPolicy!!.entersWhenPlaying(event = AppVisibility.Backgrounded))
        assertSame(expected = active.config, actual = configs.last())
        assertEquals(expected = settings, actual = StudioLibrary(read = storage::get, write = storage::set).preferences.value.playbackPolicy)
        owner.close()
    }
}
