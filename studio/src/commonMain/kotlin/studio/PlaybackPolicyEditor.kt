package studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import designsystem.components.*
import designsystem.theme.StudioTheme
import kplayer.interruption.*
import kotlin.math.roundToInt

private val playbackLabels = mapOf(
    null to "Inherit", PlaybackDecision.Continue to "Continue", PlaybackDecision.Pause to "Pause",
)
private val recoveryLabels = mapOf(
    null to "Inherit", ResumePolicy.Never to "Require explicit Play",
    ResumePolicy.WhenSystemAllows to "Resume if system allows", ResumePolicy.Always to "Resume when clear",
)

private fun EventRule.summary(): String = buildList {
    add(if (playing) "While playing" else "Any playback state")
    add("Playback · ${playbackLabels[playback]}")
    if (playback != PlaybackDecision.Continue) add("Recovery · ${recoveryLabels[recovery]}")
    if (pip) {
        add("Enter PiP")
        add("Fallback · ${playbackLabels[fallbackPlayback]}")
        if (fallbackPlayback != PlaybackDecision.Continue) add("Fallback recovery · ${recoveryLabels[fallbackRecovery]}")
    }
}.joinToString(separator = "   ·   ")

private fun StudioPolicy.summary(
    event: PolicyEvent,
): String {
    val preset = base.config
    if (event == PolicyEvent.Duck) {
        val effective = duck ?: preset.duckPolicy
        val action = when (effective) {
            DuckPolicy.Ignore -> "Keep volume"
            is DuckPolicy.LowerVolume -> "Lower volume to ${(effective.level * 100).roundToInt()}%"
        }
        return if (duck == null) "Inherited from $base · $action" else action
    }
    rules[event]?.let { rule ->
        val presentation = if (event.visibility != null && !rule.pip) "   ·   Keep current presentation" else ""
        return rule.summary() + presentation
    }
    if (event == PolicyEvent.Leave || event == PolicyEvent.Lock) {
        return "Uses App backgrounded · ${summary(event = PolicyEvent.Background)}"
    }
    val effective = when (event) {
        PolicyEvent.Focus -> preset.audioFocusPolicy
        PolicyEvent.Headphones -> preset.headphonesPolicy
        else -> preset.backgroundPolicy
    }
    return "Inherited from $base · $effective"
}

@Composable
internal fun PlaybackPolicyEditor(
    policy: StudioPolicy,
    change: (StudioPolicy) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var expanded by rememberSaveable { mutableStateOf<PolicyEvent?>(value = null) }
    Title(text = "Playback policy")
    Muted(text = "Changes apply to the current video and future videos. Playing includes a pending Play while buffering. Overlapping interruptions use the strictest recovery choice.")
    Meta(text = "Base interruption policy")
    Choices(labels = StudioBase.entries.map { it.name }, current = policy.base.name, choose = { change(policy.copy(base = StudioBase.valueOf(value = it))) })
    if (policy.base.config.audioFocusPolicy == AudioFocusPolicy.Ignore) {
        Muted(text = "This base mixes audio. Android does not request focus, so focus and ducking rules need a focus-requesting base to receive callbacks.")
    }
    for (event in PolicyEvent.entries) {
        Column(verticalArrangement = Arrangement.spacedBy(space = 6.dp)) {
            StudioDivider()
            Title(text = event.title)
            Meta(text = if (event == PolicyEvent.Background) "${event.symbol} / InterruptionCause.AppBackgrounded" else event.symbol)
            Muted(text = event.trigger)
            StudioText(text = policy.summary(event = event))
            if (expanded != event || event != PolicyEvent.Duck && event !in policy.rules) {
                Muted(text = when {
                    event == PolicyEvent.Duck -> "Choose inherited volume, keep volume, or lower to a target level."
                    event.visibility == null -> "Choose continue or pause, for any state or while playing. Recovery can require Play, follow the system hint, or resume when clear."
                    else -> "Choose continue or pause, for any state or while playing. Keep the presentation or enter PiP with separate playback and recovery on failure."
                })
            }
            Action(label = if (expanded == event) "Close ${event.title}" else "Edit ${event.title}", onClick = {
                expanded = if (expanded == event) null else event
            })
            if (expanded == event) {
                if (event == PolicyEvent.Duck) DuckEditor(policy = policy, change = change)
                else RuleEditor(event = event, rule = policy.rules[event], change = { change(policy.withRule(event = event, rule = it)) })
            }
        }
    }
    StudioDivider()
    Title(text = "Kotlin configuration")
    val code = remember(key1 = policy) { policy.kotlin() }
    Action(label = "Copy Kotlin", onClick = { clipboard.setText(annotatedString = AnnotatedString(text = code)) })
    SelectionContainer { StudioText(text = code, style = StudioTextDefaults.monoStyle()) }
}

@Composable
private fun RuleEditor(
    event: PolicyEvent,
    rule: EventRule?,
    change: (EventRule?) -> Unit,
) {
    Choices(labels = listOf("Use inherited rule", "Override this event"),
        current = if (rule == null) "Use inherited rule" else "Override this event",
        choose = { change(if (it == "Use inherited rule") null else rule ?: EventRule()) })
    if (event == PolicyEvent.Leave || event == PolicyEvent.Lock) {
        Muted(text = "An override replaces the App backgrounded rule. Inherited fields inside the override use the base interruption policy.")
    }
    if (rule == null) return
    Meta(text = "Apply when")
    Choices(labels = listOf("Any playback state", "Playing"), current = if (rule.playing) "Playing" else "Any playback state",
        choose = { change(rule.copy(playing = it == "Playing")) })
    DecisionField(title = "Playback", options = playbackLabels, value = rule.playback, select = { decision ->
        change(rule.copy(playback = decision, recovery = rule.recovery.takeUnless { decision == PlaybackDecision.Continue }))
    })
    if (rule.playback != PlaybackDecision.Continue) DecisionField(title = "Recovery", options = recoveryLabels, value = rule.recovery, select = { change(rule.copy(recovery = it)) })
    if (event.visibility == null) return
    Meta(text = "Presentation")
    Choices(labels = listOf("Keep current", "Enter PiP"), current = if (rule.pip) "Enter PiP" else "Keep current",
        choose = { change(if (it == "Enter PiP") rule.copy(pip = true) else rule.copy(pip = false, fallbackPlayback = null, fallbackRecovery = null)) })
    if (rule.pip) {
        Column(modifier = Modifier.padding(start = StudioTheme.spacing.md), verticalArrangement = Arrangement.spacedBy(space = 4.dp)) {
            Meta(text = "If PiP is unavailable")
            DecisionField(title = "Fallback playback", options = playbackLabels, value = rule.fallbackPlayback, select = { decision ->
                change(rule.copy(fallbackPlayback = decision, fallbackRecovery = rule.fallbackRecovery.takeUnless { decision == PlaybackDecision.Continue }))
            })
            if (rule.fallbackPlayback != PlaybackDecision.Continue) DecisionField(title = "Fallback recovery", options = recoveryLabels, value = rule.fallbackRecovery, select = { change(rule.copy(fallbackRecovery = it)) })
        }
    }
}

@Composable
private fun <T> DecisionField(
    title: String,
    options: Map<T, String>,
    value: T,
    select: (T) -> Unit,
) {
    Meta(text = title)
    Choices(labels = options.values.toList(), current = options.getValue(key = value),
        choose = { label -> select(options.entries.first { it.value == label }.key) })
}

@Composable
private fun DuckEditor(
    policy: StudioPolicy,
    change: (StudioPolicy) -> Unit,
) {
    val current = when (policy.duck) {
        null -> "Use inherited rule"
        DuckPolicy.Ignore -> "Keep volume"
        is DuckPolicy.LowerVolume -> "Lower volume"
    }
    Choices(labels = listOf("Use inherited rule", "Keep volume", "Lower volume"), current = current, choose = {
        val duck = when (it) {
            "Keep volume" -> DuckPolicy.Ignore
            "Lower volume" -> policy.duck as? DuckPolicy.LowerVolume ?: DuckPolicy.LowerVolume()
            else -> null
        }
        change(policy.copy(duck = duck))
    })
    val duck = policy.duck as? DuckPolicy.LowerVolume ?: return
    StudioSeekBar(value = duck.level, description = "Ducked volume", onValueChange = {
        change(policy.copy(duck = DuckPolicy.LowerVolume(level = (it * 100).roundToInt() / 100f)))
    })
}
