package kplayer.core.audio

import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryOptionDuckOthers
import platform.AVFAudio.AVAudioSessionCategoryOptionMixWithOthers
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionModeMoviePlayback
import platform.AVFAudio.AVAudioSessionModeSpokenAudio
import platform.AVFAudio.AVAudioSessionModeVoiceChat
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The iOS half of the mapping, asserted as pure data.
 *
 * No `AVAudioSession` is configured or activated here — activation in a test
 * process is unreliable and would say nothing about whether the *mapping* is
 * right. That is the reason [AvAudioSessionSettings] exists as a value.
 */
class AvAudioSessionSettingsTest {

    private fun settings(
        mode: AudioSessionMode,
        coexistence: AudioCoexistence = AudioCoexistence.Exclusive,
        output: AudioOutputPreference = AudioOutputPreference.System,
    ) = AudioSessionConfig(mode = mode, coexistence = coexistence, output = output).toAvSettings()

    // ── Mode → category + mode ────────────────────────────────────────────────

    @Test
    fun `music is playback with the default mode`() {
        val result = settings(mode = AudioSessionMode.Music)

        assertEquals(expected = AVAudioSessionCategoryPlayback, actual = result.category)
        assertEquals(expected = AVAudioSessionModeDefault, actual = result.mode)
    }

    @Test
    fun `speech is playback with the spoken audio mode`() {
        val result = settings(mode = AudioSessionMode.Speech)

        assertEquals(expected = AVAudioSessionCategoryPlayback, actual = result.category)
        assertEquals(expected = AVAudioSessionModeSpokenAudio, actual = result.mode)
    }

    @Test
    fun `movie is playback with the movie playback mode`() {
        val result = settings(mode = AudioSessionMode.Movie)

        assertEquals(expected = AVAudioSessionCategoryPlayback, actual = result.category)
        assertEquals(expected = AVAudioSessionModeMoviePlayback, actual = result.mode)
    }

    @Test
    fun `voice communication is play and record with the voice chat mode`() {
        val result = settings(mode = AudioSessionMode.VoiceCommunication)

        assertEquals(expected = AVAudioSessionCategoryPlayAndRecord, actual = result.category)
        assertEquals(expected = AVAudioSessionModeVoiceChat, actual = result.mode)
    }

    // ── Coexistence → options ─────────────────────────────────────────────────

    @Test
    fun `music with exclusive sets no coexistence option`() {
        assertEquals(expected = 0uL, actual = settings(mode = AudioSessionMode.Music, coexistence = AudioCoexistence.Exclusive).options)
    }

    @Test
    fun `music with mix sets mix with others`() {
        assertEquals(
            expected = AVAudioSessionCategoryOptionMixWithOthers,
            actual = settings(mode = AudioSessionMode.Music, coexistence = AudioCoexistence.Mix).options,
        )
    }

    @Test
    fun `music with duck sets duck others`() {
        assertEquals(
            expected = AVAudioSessionCategoryOptionDuckOthers,
            actual = settings(mode = AudioSessionMode.Music, coexistence = AudioCoexistence.Duck).options,
        )
    }

    /**
     * The axes are independent: changing coexistence must never move the
     * category or the mode, and vice versa.
     */
    @Test
    fun `coexistence never changes the category or the mode`() {
        AudioSessionMode.entries.forEach { mode ->
            val baseline = settings(mode = mode, coexistence = AudioCoexistence.Exclusive)
            AudioCoexistence.entries.forEach { coexistence ->
                val result = settings(mode = mode, coexistence = coexistence)
                assertEquals(expected = baseline.category, actual = result.category, message = "$mode / $coexistence")
                assertEquals(expected = baseline.mode, actual = result.mode, message = "$mode / $coexistence")
            }
        }
    }

    @Test
    fun `the mode never contributes a coexistence option`() {
        AudioSessionMode.entries.forEach { mode ->
            assertEquals(
                expected = AVAudioSessionCategoryOptionDuckOthers,
                actual = settings(mode = mode, coexistence = AudioCoexistence.Duck).options,
                message = "$mode with Duck must set exactly DuckOthers and nothing else",
            )
        }
    }

    // ── Output → routing option ───────────────────────────────────────────────

    @Test
    fun `voice communication routed to the speaker sets default to speaker`() {
        val result = settings(
            mode = AudioSessionMode.VoiceCommunication,
            output = AudioOutputPreference.Speaker,
        )

        assertEquals(expected = AVAudioSessionCategoryOptionDefaultToSpeaker, actual = result.options)
    }

    @Test
    fun `voice communication combines the routing and coexistence options`() {
        val result = settings(
            mode = AudioSessionMode.VoiceCommunication,
            coexistence = AudioCoexistence.Duck,
            output = AudioOutputPreference.Speaker,
        )

        assertEquals(
            expected = AVAudioSessionCategoryOptionDuckOthers or AVAudioSessionCategoryOptionDefaultToSpeaker,
            actual = result.options,
        )
    }

    /**
     * iOS rejects `setCategory` outright when `.defaultToSpeaker` accompanies
     * anything but `.playAndRecord` — the call fails and the session keeps
     * whatever configuration it had. Dropping the option is the only safe answer.
     */
    @Test
    fun `speaker is dropped for the playback-only modes`() {
        listOf(AudioSessionMode.Music, AudioSessionMode.Speech, AudioSessionMode.Movie)
            .forEach { mode ->
                assertEquals(
                    expected = 0uL,
                    actual = settings(mode = mode, output = AudioOutputPreference.Speaker).options,
                    message = "$mode is playback-only; DefaultToSpeaker would make setCategory fail",
                )
            }
    }

    @Test
    fun `the default output adds nothing`() {
        AudioSessionMode.entries.forEach { mode ->
            assertEquals(
                expected = settings(mode = mode, output = AudioOutputPreference.System).options,
                actual = AudioSessionConfig(mode = mode).toAvSettings().options,
                message = "$mode: System must be the default and must add no option",
            )
        }
    }
}
