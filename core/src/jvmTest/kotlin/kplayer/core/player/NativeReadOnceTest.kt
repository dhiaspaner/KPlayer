package kplayer.core.player

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NativeReadOnceTest {
    @Test
    fun teardownJoinsAnAdmittedNativeReadAndRejectsLaterCallbacks() {
        val gate = NativeReadOnce()
        val threads = Executors.newFixedThreadPool(2)
        val reading = CountDownLatch(1)
        val closing = CountDownLatch(1)
        val finishRead = CountDownLatch(1)
        try {
            val value = threads.submit<Int?> {
                gate.read {
                    reading.countDown()
                    check(value = finishRead.await(5, TimeUnit.SECONDS))
                    42
                }
            }
            assertTrue(actual = reading.await(5, TimeUnit.SECONDS))
            val closed = threads.submit {
                closing.countDown()
                gate.close()
            }
            assertTrue(actual = closing.await(5, TimeUnit.SECONDS))
            assertFalse(actual = closed.isDone)
            finishRead.countDown()
            assertEquals(expected = 42, actual = value.get(5, TimeUnit.SECONDS))
            closed.get(5, TimeUnit.SECONDS)
            assertNull(actual = gate.read { error(message = "read after release") })
            gate.close()
        } finally {
            finishRead.countDown()
            threads.shutdownNow()
        }
    }
}
