# Studio playback integration

## Implementation plan

1. Put one session owner above navigation. Subscribe to the public player flows before loading and release the old engine before allocating its replacement.
2. Render the SDK's native surface inside the existing viewport. Derive both transport presentations, errors and Inspector values from the same session.
3. Resolve bundled, picked and remote sources at the platform boundary. Persist preferences and bookmarks only for stable catalog IDs.
4. Drive Playground from an explicitly acquired session and verify command forwarding, native playback, lifecycle and cleanup.

## Platform capability matrix

| Target | Audio / video engine | Sources and streaming | Interruption inputs | Surface and PiP |
| --- | --- | --- | --- | --- |
| Android | Media3 ExoPlayer for both | HTTP(S), files, content URI. The current Gradle dependencies include the progressive engine alone. | Audio focus, noisy route, process lifecycle | TextureView with Studio controls. Studio supplies activity-level PiP on eligible devices. |
| iOS | AVPlayer for both | HTTP(S), sandbox files, native HLS including live | AVAudioSession interruption, route and application lifecycle | AVPlayerViewController direct surface permits system PiP. Texture rendering lacks PiP. |
| macOS JVM | GStreamer playbin audio, AVFoundation video | Files and URLs. AVFoundation supports HLS. Audio codecs depend on installed plugins. | Window lifecycle and CoreAudio output changes, no mobile focus arbitration | SDK frame output inside Compose. Desktop window fullscreen. |
| Windows JVM | GStreamer audio, Media Foundation video | Files and URLs, OS codecs. Studio does not advertise adaptive streaming. | Window lifecycle, no mobile audio focus | SDK frame output. Desktop window fullscreen. |
| Linux JVM | GStreamer playbin and appsink | Files and URLs, formats depend on installed plugins. | Window lifecycle, no mobile audio focus | SDK frame output. Desktop window fullscreen. |
| Browser / Wasm | HTMLAudioElement and HTMLVideoElement | HTTP(S), picked File as blob URL. HLS depends on the browser's native decoder. | Document visibility, browser media and autoplay restrictions | DOM video with Compose chrome. SDK has no portable PiP command. |

All backends expose position, duration, speed, volume, status and a stream of playback events. Finite duration gates seeking. Zero duration can mean unknown. Buffering transitions are observable. Current engines do not populate a measured buffered endpoint. Interruption policies can influence pause, resume and volume; raw OS interruption causes are not generally forwarded through the public player event stream.

## Run Studio

| Host | Entry point |
| --- | --- |
| Desktop | Run `./gradlew :sample:run`. The `:studio:run` and `:studio:runStudio` tasks also open Studio. The view menu opens the component gallery. Install GStreamer with the plugins for the media you want to play for desktop audio and Linux video. |
| Android | Run `./gradlew :sample:installDebug` and launch **KPlayer Studio**. The single launcher opens Studio through MainActivity. |
| iOS | Open `sample/iosApp/iosApp.xcodeproj` and run the `iosApp` scheme. Its build phase embeds the Kotlin framework and Compose resources. |
| Web | Run `./gradlew :sample:wasmJsBrowserDevelopmentRun`. The default route opens Studio. Append `?legacy` for the original SDK sample. |

## Ownership and integration

The desktop application, Android activity-scoped ViewModel, iOS representable coordinator and browser document each own one `StudioPlayback`. These hosts call `close()` at teardown. Android retains its owner during activity recreation. Browsers can terminate a document without delivering an unload callback. The SDK handles its native lifecycle and interruption policies throughout the lifetime of the host.

1. The host opens either `AudioPlayer(policy, AudioSessionMode.Speech)` or `VideoPlayer(policy, AudioSessionMode.Movie)`. An active session carries the selected media, chapter and its own policy flow. Re-selecting the active item returns the same session.
2. The coordinator subscribes to public `state` and `events` before `load(source)`. Transport commands go to that instance. Observed state supplies position, duration, volume, rate and transport availability. The screen holds transient drag position until the user commits a seek. Loading and buffering disable seeking. Live playback also disables speed and seeking.
3. The full player and mini-player observe the same session. Minimizing detaches the SDK video surface. Expanding reattaches the current player. Changing controls or opening diagnostics preserves its identity. Dismissal releases the player. A replacement waits for the previous SDK state to report `Released`, with a visible failure if native teardown times out.
4. Playground requires an explicit takeover while primary media is active. Its policy choices are session-local. Leaving Playground or pressing Release tears down its session. The last demo remains available for diagnostic inspection. The component gallery keeps its own demonstration state.
5. The coordinator's collector lifetime follows the session. Screen subscriptions are lifecycle-aware. The shell watches session identity and library updates, while the active player, mini-player and Inspector observe playback snapshots. No Studio clock advances playback.

See the [coordinator](src/commonMain/kotlin/studio/StudioPlayback.kt), [player renderers](src/commonMain/kotlin/studio/Players.kt), [Playground](src/commonMain/kotlin/studio/ToolsScreens.kt) and [catalog and policy mappings](src/commonMain/kotlin/studio/Catalog.kt).

### Policies, errors and diagnostics

**StrictManualResume** selects the matching SDK preset. **AutoResuming** selects `InterruptionConfig.AutoPlay`. **PauseAndRestore**, **PauseAndStayPaused** and **KeepState** select the corresponding `BackgroundPolicy` within `InterruptionConfig`. Use app switching, a real call or a route change on a capable device to exercise these policies. The Inspector reports the selected policy and the playback events KPlayer actually emits.

Inspector history belongs to a session and keeps the most recent 120 events in arrival order. The view displays newest first. UTC time-of-day identifies when Studio received each event. High-frequency position and subtitle payloads are omitted from history. Current position comes directly from state. Clearing history leaves the subscription active. Copy exports the displayed metrics and filtered events. Network sources appear by host, picked files by source kind. Raw URLs, local paths, query parameters, subtitles and native error messages are excluded from diagnostic details.

The SDK has no portable command for selecting a quality ladder, changing a subtitle track or entering PiP. Android exposes a host PiP action on eligible API 26+ devices. On iOS, direct AVPlayerViewController presentation permits system PiP subject to host and OS eligibility. Studio provides an immersive layout on iOS, desktop window fullscreen, Android system-bar fullscreen and browser fullscreen where the host grants the request. A missing decoder/runtime produces a real error. A known unsupported HLS source has a disabled play action with an explanation.

### Library data and permissions

Platform preferences store appearance, default rate, interruption policy, reduced motion, event visibility, recent and saved catalog IDs, the last chapter and per-chapter positions. Checkpoints are written on observed playback progress and on release. Completion clears the bookmark. Restoration waits for the same resolved media source, a ready player and a finite seekable duration. Custom URLs, file paths and Android content grants are session-local. iOS holds security-scoped access to selected documents until host teardown. Browser object URLs are revoked on teardown. Studio stores no downloaded remote media.

## Sample media

| Studio item | Source and usage |
| --- | --- |
| Above the cloud line | A 12-second silent H.264 progressive MP4 composed from Studio’s existing ridge artwork. Packaged with the app for offline playback. |
| The river bank | A 35-second excerpt from chapter one of Kenneth Grahame’s *The Wind in the Willows*, read by Mark F. Smith. The excerpt starts at 00:31 of the LibriVox recording. LibriVox releases its recordings into the US public domain. [Recording and reader credits](https://librivox.org/the-wind-in-the-willows-by-kenneth-grahame/) |
| The Wind in the Willows | The first two complete chapters from the same recording, streamed from its publisher archive. [Original files](https://archive.org/details/wind_in_the_willows_solo) |
| Big Buck Bunny | Progressive MP4 trailer, © Blender Foundation, used under CC BY 3.0. The catalog streams the W3C-hosted copy and uses a still from that trailer. [Film and credits](https://peach.blender.org/) · [License](https://creativecommons.org/licenses/by/3.0/) · [Trailer](https://media.w3.org/2010/05/bunny/trailer.mp4) |
| Bip Bop | Apple’s public adaptive HLS reference. Studio links to the developer sample. [Apple streaming examples](https://developer.apple.com/streaming/examples/) |
| Live reference channel | Unified Streaming’s hosted live reference feed. Availability and content follow the external publisher. [Reference streams](https://demo.unified-streaming.com/k8s/live/stable/) |

The Library accepts HTTP(S) media URLs and local media selected through FileKit. Playground also demonstrates `MediaSource.Custom` with an ordinary HTTPS chapter URL. The custom kind is an SDK descriptor. Its value must still be playable by the selected native backend.

## Verification

The JVM and Android host suites ran 472 tests with the native and network playback checks enabled. The JVM suites cover command forwarding, pre-ready and live capability gates, focus denial, session replacement, cancellation during retry, disposal, event ordering and redaction, bookmarks, and the full-player/Inspector/mini-player journeys. The opt-in native test uses the actual desktop SDK factories and waits for native state, completion and decoded frames.

```sh
./gradlew :core:jvmTest :audio:jvmTest :video:jvmTest :session:jvmTest :state-machine:jvmTest :ui:jvmTest :studio:jvmTest
STUDIO_NATIVE_TEST=1 ./gradlew :studio:jvmTest --tests 'studio.NativeStudioPlaybackTest.bundledVideoAndNarrationUseRealBackends' --rerun
STUDIO_NETWORK_TEST=1 ./gradlew :studio:jvmTest --tests 'studio.NativeStudioPlaybackTest.remoteCatalogPlaysOnMac' --rerun
```

### Results on available hosts

| Environment | Observed result |
| --- | --- |
| macOS desktop | The desktop window rendered the decoded 960 × 540 ridge video and the narration player. The native suite paused, sought, changed video speed, replaced the video with narration, observed audio completion, loaded a deliberately missing file, received a real failure and recovered with a working film. The W3C trailer, Apple HLS VOD, Unified live feed and both full LibriVox chapters played through the SDK. The live source reported unknown duration. [Video](review/phase5/macos-video.jpg) · [Audio](review/phase5/macos-audio.jpg) |
| Android API 36 emulator | Installed the sample APK, opened Studio, played the bundled video and inspected its Ready, BufferingEnded and PlaybackStarted events. Imported the spoken-word MP3 through the system document picker, played it from its content URI and minimized it into the same session. Android pinned the video over the launcher with a video-only surface. Expanding it restored the same completed session at 0:12 / 0:12. [Inspector](review/phase5/android-inspector.jpg) |
| iOS arm64 Simulator | Linked the combined audio and video framework, launched the SwiftUI host, played the bundled video, opened and closed diagnostics and minimized it. Opened the narration from Discover, observed real playback in Inspector and the completed 0:35 / 0:35 session. [Inspector](review/phase5/ios-inspector.jpg) |
| Chrome / Wasm | Opened each bundled sample through the rendered Studio UI. Chrome reported ready state 4, advancing playback positions and durations of 12 seconds for video and 35 seconds for narration. Studio entered native document fullscreen and returned when the browser left fullscreen. |
| Windows and Linux | Matrix entries describe the checked-in implementations. These systems were unavailable for native execution. |

Real calls, physical audio route changes, iOS system PiP, other browser engines and every remote sample on each mobile platform require separate device coverage. Native format support depends on the OS, installed codecs, browser and the source server. The Android build ships progressive Media3 playback. HLS playlists are only offered on native Apple video or browsers reporting native HLS support.

### Integration faults addressed

- A streamed MP3 could leave the shared SDK state in Buffering after a mid-stream stall. GStreamer had emitted BufferingEnded and continued decoding. The state machine now remembers the confirmed transport state preceding a stall and observes native transport changes during it. Initial loads still require Ready. An audio state-machine regression and playback of both remote chapters cover this sequence.
- A pending SDK retry could touch a released engine. Engine commands, retries and synchronization now share a cancellable child scope. The manager's action entry point applies the same audio-focus checks as the corresponding individual command.
- Desktop fallback players previously discarded their failure event and failed to report Released. Studio now receives a real error on a missing runtime and can safely replace the session. Desktop native discovery runs off the UI thread. Closing or changing selection during construction releases the unused engine before another one opens.
- Linking both iOS modules exposed duplicate Kotlin/Native interop symbols. The audio KVO binding has its own interop module and package. The iOS host build also resolves the repository root correctly.
- Entering Android PiP delivered activity ON_PAUSE to the video surface. This could pause an otherwise active managed player even when still visible. The surface now defers lifecycle decisions to managed player policies, and detaches its own texture or surface view on release.
- Android resource packaging had omitted the artwork and offline media from the APK. The Studio Android library now enables resources. On Apple Silicon desktop, Studio also locates an installed Homebrew GStreamer library when no explicit JNA search path is configured.
