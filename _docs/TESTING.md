# Development setup and verification

The owner verified the individual installations. APK builds, deployment and media behavior on the Realme C53 still need proof. Use [development milestones](MILESTONES.md) for the order of work.

## Windows 11 ARM64

The development PC uses a Snapdragon X Plus. Use PowerShell, command-line builds and the Realme C53 through ADB. Android Studio and the emulator are intentionally omitted.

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

**Owner setup.** Enable Developer options on the Realme C53 only. Approve [wireless ADB pairing](https://developer.android.com/tools/adb) on trusted Wi-Fi or use USB with an ARM64-compatible driver. Verify the model, Android build, camera permissions, available storage and supported CPU architectures. Disable debugging after deployment.

**Build check.** Build two independently installable debug APKs, install both on the Realme under different application IDs, launch them one at a time and load the selected WebRTC Android library. Check resource compilation, signing, native libraries and [16 KB page compatibility](https://developer.android.com/guide/practices/page-sizes). Repeat packaging with release optimization before deployment. Add an NDK toolchain only if a required native component cannot be supplied as a prebuilt Android library.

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

Check each exit code. M1.1 ends with PC checks. Run the device checks from M1.2 onward. When the backend exists, run the checked-in clean install, type check, build and test scripts from `backend/`. Add their exact commands here when implemented. Exercise Firebase rules with test identities before deploying them. Validate cloud configuration without applying changes during routine local tests.

## Testing with one phone

Use the Windows PC and Realme C53 throughout development. The Galaxy A26 remains the product target for Cat Cam Controller. Tests never depend on borrowing it.

| Check | Realme C53 | Windows PC |
| --- | --- | --- |
| M1.1 | Not needed | Build both APKs, run tests and lint |
| M1.2–M1.4 | Launch apps separately, then run Station camera and file checks | Deploy, inspect results and run unit tests |
| M1.5–M2 | Run Station capture, Local Recording and Video Intercom | Receive WebRTC, then send sample media for calls |
| M3–M4, Station run | Run Cat Cam Station | Pair as a test Controller, send commands and receive media |
| M3–M4, Controller run | Stop the Station and run Cat Cam Controller | Act as a Station with known media, clip files and repeatable responses |
| M5 | Run only Cat Cam Station under kiosk policy | Request Live View after reboot using a paired test identity |

**Keep the test peer small.** Start with a headless Chromium WebRTC page driven from the PC through CDP. Verify browser availability when M1.5 begins. Use a dedicated test process with no visible window, user profile, desktop input or PC camera and microphone access. Use generated video and a short, non-private audio sample for the return path. Collect decoded frame counts, audio activity, connection state and selected network route. A connection event alone is insufficient evidence of media delivery.

**Separate setup from media.** For M1–M2, exchange session descriptions and network candidates using a debug-only path such as ADB port forwarding to a local helper. Let WebRTC carry media over the network. Keep that helper out of the release APKs. The product still requires internet access for session setup. For M3–M5 use the same authorized network paths as the apps. Verify the PC can receive the selected codec before attributing a failed session to the Realme.

**Use real authorization from M3.** Give the peer its own revocable test identity with the same rules as the role it exercises. Use the Station's single-use pairing challenge and normal approval. For the reverse test, display a QR challenge on the PC for the Realme Controller to scan, or supply a QR image to a scanner test if a display would interrupt desktop use. Record image decoding separately from a physical scan. Never add a release bypass, embed administrator credentials or automate the user's desktop.

**Avoid resource conflicts.** Stop the other app before switching roles. Keep app data and test identities separate. Complete Controller checks before M5. After kiosk enrollment, keep the Realme in the Station role. Run Controller regression tests on the PC with the build and unit tests. If a later change needs an Android Controller rerun, record the gap until a planned maintenance window.

**Coverage limits.** Label results by actual app, device, peer and network. A forced relay on Wi-Fi exercises TURN. It cannot establish Galaxy A26 behavior, Android 16 permissions and background transfers, carrier network behavior or real Android-to-Android interoperability. Those observations are optional and never block M1–M5.

## Media validation

Use the Realme as the Station and the PC peer as the remote endpoint. Keep the report focused on the active checkpoint.

| Test | Evidence to collect | Decision if it fails |
| --- | --- | --- |
| Front and rear camera inventory | Actual supported sizes and frame rates, focus, exposure, zoom and torch by lens. Check framing at the mount. | Present only controls that work. Treat front 720p and rear 1080p at 30 fps as candidates. |
| Live View plus Local Recording | Hardware codec names, delivered frames, dropped frames, audio sync and playable MP4 after stopping. | Lower live bitrate, frame rate or resolution first. Test a shared camera texture if two outputs fail. |
| Add Video Intercom | Remote video decode, the caller’s voice in the recording and continuity on call teardown. | Revise microphone ownership or audio mixing before selecting an SDK. |

**Choosing a profile.** Document the chosen settings, startup delay and measured latency. Reject profiles with crashes or corrupt clips. Report any resolution or frame rate compromise for review.

[Realme’s C53 specifications](https://www.realme.com/global/realme-c53/specs) list 720p at 30 fps for the front camera and 1080p at 30 fps for the rear. Verify both on the actual phone. Measure Live View startup after a long idle period.

**Evidence per run.** Note date, build revision, model and OS build, lens, capture profile, codec, live and recording bitrates and duration. Record first-frame delay, actual frame rate, dropped frames, file size, audio sync and any errors. Keep measurements small and omit private footage.

## Acceptance scenarios

### Local Recording and switching

During Live View and Local Recording, switch cameras in both directions. Play back both files, check which camera each used and measure the gap. Simulate a failed switch and verify the first clip still plays and the Controller shows whether recording resumed.

Start a timed Local Recording, switch cameras and disconnect the Controller. Check that the Station keeps recording, saves the final clip at the original deadline and reports the correct state on reconnect. Repeat without a timer and verify that remote stop still works after reconnecting. Simulate low storage and thermal limits to verify a safe stop.

- Test a duplicate start and stop, a stale start after reconnect, a failed storage write and a low-space stop. Preserve earlier clips. Make sure the displayed state matches the actual file.
- Start a local file without a connected viewing peer in the test harness. Attach and detach the peer, then check that the microphone and file continue until the original stop condition.

### Video Intercom

While recording on the Realme, start Video Intercom. Send a known video and voice sample from the PC and capture room audio on the Station. End the call normally, then repeat with a dropped connection. Play back the clips to check that both sides are audible and recording continues after the call. Test muting and voice-only mode where available.

### Google Cloud and privacy

**Google Cloud setup.** The owner selects the Google Cloud project and billing account, region near the Station and sign-in account. Enable Firebase Authentication, Realtime Database, Cloud Run, Compute Engine and secret storage as needed. Configure restricted service identities, billing alerts, a stable endpoint and firewall rules for coturn. Keep permanent relay secrets on the server and issue temporary credentials. Test renewal during long sessions.

**Connection test.** Use the Realme and PC on home Wi-Fi. Verify direct and forced TURN routes from the selected WebRTC candidate pair. Interrupt connectivity on the test endpoint and reconnect after idle. Leave the PC's system network and the home router unchanged. When cloud setup is unavailable, show the Station as unreachable for new sessions. Reject stale requests and reconcile live state on reconnect. Verify no long-lived media room or idle video uploads.

Verify expired pairing codes, wrong Station IDs, revoked devices, stale commands and unauthorized file access are rejected. Check temporary credential renewal and resumed downloads. Confirm that an internet outage blocks new session setup on home Wi-Fi while an active Local Recording continues.

### Unattended deployment

Back up anything needed from the Realme C53 before enrollment. Test the [dedicated Home app and lock task configuration](https://developer.android.com/work/dpc/dedicated-devices/cookbook), administrator exit and physical recovery path. Keep personal accounts off the Station. Verify that release signing keys are backed up for future updates.

Test screen off and dimmed kiosk operation separately. Use a visible Station activity when starting camera or microphone capture where required by [Android foreground service rules](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start). Check Realme battery restrictions. Test loss of Wi-Fi, process death, force-stop and reboot separately. Record which cases recover automatically and which require local action.

Reboot with no one touching the Station. Confirm it reconnects, retains pairing and starts Live View with audio on a fresh request from the paired PC peer. Repeat after a prolonged idle period. If automatic recovery fails, document the exact blocker and required local step before declaring the Station fit for unattended use.

Test remote capture with a dimmed display and with the screen off. Test network loss, process termination and reboot separately. [Android 15 restricts camera and microphone startup at boot](https://developer.android.com/about/versions/15/behavior-changes-15). Check whether a paired Controller can actually start Live View before and after the [first unlock](https://developer.android.com/privacy-and-security/direct-boot).

**Recovery test.** After basic media tests, set Cat Cam Station as the [dedicated Home app](https://developer.android.com/work/dpc/dedicated-devices/cookbook) and test kiosk mode on the Realme C53. Try [ADB development enrollment](https://developer.android.com/work/guide) if the phone qualifies. Otherwise use [dedicated device provisioning](https://developer.android.com/work/dpc/dedicated-devices). Confirm recovery by opening Live View from the paired PC peer without touching the Station.

## Recording results

Create a short Markdown report under `_docs/results/` when a real test is run. Include the checkpoint, revision, reproducible steps, expected outcome, measurements, pass or fail, limitations and the chosen next action. Link the report from [the handoff](HANDOFF.md). Keep raw recordings, device identifiers, local keys and verbose logs outside Git.
