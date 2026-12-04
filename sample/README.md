# KPlayer Studio

KPlayer Studio is the sample application for Android, iOS, macOS, Windows, Linux and the web. Each standard launcher opens Discover. The shared UI and playback session live in `:studio`. The `:sample` module packages the platform apps.

## Run Studio

| Platform | Launch |
|---|---|
| Android | Run `./gradlew :sample:installDebug`, then open **KPlayer Studio**. The launcher activity is `.MainActivity`. |
| iOS | Open `sample/iosApp/iosApp.xcodeproj` in Xcode, select the `iosApp` scheme and run it on a simulator or device. Its build phase embeds the Kotlin framework and Studio resources. |
| macOS, Windows and Linux | Run `./gradlew :sample:run` (on Windows, `gradlew.bat :sample:run`). The Studio module's `:studio:run` and `:studio:runStudio` tasks open the same desktop app. |
| Web | Run `./gradlew :sample:wasmJsBrowserDevelopmentRun` and open the root URL printed by Gradle. |

The view menu opens the component gallery. Studio includes bundled video and narration for offline playback. Desktop audio and Linux video require GStreamer. [Platform capabilities and media credits](../studio/INTEGRATION.md)

## Older SDK examples

The original workbench and Reels screens are available on the web at `?legacy`. On Android, launch them explicitly with `adb shell am start -n com.dhiachemingui.kplayer.sample/.LegacySampleActivity`.


### Normal — the workbench

`screen/NormalPlayerScreen.kt`. Conventional 16:9 playback with every knob the library exposes:

- **Bring your own media.** `component/MediaSourcePicker.kt` takes a pasted URL or opens the
  platform's video picker ([FileKit](https://github.com/vinceglb/FileKit)), and both routes end in
  the same `PlaybackAction.Load(MediaSource)`. What a picked file *is* differs per platform — a
  `content://` URI on Android, a temp-copied file URL on iOS, an absolute path on desktop, a
  `blob:` object URL on web — so `source/PickedFile.kt` has one `toMediaSource` actual per target
  and the player never learns a picker was involved.
- **Hoisted chrome.** A row of buttons *outside* the player drives the same
  `PlayerUiStateHolder` the overlay reads — scaling, controls visibility, fullscreen.
- **Live surface reconfiguration.** Toggle `VideoRenderMode.DIRECT`/`TEXTURE`, native vs Compose
  subtitles, and native vs Compose controls, and watch the surface rebuild.
- **Transport as data.** Load / play / pause / stop / ±10s issued as `PlaybackAction` through
  `onAction`, the same pipeline the overlay uses.
- **Raw engine state** printed underneath, so you can watch the state machine move.
- **Policy editor** (`component/PlaybackPolicyAdvancedEditor.kt`) that swaps `InterruptionConfig`
  at runtime through a `MutableStateFlow` — background it, unplug headphones, take a call, and see
  each policy behave differently.

### Reels — the feed

`screen/ReelsScreen.kt`. A `VerticalPager` of short-form clips using `ReelsControlsTemplate`.

The interesting part is **player handover**. A feed cannot give every page its own engine: each
would build an ExoPlayer/AVPlayer, claim the audio session and start decoding, so three pages would
mean three players fighting over one session. Only the *settled* page hosts a player —
`pagerState.settledPage`, not `currentPage`, so an engine is never torn down mid-gesture while the
user can still see it. Swiping away disposes it through `rememberVideoPlayer`'s `DisposableEffect`;
the arriving page builds its own.

A production feed would pre-warm the next page's media instead of starting cold on every swipe,
which needs a player pool the library does not offer yet.

## Code in the older examples

| Want to… | Look at |
|---|---|
| set up Android | `MainActivity.kt` — `initializeContext` |
| set up iOS | `MainViewController.kt` and `iosApp/iosApp/ContentView.swift` |
| drive chrome from outside the player | the top button rows in `NormalPlayerScreen` |
| change interruption policy at runtime | the `MutableStateFlow<InterruptionConfig>` in `NormalPlayerScreen` |
| render Compose subtitles | the `contentOverlay` in `NormalPlayerScreen` |
| build a video feed | `ReelsScreen` |

## Media in the older examples

Both screens stream the same public clip over HTTPS, so the app needs network access — the sample
manifest declares `INTERNET` and `ACCESS_NETWORK_STATE`. Studio stores its own preferences and library history.
