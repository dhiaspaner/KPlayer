package kplayer.core.audio

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/** Native callbacks cannot suspend. Overflow ends the subscription and closes the managed player. */
internal class InterruptionInbox {
    private val channel = Channel<AudioInterruption>(capacity = 64)
    val events = channel.receiveAsFlow()
    fun report(
        event: AudioInterruption,
    ) {
        val sent = channel.trySend(element = event)
        if (sent.isFailure && !sent.isClosed) channel.close(cause = IllegalStateException("Audio interruption queue overflow"))
    }
    fun close() { channel.close() }
}
