import platform.AVFoundation.currentItem
import platform.AVFoundation.rate
import kotlinx.cinterop.BetaInteropApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.memScoped
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSOrderedAscending
import platform.Foundation.NSRunLoop
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.compare
import platform.Foundation.create
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate
import platform.Foundation.writeToURL
import kplayer.sampleVideoBase64
import kplayer.IosVideoPlayer
import kplayer.core.event.PlaybackEvent
import kplayer.core.state.PlaybackStatus
import kplayer.core.state.MediaSource
import kotlin.test.BeforeTest


/**
 * Real-coupling tests for IosVideoPlayer.
 *
 * Unlike a fake-PlayerEngine wiring test, these run against an *actual*
 * AVPlayer with no substitutions — they exist to verify that real KVO and
 * notification delivery from AVFoundation drives the shared state machine
 * the way the production code assumes it does: correct key paths, correct
 * CMTime -> ms conversion, and correct event ordering under real async
 * timing (which a hand-scripted fake can never expose, since the fake's
 * callback order is whatever the test author assumes it to be).
 *
 * Keep this suite small and slow-but-reliable. Branch coverage of the
 * observer *logic itself* belongs in a separate fake-engine wiring test —
 * this file is specifically for proving the real plumbing works.
 *
 * Run on a booted simulator with ./gradlew :video:iosSimulatorArm64Test.
 */
@OptIn(ExperimentalForeignApi::class)
class IosVideoPlayerCouplingTest {

    private lateinit var sampleFile: String

    private lateinit var testLoaderDelegate: TestVideoBytesLoader

    @BeforeTest
    fun setup() {
        testLoaderDelegate = TestVideoBytesLoader(videoBytes = kotlin.io.encoding.Base64.decode(source = sampleVideoBase64))
        sampleFile = "mockfile://fixture/video_test.mp4"
    }

    @Test
    fun seekingPreservesNativeRateAndPause() {
        val player = IosVideoPlayer()
        var settled = 0
        val observer = CoroutineScope(context = Dispatchers.Main.immediate).launch {
            player.events.collect { if (it == PlaybackEvent.SeekSettled) settled++ }
        }
        try {
            player.testResourceLoaderDelegate = testLoaderDelegate
            player.load(source = MediaSource.Url(value = sampleFile))
            assertTrue(actual = awaitUntil(timeoutSeconds = 5.0) { player.state.value.status == PlaybackStatus.Playing })
            player.setPlaybackSpeed(speed = 0.75f)
            assertTrue(actual = awaitUntil(timeoutSeconds = 2.0) { player.avPlayer.rate == 0.75f })
            player.seekTo(positionMs = 300)
            assertTrue(actual = awaitUntil(timeoutSeconds = 2.0) { settled == 1 })
            assertEquals(expected = 0.75f, actual = player.avPlayer.rate)
            player.pause()
            assertTrue(actual = awaitUntil(timeoutSeconds = 2.0) { player.state.value.status == PlaybackStatus.Paused })
            player.seekTo(positionMs = 600)
            assertTrue(actual = awaitUntil(timeoutSeconds = 2.0) { settled == 2 })
            assertEquals(expected = 0f, actual = player.avPlayer.rate)
            player.play()
            assertTrue(actual = awaitUntil(timeoutSeconds = 2.0) { player.avPlayer.rate == 0.75f })
        } finally {
            observer.cancel()
            releaseAndAwait(player = player)
        }
    }

    @Test
    fun replacingAnItemWithTheSameURLPreservesPauseIntent() {
        val player = IosVideoPlayer()
        try {
            player.testResourceLoaderDelegate = testLoaderDelegate
            player.load(source = MediaSource.FilePath(path = sampleFile))
            player.pause()
            player.load(source = MediaSource.FilePath(path = sampleFile))
            assertTrue(actual = awaitUntil(timeoutSeconds = 5.0) { player.state.value.durationMs in EXPECTED_DURATION_MS_RANGE })
            assertEquals(expected = 2L, actual = player.state.value.details.generation)
            assertEquals(expected = false, actual = player.state.value.playWhenReady)
            assertEquals(expected = 0f, actual = player.avPlayer.rate)
        } finally {
            releaseAndAwait(player = player)
        }
    }

    @Test
    fun `loading a real local file reaches Playing with correct duration`() {
        val player = IosVideoPlayer()
        try {
            // Assign the test delegate you built in @BeforeTest straight to the player property
            player.testResourceLoaderDelegate = testLoaderDelegate

            // Exercise the resource loader as well as the file-backed cases.
            player.load(source = MediaSource.Url(value = sampleFile))

            val reached = awaitUntil(timeoutSeconds = 5.0) {
                player.state.value.status == PlaybackStatus.Playing ||
                        player.state.value.status == PlaybackStatus.Error
            }


            assertTrue(actual = reached, message = "Player never left Buffering: ${player.state.value}")
            assertEquals(expected = PlaybackStatus.Playing, actual = player.state.value.status)
            assertTrue(
                actual = player.state.value.durationMs in EXPECTED_DURATION_MS_RANGE,
                message = "Unexpected durationMs: ${player.state.value.durationMs}"
            )
        } finally {
            releaseAndAwait(player = player)
        }
    }

    @Test
    fun `loading a nonexistent file reaches Error`() {
        val player = IosVideoPlayer()
        try {
            player.load(source = MediaSource.Url(value = "/nonexistent/file.mp4"))

            val reached = awaitUntil(timeoutSeconds = 5.0) {
                player.state.value.status == PlaybackStatus.Error
            }
            assertTrue(actual = reached, message = "Expected Error status, got: ${player.state.value.status}")
        } finally {
            releaseAndAwait(player = player)
        }
    }

    @Test
    fun `stop does not leak a transient Paused state from a queued activity observation`() {
        val player = IosVideoPlayer()
        player.testResourceLoaderDelegate = testLoaderDelegate
        val statusHistory = mutableListOf<PlaybackStatus>()
        val collectorJob: Job = CoroutineScope(context = Dispatchers.Main).launch {
            player.state.collect { statusHistory.add(element = it.status) }
        }

        try {
            player.load(source = MediaSource.FilePath(path = sampleFile))
            assertTrue(
                actual = awaitUntil(timeoutSeconds = 5.0) { player.state.value.status == PlaybackStatus.Playing },
                message = "Never reached Playing: $statusHistory"
            )

            player.stop()
            assertTrue(
                actual = awaitUntil(timeoutSeconds = 2.0) { player.state.value.status == PlaybackStatus.Stopped },
                message = "Never reached Stopped: $statusHistory"
            )

            // The real bug this guards against: player.pause() inside stop()
            // can fire the "rate" KVO synchronously, BEFORE onEvent(StopRequested)
            // runs — at that instant state.value.status is still Playing, so the
            // "ignore spurious pause after stop" guard does nothing, and a
            // transient Paused leaks into the stream before Stopped settles.
            assertEquals(
                expected = false,
                actual = statusHistory.contains(element = PlaybackStatus.Paused),
                message = "stop() leaked a transient Paused state before settling to Stopped: $statusHistory"
            )
            assertEquals(expected = 0L, actual = player.state.value.positionMs)
        } finally {
            collectorJob.cancel()
            releaseAndAwait(player = player)
        }
    }

    @Test
    fun `playback reaching the end fires PlaybackCompleted`() {
        val player = IosVideoPlayer()
        player.testResourceLoaderDelegate = testLoaderDelegate
        try {
            player.load(source = MediaSource.FilePath(path = sampleFile))
            assertTrue(
                actual = awaitUntil(timeoutSeconds = 5.0) { player.state.value.status == PlaybackStatus.Playing },
                message = "Never reached Playing before end-of-playback check"
            )

            val reached = awaitUntil(timeoutSeconds = SAMPLE_VIDEO_DURATION_SECONDS + 5.0) {
                player.state.value.status == PlaybackStatus.Completed
            }
            assertTrue(actual = reached, message = "Never reached Completed: ${player.state.value.status}")
        } finally {
            releaseAndAwait(player = player)
        }
    }

    @Test
    fun `pause after play reaches Paused via timeControlStatus`() {
        val player = IosVideoPlayer()
        player.testResourceLoaderDelegate = testLoaderDelegate
        try {
            player.load(source = MediaSource.FilePath(path = sampleFile))
            assertTrue(actual = awaitUntil(timeoutSeconds = 5.0) { player.state.value.status == PlaybackStatus.Playing })

            player.pause()
            assertTrue(
                actual = awaitUntil(timeoutSeconds = 2.0) { player.state.value.status == PlaybackStatus.Paused },
                message = "Never reached Paused after pause(): ${player.state.value.status}"
            )
        } finally {
            releaseAndAwait(player = player)
        }
    }

    // ── Test harness helpers ───────────────────────────────────────────────

    private fun awaitUntil(
        timeoutSeconds: Double,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = NSDate.dateWithTimeIntervalSinceNow(secs = timeoutSeconds)
        while (NSDate().compare(other = deadline) == NSOrderedAscending) {
            if (condition()) return true
            NSRunLoop.currentRunLoop.runUntilDate(limitDate = NSDate.dateWithTimeIntervalSinceNow(secs = 0.05))
        }
        return condition()
    }

    /**
     * Drives release() through the real Dispatchers.Main queue and waits
     * for it to actually complete before the test returns. Skipping this
     * risks an AVFoundation crash ("an instance was deallocated while key
     * value observers were still registered") if `player` — and the
     * AVPlayer it owns — is torn down before its KVO observers are removed.
     */
    private fun releaseAndAwait(
        player: IosVideoPlayer,
    ) {
        player.release()
        assertTrue(actual = awaitUntil(timeoutSeconds = 2.0) { player.state.value.status == PlaybackStatus.Released })
    }



    companion object {
        // Update this to match the real duration of the fixture you embed below.
        private const val SAMPLE_VIDEO_DURATION_SECONDS = 2.0
        private val EXPECTED_DURATION_MS_RANGE = 1_800L..2_200L
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
fun ByteArray.toNSData(): NSData = memScoped {
    NSData.create(bytes = allocArrayOf(elements = this@toNSData), length = this@toNSData.size.toULong())
}

fun writeToTempFile(
    bytes: ByteArray,
    name: String,
): String {
    val fileManager = NSFileManager.defaultManager

    // Grab the actual Caches directory mapped inside the Simulator's environment
    val cachesUrls = fileManager.URLsForDirectory(directory = NSCachesDirectory, inDomains = NSUserDomainMask)
    val cachesDirUrl = cachesUrls.first() as NSURL

    // Construct the fully qualified file URL
    val fileUrl = cachesDirUrl.URLByAppendingPathComponent(pathComponent = name) ?:
    throw IllegalStateException(message = "Could not append path component: $name")

    // Convert the Kotlin ByteArray to NSData
    val data = bytes.toNSData()

    // Write the binary data atomically to the validated sandbox location
    val success = data.writeToURL(url = fileUrl, atomically = true)
    if (!success) {
        throw IllegalStateException(message = "Failed to write video bytes to sandboxed URL: ${fileUrl.path}")
    }

    // Return the absolute path string expected by VideoSource.FilePath
    return fileUrl.path ?: throw IllegalStateException(message = "URL path string representation is null")
}