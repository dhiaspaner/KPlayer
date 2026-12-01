package studio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kplayer.audioplayer.AudioPlayerState
import kplayer.core.MediaPlayer
import kplayer.core.event.PlaybackEvent
import kplayer.core.state.*
import kotlin.test.*

internal class TestPlayer : MediaPlayer<MediaSource, AudioPlayerState> {
    override val state = MutableStateFlow(AudioPlayerState())
    override val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 4)
    val calls = mutableListOf<String>()
    override fun load(source: MediaSource) {
        calls += "load"
        state.value = AudioPlayerState(status = PlaybackStatus.Buffering, source = source)
        events.tryEmit(PlaybackEvent.LoadRequested(source))
    }
    fun ready(position: Long = 0) {
        state.value = state.value.copy(status = PlaybackStatus.Playing, durationMs = 35000, positionMs = position)
        events.tryEmit(PlaybackEvent.PlaybackStarted)
    }
    override fun play() { calls += "play" }
    override fun pause() { calls += "pause" }
    override fun stop() { calls += "stop"; state.value = state.value.copy(status = PlaybackStatus.Stopped) }
    override fun seekTo(positionMs: Long) { calls += "seek $positionMs" }
    override fun setPlaybackSpeed(speed: Float) { calls += "speed $speed" }
    override fun setVolume(volume: Float) { calls += "volume $volume" }
    override fun release() {
        calls += "release"
        state.value = state.value.copy(status = PlaybackStatus.Released)
    }
}
internal class StudioHarness {
    val storage = mutableMapOf<String, String>()
    val engines = mutableListOf<TestPlayer>()
    val owner = StudioPlayback(StudioLibrary(storage::get, storage::set), { _, _ -> TestPlayer().also(engines::add) },
        Dispatchers.Unconfined, { MediaSource.FilePath(it) })
    val active get() = requireNotNull(owner.active.value)
}

class StudioPlaybackTest {
    @Test fun commandsRequireObservedStateAndNeverPredictSuccess() = with(StudioHarness()) {
        owner.load(Catalog.river)
        val engine = engines.single()
        owner.action(active, PlayerAction.Seek(400))
        assertEquals(listOf("load"), engine.calls)
        engine.ready(4000)
        owner.action(active, PlayerAction.Toggle)
        owner.action(active, PlayerAction.Toggle)
        owner.action(active, PlayerAction.SetSpeed(1.5f))
        owner.action(active, PlayerAction.SetVolume(.5f))
        owner.action(active, PlayerAction.Seek(90000))
        assertEquals(listOf("pause", "pause", "speed 1.5", "volume 0.5", "seek 35000"), engine.calls.takeLast(5))
        assertEquals(Mode.Playing, active.state.value.mode)
        assertEquals(4000, active.state.value.position)
        owner.close()
    }
    @Test fun replacementRejectsStaleCallbacksAndBackgroundDemoTakeover() = with(StudioHarness()) {
        owner.load(Catalog.ridge)
        val old = active
        owner.load(Catalog.ridge)
        owner.load(Catalog.river, demo = true)
        assertEquals(1, engines.size)
        owner.load(Catalog.river, demo = true, replace = true)
        assertEquals("release", engines.first().calls.last())
        owner.action(old, PlayerAction.Toggle)
        engines.first().events.tryEmit(PlaybackEvent.PlaybackCompleted)
        assertFalse(active.events.value.any { it.name == "PlaybackCompleted" })
        owner.close()
        owner.close()
        assertEquals(1, engines.last().calls.count { it == "release" })
        assertNull(owner.active.value)
    }
    @Test fun orderedBoundedDiagnosticsOmitCredentialsAndResumeAfterClear() = with(StudioHarness()) {
        val secret = "private-token"
        val item = Catalog.ridge.copy(bundled = null, sources = listOf(MediaSource.Url("https://user:$secret@media.example/private?key=$secret")))
        owner.load(item)
        repeat(145) { engines.single().events.tryEmit(PlaybackEvent.SpeedChanged(it.toFloat())) }
        assertEquals(120, active.events.value.size)
        assertEquals("144.0×", active.events.value.last().details)
        active.events.value = emptyList()
        engines.single().events.tryEmit(PlaybackEvent.Failure(PlaybackError.Source("Failure at $secret")))
        assertEquals(Mode.Failure, active.state.value.mode)
        assertFalse(active.events.value.toString().contains(secret))
        assertEquals("media.example", item.sourceLabel(0))
        owner.close()
    }
    @Test fun settingsAndBookmarksRoundTripOnlyAfterIdentifiedReadyMedia() = with(StudioHarness()) {
        owner.load(Catalog.book, 1)
        engines.last().ready(8000)
        owner.close()
        val library = StudioLibrary(storage::get, storage::set)
        assertEquals(1, library.part(Catalog.book))
        assertEquals(8000, library.position(Catalog.book, 1))
        val engine = TestPlayer()
        val next = StudioPlayback(library, { _, _ -> engine }, Dispatchers.Unconfined, { MediaSource.FilePath(it) })
        next.load(Catalog.book, 1)
        assertEquals(listOf("load"), engine.calls)
        engine.ready()
        assertEquals("seek 8000", engine.calls.last())
        engine.ready(9000)
        assertEquals(1, engine.calls.count { it == "seek 8000" })
        next.close()
    }
    @Test fun replacingDuringNativeConstructionReleasesTheUnselectedEngine() {
        val creating = kotlinx.coroutines.CompletableDeferred<Unit>()
        val engines = mutableListOf<TestPlayer>()
        val owner = StudioPlayback(StudioLibrary({ null }, { _, _ -> }), { _, _ ->
            val p = TestPlayer().also(engines::add)
            if (engines.size == 1) creating.await()
            p
        }, Dispatchers.Unconfined, { MediaSource.FilePath(it) })
        owner.load(Catalog.ridge)
        owner.load(Catalog.river)
        assertEquals(1, engines.size)
        creating.complete(Unit)
        assertEquals(listOf("release"), engines.first().calls)
        assertEquals(listOf("load"), engines.last().calls)
        assertEquals(Catalog.river, owner.active.value?.item)
        owner.close()
    }

    @Test fun unknownDurationAndLiveDoNotEnableSeeking() {
        val state = AudioPlayerState(status = PlaybackStatus.Playing)
        assertFalse(Session(Catalog.ridge, 1).fromPlayer(state).canSeek)
        assertFalse(Session(Catalog.live, 1).fromPlayer(state.copy(durationMs = 9000)).canSeek)
        assertNull(Session(Catalog.live, 1).fromPlayer(state).bufferedMs)
    }
}
