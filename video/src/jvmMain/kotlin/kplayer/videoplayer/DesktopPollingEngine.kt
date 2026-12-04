package kplayer.videoplayer

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledThreadPoolExecutor
import kplayer.core.player.MediaEngine
import kplayer.core.state.MediaSource
import kplayer.videoplayer.frame.VideoFrameSource

/** Polls, frame transfers, transport and native destruction share one OS thread. */
internal open class DesktopPollingEngine<T>(
    name: String,
    create: (ScheduledExecutorService) -> T,
) : MediaEngine, VideoFrameSource where T : MediaEngine, T : VideoFrameSource {
    @Volatile private var thread: Thread? = null
    private var closed = false // worker-owned
    private val worker = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, name).apply { isDaemon = true }.also { thread = it }
    }.apply {
        removeOnCancelPolicy = true
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
    }
    protected val native = create(worker)
    override val events = native.events
    override val frameOutputFailure get() = native.frameOutputFailure
    override fun latestFrame() = native.latestFrame()

    protected fun <R> call(
        operation: () -> R,
    ): R {
        if (Thread.currentThread() === thread) return operation()
        try {
            return worker.submit(Callable(function = operation)).get()
        } catch (failure: ExecutionException) {
            throw failure.cause ?: failure
        }
    }

    override fun setSource(
        source: MediaSource,
        generation: Long,
    ) = call { native.setSource(source = source, generation = generation) }
    override fun prepare() = call(operation = native::prepare)
    override fun play() = call(operation = native::play)
    override fun pause() = call(operation = native::pause)
    override fun seekTo(
        positionMs: Long,
    ) = call { native.seekTo(positionMs = positionMs) }
    override fun currentPositionMs() = call(operation = native::currentPositionMs)
    override fun setSpeed(
        speed: Float,
    ) = call { native.setSpeed(speed = speed) }
    override fun setVolume(
        volume: Float,
    ) = call { native.setVolume(volume = volume) }

    override fun setFrameOutputEnabled(
        enabled: Boolean,
    ) {
        try {
            call { if (!closed) native.setFrameOutputEnabled(enabled = enabled) }
        } catch (_: RejectedExecutionException) {
            // A rendering surface may detach after the player.
        }
    }

    override fun release() {
        try {
            call {
                closed = true
                native.release()
            }
        } finally {
            worker.shutdown()
        }
    }
}
