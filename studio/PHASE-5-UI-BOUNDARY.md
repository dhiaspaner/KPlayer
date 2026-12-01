# Playback presentation boundary

This is the Phase 4 design record. The production Studio host now supplies these values from KPlayer. See the [implemented integration and verification](INTEGRATION.md).

## Values supplied to the UI

| Input | Meaning for the renderer | Integration work |
| --- | --- | --- |
| `Session.media`, `part` | Display title, bundled art, kind, source label, duration and zero-based episode or chapter index. | Map a selected source and part to presentation metadata. Catalog fixtures currently supply whole-minute durations. Expose measured millisecond durations here when available. |
| `mode`, `live`, `failureDetail` | Loading, ready, playing, paused, buffering, interrupted, failure, completed, stopped, released or live. Live is also a source characteristic and survives a pause. Active error detail appears in the inspector. | Publish the observed state and a user-readable error. The fixture reducer is the current owner of transitions. |
| `position`, `bufferedMs` | Current position and optional buffered endpoint, both in milliseconds. A null buffer means unknown. The timeline holds an in-progress drag locally and displays its target before release. | Supply actual observations. A live source has no finite seek range in this prototype. The reusable timeline also accepts an unknown total duration. |
| `speed`, `volume`, `Capabilities` | Speed multiplier, normalized volume and availability of transport, seeking, speed, volume and fullscreen. | Populate each flag from the source and host. Replace the fixture rate list with the supported rates. Provide disabled transport during loading and buffering. |
| `DiagnosticEvent` and inspector facts | A unique event ID, display timestamp, severity, name and expandable detail. The inspector accepts events in chronological order and presents the newest first. | Supply ordered observations with stable IDs, even when timestamps coincide. Replace the example session ID, broadcast statistics, source descriptor and session facts. |

## Actions leaving the screens

| Callback or action | Contract |
| --- | --- |
| Details play or resume, including a part index | Request the selected item and part. The shell currently chooses a remembered position and adds a history entry. Future session ownership should resolve resume position and publish the accepted selection. |
| `PlayerAction.Toggle` | The play/pause button, mini-player and feedback action share this intent. Resolve play, pause, resume, replay or retry using the current authoritative state and capabilities. Publish the resulting state when observed. |
| `PlayerAction.Seek(ms)` | Commit the target on timeline release or accessibility/keyboard adjustment. Skip buttons use the same action with an absolute target. The timeline exposes start and update callbacks if an integration later needs scrubbing notifications. |
| `PlayerAction.SetSpeed(rate)`, `SetVolume(level)` | Request a supported multiplier or volume in the range 0–1. Feed accepted values back to the controls. |
| `PlayerAction.SelectPart(index)` | Change the episode or chapter. The fixture starts the selected part at zero. |
| `PlayerAction.Preview(state)` | Fixture-only state picker in the video options dialog. Keep this separate from production commands. |
| `onFullscreen(Boolean)` | A host presentation callback. Desktop currently changes window placement. |
| Inspector copy, clear and filter | Copy formats the visible diagnostic view and sends text to the host clipboard. Clear and filter affect the local view of a trace. |

Minimize, expand, back, scroll restoration, appearance previews and event disclosure belong to the interface. Dismissing a mini-player currently clears its local fixture. Phase 5 needs an explicit product decision about dismissal and session lifetime. Playground uses its own sample trace, including error and interruption fixtures independent of any selected media. Library URL and file dialogs add local fixture entries only. [Playground and preferences](src/commonMain/kotlin/studio/ToolsScreens.kt) · [Library](src/commonMain/kotlin/studio/Library.kt)
