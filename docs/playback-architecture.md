# Playback execution and state contract

This contract covers the audio and video players shipped by KPlayer. The initial investigation records the original failures and their locations. [Initial audit](playback-concurrency-audit.md)

## Command and callback ordering

Public methods and `onAction` submit the same commands. A managed engine runs session authorization in the same consumer that applies the command. Compose dispatches through the public player. Lifecycle, route and focus observers submit policy work to that consumer. A remote-control integration using a native handle must send transport actions through the public player.

`EngineMediaPlayer` owns one coroutine consuming a FIFO channel. Admission to this channel orders commands, accepted native observations, session decisions, retry expirations and position samples. A producer's submissions retain their order. Concurrent producers race for admission. Native callbacks first enter their adapter's reporter, so a command can precede an observation from an earlier native call. A synchronous callback during an effect queues work and the effect returns before the consumer applies that work.

A single dispatcher alone cannot order coroutine launches, delayed retries and native callbacks as one operation. The channel supplies that order and a close operation racing safely with admission. The existing graph handles synchronous state transitions. Its lock only covers state reduction. Native calls, retry delays and event publication run outside that lock. Desktop decoder threads that require native thread identity have their own executor.

## State and transitions

`status` is the compatibility projection. `playWhenReady` is the current transport intention, initially true for the standard audio and video players. `details` carries the source generation, preparation, buffering, observed activity, session suppression, native suppression reason, native waiting reason, timeline type, seek target and recovery. A caller can inspect a prepared, suppressed player or a paused, buffering player directly. A duration of zero means unknown. A finite duration can describe a moving DVR window. details.isLive is nullable when the adapter lacks a timeline classification. The clock is a measurement in milliseconds.

The graph still defines legal status changes. Encoding suppression, a pending seek and the generation as graph nodes would require a separate node for each combination, including combinations that share every outgoing edge. The reducer therefore stores those facts in the same immutable state snapshot and guards native effects against the current snapshot. Terminal release remains an absorbing graph state.

| Trigger | Guard | State committed | Native effect or scheduled work |
|---|---|---|---|
| Load, including the same URL | Live, session authorizes | Next generation, source set, clock and duration reset, preparing and buffering, previous subtitle cleared | Pause outgoing item, bind a new source registration, prepare |
| Play | Authorized | Set play intention | Wait during preparation or session suppression. Otherwise play. Reload a stopped or failed source before allowing native playback. Rewind a completed item unless the user already sought |
| Pause | Live | Clear play intention | Request native pause |
| Current item ready | Preparing | Ready, duration recorded, preparation and recovery clear | Restore a saved VOD position and request play only if the latest intent permits |
| Native start or pause | Prepared current generation | Update activity and status, keep intention | Start or stop clock. Reassert pause if a late start conflicts with intent or suppression |
| Native waiting | Current active item | Waiting activity and optional native reason. Preserve intention, readiness and buffer measurements | Stop periodic position reads |
| Buffering begins | Current prepared item | Save preceding status, set buffering, retain position and intention | Stop periodic position reads |
| Buffering ends | Current stall | Restore prior projection, or Ready when resumption is suppressed. Clearing an initial buffer flag alone cannot complete preparation | Restart sampling for a restored Playing projection. Activity can remain Unknown until the engine confirms movement |
| Seek | Live | Publish the accepted target. Record a pending target when the adapter can acknowledge settlement | Issue native seek with the selected playback rate and preserve the play/pause intention. Read the resulting position. Only a completion or cancellation matching both source and request can clear the target |
| End | Prepared current item | Completed, ended activity, finite clock at duration | Stop timer. The next play can replay the item |
| Stop | Live | Invalidate generation, clear intent and reset clock | Cancel recovery, pause and rewind |
| Session interruption begins | Configured cause, first notification for that cause | Add suppression, preserve intention | Pause. Duck-only changes affect output volume |
| Interruption ends | Matching active cause | Remove the cause. The last cause releases suppression when policy, system hint and ownership permit | Reacquire before automatic play. A stricter policy or denial can require explicit play |
| Browser rejects autoplay | Prepared item, current play attempt | Ready with PlaybackBlocked as the reason | Wait for an explicit play gesture. Reuse the prepared item |
| Native load aborted | Current item | Stopped, generation invalidated | Cancel timers and ignore further callbacks from this registration |
| Native failure or thrown operation | Current generation or active command | Error with classified cause. A permitted retry marks recovery | Schedule one cancellable backoff. A faulted item reloads. A failed native action retries that operation |
| Retry expires | Still the current operation | A reload creates a fresh generation. A successful transport recovery clears its error | Re-enter the consumer. Known live streams resume at the native default. A finite timeline with no live indication restores its last observed position, bounded by the new duration. An explicit seek during recovery takes precedence |
| Release or parent cancellation | Live | Released after teardown | Close admission, cancel owned timers, pause, release engine and close session. Explicit release drains the admitted prefix. Parent cancellation may discard queued work |
| After Released | Any input | Same terminal snapshot | None |

A new load, stop or release invalidates previous source work. Each native registration captures its generation at creation. Source equality, including a repeated URL, has no bearing on identity. Unexpected readiness, duplicate stalls, stale source callbacks, old seek acknowledgements and expired retry tokens are ignored. An asynchronous seek on a polling backend can yield an old position initially. Media3's position discontinuity is a timeline change. A decoded-frame completion requires a different signal.

## Delivery, capacity and teardown

| Stream or resource | Producer and consumer | Lifetime and delivery |
|---|---|---|
| Player state | Graph to arbitrary readers | Conflated StateFlow. A collector can skip intermediate snapshots. The terminal snapshot stays readable |
| Public events | Playback consumer to each active subscriber | Hot SharedFlow, zero replay, FIFO per subscriber with a capacity of 1024. State reduction precedes publication. Reading state from a collector can see a later revision. A denial is an event even when state stays unchanged |
| Native observations | Item listeners, DOM, native bus or polling worker to one player | Nonblocking channel of 1024. A generation-bound reporter shares its root's intake. The root is closed on teardown |
| Playback operations | Commands, native observations, session work and timers to one consumer | Nonblocking channel of 1024. On saturation admission closes with a failure. The consumer drains admitted work, reports the failure and tears down |
| Public subscriber overload | One subscriber's delivery channel | A lagging subscriber receives its accepted prefix followed by PlaybackEventOverflowException. Other subscribers continue. Read state before resubscribing. A subscription belongs to its collector and should be cancelled by its owner |
| Clock and seek samples | Player timer to consumer | At most one pending periodic tick and one delayed seek measurement. Playing schedules the next tick after the previous read. State is appropriate for rendering progress |
| Audio interruptions | Native callbacks to manager | Single-consumer channel of 64. Overflow terminates the managed session with a failure. SDK observers enqueue concurrent callbacks through the engine |
| Session state | Policy/configuration producer to the manager | Config is read at decision time. The active set is a conflated StateFlow. Cause notifications are ordered events. A player owns its child jobs and each registration it starts |
| Third-party player wrapper | Manager command FIFO and forwarding collector to externally implemented player | Bounded fallback of 1024. The third-party implementation owns its callback ordering, native cleanup and state semantics. Its direct methods cannot be intercepted |
| Frames and frame diagnostics | Decoder to render surface | Latest frame wins. The diagnostic state retains the first error for the source. Three frame slots are recycled. readPixels pins a slot while the renderer copies it. The producer drops frames when slots are busy. Applications retaining pixels must copy them inside readPixels |

Native listeners cannot suspend for a slow observer. Each public subscriber therefore has its own bounded queue. Overflow isolates that subscriber. Overflow at a shared intake makes the order of future effects unreliable, so the built-in player closes admission, reports the error and releases resources. Position sampling schedules one tick at a time. Render surfaces poll the latest frame and never queue a frame for each display refresh.

Collectors are owned by their calling scopes. State and public events stay hot through release. Await `player.state.first { it.status == PlaybackStatus.Released }` when another resource depends on native teardown. Public events describe accepted observations and decisions. Event history, exact per-event state snapshots and replay to late subscribers are outside this API.

## Platform ownership

| Adapter | Execution, identity and cleanup |
|---|---|
| Media3 audio and video | Create on the main Looper. The player dispatcher always uses Main. The item carries its generation as mediaId. A per-item listener translates onEvents using readiness, playWhenReady, suppression and isPlaying. Idle has no pause meaning. Buffering and Ended take priority over isPlaying. KPlayer owns audio focus, and surface detach precedes engine release |
| iOS AVFoundation | The main dispatcher owns transport, registrations and rendering. Item status and likely-to-keep-up observations capture the actual item. Player timeControlStatus and reasonForWaitingToPlay supply waiting activity and its cause. Item buffering is independent. An available access log supplies LIVE, VOD or FILE at readiness. An item-filtered notification owns completion. The item owns its legible output. Source replacement and release remove registrations and outputs. The shared clock polls currentTime. There is no periodic AVPlayer time observer to remove |
| macOS AVFoundation | A single scheduled thread owns retained Objective-C objects, state polls, output/sample extraction, transport and destruction. Completion is inferred from clock and duration within a tolerance. Very short intermediate states can fall between polls |
| Media Foundation | A single worker owns COM initialization, media engine, polling, WIC bitmap transfers and teardown. Frame-server output and transport share the worker. The COM notification sink is retained with the engine. Windows runtime verification is listed separately |
| GStreamer | A separate playbin, bus listeners and video appsink belong to each source. PAUSED preroll supplies readiness. Only the pipeline's own state changes supply activity. A one-shot metadata read queries duration and live latency. Its owner waits for an admitted read before disposing the pipeline. Appsink consumes and disposes samples on the streaming thread. Disconnect, transition to NULL and dispose on replacement or release |
| Browser | The DOM event loop owns the element. Replacing its resource removes listeners, aborts selection through load(), and binds fresh listeners. Play promises retain their attempt and registration. Pause, a newer play, source change and release invalidate older attempts. Managed browser players route supported Media Session transport handlers through onAction. The last player to claim the document session handles its controls |
| Surfaces | Android and iOS attach on the UI thread. The view owns the detach callback, the engine owns final disconnection. Web borrows the engine's element. Desktop surfaces read published frame data. SDK transport uses common controls. The optional PictureInPictureHost retains the AVKit controller and enables native PiP controls. Automatic Now Playing integration stays disabled |

The platform semantics behind these mappings are documented by the platform owners. [Media3 event batches](https://developer.android.com/media/media3/exoplayer/listening-to-player-events) · [Media3 live timeline](https://developer.android.com/media/media3/exoplayer/live-streaming) · [AVPlayer waiting](https://developer.apple.com/documentation/avfoundation/avplayer/reasonforwaitingtoplay) · [AVPlayer timeline type](https://developer.apple.com/documentation/avfoundation/avplayeritemaccesslogevent/playbacktype) · [GStreamer bus](https://gstreamer.freedesktop.org/documentation/application-development/basics/bus.html) · [Media Foundation and COM](https://learn.microsoft.com/en-us/windows/win32/medfound/media-foundation-and-com) · [HTML media resource selection](https://html.spec.whatwg.org/multipage/media.html) · [Media Session](https://www.w3.org/TR/mediasession/)

## Migration

- Public player commands keep their signatures. Command return means submission. Read the state for completion or native activity. Use playWhenReady for intent, and details.activity for observations. PlaybackStatus.Playing can also describe the compatibility projection restored after a stall.
- Custom MediaEngine implementations must implement setSource(source, generation) and capture reporter.forGeneration(generation) in each listener, poll and completion. Generation zero is reserved for pre-load diagnostics and standalone engine tests. The optional seek callback reports true for completion or false for cancellation. Both outcomes clear the current pending request. Polling engines can keep implementing only the single-argument seek.
- Custom PlayerState implementations must store and propagate the new PlaybackDetails argument to copyBase. Recompile consumers of the SDK data classes and interface implementations.
- Event consumers can see new intention, suppression, seek and recovery events. Collectors that require an audit log must persist events as they arrive and handle overflow. Native handles exposed for rendering or metadata remain owned by their platform adapter.
- Desktop renderers should access pixels through VideoFrame.readPixels. Keep an independent copy when pixel data must survive recycling.
- showNativeControls now requests SDK-controlled transport on the built-in surface. An application providing a custom render surface owns controls it attaches. The deprecated allowsPip setting is retained for source compatibility.

## Verification by invariant

The seeded model drives 1,500 commands and observations, including repeated loads of the same URL. It compares source and intention after each step and checks that an old reporter leaves the entire snapshot unchanged. The JVM stress suite runs 20 rounds with eight real producer threads and a pool-backed player. The fake checks for overlapping engine entry and access after native release.

| Acceptance criterion | Executable evidence |
|---|---|
| 1–2. Native access ends at an idempotent release | PlaybackConcurrencyTest races producers with release and cancels the parent. EngineMediaPlayerTest covers a throwing native pause, late readiness and replay after completion |
| 3. Only the current registration can update state | reentrantPrepareAndSupersededCallbacksHaveSourceIdentity, stoppedGenerationCannotRestartOrScheduleRecovery, the randomized model and same-URL native integration tests |
| 4. Superseded work loses authority | replacementCancelsFailedSourceRetry, releaseCancelsAnEarlierCommandsPendingNativeRetry, onlyLatestSeekCompletionCanRefreshPosition pauseSupersedesARetryingSeekWithoutStrandingTheStateInError and recoveryUsesTheLiveEdgeForDvrAndRestoresVodPosition |
| 5. Native callback ordering has a defined meaning | FakeMediaEngine can report synchronously inside prepare. Media3PlaybackTest checks its application Looper and media ID. IosVideoPlayerCouplingTest drives real KVO, end notifications and stop ordering |
| 6. Latest explicit intent survives interruption | interruptionChainRespectsExplicitPauseDuringPreparation, deniedPlayDuringPreparationPreventsLaterAutoplay, manualVolumeWhileDuckedBecomesTheRestoredVolume and the overlapping background/focus cases in DefaultPlaybackInterruptionHandlerTest |
| 7. Intent and observed activity are independent | pauseDuringPreparationVetoesAutoplay, focusMayResumeWhilePreparedItemIsStillBuffering, blockedAutoplayCanPlayThePreparedItemAfterAGesture nativeWaitingRetainsItsReasonAndDoesNotImplyBufferStarvation and the deferred-seek cases |
| 8. Owned work and observers have a shutdown boundary | parentCancellationReleasesEvenWithAnOutstandingNativeCallback, SurfaceAttachmentsTest, frame-output attachment tests, and terminalEventReachesManagerAfterNativeCleanup |
| 9. Native thread constraints | Media3PlaybackTest, the real macOS AVFoundation frame/poll suites, GStreamerAudioTest and NativeVideoReplacementTest. The Media Foundation case requires a Windows host |
| 10. SDK commands share session authorization | KMediaManagerAudioFocusTest and KMediaManagerEventPassthroughTest exercise named methods, onAction and access through the wrapped built-in player. OS media keys, physical routing and each platform's rendered controls require additional device-level coverage |
| 11. Critical delivery | KMediaManagerEventPassthroughTest verifies ordered bursts of 500 engine cues and 500 denied commands and observes terminal release |
| 12. Slow consumers have bounded cost | PlaybackEventStreamTest verifies an ordered prefix followed by an explicit overflow. FrameBufferTest pins an old frame while 20 newer frames are published |
| 13. State and events have separate read contracts | Graph tests assert committed snapshots. Manager passthrough tests assert the event sequence separately. Subscribers needing an exact historical snapshot must record it through a different API |

## Changed implementation areas

| Module | Production entry points |
|---|---|
| core | EngineMediaPlayer, AbstractMediaPlayer, PlaybackStateMachine, MediaEngine, MediaEventReporter, PlaybackEventStream, PlaybackSessionPolicy, SurfaceAttachments, BrowserTransport, PlaybackDetails and PlaybackEvent |
| audio | AudioPlayerState and the Media3, iOS AVPlayer, GStreamer and HTML adapters and player factories |
| video | VideoPlayerState, platform adapters and factories, DesktopPollingEngine, Media Foundation initialization, VideoFrame/FrameBuffer, render attachment and subtitle ownership |
| session | KMediaManager, its builder, AudioSessionCoordinator, DefaultPlaybackInterruptionHandler, mobile audio sessions, InterruptionInbox, and desktop lifecycle and route observers |
| ui | NativeVideoSurface and its platform implementations, FlexibleVideoPlayer, transport state/controls, managed AVKit options and frame conversion |
| build and tests | Android instrumentation dependencies and runner, simulator selection, cross-platform fixture, CI and tests in core, audio, video and session |


<details>
<summary>Changed files by directory</summary>

| Directory | Files |
|---|---|
| `.` | `README.md` |
| `.github/workflows` | `gradle.yml` |
| `audio` | `README.md`, `build.gradle.kts` |
| `audio/src/androidDeviceTest/kotlin/kplayer/audioplayer` | `Media3PlaybackTest.kt` |
| `audio/src/androidMain/kotlin/kplayer` | `AndroidAudioPlayer.kt` |
| `audio/src/androidMain/kotlin/kplayer/audioplayer` | `ExoAudioEngine.kt` |
| `audio/src/commonMain/kotlin/kplayer/audioplayer` | `AudioPlayerState.kt` |
| `audio/src/commonTest/kotlin/kplayer/audioplayer` | `AudioPlayerStateMachineTest.kt`, `EngineMediaPlayerTest.kt`, `FakeMediaEngine.kt` |
| `audio/src/iosMain/kotlin/kplayer` | `IosAudioPlayer.kt` |
| `audio/src/iosMain/kotlin/kplayer/audioplayer` | `AudioKvoObservers.kt`, `AvAudioEngine.kt` |
| `audio/src/jvmMain/kotlin/kplayer/audioplayer` | `AudioPlayer.jvm.kt`, `GStreamerAudioEngine.kt` |
| `audio/src/jvmTest/kotlin/kplayer/audioplayer` | `GStreamerAudioTest.kt`, `PlaybackConcurrencyTest.kt` |
| `audio/src/wasmJsMain/kotlin/kplayer/audioplayer` | `AudioPlayer.wasmJs.kt`, `HtmlAudioEngine.kt` |
| `audio/src/wasmJsTest/kotlin/kplayer/audioplayer` | `HtmlAudioEngineTest.kt` |
| `core` | `README.md` |
| `core/src/commonMain/kotlin/kplayer/core` | `MediaPlayer.kt` |
| `core/src/commonMain/kotlin/kplayer/core/event` | `PlaybackEvent.kt` |
| `core/src/commonMain/kotlin/kplayer/core/player` | `AbstractMediaPlayer.kt`, `EngineMediaPlayer.kt`, `MediaEngine.kt`, `MediaEventReporter.kt`, `PlaybackEventStream.kt`, `PlaybackRetryPolicy.kt`, `PlaybackSessionPolicy.kt`, `PlaybackStateMachine.kt`, `ResourceCleanup.kt`, `SurfaceAttachments.kt` |
| `core/src/commonMain/kotlin/kplayer/core/state` | `PlaybackState.kt`, `PlayerState.kt`, `Utils.kt` |
| `core/src/commonTest/kotlin/kplayer/core/player` | `PlaybackEventStreamTest.kt`, `SurfaceAttachmentsTest.kt` |
| `core/src/jvmMain/kotlin/kplayer/core/player` | `NativeReadOnce.kt` |
| `core/src/jvmTest/kotlin/kplayer/core/player` | `NativeReadOnceTest.kt` |
| `core/src/wasmJsMain/kotlin/kplayer/core/player` | `BrowserTransport.kt` |
| `docs` | `playback-architecture.md`, `playback-concurrency-audit.md` |
| `session` | `README.md` |
| `session/src/androidMain/kotlin/kplayer/core/audio` | `AudioFocusController.android.kt` |
| `session/src/commonMain/kotlin/kplayer/core/audio` | `AudioSession.kt`, `InterruptionInbox.kt` |
| `session/src/commonMain/kotlin/kplayer/engine` | `AudioSessionCoordinator.kt`, `KMediaManager.kt` |
| `session/src/commonMain/kotlin/kplayer/engine/dsl` | `KMediaManagerBuilder.kt` |
| `session/src/commonMain/kotlin/kplayer/interruption` | `DefaultPlaybackInterruptionHandler.kt` |
| `session/src/commonTest/kotlin/kplayer` | `FakeMediaEngine.kt`, `FakePlayer.kt`, `KMediaManagerAudioFocusTest.kt`, `KMediaManagerEventPassthroughTest.kt` |
| `session/src/iosMain/kotlin/kplayer/core/audio` | `AudioFocusController.ios.kt` |
| `session/src/iosTest/kotlin/kplayer/core/audio` | `IosAudioSessionInterruptionTest.kt` |
| `session/src/jvmMain/kotlin/kplayer/observers` | `HardwareObserver.jvm.kt`, `LifecycleObserver.jvm.kt` |
| `ui` | `README.md` |
| `ui/src/androidMain/kotlin/kplayer/ui` | `NativeVideoSurface.android.kt` |
| `ui/src/commonMain/kotlin/kplayer/ui` | `FlexibleVideoPlayer.kt`, `NativeVideoSurface.kt`, `PlayerControls.kt`, `PlayerState.kt`, `VideoSurfaceConfig.kt` |
| `ui/src/commonMain/kotlin/kplayer/ui/template` | `DefaultControlsTemplate.kt` |
| `ui/src/iosMain/kotlin/kplayer/ui` | `NativeVideoSurface.ios.kt` |
| `ui/src/jvmMain/kotlin/kplayer/ui` | `NativeVideoSurface.jvm.kt` |
| `ui/src/skikoMain/kotlin/kplayer/ui` | `ComposeVideoFrameSurface.kt` |
| `ui/src/wasmJsMain/kotlin/kplayer/ui` | `NativeVideoSurface.wasmJs.kt` |
| `video` | `README.md`, `build.gradle.kts` |
| `video/src/androidMain/kotlin/kplayer` | `AndroidVideoPlayer.kt` |
| `video/src/androidMain/kotlin/kplayer/videoplayer` | `ExoVideoEngine.kt`, `VideoPlayer.android.kt` |
| `video/src/commonMain/kotlin/kplayer/videoplayer` | `VideoPlayerState.kt` |
| `video/src/commonMain/kotlin/kplayer/videoplayer/frame` | `FrameOutputFailures.kt`, `VideoFrame.kt` |
| `video/src/commonTest/kotlin/kplayer` | `SampleVideo.kt` |
| `video/src/commonTest/kotlin/kplayer/videoplayer/frame` | `FrameBufferTest.kt` |
| `video/src/iosMain/kotlin/kplayer` | `IosVideoPlayer.kt`, `RateObserver.kt` |
| `video/src/iosMain/kotlin/kplayer/videoplayer` | `AvVideoEngine.kt` |
| `video/src/iosTest` | `sample.base64 (removed)` |
| `video/src/iosTest/kotlin` | `IosVideoPlayerCouplingTest.kt`, `TestResourceLoaderDelegate.kt` |
| `video/src/jvmMain/kotlin/kplayer/videoplayer` | `AvFoundationVideoEngine.kt`, `DesktopPollingEngine.kt`, `GStreamerVideoEngine.kt`, `MediaFoundationVideoEngine.kt`, `VideoPlayer.jvm.kt` |
| `video/src/jvmMain/kotlin/kplayer/videoplayer/win` | `MediaFoundation.kt` |
| `video/src/jvmTest/kotlin/kplayer/videoplayer` | `NativeVideoReplacementTest.kt` |
| `video/src/wasmJsMain/kotlin/kplayer/videoplayer` | `HtmlVideoEngine.kt`, `VideoPlayer.wasmJs.kt` |

</details>

Run the common and platform matrix with the following command from the repository root. Android instrumentation needs a running device and Chrome is required for browser tests. The video simulator task targets a booted iPhone by default. Pass `-Pkplayer.iosSimulator=<UDID>` to select a specific booted device. On Homebrew arm64 hosts JNA can need `JAVA_TOOL_OPTIONS=-Djna.library.path=/opt/homebrew/lib` to find GStreamer.

```sh
./gradlew jvmTest testAndroidHostTest iosSimulatorArm64Test wasmJsBrowserTest :audio:connectedAndroidDeviceTest
```

## Verification results, 2026-12-01

The table counts platform executions. Shared tests execute once per target. The host was arm64 macOS 26.2 with Xcode 26.2, GStreamer 1.28.7 and Chrome 158.

| Target | Passed | Skipped |
|---|---:|---:|
| JVM on macOS, including native Studio playback | 391 | 1 |
| Android host | 298 | 0 |
| Android 16 emulator, API 36 | 73 | 0 |
| iOS arm64 simulator, iPhone 17 Pro | 315 | 0 |
| WebAssembly in Chrome Headless | 280 | 0 |
| **Total** | **1,357** | **1** |

The single skipped execution is the Windows Media Foundation native test. The iOS device arm64 and Intel simulator source sets also compiled. Their binaries were not exercised on those architectures.

## Verification scope and outstanding platform evidence

The original common audio suite passed 59 tests. Four focused regressions then failed on the baseline before the execution model changed. They exercised a pause during preparation, loading a new item from Playing, source replacement during backoff and a throwing pause during release. Subsequent native runs exposed another error that a fake engine could not reproduce. Kotlin/Native can wrap the same AVPlayerItem in different Kotlin objects. Using native object equality for the item guard restored delivery of actual playing and paused observations on the simulator.

The Android instrumented test decodes a local PCM file on the application Looper. The Chrome tests exercise a real media element, repeated replacement and the ordering of play-promise rejections. Real AVPlayerItem tests on the iPhone simulator cover item replacement, starting, pausing, stopping and completion. The macOS JVM suite exercises AVFoundation frame extraction and GStreamer audio and video, including release with a rendered frame. Studio has additional opt-in tests for bundled media and its remote trailer, adaptive stream, live stream and audiobook. The remote catalog depends on the availability of its source URLs.

Windows Media Foundation requires a Windows runtime. Linux GStreamer requires a Linux host with its plugins and sinks. CI contains jobs for both targets. Neither target ran locally. The macOS GStreamer runs exercised the shared JVM adapter. Physical Bluetooth routes, simultaneous real phone calls, lock-screen media keys and device audio-focus contention remain device-level verification gaps. The session tests inject these notifications and overlapping sequences. The desktop pollers sample state at intervals and can miss shorter intermediate changes. Adapters that cannot identify a live window report an unknown timeline type.

To include both optional Studio tests after a previous cached JVM run, execute the following command on macOS with GStreamer and audio output available.

```sh
STUDIO_NATIVE_TEST=1 STUDIO_NETWORK_TEST=1 JAVA_TOOL_OPTIONS=-Djna.library.path=/opt/homebrew/lib ./gradlew :studio:jvmTest --rerun
```

## Picture in picture

Keep the player in the video session owner, for example an Android ViewModel.
Place `PictureInPictureHost(player = player) { … }` above the inline surface so
the host survives navigation. Release the player when the session ends.
Import `kplayer.videoplayer.pictureInPicture` and collect `player.pictureInPicture.state` to render a custom entry button when
`canRequestEnter` is true. Call the suspending `requestEnter()` or
`requestRestore()` from the button's coroutine scope. A completed result
requires a native confirmation. Transition failures leave playback errors
and the selected item in the playback session. Closing queue admission makes new requests
return `Unavailable`. Release settles an unfinished native transition with `Failed`.
Cancellation of the caller or session can cancel the waiting coroutine.

Studio's video screen uses this common policy inside its interruption config.

```kotlin
val policy = videoPlaybackPolicy {
    on(event = AppVisibility.Backgrounded, whenPlaying = true) {
        playback(decision = PlaybackDecision.Continue)
        presentation(decision = PresentationDecision.EnterPictureInPicture)
        ifPresentationUnavailable {
            playback(decision = PlaybackDecision.Pause)
            recovery(decision = ResumePolicy.Never)
        }
    }
}
val config = InterruptionConfig.StrictManualResume.copy(videoPolicy = policy)
```

The default recovery for a failed presentation inherits the configured background interruption policy. Omitted playback and recovery decisions inherit the corresponding interruption
config. Presentation defaults to KeepCurrent. Pending Play while buffering
qualifies for automatic entry. Android can specialize the generic background
rule for UserLeftApp and ScreenLocked. Focus loss and headphone disconnects
use the existing InterruptionCause events and resume arbitration.

The session processes host and lifecycle callbacks in mailbox acceptance order. Android
classifies screen lock at process stop. Its Activity leave hint and process background
notification can arrive separately. A queued leave hint selects the Home rule before the
generic pause commits. If a genuine generic pause has already run when the hint arrives,
the session keeps that pause during entry. Successful PiP entry can then resume playback
if the Home rule permits it and the user still wants to play. Entry failure applies the
fallback once. Foreground return ends this transition.

* **Android** uses ComponentActivity on API 26 and later. Declare
  `android:supportsPictureInPicture="true"` and handle
  `orientation|screenSize|smallestScreenSize|screenLayout` in the Activity
  manifest. The sample manifest also declares a package-visibility query for
  the per-app PiP settings action. Render just the video when the Activity is
  in PiP. The system provides the return-to-Activity control. Audio focus
  remains with the existing playback integration.
* **iOS** uses the retained AVPlayerViewController and its native entry and
  return controls. Enable Background Modes → Audio, AirPlay, and Picture in
  Picture in Xcode. Configure the application's playback audio session for
  background media. KPlayer's presentation host uses the existing session.
  Supply the host's `restore` callback if restoration requires navigation.
  Invoke its completion with the result once the inline screen is ready.
  AVPlayerViewController provides start, failure, stop and UI restoration
  callbacks. A generic stop has an unknown exit reason.
* **Desktop JVM** uses a floating, always-on-top Compose window when the live
  backend publishes frames. The window includes transport and Return to
  player controls. Both windows use the same session.
* **Web and unavailable desktop backends** report Unsupported. Inline
  playback keeps its existing behavior.
