package kplayer.interruption

enum class AppVisibility { Backgrounded, UserLeftApp, ScreenLocked }

enum class PlaybackDecision { Continue, Pause }
enum class PresentationDecision { KeepCurrent, EnterPictureInPicture }

class VideoEventPolicy internal constructor(
    internal val whenPlaying: Boolean = false,
) {
    internal var playback: PlaybackDecision? = null
    internal var presentation = PresentationDecision.KeepCurrent
    internal var recovery: ResumePolicy? = null
    internal var unavailable: VideoEventPolicy? = null

    fun playback(
        decision: PlaybackDecision,
    ) { playback = decision }

    fun presentation(
        decision: PresentationDecision,
    ) { presentation = decision }

    fun recovery(
        decision: ResumePolicy,
    ) { recovery = decision }

    fun ifPresentationUnavailable(
        configure: VideoEventPolicy.() -> Unit,
    ) { unavailable = VideoEventPolicy().apply(block = configure) }

    internal fun resolve(
        base: InterruptionResponse,
    ) = InterruptionResponse(
        pausesPlayback = playback?.let { it == PlaybackDecision.Pause } ?: base.pausesPlayback,
        resume = recovery ?: base.resume,
    )
}

class VideoPlaybackPolicy internal constructor() {
    internal val rules = mutableMapOf<InterruptionCause, VideoEventPolicy>()

    private val visibility = mutableMapOf<AppVisibility, VideoEventPolicy>()

    internal fun ruleFor(
        event: AppVisibility,
    ): VideoEventPolicy? = visibility[event] ?: rules[InterruptionCause.AppBackgrounded]

    fun entersWhenPlaying(
        event: AppVisibility,
    ): Boolean = ruleFor(event = event)?.presentation == PresentationDecision.EnterPictureInPicture

    fun on(
        event: AppVisibility,
        whenPlaying: Boolean = false,
        configure: VideoEventPolicy.() -> Unit,
    ) {
        val rule = VideoEventPolicy(whenPlaying = whenPlaying).apply(block = configure)
        if (event == AppVisibility.Backgrounded) rules[InterruptionCause.AppBackgrounded] = rule
        else visibility[event] = rule
    }

    /** Background presentation is eligible only with active playback intent. */
    fun on(
        event: InterruptionCause,
        whenPlaying: Boolean = false,
        configure: VideoEventPolicy.() -> Unit,
    ) {
        val rule = VideoEventPolicy(whenPlaying = whenPlaying).apply(block = configure)
        require(event == InterruptionCause.AppBackgrounded || rule.presentation == PresentationDecision.KeepCurrent)
        rules[event] = rule
    }
}

fun videoPlaybackPolicy(
    configure: VideoPlaybackPolicy.() -> Unit,
): VideoPlaybackPolicy = VideoPlaybackPolicy().apply(block = configure)
