package kplayer.core.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kplayer.core.event.PlaybackEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PlaybackEventStreamTest {
    @Test
    fun slowSubscriberReceivesAcceptedPrefixAndExplicitOverflow() = runTest {
        val stream = PlaybackEventStream()
        val unblock = CompletableDeferred<Unit>()
        val received = mutableListOf<Long>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            assertFailsWith<PlaybackEventOverflowException> {
                stream.collect {
                    unblock.await()
                    received += (it as PlaybackEvent.Ready).durationMs
                }
            }
        }
        repeat(times = 2048) { stream.publish(event = PlaybackEvent.Ready(durationMs = it.toLong())) }
        unblock.complete(value = Unit)
        collector.join()
        assertEquals(expected = (0L..received.last()).toList(), actual = received)
        kotlin.test.assertTrue(actual = received.size in 1024..1025)
    }
}
