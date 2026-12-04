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
internal class ActiveSession(
    val item: Media,
    part: Int,
    id: Long,
    val demo: Boolean,
    policy: String,
) {
    val policyName = MutableStateFlow(value = policy)
    val config = MutableStateFlow(value = Catalog.policies.getValue(key = policy))
    fun setPolicy(
        name: String,
    ) {
        config.value = Catalog.policies.getValue(key = name)
        policyName.value = name
    }
    val state = MutableStateFlow(value = Session(media = item, id = id, part = part))
    val engine = MutableStateFlow<Player?>(value = null)
    val events = MutableStateFlow(value = emptyList<DiagnosticEvent>())
    var awaitingBookmark: Long? = null
}

/** Construct once at the host lifecycle boundary. Commands and collectors are confined to the UI dispatcher. */
class StudioPlayback internal constructor(
    internal val library: StudioLibrary,
    private val create: suspend (Boolean, StateFlow<InterruptionConfig>) -> Player,
    dispatcher: CoroutineDispatcher,
    private val resolveBundled: suspend (String) -> MediaSource,
) {
    constructor() : this(library = StudioLibrary())

    internal constructor(
        library: StudioLibrary,
    ) : this(library = library, create = { audio, policy ->
        withContext(context = playerCreationDispatcher) {
            if (audio) AudioPlayer(interruptionConfig = policy, audioSessionMode = AudioSessionMode.Speech) else VideoPlayer(interruptionConfig = policy, audioSessionMode = AudioSessionMode.Movie)
        }
    }, dispatcher = Dispatchers.Main.immediate, resolveBundled = ::bundledSource)

    private val scope = CoroutineScope(context = SupervisorJob() + dispatcher)
    internal val active = MutableStateFlow<ActiveSession?>(value = null)
    internal val lastDemo = MutableStateFlow<ActiveSession?>(value = null)
    private var work: Job? = null
    private val allocation = Mutex()
    private var releasing: StateFlow<PlaybackState>? = null
    private var sequence = 0L
    private var eventNumber = 0L
    private val picked = mutableListOf<MediaSource>()
    internal fun own(
        source: MediaSource,
    ) { picked += source }
    internal fun preferences(
        p: Preferences,
    ) {
        library.configure(p = p)
        active.value?.takeUnless { it.demo }?.setPolicy(name = p.policy)
    }

    internal fun load(
        item: Media,
        part: Int = 0,
        demo: Boolean = false,
        replace: Boolean = false,
        policy: String = library.preferences.value.policy,
    ) {
        if (!scope.isActive || part !in 0 until maxOf(a = 1, b = item.parts.size)) return
        val previous = active.value
        if (demo && previous != null && !previous.demo && !replace) return
        if (!replace && previous?.item == item && previous.state.value.part == part && previous.demo == demo) return
        release()
        val handle = ActiveSession(item = item, part = part, id = ++sequence, demo = demo, policy = policy)
        active.value = handle
        work = scope.launch {
            try {
                val source = item.bundled?.let { resolveBundled(it) } ?: item.sources[part]
                val player = open(handle = handle) ?: return@launch
                var restore = if (demo) 0L else library.position(item = item, part = part)
                handle.awaitingBookmark = restore.takeIf { it > 0 }
                var prepared = false
                var lastCheckpoint = -1L
                launch(start = CoroutineStart.UNDISPATCHED) {
                    player.events.collect { event ->
                        if (event !is PlaybackEvent.PositionSynced && event !is PlaybackEvent.SubtitleCueChanged) record(handle = handle, event = event)
                        if (event is PlaybackEvent.Failure) {
                            handle.state.value = handle.state.value.copy(mode = Mode.Failure, failureDetail = safeError(e = event.error),
                                capabilities = Capabilities(transport = true))
                        }
                    }
                }
                launch(start = CoroutineStart.UNDISPATCHED) {
                    player.state.collect { state ->
                        val s = handle.state.value.fromPlayer(s = state)
                        handle.state.value = s
                        if (!prepared && state.source == source && state.status in preparedStates) {
                            prepared = true
                            if (!demo) library.played(item = item)
                            val speed = library.preferences.value.speed
                            if (s.capabilities.speed && speed != state.playbackSpeed) player.setPlaybackSpeed(speed = speed)
                        }
                        if (prepared && state.source == source && state.durationMs > 0 && restore > 0 && s.canSeek) {
                            val target = restore
                            restore = 0
                            if (target < state.durationMs) {
                                player.seekTo(positionMs = target)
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
                            library.bookmark(s = s)
                        }
                    }
                }
                player.load(source = source)
                awaitCancellation()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                handle.state.value = handle.state.value.copy(mode = Mode.Failure, failureDetail = "Studio could not open this source.",
                    capabilities = Capabilities(transport = true))
            }
        }
    }

    private suspend fun open(
        handle: ActiveSession,
    ): Player? = allocation.withLock {
        // Native teardown can be asynchronous even after release() returns.
        releasing?.let { state ->
            if (withTimeoutOrNull(timeMillis = 8000) { state.first { it.status == PlaybackStatus.Released } } == null) {
                handle.state.value = handle.state.value.copy(mode = Mode.Failure,
                    failureDetail = "The previous engine has not released. Retry after it closes.",
                    capabilities = Capabilities(transport = true))
                return@withLock null
            }
        }
        releasing = null
        // Desktop native discovery can outlive a selection. Always take ownership of the
        // constructor's result, including when the user closed the host during construction.
        withContext(context = NonCancellable) {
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

    internal fun action(
        h: ActiveSession,
        action: PlayerAction,
    ) {
        if (active.value !== h) return
        val s = h.state.value
        val p = h.engine.value
        when (action) {
            PlayerAction.Toggle -> if (s.canToggle) when (s.mode) {
                Mode.Failure, Mode.Completed, Mode.Stopped -> load(item = h.item, part = s.part, demo = h.demo, replace = true, policy = h.policyName.value)
                Mode.Playing -> p?.pause()
                else -> p?.play()
            }
            is PlayerAction.Seek -> if (s.canSeek) {
                h.awaitingBookmark = null
                p?.seekTo(positionMs = action.ms.coerceIn(minimumValue = 0, maximumValue = s.duration))
            }
            is PlayerAction.SetSpeed -> if (s.capabilities.speed && action.rate in Catalog.speeds) p?.setPlaybackSpeed(speed = action.rate)
            is PlayerAction.SetVolume -> if (s.capabilities.volume) p?.setVolume(volume = action.level.coerceIn(minimumValue = 0f, maximumValue = 1f))
            is PlayerAction.SelectPart -> load(item = h.item, part = action.index, demo = h.demo, policy = h.policyName.value)
        }
    }

    internal fun stop(
        h: ActiveSession,
    ) { if (active.value === h) h.engine.value?.stop() }
    internal fun release() {
        val old = active.value ?: return
        if (!old.demo && old.awaitingBookmark == null) library.bookmark(s = old.state.value)
        if (old.demo) lastDemo.value = old
        work?.cancel()
        old.engine.value?.let { player ->
            old.engine.value = null
            releasing = player.state
            player.release()
            if (old.demo) scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val released = withTimeoutOrNull(timeMillis = 5000) { player.state.first { it.status == PlaybackStatus.Released } }
                if (released != null) old.state.value = old.state.value.fromPlayer(s = released)
            }
        }
        active.value = null
    }
    fun close() {
        release()
        scope.cancel()
        picked.forEach(action = ::forgetSource)
        picked.clear()
    }

    @OptIn(kotlin.time.ExperimentalTime::class)
    private fun record(
        handle: ActiveSession,
        event: PlaybackEvent,
    ) {
        val details = when (event) {
            is PlaybackEvent.LoadRequested -> handle.item.sourceLabel(part = handle.state.value.part)
            is PlaybackEvent.Failure -> safeError(e = event.error)
            is PlaybackEvent.Ready -> "Duration ${event.durationMs} ms"
            is PlaybackEvent.SpeedChanged -> "${event.speed}×"
            is PlaybackEvent.VolumeChanged -> "Level ${event.volume}"
            is PlaybackEvent.SeekToStarted -> "Target ${event.positionMs} ms"
            else -> "KPlayer event · Session ${handle.state.value.id}"
        }
        val row = DiagnosticEvent(id = (++eventNumber).toString(), time = Clock.System.now().toString().substringAfter(delimiter = 'T').take(n = 12),
            name = event::class.simpleName ?: "Playback event", severity = when (event) {
                is PlaybackEvent.Failure -> StudioSeverity.Error
                PlaybackEvent.BufferingStarted -> StudioSeverity.Warning
                else -> StudioSeverity.Neutral
            }, details = details)
        handle.events.update { (it.takeLast(n = 119) + row) }
    }
}
private val preparedStates = setOf(PlaybackStatus.Ready, PlaybackStatus.Playing, PlaybackStatus.Paused)
internal fun Session.fromPlayer(
    s: PlaybackState,
): Session {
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
        bufferedMs = s.bufferedPositionMs.takeIf { it > 0 }, failureDetail = s.error?.let(block = ::safeError),
        capabilities = Capabilities(seek = ready && !live && s.isSeekable, speed = ready && !live, volume = ready,
            transport = mode !in listOf(Mode.Loading, Mode.Buffering, Mode.Released)))
}

/** Raw native messages can contain entire signed URLs, paths and request headers. */
internal fun safeError(
    e: PlaybackError,
): String = when (e) {
    is PlaybackError.Network -> "Network request failed" + (e.httpStatusCode?.let { " (HTTP $it)" } ?: "")
    is PlaybackError.Decoder -> "The decoder cannot play this format."
    is PlaybackError.Source -> "The media source is unavailable."
    PlaybackError.AudioSessionDenied -> "Audio session access was denied."
    is PlaybackError.PlaybackBlocked -> "The platform blocked playback. Try again with the app in the foreground."
    is PlaybackError.Aborted -> "Playback was cancelled."
    is PlaybackError.Unknown -> when {
        e.message?.startsWith(prefix = "GStreamer native libraries") == true -> "GStreamer is unavailable on this computer."
        e.message?.startsWith(prefix = "Media Foundation (mfplat.dll") == true -> "Install the Windows Media Feature Pack to enable video."
        e.message?.startsWith(prefix = "AVFoundation could not be loaded") == true -> "AVFoundation is unavailable on this computer."
        else -> "The playback backend reported an error."
    }
}
