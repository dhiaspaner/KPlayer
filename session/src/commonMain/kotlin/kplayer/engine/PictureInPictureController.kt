package kplayer.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kplayer.core.player.closeResources

enum class VideoPresentation { Inline, Entering, Active, Restoring, Suspended }
enum class PictureInPictureExit { Restored, Dismissed, Unknown }
enum class PictureInPictureResult { Completed, AlreadyInState, Unavailable, Failed }
enum class PictureInPictureKind { Unsupported, System, FloatingWindow }

data class PictureInPictureState(
    val kind: PictureInPictureKind = PictureInPictureKind.Unsupported,
    val available: Boolean = false,
    val canEnter: Boolean = false,
    val canRestore: Boolean = false,
    val canOpenSettings: Boolean = false,
    /** The OS owns automatic entry. Background notification only waits for confirmation. */
    val systemAutoEntry: Boolean = false,
    val presentsWholeActivity: Boolean = false,
    val presentation: VideoPresentation = VideoPresentation.Inline,
    val lastExit: PictureInPictureExit? = null,
) {
    val canRequestEnter get() = available && canEnter && presentation == VideoPresentation.Inline
    val canRequestRestore get() = available && canRestore && presentation == VideoPresentation.Active
}

sealed interface PictureInPictureHostEvent {
    data class CapabilitiesChanged(
        val capabilities: PictureInPictureState,
    ) : PictureInPictureHostEvent

    data class PresentationChanged(
        val presentation: VideoPresentation,
        val exit: PictureInPictureExit? = null,
    ) : PictureInPictureHostEvent

    data class UserLeftApp(
        val requestEntry: Boolean,
    ) : PictureInPictureHostEvent

    data object EntryFailed : PictureInPictureHostEvent
    data object RestoreFailed : PictureInPictureHostEvent
}

// Older hosts used one failure callback for both directions. Resolve it on the session queue.
private data object TransitionFailed : PictureInPictureHostEvent

internal enum class EntryOutcome { Pending, Failed, Consumed, Retired }

/** Identity is shared by the controller timer and the session's background decision. */
internal class EntryAttempt(
    val host: PictureInPictureController.Binding?,
    val session: Long,
    var outcome: EntryOutcome = EntryOutcome.Pending,
)

internal sealed interface PipMessage {
    data class Attach(
        val host: PictureInPictureController.Binding,
        val capabilities: PictureInPictureState,
    ) : PipMessage

    data class Detach(
        val host: PictureInPictureController.Binding,
    ) : PipMessage

    data class Request(
        val host: PictureInPictureController.Binding,
        val enter: Boolean,
        val result: CompletableDeferred<PictureInPictureResult>,
    ) : PipMessage

    data class Timeout(
        val token: Any,
    ) : PipMessage

    data object OpenSettings : PipMessage
}

/** Methods on a binding may be called by native delegates after detach. */
class PictureInPictureController internal constructor(
    private val submit: (PipMessage) -> Boolean,
    private val reportHost: (Report) -> Unit,
    private val scope: CoroutineScope,
) {
    private val observable = MutableStateFlow(value = PictureInPictureState())
    val state = observable.asStateFlow()

    private val session = MutableStateFlow(value = 0L)
    /** Install native delegates for this session and capture its value in their callbacks. */
    val videoSession = session.asStateFlow()

    internal data class Report(
        val host: Binding,
        val session: Long,
        val event: PictureInPictureHostEvent,
    )

    private object Released
    private val latestBinding = MutableStateFlow<Any?>(value = null)
    private var host: Binding? = null
    private val waiters = mutableListOf<CompletableDeferred<PictureInPictureResult>>()
    private var attempt: Any? = null
    internal var entry: EntryAttempt? = null
        private set
    private var supersededTarget: VideoPresentation? = null
    private var timer: Job? = null
    private var closed = false

    inner class Binding internal constructor(
        internal val transition: (Boolean) -> Boolean,
        internal val settings: () -> Unit,
    ) {
        fun report(
            event: PictureInPictureHostEvent,
            videoSession: Long,
        ) {
            if (isCurrent) reportHost(Report(host = this, session = videoSession, event = event))
        }

        fun update(
            capabilities: PictureInPictureState,
        ) = report(event = PictureInPictureHostEvent.CapabilitiesChanged(capabilities = capabilities), videoSession = session.value)

        fun report(
            presentation: VideoPresentation,
            exit: PictureInPictureExit? = null,
        ) = report(event = PictureInPictureHostEvent.PresentationChanged(presentation = presentation, exit = exit), videoSession = session.value)

        fun userLeftApp(
            requestEntry: Boolean,
        ) = report(event = PictureInPictureHostEvent.UserLeftApp(requestEntry = requestEntry), videoSession = session.value)

        fun failure() = report(
            event = TransitionFailed,
            videoSession = session.value,
        )

        val isCurrent: Boolean get() = latestBinding.value === this

        fun detach() {
            latestBinding.compareAndSet(expect = this, update = null)
            submit(PipMessage.Detach(host = this))
        }
    }

    internal fun isCurrent(
        report: Report,
    ) = report.host === host && report.host.isCurrent && report.session == session.value

    internal fun accept(
        event: PictureInPictureHostEvent,
    ) {
        when (event) {
            is PictureInPictureHostEvent.CapabilitiesChanged -> observable.value = event.capabilities.copy(
                presentation = state.value.presentation,
                lastExit = state.value.lastExit,
            )
            is PictureInPictureHostEvent.PresentationChanged -> presentationChanged(event = event)
            is PictureInPictureHostEvent.UserLeftApp -> if (event.requestEntry && state.value.canRequestEnter) start(enter = true)
            TransitionFailed -> if (state.value.presentation == VideoPresentation.Restoring) failTransition() else entryFailed()
            PictureInPictureHostEvent.EntryFailed -> entryFailed()
            PictureInPictureHostEvent.RestoreFailed -> if (state.value.presentation == VideoPresentation.Restoring) failTransition()
        }
    }

    private fun entryFailed() {
        when (state.value.presentation) {
            VideoPresentation.Entering -> failTransition()
            VideoPresentation.Inline -> {
                // AVKit can fail before willStart.
                if (entry == null) entry = EntryAttempt(host = host, session = session.value)
                failEntry()
            }
            else -> Unit
        }
    }

    private fun presentationChanged(
        event: PictureInPictureHostEvent.PresentationChanged,
    ) {
        val presentation = event.presentation
        if (presentation == VideoPresentation.Entering && attempt == null) {
            start(enter = true, systemInitiated = true)
            return
        }
        if (presentation == supersededTarget && attempt != null) {
            supersededTarget = null
            return
        }
        val previous = state.value.presentation
        val lastExit = when {
            presentation != VideoPresentation.Inline || previous == VideoPresentation.Inline -> state.value.lastExit
            event.exit != null -> event.exit
            previous == VideoPresentation.Restoring -> PictureInPictureExit.Restored
            else -> PictureInPictureExit.Unknown
        }
        observable.value = state.value.copy(presentation = presentation, lastExit = lastExit)
        if (presentation == VideoPresentation.Active || presentation == VideoPresentation.Inline) {
            val success = previous == VideoPresentation.Entering && presentation == VideoPresentation.Active ||
                previous == VideoPresentation.Restoring && presentation == VideoPresentation.Inline
            settle(result = if (success) PictureInPictureResult.Completed else PictureInPictureResult.Failed)
            if (presentation == VideoPresentation.Active) entry = null
            else if (previous == VideoPresentation.Entering) failEntry()
        }
    }

    fun bind(
        capabilities: PictureInPictureState,
        transition: (enter: Boolean) -> Boolean,
        openSettings: () -> Unit = {},
    ): Binding = Binding(transition = transition, settings = openSettings).also { binding ->
        do {
            val previous = latestBinding.value
            if (previous === Released) return@also
        } while (!latestBinding.compareAndSet(expect = previous, update = binding))
        submit(PipMessage.Attach(host = binding, capabilities = capabilities))
    }

    fun openSettings() {
        submit(PipMessage.OpenSettings)
    }

    internal fun process(
        message: PipMessage,
    ) {
        when (message) {
            is PipMessage.Attach -> if (!closed && message.host.isCurrent) {
                reset()
                host = message.host
                observable.value = message.capabilities
            }
            is PipMessage.Detach -> if (host === message.host) reset()
            is PipMessage.Request -> if (message.result.isActive && message.host.isCurrent && host === message.host) {
                start(enter = message.enter, waiter = message.result)
            } else message.result.complete(value = PictureInPictureResult.Unavailable)
            is PipMessage.Timeout -> if (attempt === message.token) failTransition()
            PipMessage.OpenSettings -> if (state.value.canOpenSettings && host?.isCurrent == true) {
                runCatching { host?.settings?.invoke() }
            }
        }
    }

    /** Both requests return Unavailable on closed admission, Failed on interrupted transitions
     * or timeout, and propagate cancellation of the caller or session. */
    suspend fun requestEnter() = request(enter = true)
    suspend fun requestRestore() = request(enter = false)

    private suspend fun request(
        enter: Boolean,
    ): PictureInPictureResult {
        val binding = latestBinding.value as? Binding ?: return PictureInPictureResult.Unavailable
        val result = CompletableDeferred<PictureInPictureResult>(parent = scope.coroutineContext[Job])
        try {
            if (!submit(PipMessage.Request(host = binding, enter = enter, result = result))) {
                return PictureInPictureResult.Unavailable
            }
            return withTimeoutOrNull(timeMillis = 4000) { result.await() } ?: PictureInPictureResult.Failed
        } finally {
            result.cancel()
        }
    }

    private fun start(
        enter: Boolean,
        waiter: CompletableDeferred<PictureInPictureResult>? = null,
        systemInitiated: Boolean = false,
    ) {
        val current = state.value
        val moving = if (enter) VideoPresentation.Entering else VideoPresentation.Restoring
        val target = if (enter) VideoPresentation.Active else VideoPresentation.Inline
        when {
            current.presentation == target -> waiter?.complete(value = PictureInPictureResult.AlreadyInState)
            !current.available || !systemInitiated && !(if (enter) current.canEnter else current.canRestore) ->
                waiter?.complete(value = PictureInPictureResult.Unavailable)

            current.presentation == moving && attempt != null -> waiter?.let { waiters += it }
            else -> {
                val superseding = attempt != null
                settle(result = PictureInPictureResult.Failed)
                if (superseding) supersededTarget = if (enter) VideoPresentation.Inline else VideoPresentation.Active
                waiter?.let { waiters += it }
                val token = if (enter) EntryAttempt(host = host, session = session.value) else Any()
                entry = token as? EntryAttempt
                attempt = token
                observable.value = current.copy(presentation = moving)
                timer = scope.launch {
                    delay(timeMillis = 3000)
                    submit(PipMessage.Timeout(token = token))
                }
                if (!systemInitiated && runCatching { host?.transition?.invoke(enter) }.getOrNull() != true) failTransition()
            }
        }
    }

    internal fun autoEnter() {
        val current = state.value
        if (current.available && (current.systemAutoEntry || current.canEnter)) {
            start(enter = true, systemInitiated = current.systemAutoEntry)
        } else {
            if (entry == null || entry?.outcome == EntryOutcome.Retired) {
                entry = EntryAttempt(host = host, session = session.value)
            }
            failEntry()
        }
    }

    private fun failTransition() {
        val entering = state.value.presentation == VideoPresentation.Entering
        observable.value =
            state.value.copy(presentation = if (entering) VideoPresentation.Inline else VideoPresentation.Active)
        settle(result = PictureInPictureResult.Failed)
        if (entering) failEntry()
    }

    private fun settle(
        result: PictureInPictureResult,
    ) {
        val pending = waiters.toList()
        waiters.clear()
        val timeout = timer
        timer = null
        attempt = null
        supersededTarget = null
        val steps = buildList<() -> Unit> {
            add { timeout?.cancel() }
            pending.forEach { waiter -> add { waiter.complete(value = result) } }
        }
        closeResources(steps = steps.toTypedArray())
    }

    internal fun retireEntry() {
        // Remember this attempt until a new entry starts. Duplicate AVKit failures may arrive
        // after foreground return, including after the presentation has already become Inline.
        entry?.outcome = EntryOutcome.Retired
    }

    private fun failEntry() {
        val current = entry ?: return
        if (current.outcome != EntryOutcome.Pending || !isCurrent(entry = current)) return
        current.outcome = EntryOutcome.Failed
    }

    internal fun isCurrent(
        entry: EntryAttempt,
    ) = entry.session == session.value && entry.host === host && entry.host === latestBinding.value

    internal fun replaceVideoSession() {
        entry = null
        if (attempt != null) {
            val wasEntering = state.value.presentation == VideoPresentation.Entering
            settle(result = PictureInPictureResult.Failed)
            observable.value = state.value.copy(presentation = if (wasEntering) VideoPresentation.Inline else VideoPresentation.Active)
        }
        session.value++
    }

    private fun reset() {
        entry = null
        try {
            settle(result = PictureInPictureResult.Failed)
        } finally {
            host = null
            observable.value = PictureInPictureState()
        }
    }

    companion object {
        val Unsupported = PictureInPictureController(
            submit = { false },
            reportHost = {},
            scope = CoroutineScope(context = kotlinx.coroutines.Dispatchers.Default),
        ).apply { close() }
    }

    internal fun close() {
        latestBinding.value = Released
        closed = true
        reset()
    }
}
