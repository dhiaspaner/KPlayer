package studio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kplayer.audioplayer.AudioPlayerState
import kplayer.core.MediaPlayer
import kplayer.core.event.PlaybackEvent
import kplayer.core.state.*
import kotlin.test.*

internal class TestPlayer : MediaPlayer<MediaSource, AudioPlayerState> {
    override val state = MutableStateFlow(value = AudioPlayerState())
    override val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 4)
    val calls = mutableListOf<String>()
    override fun load(
        source: MediaSource,
    ) {
        calls += "load"
        state.value = AudioPlayerState(status = PlaybackStatus.Buffering, source = source)
        events.tryEmit(value = PlaybackEvent.LoadRequested(source = source))
    }
    fun ready(
        position: Long = 0,
    ) {
        state.value = state.value.copy(status = PlaybackStatus.Playing, durationMs = 35000, positionMs = position)
        events.tryEmit(value = PlaybackEvent.PlaybackStarted)
    }
    override fun play() { calls += "play" }
    override fun pause() { calls += "pause" }
    override fun stop() { calls += "stop"; state.value = state.value.copy(status = PlaybackStatus.Stopped) }
    override fun seekTo(
        positionMs: Long,
    ) { calls += "seek $positionMs" }
    override fun setPlaybackSpeed(
        speed: Float,
    ) { calls += "speed $speed" }
    override fun setVolume(
        volume: Float,
    ) { calls += "volume $volume" }
    override fun release() {
        calls += "release"
        state.value = state.value.copy(status = PlaybackStatus.Released)
    }
}
internal class StudioHarness {
    val storage = mutableMapOf<String, String>()
    val engines = mutableListOf<TestPlayer>()
    val configs = mutableListOf<StateFlow<kplayer.interruption.InterruptionConfig>>()
    val owner = StudioPlayback(library = StudioLibrary(read = storage::get, write = storage::set), create = { _, config ->
        configs += config
        TestPlayer().also(block = engines::add)
    },
        dispatcher = Dispatchers.Unconfined, resolveBundled = { MediaSource.FilePath(path = it) })
    val active get() = requireNotNull(value = owner.active.value)
}

class StudioPlaybackTest {
    @Test fun commandsRequireObservedStateAndNeverPredictSuccess() = with(receiver = StudioHarness()) {
        owner.load(item = Catalog.river)
        val engine = engines.single()
        owner.action(h = active, action = PlayerAction.Seek(ms = 400))
        assertEquals(expected = listOf(element = "load"), actual = engine.calls)
        engine.ready(position = 4000)
        owner.action(h = active, action = PlayerAction.Toggle)
        owner.action(h = active, action = PlayerAction.Toggle)
        owner.action(h = active, action = PlayerAction.SetSpeed(rate = 1.5f))
        owner.action(h = active, action = PlayerAction.SetVolume(level = .5f))
        owner.action(h = active, action = PlayerAction.Seek(ms = 90000))
        assertEquals(expected = listOf("pause", "pause", "speed 1.5", "volume 0.5", "seek 35000"), actual = engine.calls.takeLast(n = 5))
        assertEquals(expected = Mode.Playing, actual = active.state.value.mode)
        assertEquals(expected = 4000, actual = active.state.value.position)
        owner.close()
    }
    @Test fun replacementRejectsStaleCallbacksAndBackgroundDemoTakeover() = with(receiver = StudioHarness()) {
        owner.load(item = Catalog.ridge)
        val old = active
        owner.load(item = Catalog.ridge)
        owner.load(item = Catalog.river, demo = true)
        assertEquals(expected = 1, actual = engines.size)
        owner.load(item = Catalog.river, demo = true, replace = true)
        assertEquals(expected = "release", actual = engines.first().calls.last())
        owner.action(h = old, action = PlayerAction.Toggle)
        engines.first().events.tryEmit(value = PlaybackEvent.PlaybackCompleted)
        assertFalse(actual = active.events.value.any { it.name == "PlaybackCompleted" })
        owner.close()
        owner.close()
        assertEquals(expected = 1, actual = engines.last().calls.count { it == "release" })
        assertNull(actual = owner.active.value)
    }
    @Test fun orderedBoundedDiagnosticsOmitCredentialsAndResumeAfterClear() = with(receiver = StudioHarness()) {
        val secret = "private-token"
        val item = Catalog.ridge.copy(bundled = null, sources = listOf(element = MediaSource.Url(value = "https://user:$secret@media.example/private?key=$secret")))
        owner.load(item = item)
        repeat(times = 145) { engines.single().events.tryEmit(value = PlaybackEvent.SpeedChanged(speed = it.toFloat())) }
        assertEquals(expected = 120, actual = active.events.value.size)
        assertEquals(expected = "144.0×", actual = active.events.value.last().details)
        active.events.value = emptyList()
        engines.single().events.tryEmit(value = PlaybackEvent.Failure(error = PlaybackError.Source(message = "Failure at $secret")))
        assertEquals(expected = Mode.Failure, actual = active.state.value.mode)
        assertFalse(actual = active.events.value.toString().contains(other = secret))
        assertEquals(expected = "media.example", actual = item.sourceLabel(part = 0))
        owner.close()
    }
    @Test fun settingsAndBookmarksRoundTripOnlyAfterIdentifiedReadyMedia() = with(receiver = StudioHarness()) {
        owner.load(item = Catalog.book, part = 1)
        engines.last().ready(position = 8000)
        owner.close()
        val library = StudioLibrary(read = storage::get, write = storage::set)
        assertEquals(expected = 1, actual = library.part(item = Catalog.book))
        assertEquals(expected = 8000, actual = library.position(item = Catalog.book, part = 1))
        val engine = TestPlayer()
        val next = StudioPlayback(library = library, create = { _, _ -> engine }, dispatcher = Dispatchers.Unconfined, resolveBundled = { MediaSource.FilePath(path = it) })
        next.load(item = Catalog.book, part = 1)
        assertEquals(expected = listOf(element = "load"), actual = engine.calls)
        engine.ready()
        assertEquals(expected = "seek 8000", actual = engine.calls.last())
        engine.ready(position = 9000)
        assertEquals(expected = 1, actual = engine.calls.count { it == "seek 8000" })
        next.close()
    }
    @Test fun replacingDuringNativeConstructionReleasesTheUnselectedEngine() {
        val creating = kotlinx.coroutines.CompletableDeferred<Unit>()
        val engines = mutableListOf<TestPlayer>()
        val owner = StudioPlayback(library = StudioLibrary(read = { null }, write = { _, _ -> }), create = { _, _ ->
            val p = TestPlayer().also(block = engines::add)
            if (engines.size == 1) creating.await()
            p
        }, dispatcher = Dispatchers.Unconfined, resolveBundled = { MediaSource.FilePath(path = it) })
        owner.load(item = Catalog.ridge)
        owner.load(item = Catalog.river)
        assertEquals(expected = 1, actual = engines.size)
        creating.complete(value = Unit)
        assertEquals(expected = listOf(element = "release"), actual = engines.first().calls)
        assertEquals(expected = listOf(element = "load"), actual = engines.last().calls)
        assertEquals(expected = Catalog.river, actual = owner.active.value?.item)
        owner.close()
    }

    @Test fun unknownDurationAndLiveDoNotEnableSeeking() {
        val state = AudioPlayerState(status = PlaybackStatus.Playing)
        assertFalse(actual = Session(media = Catalog.ridge, id = 1).fromPlayer(s = state).canSeek)
        assertFalse(actual = Session(media = Catalog.live, id = 1).fromPlayer(s = state.copy(durationMs = 9000)).canSeek)
        assertNull(actual = Session(media = Catalog.live, id = 1).fromPlayer(s = state).bufferedMs)
    }
}
