package studio

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.MutableStateFlow
import kplayer.core.audio.*
import kplayer.engine.*
import kplayer.interruption.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.test.*
import kotlin.math.roundToInt

/** Independent decision table. Each pair specifies pause on begin and permission to resume on end. */
private data class Decision(
    val pause: Boolean,
    val resume: ResumePolicy = ResumePolicy.Never,
)

private fun baseDecision(
    base: StudioBase,
    event: PolicyEvent,
): Decision {
    val manual = Decision(pause = true)
    val keep = Decision(pause = false)
    val restore = Decision(pause = true, resume = ResumePolicy.WhenSystemAllows)
    return when (base) {
        StudioBase.StrictManualResume -> manual
        StudioBase.Uninterruptible -> keep
        StudioBase.VideoLesson -> restore
        StudioBase.AutoResuming -> when (event) {
            PolicyEvent.Focus -> Decision(pause = true, resume = ResumePolicy.Always)
            PolicyEvent.Headphones -> keep
            else -> restore
        }
        StudioBase.MediaPlayerDefault, StudioBase.KeepState, StudioBase.PauseAndRestore, StudioBase.PauseAndStayPaused -> when (event) {
            PolicyEvent.Focus -> restore
            PolicyEvent.Headphones -> manual
            else -> when (base) {
                StudioBase.PauseAndRestore -> restore
                StudioBase.PauseAndStayPaused -> manual
                else -> keep
            }
        }
    }
}

internal data class PolicyCase(
    val base: StudioBase,
    val event: PolicyEvent,
    val rule: EventRule? = null,
    val duck: DuckPolicy? = null,
) {
    override fun toString(): String {
        val choice = if (event == PolicyEvent.Duck) when (duck) {
            is DuckPolicy.LowerVolume -> "volume-${(duck.level * 100).roundToInt()}"
            DuckPolicy.Ignore -> "ignore"
            null -> "inherit"
        } else rule?.let {
            listOf(if (it.playing) "playing" else "any", it.playback, it.recovery, if (it.pip) "pip" else "keep",
                it.fallbackPlayback, it.fallbackRecovery).joinToString("-") { value -> value?.toString() ?: "base" }
        } ?: "inherit"
        return "matrix.${base.name}.${event.name}.$choice"
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(Parameterized::class)
internal class PolicyMatrixTest(
    private val case: PolicyCase,
) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun cases(): List<PolicyCase> = buildList {
            val actions = buildList {
                for (playback in listOf(null) + PlaybackDecision.entries) {
                    for (recovery in listOf(null) + ResumePolicy.entries) {
                        if (playback != PlaybackDecision.Continue || recovery == null) add(playback to recovery)
                    }
                }
            }
            for (base in StudioBase.entries) for (event in PolicyEvent.entries) {
                add(PolicyCase(base = base, event = event))
                if (event == PolicyEvent.Duck) {
                    add(PolicyCase(base = base, event = event, duck = DuckPolicy.Ignore))
                    for (pct in 0..100) add(PolicyCase(base = base, event = event, duck = DuckPolicy.LowerVolume(level = pct / 100f)))
                } else for (playing in listOf(false, true)) for ((playback, recovery) in actions) {
                    val rule = EventRule(playing = playing, playback = playback, recovery = recovery)
                    add(PolicyCase(base = base, event = event, rule = rule))
                    if (event.visibility != null) for ((fallback, resume) in actions) {
                        add(PolicyCase(base = base, event = event, rule = rule.copy(pip = true, fallbackPlayback = fallback, fallbackRecovery = resume)))
                    }
                }
            }
        }
    }

    @Test fun roundTripPreviewAndSession() = runTest {
        val empty = StudioPolicy(base = case.base, rules = emptyMap())
        val settings = empty.withRule(event = case.event, rule = case.rule).copy(duck = case.duck)
        val saved = mutableMapOf<String, String>()
        settings.save(write = saved::set)
        assertEquals(expected = settings, actual = StudioPolicy.load(read = saved::get))
        assertEquals(expected = empty, actual = settings.withRule(event = case.event, rule = null).copy(duck = null))
        val code = settings.kotlin()
        val rule = case.rule
        val lines = code.lines().map { it.trim() }
        val decisions = lines.filter { it.startsWith("playback(") || it.startsWith("recovery(") }
        val expectedLines = buildList {
            rule?.playback?.let { add("playback(decision = PlaybackDecision.$it)") }
            rule?.recovery?.let { add("recovery(decision = ResumePolicy.$it)") }
            rule?.fallbackPlayback?.let { add("playback(decision = PlaybackDecision.$it)") }
            rule?.fallbackRecovery?.let { add("recovery(decision = ResumePolicy.$it)") }
        }
        assertEquals(expected = expectedLines, actual = decisions)
        assertEquals(expected = rule != null, actual = "on(event = ${case.event.symbol}" in code)
        assertEquals(expected = rule?.playing == true, actual = "whenPlaying = true" in code)
        assertEquals(expected = rule?.pip == true, actual = "presentation(decision = PresentationDecision.EnterPictureInPicture)" in lines)
        val duckLine = when (val duck = case.duck) {
            DuckPolicy.Ignore -> "duckPolicy = DuckPolicy.Ignore,"
            is DuckPolicy.LowerVolume -> "duckPolicy = DuckPolicy.LowerVolume(level = ${duck.level}f),"
            null -> null
        }
        assertEquals(expected = duckLine, actual = lines.singleOrNull { it.startsWith(prefix = "duckPolicy =") })
        assertEquals(
            expected = rule?.fallbackPlayback != null || rule?.fallbackRecovery != null,
            actual = "ifPresentationUnavailable {" in lines,
        )
        val config = settings.config()
        val traces = mutableListOf<String>()
        for (available in if (rule?.pip == true) listOf(true, false) else listOf(false)) {
            for (allows in if (case.event == PolicyEvent.Duck) listOf(true) else listOf(false, true)) {
                val expected = expected(available = available, allows = allows)
                val actual = observe(config = config, available = available, allows = allows)
                traces += "host=$available systemResume=$allows expected=$expected observed=$actual"
                assertEquals(expected = expected, actual = actual, message = "$case: Playing → ${case.event.symbol} began → ended\n${traces.joinToString("\n")}")
            }
        }
        println("POLICY_CASE\t$case\t${traces.joinToString("; ")}")
    }

    private fun expected(
        available: Boolean,
        allows: Boolean,
    ): List<String> = buildList {
        val rule = case.rule
        if (case.event == PolicyEvent.Duck) {
            val policy = case.duck ?: if (case.base == StudioBase.Uninterruptible) DuckPolicy.Ignore else DuckPolicy.LowerVolume()
            if (policy is DuckPolicy.LowerVolume) { add("volume ${policy.level}"); add("volume 1.0") }
            return@buildList
        }
        val base = baseDecision(base = case.base, event = case.event)
        val pauses = if (rule?.pip == true) rule.playback == PlaybackDecision.Pause
            else rule?.playback?.let { it == PlaybackDecision.Pause } ?: base.pause
        var recovery = (rule?.recovery ?: base.resume).takeIf { pauses }
        if (pauses) add("pause")
        if (rule?.pip == true) {
            if (available) add("enter")
            else if (rule.fallbackPlayback?.let { it == PlaybackDecision.Pause } ?: base.pause) {
                if (!pauses) add("pause")
                val fallback = rule.fallbackRecovery ?: base.resume
                recovery = recovery?.let { maxOf(it, fallback) } ?: fallback
            }
        }
        if (recovery == ResumePolicy.Always || recovery == ResumePolicy.WhenSystemAllows && allows) add("play")
    }

    private fun TestScope.observe(
        config: InterruptionConfig,
        available: Boolean,
        allows: Boolean,
    ): List<String> {
        val player = TestPlayer()
        val audio = createAudioSession()
        val manager = KMediaManager(
            player = player,
            playbackInterruptionHandler = DefaultPlaybackInterruptionHandler(config = MutableStateFlow(value = config), player = player, audioSession = audio),
            observers = emptyList(),
            audioSessionCoordinator = AudioSessionCoordinator(session = audio, config = { AudioSessionConfig(mode = AudioSessionMode.Movie) }),
            scope = backgroundScope,
        )
        try {
            manager.load(source = Catalog.trailer.sources.first())
            runCurrent()
            player.ready(position = 4200)
            player.calls.clear()
            val host = manager.pictureInPicture.bind(
                capabilities = PictureInPictureState(kind = PictureInPictureKind.System, available = available, canEnter = available),
                transition = { player.calls += "enter"; true },
            )
            val handler = manager.playbackInterruptionHandler
            if (case.event == PolicyEvent.Duck) {
                repeat(2) { handler.onEvent(event = InterruptionEvent.DuckBegan) }
                repeat(2) { handler.onEvent(event = InterruptionEvent.DuckEnded) }
            } else {
                val cause = case.event.cause ?: InterruptionCause.AppBackgrounded
                handler.onEvent(event = InterruptionEvent.Began(cause = cause, visibility = case.event.visibility ?: AppVisibility.Backgrounded))
                runCurrent()
                if ("enter" in player.calls) host.report(presentation = VideoPresentation.Active)
                handler.onEvent(event = InterruptionEvent.Ended(cause = cause, systemAllowsResume = allows))
            }
            runCurrent()
            return player.calls.toList()
        } finally {
            manager.release()
            runCurrent()
        }
    }
}
