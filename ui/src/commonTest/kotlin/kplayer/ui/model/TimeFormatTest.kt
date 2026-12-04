package kplayer.ui.model

import kotlin.test.Test
import kotlin.test.assertEquals

class TimeFormatTest {

    @Test
    fun formats_below_an_hour_as_m_ss() {
        assertEquals(expected = "0:05", actual = formatPlaybackTime(millis = 5_000))
        assertEquals(expected = "1:23", actual = formatPlaybackTime(millis = 83_000))
        assertEquals(expected = "59:59", actual = formatPlaybackTime(millis = 3_599_000))
    }

    @Test
    fun formats_an_hour_and_over_as_h_mm_ss() {
        assertEquals(expected = "1:00:00", actual = formatPlaybackTime(millis = 3_600_000))
        assertEquals(expected = "2:05:07", actual = formatPlaybackTime(millis = 7_507_000))
    }

    @Test
    fun unknown_and_negative_durations_render_as_zero() {
        // The engine reports 0 before the media is prepared.
        assertEquals(expected = "0:00", actual = formatPlaybackTime(millis = 0))
        assertEquals(expected = "0:00", actual = formatPlaybackTime(millis = -1))
    }
}
