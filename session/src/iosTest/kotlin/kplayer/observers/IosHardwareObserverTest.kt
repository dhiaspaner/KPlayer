package kplayer.observers

import kplayer.interruption.InterruptionCause
import kplayer.interruption.InterruptionEvent
import kplayer.interruption.PlaybackInterruptionHandler
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReason
import platform.AVFAudio.AVAudioSessionRouteChangeReasonCategoryChange
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonNewDeviceAvailable
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOverride
import platform.AVFAudio.AVAudioSessionRouteChangeReasonRouteConfigurationChange
import platform.AVFAudio.AVAudioSessionRouteChangeReasonWakeFromSleep
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The iOS half of the headphones path: a route-change notification in, an
 * [InterruptionEvent] out.
 *
 * Nothing here needs an `AVPlayer`, an audio session or a device — the observer
 * reads notifications and hands the result to a [PlaybackInterruptionHandler],
 * which is the seam the policy engine sits behind. What the policy then *does*
 * with the event is `DefaultPlaybackInterruptionHandler`'s business and is
 * tested in `commonTest`, on the JVM, for every platform at once.
 */
class IosHardwareObserverTest {

    private class RecordingHandler : PlaybackInterruptionHandler {
        val events = mutableListOf<InterruptionEvent>()
        override fun onEvent(
            event: InterruptionEvent,
        ) {
            events += event
        }
    }

    /**
     * The observer registers with `queue = null`, so the notification is
     * delivered inline and [RecordingHandler.events] is up to date on return.
     */
    private fun postRouteChange(
        reason: AVAudioSessionRouteChangeReason,
    ) {
        NSNotificationCenter.defaultCenter.postNotificationName(
            aName = AVAudioSessionRouteChangeNotification,
            `object` = null,
            userInfo = mapOf<Any?, Any?>(
                pair = AVAudioSessionRouteChangeReasonKey to reason.toLong(),
            ),
        )
    }

    private fun withObserver(
        body: (RecordingHandler) -> Unit,
    ) {
        val handler = RecordingHandler()
        val observer = IosHardwareObserver(handler = handler)
        observer.start()
        try {
            body(handler)
        } finally {
            observer.stop()
        }
    }

    @Test
    fun `an unavailable output device is reported as a headphones disconnect`() = withObserver { handler ->
        postRouteChange(reason = AVAudioSessionRouteChangeReasonOldDeviceUnavailable)

        // Specifically not AudioFocusLoss: the cause is what selects the policy,
        // and only this one is judged against headphonesPolicy.
        assertEquals(
            expected = listOf<InterruptionEvent>(element = InterruptionEvent.Began(cause = InterruptionCause.HeadphonesDisconnected)),
            actual = handler.events,
        )
    }

    @Test
    fun `a new output device ends the headphones interruption`() = withObserver { handler ->
        postRouteChange(reason = AVAudioSessionRouteChangeReasonNewDeviceAvailable)

        assertEquals(
            expected = listOf<InterruptionEvent>(element = InterruptionEvent.Ended(cause = InterruptionCause.HeadphonesDisconnected)),
            actual = handler.events,
        )
    }

    @Test
    fun `unrelated route changes are not interruptions`() = withObserver { handler ->
        listOf(
            AVAudioSessionRouteChangeReasonCategoryChange,
            AVAudioSessionRouteChangeReasonOverride,
            AVAudioSessionRouteChangeReasonWakeFromSleep,
            AVAudioSessionRouteChangeReasonRouteConfigurationChange,
        ).forEach(action = ::postRouteChange)

        // Switching category or waking from sleep is not an unplug; treating any
        // route change as one is how a player ends up pausing at random.
        assertTrue(actual = handler.events.isEmpty(), message = "expected no events, got ${handler.events}")
    }

    @Test
    fun `a route change with no reason is ignored`() = withObserver { handler ->
        NSNotificationCenter.defaultCenter.postNotificationName(
            aName = AVAudioSessionRouteChangeNotification,
            `object` = null,
            userInfo = null,
        )

        assertTrue(actual = handler.events.isEmpty(), message = "expected no events, got ${handler.events}")
    }

    @Test
    fun `a stopped observer reports nothing`() {
        val handler = RecordingHandler()
        val observer = IosHardwareObserver(handler = handler)

        observer.start()
        observer.stop()
        postRouteChange(reason = AVAudioSessionRouteChangeReasonOldDeviceUnavailable)

        assertTrue(actual = handler.events.isEmpty(), message = "expected no events, got ${handler.events}")
    }

    // ── Classification, without the notification centre ────────────────────────

    @Test
    fun `only the two device-availability reasons map to an interruption`() {
        assertEquals(
            expected = InterruptionEvent.Began(cause = InterruptionCause.HeadphonesDisconnected),
            actual = routeChangeInterruption(reason = AVAudioSessionRouteChangeReasonOldDeviceUnavailable),
        )
        assertEquals(
            expected = InterruptionEvent.Ended(cause = InterruptionCause.HeadphonesDisconnected),
            actual = routeChangeInterruption(reason = AVAudioSessionRouteChangeReasonNewDeviceAvailable),
        )
        assertEquals(expected = null, actual = routeChangeInterruption(reason = AVAudioSessionRouteChangeReasonCategoryChange))
        assertEquals(expected = null, actual = routeChangeInterruption(reason = AVAudioSessionRouteChangeReasonOverride))
        assertEquals(expected = null, actual = routeChangeInterruption(reason = AVAudioSessionRouteChangeReasonWakeFromSleep))
        assertEquals(
            expected = null,
            actual = routeChangeInterruption(reason = AVAudioSessionRouteChangeReasonRouteConfigurationChange),
        )
    }
}
