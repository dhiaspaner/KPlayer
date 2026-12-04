# Run the Studio playback policy tests

Use the repository Gradle wrapper, its configured JDK (17 or newer), Android SDK platform 36, Python 3.8+, and a desktop session for Compose JVM tests. The first Gradle build needs access to the project's dependency repositories. Subsequent runs reuse the normal Gradle outputs and cache. The tests play a bundled video and need no media server or credentials.

```sh
./scripts/test-playback-policy local
adb devices -l
./scripts/test-playback-policy android --serial DEVICE_SERIAL
./scripts/test-playback-policy all --serial DEVICE_SERIAL
```

For Android, enable USB or wireless debugging, authorize ADB, unlock the device and leave its screen on. Use a PiP-capable Android 8.0+ device for the complete routine group. The runner finds ADB on PATH, in the configured Android SDK, or via local.properties. It installs the self-instrumenting Studio test APK (`studio.designsystem.test`). The Activity hosts Studio's actual Compose screens, session owner, video backend and PiP integration. The sample application ID is `com.dhiachemingui.kplayer.sample`. Settings and Library history in the test Activity are isolated in memory. The runner restores the test package's PiP app-op and removes a newly installed test package after the run.

Each invocation prints its own **build/reports/playback-policy/TIMESTAMP/index.html**. The same directory contains machine-readable **results.json** and the applicable Gradle and instrumentation output. Failed or blocked checks return exit 1. An invalid CLI invocation returns exit 2. An unavailable serial, absent PiP feature, denied helper focus request or incomplete instrumentation cannot earn a device pass. Routine reports list opt-in assisted scenarios separately.

Copy the exact Scenario ID from the report. Quote IDs containing spaces.

```sh
./scripts/test-playback-policy local --scenario matrix.StrictManualResume.Background.inherit
./scripts/test-playback-policy local --scenario session/kplayer.PolicyOrderingTest.pendingEntrySettlesAcrossUserCommandsWithoutResurrectingPlay
./scripts/test-playback-policy android --serial DEVICE_SERIAL --scenario android/editMiniPolicyAcrossTwoHomeTransitions
```

## What the suite exercises

| Event | Observed trigger and platforms | Studio choices | Inheritance |
|---|---|---|---|
| Backgrounded | Android process stop/start, iOS background/foreground, desktop window deactivation inference, Web tab visibility | Playing-only or any state, playback, recovery, presentation, PiP fallback | Base background response. Studio initially overrides it with playing-only Continue + PiP and Pause / Never on failure. The cause alias addresses the same slot. |
| UserLeftApp | Android Activity user-leave hint | Same visibility choices | Generic background rule unless overridden |
| ScreenLocked | Android observes keyguard already locked at process stop | Same visibility choices | Generic background rule unless overridden |
| AudioFocusLoss | Android focus loss/gain, iOS audio-session interruptions | Playing-only or any state, playback and recovery | Base audio-focus policy |
| HeadphonesDisconnected | Android becoming-noisy (no reconnect), iOS route changes, macOS external/internal output inference | Playing-only or any state, playback and recovery | Base headphone policy |
| Duck | Android transient focus loss with permission to duck, then gain | Inherit, ignore, or lower to 0–100% | Enclosing InterruptionConfig.duckPolicy |

An explicit visibility override replaces the complete generic rule. Fields omitted inside it use the base policy. Playback can inherit, continue or pause. Recovery can inherit, require explicit Play, follow the system resume hint or resume when clear. Studio hides recovery for explicit Continue. Enter PiP exposes separate fallback playback and recovery. Ready and buffering with pending Play participate in entry eligibility. Buffering is playback state, not an editor event.

The JVM matrix generates legal choices per editor card and base preset in [PolicyMatrixTest](../studio/src/jvmTest/kotlin/studio/PolicyMatrixTest.kt). It calculates expected transport commands from its own decision table, varies host availability and the system's resume hint, and compares persisted preferences, generated Kotlin and observed commands. The compiled preview fixtures live under [examples](../studio/src/jvmTest/kotlin/studio/examples). [PolicyEditorInventoryTest](../studio/src/jvmTest/kotlin/studio/PolicyEditorInventoryTest.kt) opens the actual cards. [StudioPolicyTest](../studio/src/jvmTest/kotlin/studio/StudioPolicyTest.kt) checks SDK inventory and future session configuration.

The session layer includes existing mailbox, PiP, interruption precedence, route and duck tests. [PolicyOrderingTest](../session/src/commonTest/kotlin/kplayer/PolicyOrderingTest.kt) uses virtual time and records ordered native calls, including intermediate pause/play commands. Edits during an active interruption must preserve the session and issue no command at edit time. The SDK does not specify how every conditional rule edited midway through an interruption should affect that interruption's eventual recovery. The suite exercises documented overlap precedence separately.

[AndroidPolicyTest](../studio/src/androidDeviceTest/kotlin/studio/AndroidPolicyTest.kt) drives Studio's Compose semantics, Android Home and task restoration, and observes both native Activity PiP mode and KPlayer state. The primary test edits Settings, opens the bundled clip from Library, minimizes it, enters PiP via Home, restores and changes the same rule before going Home again. It compares session and engine identity, source and position across the edit. Separate tests exercise full-player entry, paused Home, denied PiP, Playground, transient focus loss and ducking. The focus probe runs in another process without opening another Activity. Its grant and Studio's foreground playback response are asserted separately. Player volume measures SDK ducking. The SDK exposes no raw callback stream here and the suite does not measure acoustic output or system mixer attenuation.

## Assisted hardware

Run one at a time. Each wait has a deadline. Routine runs never lock the screen or wait for an unplug.

```sh
./scripts/test-playback-policy android --serial DEVICE_SERIAL --assisted --scenario android/physicalRouteDisconnect
./scripts/test-playback-policy android --serial DEVICE_SERIAL --assisted --scenario android/recognizedLockVersusHome
```

- Connect and route media to wired or Bluetooth headphones first. Disconnect them as soon as the bundled clip starts. The assertion requires a disappearing external device and a foreground pause. Reconnect your device afterward. The JVM route tests inject notifications and have a simulated result layer.
- For the lock test, use a device that locks on sleep. It first verifies Home PiP, restores Studio, issues sleep, and observes keyguard and manual pause. It wakes the device afterward. Unlock it when prompted by Android, within 30 seconds, so the test can verify recovery. If the keyguard never locks or requires unavailable credentials, the result is blocked. No credential or lock-delay setting is modified.

To extend coverage, add an SDK event and Studio mapping, then extend the independent expected decision table and inventory checks for its options. The runner discovers parameterized cases from JUnit XML and device cases from the instrumentation runner. A device test's DeviceCase annotation supplies its report description. Add Assisted to require explicit opt-in. The runner contains no duplicate policy matrix.
