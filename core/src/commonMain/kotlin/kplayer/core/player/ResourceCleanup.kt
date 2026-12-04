package kplayer.core.player

/** Runs all owned cleanup steps in order and preserves every failure for diagnostics. */
fun closeResources(
    vararg steps: () -> Unit,
) {
    var failure: Throwable? = null
    for (step in steps) {
        try {
            step()
        } catch (error: Throwable) {
            if (failure == null) failure = error else failure.addSuppressed(exception = error)
        }
    }
    failure?.let { throw it }
}
