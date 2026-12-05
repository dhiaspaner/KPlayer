package kplayer.core.audio

import kplayer.engine.ObservationInbox

internal fun InterruptionInbox() = ObservationInbox<AudioInterruption>(
    capacity = 64,
    overflowMessage = "Audio interruption queue overflow",
)
