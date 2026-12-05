package studio

import kplayer.interruption.*

/** Enum names also read the original Studio preference values. */
internal enum class StudioBase(
    val config: InterruptionConfig,
    val expression: String,
) {
    StrictManualResume(config = InterruptionConfig.StrictManualResume, expression = "InterruptionConfig.StrictManualResume"),
    AutoResuming(config = InterruptionConfig.AutoPlay, expression = "InterruptionConfig.AutoPlay"),
    MediaPlayerDefault(config = InterruptionConfig.MediaPlayerDefault, expression = "InterruptionConfig.MediaPlayerDefault"),
    VideoLesson(config = InterruptionConfig.VideoLesson, expression = "InterruptionConfig.VideoLesson"),
    Uninterruptible(config = InterruptionConfig.Uninterruptible, expression = "InterruptionConfig.Uninterruptible"),
    PauseAndRestore(
        config = InterruptionConfig(backgroundPolicy = BackgroundPolicy.PauseAndRestore),
        expression = "InterruptionConfig(backgroundPolicy = BackgroundPolicy.PauseAndRestore)",
    ),
    PauseAndStayPaused(
        config = InterruptionConfig(backgroundPolicy = BackgroundPolicy.PauseAndStayPaused),
        expression = "InterruptionConfig(backgroundPolicy = BackgroundPolicy.PauseAndStayPaused)",
    ),
    KeepState(
        config = InterruptionConfig(backgroundPolicy = BackgroundPolicy.KeepState),
        expression = "InterruptionConfig(backgroundPolicy = BackgroundPolicy.KeepState)",
    );
}

internal enum class PolicyEvent(
    val title: String,
    val trigger: String,
    val visibility: AppVisibility? = null,
    val cause: InterruptionCause? = null,
) {
    Background(
        title = "App backgrounded",
        trigger = "Android observes process stop/start. iOS observes app background/foreground. Desktop infers background after all app windows lose activation. Web observes tab visibility.",
        visibility = AppVisibility.Backgrounded,
    ),
    Leave(
        title = "User left app",
        trigger = "Android's Activity user-leave hint can distinguish leaving for Home. iOS and Desktop report generic backgrounding.",
        visibility = AppVisibility.UserLeftApp,
    ),
    Lock(
        title = "Screen locked",
        trigger = "Android checks keyguard state when the process stops. This classifies backgrounding while locked. iOS and Desktop have no separate lock signal.",
        visibility = AppVisibility.ScreenLocked,
    ),
    Focus(
        title = "Audio focus lost",
        trigger = "Android reports focus loss or transient loss, then gain. iOS reports audio-session interruption and its resume hint. Desktop has no focus callbacks.",
        cause = InterruptionCause.AudioFocusLoss,
    ),
    Headphones(
        title = "Headphones disconnected",
        trigger = "Android reports becoming noisy, with no reconnect callback. iOS reports an old output becoming unavailable or a new one appearing. macOS infers disconnect/reconnect between external output and internal speakers. Windows and Linux have no route observer.",
        cause = InterruptionCause.HeadphonesDisconnected,
    ),
    Duck(
        title = "Audio ducking",
        trigger = "Android reports transient focus loss with permission to duck, then restores volume when ducking ends. iOS and Desktop emit no duck events.",
    );

    val symbol get() = visibility?.let { "AppVisibility.${it.name}" } ?: when (cause) {
        InterruptionCause.AudioFocusLoss -> "InterruptionCause.AudioFocusLoss"
        InterruptionCause.HeadphonesDisconnected -> "InterruptionCause.HeadphonesDisconnected"
        InterruptionCause.AppBackgrounded -> "InterruptionCause.AppBackgrounded"
        null -> "InterruptionConfig.duckPolicy"
    }
}

internal data class EventRule(
    val playing: Boolean = false,
    val playback: PlaybackDecision? = null,
    val recovery: ResumePolicy? = null,
    val pip: Boolean = false,
    val fallbackPlayback: PlaybackDecision? = null,
    val fallbackRecovery: ResumePolicy? = null,
) {
    init {
        require(value = pip || fallbackPlayback == null && fallbackRecovery == null)
    }

    fun applyTo(
        builder: VideoEventPolicy,
    ) = with(receiver = builder) {
        this@EventRule.playback?.let { playback(decision = it) }
        this@EventRule.recovery?.let { recovery(decision = it) }
        if (pip) {
            presentation(decision = PresentationDecision.EnterPictureInPicture)
            if (fallbackPlayback != null || fallbackRecovery != null) ifPresentationUnavailable {
                fallbackPlayback?.let { playback(decision = it) }
                fallbackRecovery?.let { recovery(decision = it) }
            }
        }
    }

    fun kotlin(
        event: PolicyEvent,
    ): String = buildString {
        append("on(event = ${event.symbol}")
        if (playing) append(", whenPlaying = true")
        appendLine(") {")
        playback?.let { appendLine("    playback(decision = PlaybackDecision.${it.name})") }
        recovery?.let { appendLine("    recovery(decision = ResumePolicy.${it.name})") }
        if (pip) {
            appendLine("    presentation(decision = PresentationDecision.EnterPictureInPicture)")
            if (fallbackPlayback != null || fallbackRecovery != null) {
                appendLine("    ifPresentationUnavailable {")
                fallbackPlayback?.let { appendLine("        playback(decision = PlaybackDecision.${it.name})") }
                fallbackRecovery?.let { appendLine("        recovery(decision = ResumePolicy.${it.name})") }
                appendLine("    }")
            }
        }
        append("}")
    }

    fun encode() = listOf(playing, playback?.name, recovery?.name, pip, fallbackPlayback?.name, fallbackRecovery?.name)
        .joinToString(separator = "|") { it?.toString().orEmpty() }

    companion object {
        fun decode(
            value: String,
        ): EventRule? = runCatching {
            val fields = value.split('|')
            fun <T : Enum<T>> option(
                index: Int,
                options: List<T>,
            ) = fields[index].takeIf { it.isNotEmpty() }?.let { name -> options.first { it.name == name } }
            EventRule(
                playing = fields[0].toBooleanStrict(),
                playback = option(index = 1, options = PlaybackDecision.entries),
                recovery = option(index = 2, options = ResumePolicy.entries),
                pip = fields[3].toBooleanStrict(),
                fallbackPlayback = option(index = 4, options = PlaybackDecision.entries),
                fallbackRecovery = option(index = 5, options = ResumePolicy.entries),
            )
        }.getOrNull()
    }
}

internal data class StudioPolicy(
    val base: StudioBase = StudioBase.StrictManualResume,
    val rules: Map<PolicyEvent, EventRule> = mapOf(PolicyEvent.Background to EventRule(
        playing = true, playback = PlaybackDecision.Continue, pip = true,
        fallbackPlayback = PlaybackDecision.Pause, fallbackRecovery = ResumePolicy.Never,
    )),
    val duck: DuckPolicy? = null,
) {
    init {
        require(value = rules.all { (event, rule) -> event != PolicyEvent.Duck && (!rule.pip || event.visibility != null) })
    }

    fun withRule(
        event: PolicyEvent,
        rule: EventRule?,
    ) = copy(rules = if (rule == null) rules - event else rules + (event to rule))

    fun config(
        audio: Boolean = false,
    ): InterruptionConfig {
        val preset = base.config
        if (audio) return preset
        val policy = if (rules.isEmpty()) null else videoPlaybackPolicy {
            this@StudioPolicy.rules.forEach { (event, rule) ->
                if (event.visibility != null) on(event = event.visibility, whenPlaying = rule.playing) { rule.applyTo(builder = this) }
                else on(event = requireNotNull(value = event.cause), whenPlaying = rule.playing) { rule.applyTo(builder = this) }
            }
        }
        return preset.copy(videoPolicy = policy, duckPolicy = duck ?: preset.duckPolicy)
    }

    fun kotlin(): String = buildString {
        appendLine("import kplayer.interruption.*")
        appendLine()
        append("val config = ${base.expression}")
        if (rules.isEmpty() && duck == null) return@buildString
        appendLine(".copy(")
        when (duck) {
            null -> Unit
            DuckPolicy.Ignore -> appendLine("    duckPolicy = DuckPolicy.Ignore,")
            is DuckPolicy.LowerVolume -> appendLine("    duckPolicy = DuckPolicy.LowerVolume(level = ${duck.level}f),")
        }
        if (rules.isNotEmpty()) {
            appendLine("    videoPolicy = videoPlaybackPolicy {")
            for (event in PolicyEvent.entries) rules[event]?.let { appendLine(it.kotlin(event = event).prependIndent(indent = "        ")) }
            appendLine("    },")
        }
        append(")")
    }

    fun save(
        write: (String, String) -> Unit,
    ) {
        write("policy", base.name)
        for (event in PolicyEvent.entries) {
            val value = if (event == PolicyEvent.Duck) when (duck) {
                null -> "inherit"
                DuckPolicy.Ignore -> "ignore"
                is DuckPolicy.LowerVolume -> duck.level.toString()
            } else rules[event]?.encode() ?: "inherit"
            write("policy.${event.name}", value)
        }
    }

    companion object {
        fun load(
            read: (String) -> String?,
        ): StudioPolicy {
            val defaults = StudioPolicy()
            val rules = defaults.rules.toMutableMap()
            for (event in PolicyEvent.entries) {
                if (event == PolicyEvent.Duck) continue
                val stored = read("policy.${event.name}") ?: continue
                val rule = EventRule.decode(value = stored)
                if (rule == null || rule.pip && event.visibility == null) rules.remove(key = event)
                else rules[event] = rule
            }
            val storedDuck = read("policy.Duck")
            return StudioPolicy(
                base = read("policy")?.let { name -> StudioBase.entries.find { it.name == name } } ?: defaults.base,
                rules = rules,
                duck = if (storedDuck == "ignore") DuckPolicy.Ignore else storedDuck?.toFloatOrNull()
                    ?.takeIf { it in 0f..1f }?.let { DuckPolicy.LowerVolume(level = it) },
            )
        }
    }
}
