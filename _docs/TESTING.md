# Development setup and verification

The owner verified the individual installations. A complete APK build, deployment and simultaneous capture on the two phones still need proof. Use [development milestones](MILESTONES.md) for the order of work.

## Windows 11 ARM64

The development PC uses a Snapdragon X Plus. Use PowerShell, command-line builds and real devices through ADB. Android Studio and the emulator are intentionally omitted.

Use the supplied Microsoft OpenJDK 21 at `C:\Users\fakew\AppData\Local\Android\jdk-21` and SDK at `C:\Users\fakew\AppData\Local\Android\Sdk`. Set JAVA_HOME and ANDROID_HOME for the project shell. Verify the Gradle daemon reports Java 21 and ARM64. Leave Oracle JDK 26 unchanged.

| Reported installation | Version or location |
| --- | --- |
| Microsoft OpenJDK | 21 ARM64 |
| Gradle | 9.6.0 at `C:\Users\fakew\AppData\Local\Android\gradle-9.6.0` |
| SDK platform | Android API 37 |
| Build Tools | 36.0.0 |
| Platform Tools | 37.0.3 |
| Command-line Tools | 22.0 |
| Other tools | Git, VS Code, Node.js 24 and npm |

**Candidate build versions.** Pin the Gradle Wrapper to 9.6.0 and use [Android Gradle Plugin 9.4.0](https://developer.android.com/build/releases/agp-9-4-0-release-notes), Build Tools 36.0.0 and compile SDK 37. Start with [built-in Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin) and a matching Compose compiler plugin. Check the resolved Kotlin version against the [compatibility table](https://kotlinlang.org/docs/gradle-configure-project.html) before pinning. Confirm SDK licenses, wrapper and Maven downloads. No Android Studio or emulator is planned. [Gradle's compatibility table](https://docs.gradle.org/current/userguide/compatibility.html) covers the JVM and host OS. Verify AAPT2, D8, R8 and any native tools on the actual ARM64 machine.

### Owner setup and device checks

**Owner setup.** Enable Developer options on both phones. Approve [wireless ADB pairing](https://developer.android.com/tools/adb) on trusted Wi-Fi, or use USB with an ARM64-compatible driver and approve the computer on each phone. Verify device identities, Android builds, camera permissions, available storage and supported CPU architectures. Disable debugging after deployment.

**Build check.** Build two independently installable debug APKs, deploy each to the correct serial, launch it and load the selected WebRTC Android library. Check resource compilation, signing, native libraries and [16 KB page compatibility](https://developer.android.com/guide/practices/page-sizes). Repeat packaging with release optimization before deployment. Add an NDK toolchain only if a required native component cannot be supplied as a prebuilt Android library.

Use the following checks in a PowerShell session on the development PC. Keep serials and network addresses out of version control.

```powershell
$env:JAVA_HOME = 'C:\Users\fakew\AppData\Local\Android\jdk-21'
$env:ANDROID_HOME = 'C:\Users\fakew\AppData\Local\Android\Sdk'
$env:Path = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:Path"
java -version
adb version
adb devices -l
```

For wireless debugging, use the pairing endpoint and code shown on the device with `adb pair`. Use the separate debugging endpoint for `adb connect` if discovery fails. Select the device explicitly with `adb -s <serial>` for installs and diagnostics. Grant permissions on the correct phone. Test denial and recovery too.

### Proposed repeatable checks

These commands apply after the Android project and its wrapper exist at `android/`. Keep the commands aligned with the actual module names as the project takes shape.

```powershell
Set-Location android
.\gradlew.bat --version
.\gradlew.bat :station:assembleDebug :controller:assembleDebug
.\gradlew.bat testDebugUnitTest lintDebug
```

Check each exit code. Launch both APKs on their intended phones. When the backend exists, run the checked-in clean install, type check, build and test scripts from `backend/`. Add their exact commands here when implemented. Exercise Firebase rules with test identities before deploying them. Validate cloud configuration without applying changes during routine local tests.

## Media and thermal validation

Use a temporary test connection between the two phones to isolate media behavior before Google Cloud deployment. This test setup does not add an offline mode to the product.

| Test | Evidence to collect | Decision if it fails |
| --- | --- | --- |
| Front and rear camera inventory | Actual supported sizes and frame rates, focus, exposure, zoom and torch by lens. Check framing at the mount. | Present only controls that work. Treat front 720p and rear 1080p at 30 fps as candidates. |
| Live View plus Local Recording | Hardware codec names, delivered frames, dropped frames, audio sync and playable MP4 after stopping. | Lower live bitrate, frame rate or resolution first. Test a shared camera texture if two outputs fail. |
| Add Video Intercom | Remote video decode, room sounds, two voices, echo and continuity on call teardown. | Revise microphone ownership or audio mixing before selecting an SDK. |
| Long plugged-in run | Battery temperature, charging trend, thermal status, frame rate, memory, reconnects and file integrity. | Reduce sustained load and retest in the actual mount. Stop on unsafe device warnings. |

**Proposed acceptance test.** Begin with a 30-minute run per candidate profile, then test the best profile for two hours and repeat with the phone mounted. Run a 24-hour mixed idle, viewing and recording test before relying on the Station unattended. Document the highest stable settings, startup delay and measured latency. Reject profiles with crashes, corrupt clips, sustained thermal throttling or growing audio drift. Report any resolution or frame rate compromise for review.

[Realme’s C53 specifications](https://www.realme.com/global/realme-c53/specs) list 720p at 30 fps for the front camera and 1080p at 30 fps for the rear. Verify both on the actual phone. Measure Live View startup after a long idle period.

**Evidence per run.** Note date, build revision, model and OS build, lens, capture profile, codec, live and recording bitrates, duration, plugged-in state, ambient conditions and mount. Record first-frame delay, actual frame rate, dropped frames, file size, sync drift, [thermal status](https://developer.android.com/games/optimize/adpf/thermal), charging trend and any errors. Compare to idle and single-output baselines. Mark unsupported sensors as unavailable. Keep measurements small and omit private footage.

## Acceptance scenarios

### Local Recording and switching

During Live View and Local Recording, switch cameras in both directions. Play back both files, check which camera each used and measure the gap. Simulate a failed switch and verify the first clip still plays and the Controller shows whether recording resumed.

Start a timed Local Recording, switch cameras and disconnect the Controller. Check that the Station keeps recording, saves the final clip at the original deadline and reports the correct state on reconnect. Repeat without a timer and verify that remote stop still works after reconnecting. Simulate low storage and thermal limits to verify a safe stop.

- Test a duplicate start and stop, a stale start after reconnect, a failed storage write and a low-space stop. Preserve earlier clips. Make sure the displayed state matches the actual file.
- Start a local file without a connected viewing peer in the test harness. Attach and detach the peer, then check that the microphone and file continue until the original stop condition.

### Video Intercom

While recording, start Video Intercom and speak from both ends. End the call normally, then repeat with a dropped connection. Play back the clips to check that both sides are audible and in sync, the caller’s voice is not doubled by speaker echo, and room audio continues after the call. Listen for quiet room sounds, double-talk, clipping and speaker feedback. Test muting, switching voice-only mode where available and ending the call while Local Recording continues.

### Google Cloud and privacy

**Google Cloud setup.** The owner selects the Google Cloud project and billing account, region near the Station and sign-in account. Enable Firebase Authentication, Realtime Database, Cloud Run, Compute Engine and secret storage as needed. Configure restricted service identities, billing alerts, a stable endpoint and firewall rules for coturn. Keep permanent relay secrets on the server and issue temporary credentials. Test renewal during long sessions.

**Connection test.** Use home Wi-Fi and the Galaxy A26 on mobile data. Test direct WebRTC, forced TURN relay, loss of internet, Wi-Fi changes and reconnect after idle. When cloud setup is unavailable, show the Station as unreachable for new sessions. Reject stale requests and reconcile live state on reconnect. Verify no long-lived media room or idle video uploads.

Verify expired pairing codes, wrong Station IDs, revoked devices, stale commands and unauthorized file access are rejected. Check temporary credential renewal and resumed downloads. Confirm that an internet outage blocks new session setup on home Wi-Fi while an active Local Recording continues.

### Unattended deployment

Back up anything needed from the Realme C53 before enrollment. Test the [dedicated Home app and lock task configuration](https://developer.android.com/work/dpc/dedicated-devices/cookbook), administrator exit and physical recovery path. Keep personal accounts off the Station. Verify that release signing keys are backed up for future updates.

Test screen off and dimmed kiosk operation separately. Use a visible Station activity when starting camera or microphone capture where required by [Android foreground service rules](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start). Check Realme battery restrictions. Test loss of Wi-Fi, process death, force-stop and reboot separately. Record which cases recover automatically and which require local action.

Reboot with no one touching the Station. Confirm it reconnects, retains pairing and starts Live View with audio on a fresh Controller request. Repeat after a prolonged idle period. If automatic recovery fails, document the exact blocker and required local step before declaring the Station fit for unattended use.

Test remote capture with a dimmed display and with the screen off. Test network loss, process termination and reboot separately. [Android 15 restricts camera and microphone startup at boot](https://developer.android.com/about/versions/15/behavior-changes-15). Check whether a paired Controller can actually start Live View before and after the [first unlock](https://developer.android.com/privacy-and-security/direct-boot).

**Recovery test.** After basic media tests, set Cat Cam Station as the [dedicated Home app](https://developer.android.com/work/dpc/dedicated-devices/cookbook) and test kiosk mode on the Realme C53. Try [ADB development enrollment](https://developer.android.com/work/guide) if the phone qualifies. Otherwise use [dedicated device provisioning](https://developer.android.com/work/dpc/dedicated-devices). Confirm recovery by opening Live View from the Controller without touching the Station.

## Recording results

Create a short Markdown report under `_docs/results/` when a real test is run. Include the checkpoint, revision, reproducible steps, expected outcome, measurements, pass or fail, limitations and the chosen next action. Link the report from [the handoff](HANDOFF.md). Keep raw recordings, device identifiers, local keys and verbose logs outside Git.
