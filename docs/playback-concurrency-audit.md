# Playback audit

The references below name symbols in the original implementation at commit `0e79c67`. Tests in the last column describe the required observable result.

| Severity | Location and failure sequence | Invariant and correction | Verification |
|---|---|---|---|
| Critical | core, EngineMediaPlayer.execute, runAction and releaseInternal. Independent launches race on a pool. If pause throws, native release and child cancellation are skipped. Parent cancellation can also discard the queued release. | A single ordered consumer owns effects and performs terminal cleanup even on failure. | Concurrent commands and release, failed cleanup, cancelled parent. |
| High | core, EngineMediaPlayer.onEngineFailure and registerAttempt. A delayed reload of A can execute after B. Duplicate faults start independent timers. | Bind delayed work to its source and operation. Recheck at execution. | Virtual-time retry, replace, stop and release. |
| High | core, PlaybackStateMachine.buildGraph and onEvent. Playing lacks a load edge. Released accepts both load and global failure. Seek pretends to have reached its target. | Accept replacement in every live state, make release absorbing and distinguish command targets from measured position. | Load from Playing, same URL twice, callbacks after release, delayed seek. |
| High | core, EngineMediaPlayer.onEngineEvent. Ready enqueues play against whichever source is current later. Pause never updates playWhenReady. | Record intent independently of activity. Apply autoplay once when current preparation succeeds. | Pause before ready, duplicate readiness. |
| High | audio/video, ExoAudioEngine and ExoVideoEngine.playerListener. Separate callbacks project isPlaying false during a stall into Paused. | Read the coherent Player snapshot on its application Looper. Focus ownership belongs to the session. | Ready while paused, buffer, suppression and end batches. |
| High | audio/video, AvAudioEngine and AvVideoEngine.itemStatusObserver, rateObserver. The outgoing observer reads the incoming item. Rate alone cannot distinguish waiting. Video registers playbackLikelyToKeepUp but BufferingObserver checks playbackBufferEmpty. | Capture the item and registration, observe timeControlStatus, remove the exact registered observer. | Alternate items and wait/play/pause/end, delayed subtitle and notification. |
| High | audio/video, HtmlAudioEngine and HtmlVideoEngine.play. Promise rejection after pause or replacement reports a fault on the new operation. GStreamer bus listeners and queued desktop polls also cross source changes. | Bind events at registration, invalidate pending play attempts, isolate native playback lifetimes. | Replace during promise rejection, bus dispatch and poll. |
| Critical | video, MediaFoundationVideoEngine.pumpFrame, setFrameOutputEnabled and teardownEngine. cancel(false) lets a running transfer retain a bitmap while another thread releases it. | Confine COM transport, polling, output toggles and destruction to their owning thread. | Toggle output and replace/release under load on Windows. |
| High | session, DefaultPlaybackInterruptionHandler.onBegan/onEnded and keepPlayingThrough. A later explicit pause can be undone. A preparing or stalled item can start during focus loss. Duck completion restores an obsolete volume. | Serialize policy changes with commands, retain current intention separately from suppression. | Overlap, manual pause/stop/load/volume while suppressed, denial on resume. |
| High | session, KMediaManager.release and KMediaManagerBuilder.build. Cancelling the caller scope kills sibling jobs and event forwarding, sometimes before terminal delivery. | Own child resources, unsubscribe before release and signal shutdown. | Release with shared parent and slow consumer. |
| High | core, AbstractMediaPlayer.outbox and MediaEventReporter.intake, session, KMediaManager.managerEvents. A blocked observer can accumulate unlimited events. | Bound queues, provide explicit overload behavior, and keep position as latest state. | Slow collector and producer burst. |
| High | ui, NativeVideoSurface.android/ios/wasmJs. Native transport operates directly on the renderer. | Route transport through the managed command path. | Focus-denied play from each control path. |

## Platform evidence

Media3 1.10.0 is pinned in gradle/libs.versions.toml. Its listener batch supports a coherent read of playback state, readiness, suppression and actual activity. A position discontinuity describes a timeline change and need not mean a decoded frame is visible. [Media3 player events](https://developer.android.com/media/media3/exoplayer/listening-to-player-events)

AVPlayerItem owns readiness, duration, outputs and end notifications. AVPlayer owns transport and waiting/playing/paused activity. [AVPlayer time control](https://developer.apple.com/documentation/avfoundation/avplayer/timecontrolstatus-swift.property)

The browser queues media tasks and separately settles pending play promises, including aborts on load or pause. [HTML media specification](https://html.spec.whatwg.org/multipage/media.html)

## Source locations in the audited revision

| Source path | Lines |
|---|---|
| `audio/src/androidMain/kotlin/kplayer/audioplayer/ExoAudioEngine.kt` | 31 |
| `audio/src/iosMain/kotlin/kplayer/audioplayer/AvAudioEngine.kt` | 51 |
| `audio/src/jvmMain/kotlin/kplayer/audioplayer/GStreamerAudioEngine.kt` | 34 |
| `audio/src/wasmJsMain/kotlin/kplayer/audioplayer/HtmlAudioEngine.kt` | 26 |
| `core/src/commonMain/kotlin/kplayer/core/player/AbstractMediaPlayer.kt` | 55, 115 |
| `core/src/commonMain/kotlin/kplayer/core/player/EngineMediaPlayer.kt` | 134, 190, 267, 295, 339 |
| `core/src/commonMain/kotlin/kplayer/core/player/MediaEventReporter.kt` | 61 |
| `core/src/commonMain/kotlin/kplayer/core/player/PlaybackStateMachine.kt` | 119 |
| `session/src/commonMain/kotlin/kplayer/engine/KMediaManager.kt` | 46 |
| `session/src/commonMain/kotlin/kplayer/interruption/DefaultPlaybackInterruptionHandler.kt` | 88, 110, 152 |
| `ui/src/androidMain/kotlin/kplayer/ui/NativeVideoSurface.android.kt` | 48 |
| `ui/src/commonMain/kotlin/kplayer/ui/NativeVideoSurface.kt` | 29 |
| `ui/src/iosMain/kotlin/kplayer/ui/NativeVideoSurface.ios.kt` | 35 |
| `ui/src/jvmMain/kotlin/kplayer/ui/NativeVideoSurface.jvm.kt` | 29 |
| `ui/src/wasmJsMain/kotlin/kplayer/ui/NativeVideoSurface.wasmJs.kt` | 65 |
| `video/src/androidMain/kotlin/kplayer/videoplayer/ExoVideoEngine.kt` | 31 |
| `video/src/iosMain/kotlin/kplayer/videoplayer/AvVideoEngine.kt` | 62 |
| `video/src/jvmMain/kotlin/kplayer/videoplayer/AvFoundationVideoEngine.kt` | 500 |
| `video/src/jvmMain/kotlin/kplayer/videoplayer/GStreamerVideoEngine.kt` | 51 |
| `video/src/jvmMain/kotlin/kplayer/videoplayer/MediaFoundationVideoEngine.kt` | 302, 374 |
| `video/src/wasmJsMain/kotlin/kplayer/videoplayer/HtmlVideoEngine.kt` | 24 |
