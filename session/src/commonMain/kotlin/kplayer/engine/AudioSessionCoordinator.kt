package kplayer.engine

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kplayer.core.audio.AudioInterruption
import kplayer.core.audio.AudioSession
import kplayer.core.player.closeResources
import kplayer.core.audio.AudioSessionConfig

class AudioSessionCoordinator(
    private val session: AudioSession,
    private val config: () -> AudioSessionConfig,
) {
    constructor(
        session: AudioSession,
        config: StateFlow<AudioSessionConfig>,
    ) : this(session = session, config = { config.value })

    val interruptions: Flow<AudioInterruption> = session.interruptions
    val allowsManualReacquisition get() = session.allowsManualReacquisition
    fun acquire(): Boolean = session.acquire(config = config())

    fun close() {
        closeResources(::release, session::dispose)
    }

    fun release() = session.release()
}
