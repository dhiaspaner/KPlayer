package studio.examples

import kplayer.interruption.*

val config = InterruptionConfig.StrictManualResume.copy(
    duckPolicy = DuckPolicy.LowerVolume(level = 0.35f),
    videoPolicy = videoPlaybackPolicy {
        on(event = AppVisibility.Backgrounded, whenPlaying = true) {
            playback(decision = PlaybackDecision.Continue)
            presentation(decision = PresentationDecision.EnterPictureInPicture)
            ifPresentationUnavailable {
                playback(decision = PlaybackDecision.Pause)
                recovery(decision = ResumePolicy.Never)
            }
        }
        on(event = AppVisibility.ScreenLocked) {
        }
        on(event = InterruptionCause.AudioFocusLoss) {
            playback(decision = PlaybackDecision.Pause)
            recovery(decision = ResumePolicy.WhenSystemAllows)
        }
    },
)
