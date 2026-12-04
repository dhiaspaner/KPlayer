package kplayer.core.player

/** Rendering-thread confined. Native owners detach every live view before releasing their engine. */
class SurfaceAttachments {
    private var closed = false
    private val handles = mutableSetOf<() -> Unit>()

    fun attach(
        connect: () -> Unit,
        disconnect: () -> Unit,
    ): () -> Unit {
        if (closed) return {}
        handles += disconnect
        try {
            connect()
        } catch (failure: Throwable) {
            handles.remove(element = disconnect)
            disconnect()
            throw failure
        }
        return { if (handles.remove(element = disconnect)) disconnect() }
    }

    fun close() {
        closed = true
        val pending = handles.toList()
        handles.clear()
        closeResources(*pending.toTypedArray())
    }
}
