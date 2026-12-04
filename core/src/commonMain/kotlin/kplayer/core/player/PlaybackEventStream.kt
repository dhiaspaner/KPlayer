package kplayer.core.player

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.update
import kplayer.core.event.PlaybackEvent

/** FIFO per subscriber, zero replay. A stalled subscriber can resubscribe after reading state. */
@OptIn(kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi::class)
class PlaybackEventStream : SharedFlow<PlaybackEvent> {
    private val subscribers = MutableStateFlow(value = emptySet<Channel<PlaybackEvent>>())
    override val replayCache: List<PlaybackEvent> get() = emptyList()

    fun publish(
        event: PlaybackEvent,
    ) {
        for (subscriber in subscribers.value) {
            if (subscriber.trySend(element = event).isFailure) {
                subscriber.close(cause = PlaybackEventOverflowException())
            }
        }
    }

    override suspend fun collect(
        collector: FlowCollector<PlaybackEvent>,
    ): Nothing {
        val subscriber = Channel<PlaybackEvent>(capacity = 1024)
        subscribers.update { it + subscriber }
        try {
            while (true) collector.emit(value = subscriber.receive())
        } finally {
            subscribers.update { it - subscriber }
            subscriber.cancel()
        }
    }
}

class PlaybackEventOverflowException : IllegalStateException("Playback event consumer fell behind")
