package kplayer.core.player

import kplayer.core.event.PlaybackAction

/** The document has one Media Session. The last KPlayer to play owns its transport handlers. */
class BrowserTransport(
    private val dispatch: (PlaybackAction) -> Unit,
    private val position: () -> Long,
) {
    fun claim() {
        if (active === this) return
        active = this
        installHandlers { action, seconds ->
            if (active === this) when (action) {
                0 -> dispatch(PlaybackAction.Play)
                1 -> dispatch(PlaybackAction.Pause)
                2 -> dispatch(PlaybackAction.Stop)
                3 -> dispatch(PlaybackAction.SeekTo(positionMs = (seconds * 1000).toLong().coerceAtLeast(minimumValue = 0)))
                4 -> dispatch(PlaybackAction.SeekTo(positionMs = (position() + (seconds * 1000).toLong()).coerceAtLeast(minimumValue = 0)))
            }
        }
    }

    fun release() {
        if (active === this) {
            active = null
            installHandlers(send = null)
        }
    }

    private companion object {
        var active: BrowserTransport? = null
    }
}

private fun installHandlers(
    send: ((Int, Double) -> Unit)?,
): Unit = js(code = """{
    const session = navigator.mediaSession;
    if (!session) return;
    const handlers = {
        play: () => send(0, 0), pause: () => send(1, 0), stop: () => send(2, 0),
        seekto: d => send(3, d.seekTime),
        seekbackward: d => send(4, -(d.seekOffset || 10)),
        seekforward: d => send(4, d.seekOffset || 10)
    };
    for (const action of Object.keys(handlers)) {
        try { session.setActionHandler(action, send ? handlers[action] : null); }
        catch (e) { if (e.name !== 'NotSupportedError') throw e; }
    }
}""")
