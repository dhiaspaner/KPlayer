package kplayer.engine

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/** Native callbacks cannot suspend. Overflow ends the subscription and closes the managed player. */
internal class ObservationInbox<T>(
    capacity: Int,
    private val overflowMessage: String,
) {
    private val channel = Channel<T>(capacity = capacity)
    val events = channel.receiveAsFlow()
    fun report(
        event: T,
    ) {
        val sent = channel.trySend(element = event)
        if (sent.isFailure && !sent.isClosed) channel.close(cause = IllegalStateException(overflowMessage))
    }
    fun close() { channel.close() }
}
