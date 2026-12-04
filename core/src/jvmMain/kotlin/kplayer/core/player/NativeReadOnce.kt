package kplayer.core.player

import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

/** A native bus callback may read metadata once. Teardown waits for an admitted read. */
class NativeReadOnce {
    private val claimed = AtomicBoolean()
    private val finished = CompletableFuture<Unit>()

    fun <T> read(
        block: () -> T,
    ): T? {
        if (!claimed.compareAndSet(false, true)) return null
        try {
            return block()
        } finally {
            finished.complete(Unit)
        }
    }

    fun close() {
        if (claimed.compareAndSet(false, true)) finished.complete(Unit)
        else finished.join()
    }
}
