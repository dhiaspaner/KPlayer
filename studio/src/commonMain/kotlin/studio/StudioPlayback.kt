package studio

import designsystem.components.media.StudioSeverity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kplayer.audioplayer.AudioPlayer
import kplayer.core.MediaPlayer
import kplayer.core.audio.AudioSessionMode
import kplayer.core.event.PlaybackEvent
import kplayer.core.state.*
import kplayer.interruption.InterruptionConfig
import kplayer.videoplayer.VideoPlayer
import kotlin.time.Clock

internal typealias Player = MediaPlayer<MediaSource, out PlaybackState>
internal class ActiveSession(val item: Media, part: Int, id: Long, val demo: Boolean, policy: String) {
    val policyName = MutableStateFlow(policy)
    val config = MutableStateFlow(Catalog.policies.getValue(policy))
    fun setPolicy(name: String) {
        config.value = Catalog.policies.getValue(name)
        policyName.value = name
    }
    val state = MutableStateFlow(Session(item, id, part))
    val engine = MutableStateFlow<Player?>(null)
    val events = MutableStateFlow(emptyList<DiagnosticEvent>())
    var awaitingBookmark: Long? = null
}

/** Construct once at the host lifecycle boundary. Commands and collectors are confined to the UI dispatcher. */
class StudioPlayback internal constructor(internal val library: StudioLibrary,
    private val create: suspend (Boolean, StateFlow<InterruptionConfig>) -> Player,
    dispatcher: CoroutineDispatcher, private val resolveBundled: suspend (String) -> MediaSource) {
    constructor() : this(StudioLibrary())

    internal constructor(library: StudioLibrary) : this(library, { audio, policy ->
        withContext(playerCreationDispatcher) {
            if (audio) AudioPlayer(policy, AudioSessionMode.Speech) else VideoPlayer(policy, AudioSessionMode.Movie)
        }
    }, Dispatchers.Main.immediate, ::bundledSource)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    internal val active = MutableStateFlow<ActiveSession?>(null)
    internal val lastDemo = MutableStateFlow<ActiveSession?>(null)
    private var work: Job? = null
    private val allocation = Mutex()
    private var releasing: StateFlow<PlaybackState>? = null
    private var sequence = 0L
    private var eventNumber = 0L
    private val picked = mutableListOf<MediaSource>()
    internal fun own(source: MediaSource) { picked += source }
    internal fun preferences(p: Preferences) {
        library.configure(p)
        active.value?.takeUnless { it.demo }?.setPolicy(p.policy)
    }

    internal fun load(item: Media, part: Int = 0, demo: Boolean = false, replace: Boolean = false, policy: String = library.preferences.value.policy) {
        if (!scope.isActive || part !in 0 until maxOf(1, item.parts.size)) return
        val previous = active.value
        if (demo && previous != null && !previous.demo && !replace) return
        if (!replace && previous?.item == item && previous.state.value.part == part && previous.demo == demo) return
        release()
        val handle = ActiveSession(item, part, ++sequence, demo, policy)
        active.value = handle
        work = scope.launch {
            try {
                val source = item.bundled?.let { resolveBundled(it) } ?: item.sources[part]
                val player = open(handle) ?: return@launch
                var restore = if (demo) 0L else library.position(item, part)
                handle.awaitingBookmark = restore.takeIf { it > 0 }
                var prepared = false
                var lastCheckpoint = -1L
                launch(start = CoroutineStart.UNDISPATCHED) {
                    player.events.collect { event ->
                        if (event !is PlaybackEvent.PositionSynced && event !is PlaybackEvent.SubtitleCueChanged) record(handle, event)
                        if (event is PlaybackEvent.Failure) {
                            handle.state.value = handle.state.value.copy(mode = Mode.Failure, failureDetail = safeError(event.error),
                                capabilities = Capabilities(transport = true))
                        }
                    }
                }
                launch(start = CoroutineStart.UNDISPATCHED) {
                    player.state.collect { state ->
                        val s = handle.state.value.fromPlayer(state)
                        handle.state.value = s
                        if (!prepared && state.source == source && state.status in preparedStates) {
                            prepared = true
                            if (!demo) library.played(item)
                            val speed = library.preferences.value.speed
                            if (s.capabilities.speed && speed != state.playbackSpeed) player.setPlaybackSpeed(speed)
                        }
                        if (prepared && state.source == source && state.durationMs > 0 && restore > 0 && s.canSeek) {
                            val target = restore
                            restore = 0
                            if (target < state.durationMs) {
                                player.seekTo(target)
                                return@collect
                            }
                            handle.awaitingBookmark = null
                        }
                        handle.awaitingBookmark?.let { target ->
                            if (restore == 0L && s.position >= target - 250) handle.awaitingBookmark = null
                        }
                        val checkpoint = s.position / 5000
                        if (!demo && (checkpoint != lastCheckpoint || s.mode == Mode.Completed) && prepared && handle.awaitingBookmark == null) {
                            lastCheckpoint = checkpoint
                            library.bookmark(s)
                        }
                    }
                }
                player.load(source)
                awaitCancellation()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                handle.state.value = handle.state.value.copy(mode = Mode.Failure, failureDetail = "Studio could not open this source.",
                    capabilities = Capabilities(transport = true))
            }
        }
    }

    private suspend fun open(handle: ActiveSession): Player? = allocation.withLock {
        // Native teardown can be asynchronous even after release() returns.
        releasing?.let { state ->
            if (withTimeoutOrNull(8000) { state.first { it.status == PlaybackStatus.Released } } == null) {
                handle.state.value = handle.state.value.copy(mode = Mode.Failure,
                    failureDetail = "The previous engine has not released. Retry after it closes.",
                    capabilities = Capabilities(transport = true))
                return@withLock null
            }
        }
        releasing = null
        // Desktop native discovery can outlive a selection. Always take ownership of the
        // constructor's result, including when the user closed the host during construction.
        withContext(NonCancellable) {
            val player = create(handle.item.kind.audio, handle.config)
            if (active.value === handle) {
                handle.engine.value = player
                player
            } else {
                releasing = player.state
                player.release()
                null
            }
        }
    }

    internal fun action(h: ActiveSession, action: PlayerAction) {
        if (active.value !== h) return
        val s = h.state.value
        val p = h.engine.value
        when (action) {
            PlayerAction.Toggle -> if (s.canToggle) when (s.mode) {
                Mode.Failure, Mode.Completed, Mode.Stopped -> load(h.item, s.part, h.demo, replace = true, policy = h.policyName.value)
                Mode.Playing -> p?.pause()
                else -> p?.play()
            }
            is PlayerAction.Seek -> if (s.canSeek) {
                h.awaitingBookmark = null
                p?.seekTo(action.ms.coerceIn(0, s.duration))
            }
            is PlayerAction.SetSpeed -> if (s.capabilities.speed && action.rate in Catalog.speeds) p?.setPlaybackSpeed(action.rate)
            is PlayerAction.SetVolume -> if (s.capabilities.volume) p?.setVolume(action.level.coerceIn(0f, 1f))
            is PlayerAction.SelectPart -> load(h.item, action.index, h.demo, policy = h.policyName.value)
        }
    }

    internal fun stop(h: ActiveSession) { if (active.value === h) h.engine.value?.stop() }
    internal fun release() {
        val old = active.value ?: return
        if (!old.demo && old.awaitingBookmark == null) library.bookmark(old.state.value)
        if (old.demo) lastDemo.value = old
        work?.cancel()
        old.engine.value?.let { player ->
            old.engine.value = null
            releasing = player.state
            player.release()
            if (old.demo) scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val released = withTimeoutOrNull(5000) { player.state.first { it.status == PlaybackStatus.Released } }
                if (released != null) old.state.value = old.state.value.fromPlayer(released)
            }
        }
        active.value = null
    }
    fun close() {
        release()
        scope.cancel()
        picked.forEach(::forgetSource)
        picked.clear()
    }

    @OptIn(kotlin.time.ExperimentalTime::class)
    private fun record(handle: ActiveSession, event: PlaybackEvent) {
        val details = when (event) {
            is PlaybackEvent.LoadRequested -> handle.item.sourceLabel(handle.state.value.part)
            is PlaybackEvent.Failure -> safeError(event.error)
            is PlaybackEvent.Ready -> "Duration ${event.durationMs} ms"
            is PlaybackEvent.SpeedChanged -> "${event.speed}×"
            is PlaybackEvent.VolumeChanged -> "Level ${event.volume}"
            is PlaybackEvent.SeekToStarted -> "Target ${event.positionMs} ms"
            else -> "KPlayer event · Session ${handle.state.value.id}"
        }
        val row = DiagnosticEvent((++eventNumber).toString(), Clock.System.now().toString().substringAfter('T').take(12),
            event::class.simpleName ?: "Playback event", when (event) {
                is PlaybackEvent.Failure -> StudioSeverity.Error
                PlaybackEvent.BufferingStarted -> StudioSeverity.Warning
                else -> StudioSeverity.Neutral
            }, details)
        handle.events.update { (it.takeLast(119) + row) }
    }
}
private val preparedStates = setOf(PlaybackStatus.Ready, PlaybackStatus.Playing, PlaybackStatus.Paused)
internal fun Session.fromPlayer(s: PlaybackState): Session {
    val ready = s.status in preparedStates
    val mode = when (s.status) {
        PlaybackStatus.Idle -> Mode.Loading
        PlaybackStatus.Buffering -> Mode.Buffering
        PlaybackStatus.Ready -> Mode.Ready
        PlaybackStatus.Playing -> Mode.Playing
        PlaybackStatus.Paused -> Mode.Paused
        PlaybackStatus.Stopped -> Mode.Stopped
        PlaybackStatus.Completed -> Mode.Completed
        PlaybackStatus.Error -> Mode.Failure
        PlaybackStatus.Released -> Mode.Released
    }
    return copy(mode = mode, position = s.positionMs, duration = s.durationMs, speed = s.playbackSpeed, volume = s.volume,
        bufferedMs = s.bufferedPositionMs.takeIf { it > 0 }, failureDetail = s.error?.let(::safeError),
        capabilities = Capabilities(seek = ready && !live && s.isSeekable, speed = ready && !live, volume = ready,
            transport = mode !in listOf(Mode.Loading, Mode.Buffering, Mode.Released)))
}

/** Raw native messages can contain entire signed URLs, paths and request headers. */
internal fun safeError(e: PlaybackError): String = when (e) {
    is PlaybackError.Network -> "Network request failed" + (e.httpStatusCode?.let { " (HTTP $it)" } ?: "")
    is PlaybackError.Decoder -> "The decoder cannot play this format."
    is PlaybackError.Source -> "The media source is unavailable."
    PlaybackError.AudioSessionDenied -> "Audio session access was denied."
    is PlaybackError.PlaybackBlocked -> "The platform blocked playback. Try again with the app in the foreground."
    is PlaybackError.Aborted -> "Playback was cancelled."
    is PlaybackError.Unknown -> when {
        e.message?.startsWith("GStreamer native libraries") == true -> "GStreamer is unavailable on this computer."
        e.message?.startsWith("Media Foundation (mfplat.dll") == true -> "Install the Windows Media Feature Pack to enable video."
        e.message?.startsWith("AVFoundation could not be loaded") == true -> "AVFoundation is unavailable on this computer."
        else -> "The playback backend reported an error."
    }
}
