# Development setup and verification

See [M1](results/M1.md) for the baseline and [M2](results/M2.md) for the current media engine. Use [development milestones](MILESTONES.md) for the order of work.

## Milestone verification

Write scenarios and fixtures during implementation. Run them together once the milestone is feature-complete. The commands below are a reference. Select the checks needed for the delivery and skip duplicate setup, builds and scenarios already covered by the combined run.

1. Build both Android apps, run unit tests and lint, and verify release packaging in one Gradle invocation. Group applicable backend, contract and PC checks by toolchain. Reuse dependencies when the lockfile and environment are unchanged.
2. For M4, extend the existing `test:controls` fixture so scenarios can run together or by role and scenario. Install each APK once per build. Group Station scenarios together, then switch to the Controller. Reuse the local emulators and headless peer where compatible. Isolate test identities, failure cases and cleanup. Include affected Live View and recording regressions in these flows.
3. For M5, use the signed Station build and paired PC for the deployment and recovery scenarios. Preserve the M4 Controller evidence. Check backups, signing and administrator recovery before any reset or lockdown.
4. Collect independent failures in the same pass where safe. After a fix, rebuild changed artifacts and rerun the failed scenario and affected regressions. Repeat the full pass only when a shared change invalidates the wider evidence. Keep verbose logs local and summarize results once.

## Windows 11 ARM64

For local deployment preparation, run `./tools/check-deployment.ps1 -WithFirebase` from the root in a fresh PowerShell using the default Java 26. This runs backend checks, Firebase emulator regression, VM bootstrap syntax and mocked Terraform plans. It does not deploy resources or touch a phone. See [deployment tooling results](results/M3-preparation.md) and [tool prerequisites](../infra/README.md#local-checks). Use JDK 21 separately for the Android commands below.

**Hosted checks are separate and explicit.** With authorized ADC credentials, use `node test/hosted.ts --run-hosted ../build/hosted-client.json` from `backend/`. This creates fresh anonymous identities and removes their own records afterward; never replace emulator configuration with hosted values. The locally ignored client JSON contains `projectId`, `endpoint`, `apiKey` and `databaseUrl`. `node tools/check-turn.mjs <relay-ip>` checks UDP/TCP listeners and unauthenticated allocation denial only. See [actual deployment results and limits](results/M3-hosted.md). Neither command proves phone media or full relay operation.

**Hosted direct media** uses disposable devices and the same owner authorization transaction as the installer. Run `node test/standby.integration.ts --run-hosted ../build/hosted-client.json` from `backend/` for two muted headless peers. Legacy code tests remain in the debug-only fixture. Never replace a signed Station with a debug package.

Both hosted modes forward only the private coordination fixture. API/Auth emulator forwarding belongs only to local tests; the hosted fixture's unused API port is zero and must never be passed to ADB reverse. `Invalid destination port: '0'` indicates this mode-selection regression, rather than loss of device shell access. See [diagnosis and final M3 checks](results/M3-exit.md).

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

**Build versions.** The wrapper pins Gradle 9.6.0. [Android Gradle Plugin 9.4.0](https://developer.android.com/build/releases/agp-9-4-0-release-notes) uses Build Tools 36.0.0 and SDK 37.0. The Compose compiler plugin selects Kotlin 2.5.0 with [built-in Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin), matching the [compatibility table](https://kotlinlang.org/docs/gradle-configure-project.html). Compose BOM 2026.09.00 targets the installed SDK. Both apps target API 37 and use API 29 as the development minimum for hardware codec queries.

### Owner setup and device checks

**Owner setup.** Enable Developer options on the Realme C53 only. Approve [wireless ADB pairing](https://developer.android.com/tools/adb) on trusted Wi-Fi or use USB with an ARM64-compatible driver. Verify the model, Android build, camera permissions, available storage and supported CPU architectures. Leave USB debugging enabled after deployment.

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

### Repeatable build checks

From the repository root, set the environment above in the same PowerShell session. The first run downloads the checksum-pinned Gradle distribution and Maven dependencies.

```powershell
Set-Location android
.\gradlew.bat --version
.\gradlew.bat :station:assembleDebug :controller:assembleDebug
.\gradlew.bat testDebugUnitTest lintDebug
.\gradlew.bat :station:assembleRelease :controller:assembleRelease
```

Check each exit code. Exercise Firebase rules with test identities before deploying them. Validate cloud configuration without applying changes during routine local tests.

### Session contract checks

Use Node 24 and the Android environment above. Run from the repository root. No cloud access or test credentials are needed for the contract tests. The first install requires package registry access.

```powershell
Set-Location backend
npm ci --ignore-scripts --no-fund --no-audit
npm run typecheck
npm run build
npm test
node --test build/test/session.test.js
Set-Location ../android
.\gradlew.bat :station:assembleDebug :controller:assembleDebug testDebugUnitTest lintDebug :station:assembleRelease :controller:assembleRelease --console=plain
Set-Location ..
node --test tools/webrtc-peer/receiver.test.mjs
```

Check each exit code. Both languages read [the same fixtures](../contracts/fixtures/v1.json). For a focused Kotlin rerun use `.\gradlew.bat :shared:testDebugUnitTest --tests com.catcam.shared.session.SessionTest` in `android/`. The Station callback simulates media operations. Verify response contents, operation counts, time boundaries and Controller readiness.

### Authorization, pairing and reachability

For a standalone authorization run, use the [contract checks](#session-contract-checks) and the M1 installation and launch loop below. During milestone verification, reuse those results and installed APKs. Keep camera and microphone permissions denied for the denial scenarios. Use one authorized Realme C53 on the same Wi-Fi as the PC. No screen, input, router or network settings need to change on the PC.

Run the following in a **fresh** PowerShell from the repository root. Use the PC's Java 26 for Firebase CLI 16.0.1. Keep JDK 21 for Gradle. The first emulator run downloads its database jar. Tests use a throwaway project, two loopback emulators and a temporary service process.

```powershell
$env:Path = "C:\Users\fakew\AppData\Local\Android\Sdk\platform-tools;$env:Path"
Set-Location backend
npm run test:firebase
npm run test:phone
```

Check both exit codes. `test:firebase` drives the HTTP service and tries direct database reads and writes using distinct Auth emulator identities. It covers competing claims, expiry, one simulated year of inactivity, reconnection, rate limits, legacy approval, device and message scope, heartbeat loss, reply correlation and revocation. Keep ports 9000 and 9099 available.

`test:phone` uses ADB reverse for the emulator, service and PC peer. It runs the debug Controller first, then the Station. Each role checks denied media permissions, pairing, status, endpoint loss and revocation. The Controller enters the grouped digits from the PC Station. The Android Station reloads its encrypted credential and verifies that the PC Controller paired without approval. The service listener closes during the outage tests. On reconnection the Station must discard a pending Live View request. The script stops each app and removes its own forwards. Never publish raw emulator or ADB logs. See [configuration](../backend/README.md) for the hosted build and [scope of verification](results/M3.md).

### Local WebRTC and TURN

Cover the [authorization checks](#authorization-pairing-and-reachability) once per applicable verification pass. Use `npm run test:phone` with both permissions denied if the combined suite does not cover those cases. Start in the repository root using the Firebase CLI shell, with platform-tools and Go on PATH. The verified portable Windows ARM64 Go 1.27.5 toolchain was unpacked into ignored `build/go`. The relay uses the locked Pion dependencies in `tools/turn-peer`. It binds TCP only on PC loopback and restricts relay peers to loopback. The PC and Realme need a shared LAN for the direct test. Keep the Realme unlocked in a private area. The Controller receives a generated test pattern and tone. The Station opens the front camera and microphone and makes a temporary recording in its private cache. Chrome runs muted and headless.

```powershell
$env:Path = "$PWD\build\go\bin;$env:Path"
Set-Location tools/turn-peer
go build -o ../../build/turn-peer.exe .
if ($LASTEXITCODE) { throw 'Relay build failed' }
Set-Location ../../backend
$phone = Read-Host 'Realme ADB serial'
if ((adb -s $phone shell getprop ro.product.model) -ne 'RMX3760') { throw 'Wrong handset' }
$pkg = 'com.catcam.station'
$added = @()
try {
    $state = adb -s $phone shell dumpsys package $pkg
    foreach ($permission in 'android.permission.CAMERA','android.permission.RECORD_AUDIO') {
        if (!($state -match "${permission}: granted=true")) {
            adb -s $phone shell pm grant $pkg $permission
            if ($LASTEXITCODE) { throw 'Grant failed' }
            $added += $permission
        }
    }
    npm run test:media
    if ($LASTEXITCODE) { throw 'Media check failed' }
} finally {
    adb -s $phone shell am force-stop $pkg
    adb -s $phone shell am force-stop com.catcam.controller
    foreach ($permission in $added) { adb -s $phone shell pm revoke $pkg $permission }
    adb -s $phone shell run-as $pkg ls -A cache/live-test
}
```

Expect Controller routes `host`, `relay`, `relay` and PC receiver pairs `host/host` and `relay/relay`. The viewer advances a test clock to minute 59 to exercise the renewal decision. The PC checks the initial recording against the post-outage snapshot, including the current clip and deadline. The Station decodes a frame from the finalized MP4 and checks audio metadata. Expect an empty test directory after cleanup. Inspect any leftovers if a process is interrupted. Never remove unrelated forwards or Station recordings. See [local measurements](results/M3.md#local-direct-and-relay-tests) and [deployment preparation](../infra/README.md).

### Live View controls

Use the local WebRTC procedure above with both updated debug APKs, substituting `npm run test:controls` for `npm run test:media`. Keep the Realme unlocked and both cameras pointed into a private test area. The probe uses only the test identity and drives the production Live View composable in a debug activity. Expect a failed initial connection, explicit retry, mute and unmute, accepted and rejected quality requests, a camera change and hangup. The PC Station uses a synthetic source and rejects 720p intentionally.

The controls suite runs the Realme Station first. The PC checks a short timer expiry, submits the same five-minute start request twice, then requests low, invalid, high and standard quality. It checks received dimensions, free space and media progress, switches to rear, interrupts signaling and reconnects over the local relay. Check the same recording ID, deadline, completed front clip and current rear clip before stopping. Media must keep advancing after stop. Expect three files including the timer test. Both switched recording files must have their respective capture dimensions, audio metadata and a decodable frame.

The Controller run starts a five-minute recording on the PC fixture, switches cameras and reconnects automatically after a forced interruption. Verify exactly one start, the unchanged deadline and both clip entries, manual stop and a simulated low-storage warning. Confirm cleanup as above. No hosted service change is required.

### M4 integrated run

Build the configured APKs with the [Gradle check](#repeatable-build-checks) in one invocation. Use the same JDK, SDK and existing local relay executable as above. In PowerShell 7.4 with Java 26 on PATH, run `./tools/check-controls.ps1 -Install -CheckDenied` from the root. This selects the single authorized RMX3760, replaces debug builds in place, checks denied capture if both permissions were denied, and restores only the permissions it grants. The phone must be unlocked. Point both lenses into a private area and expect short tones on the Station speaker and a brief rear torch test. The PC uses muted headless Chrome, FFmpeg, synthetic tracks and local Firebase emulators. No hosted credentials are necessary for the test identities.

The default runs both roles in order. Use `-Role station` or `-Role controller` for affected reruns, omitting `-Install` when the APK already matches. `-Scenario monitor` limits the run to the earlier monitoring flows. `-Scenario features` keeps their recording and reconnection prerequisites and skips the Station quality sweep. The wrapper passes the filters to `npm run test:controls` via CATCAM_ROLE and CATCAM_SCENARIO.

- The Station begins with an empty test library. Exercise front settings and rejections, a timed call, mute and hangup under recording, and rear focus and torch. Check that the debug renderer samples the magenta caller pattern. Counting frames cannot detect a black rendered image. Download the front clip, check both tone intervals and exclude the magenta caller pattern. Interrupt a second call and a partially transferred timer clip. Reconnect by relay, check the recording state, resume the file, verify both hashes, delete just the timer clip and restart the connection.
- The Controller uses a generated MP4. Interrupt a preview, simulate low space, pause a download, resume over a new peer and play it locally. Drive the production screens for video and voice calls, health, preview, download, cancellation and confirmed deletion. Recheck the original Live View and recording scenarios.
- Check the final app permission states, `adb -s $phone reverse --list`, and each app's test cache with `run-as`. Test directories are `cache/live-test` on the Station and `cache/controller-test` on the Controller. A crash can skip instrumentation cleanup. Inspect leftovers and remove only the affected run's UUID directory. Never clear app data.

### M5 preparation and deployment

Follow the [operating guide](OPERATIONS.md). The read-only `./tools/station-preflight.ps1` checks phone eligibility. Run the normal configured Gradle build and lint with JDK 21, then `./tools/station-release.ps1 -Rehearse` to check disposable signing and restoration. The PowerShell release tool never installs a build. For the separate PC-only check, use Java 26 in `backend/`, run `node --test test/standby.test.ts` and `npm run test:standby`. The latter runs the normal pairing and session contract against local emulators with two synthetic headless peers. Keep this separate from the real paired PC acceptance check after provisioning.

Use `./tools/standby-peer.ps1 -Action Status` for a sanitized presence report. Use `Check` for a fresh headless media session. With an empty test library only, `SeedClip` creates a five-second test clip and stores its name and digest locally. Use `VerifyClip` after upgrading and `RemoveClip` to delete only the matching test file. Keep the ignored marker until cleanup succeeds. `InterruptClip` starts a recording capped at 90 seconds for a controlled process termination test. Check the protected maintenance panel and verify that only the test partial exists before confirming discard. Never discard wanted partial files. Use `DimOff` and `DimOn` to compare idle display settings and restore dim mode. Retire both temporary PC identities after verification.

### Repeating the M1 device checks

Run from the repository root in PowerShell 7.4+ with the Android environment above. Use a connected, unlocked C53 in a private test area, with the other role stopped. Each probe opens a temporary foreground activity on the phone. No PC camera, microphone, desktop input or existing browser profile is used. Select the serial locally without saving it in the repo.

```powershell
$phone = Read-Host 'Realme ADB serial'
if ((adb -s $phone shell getprop ro.product.model) -ne 'RMX3760') { throw 'Wrong handset' }
$pkg = 'com.catcam.station'
$runner = 'com.catcam.station/.MediaProbe'
adb -s $phone shell am force-stop $pkg
foreach ($role in 'controller','station') {
    $apk = "android/$role/build/outputs/apk/debug/$role-debug.apk"
    & "$env:ANDROID_HOME\build-tools\36.0.0\apksigner.bat" verify $apk
    & "$env:ANDROID_HOME\build-tools\36.0.0\zipalign.exe" -c -P 16 4 $apk
    adb -s $phone install -r $apk
    adb -s $phone shell am start -W -n "com.catcam.$role/com.catcam.shared.RuntimeActivity"
    $appPid = adb -s $phone shell pidof "com.catcam.$role"
    adb -s $phone logcat -d --pid=$appPid -s CatCam:I
    adb -s $phone shell am force-stop "com.catcam.$role"
}
adb -s $phone shell pm revoke $pkg android.permission.CAMERA
adb -s $phone shell am instrument -w -e mode preview $runner
adb -s $phone shell pm grant $pkg android.permission.CAMERA
adb -s $phone shell am instrument -w -e mode preview $runner
adb -s $phone shell pm revoke $pkg android.permission.RECORD_AUDIO
adb -s $phone shell am instrument -w -e mode record -e lens FRONT $runner
adb -s $phone shell pm grant $pkg android.permission.RECORD_AUDIO
foreach ($lens in 'FRONT','REAR') {
    adb -s $phone shell am instrument -w -e mode record -e lens $lens $runner
    ./tools/check-clip.ps1 -Serial $phone
}
```

Expect both names, package IDs, Android version and ABI, plus a WebRTC initialization log for each role. The revoked runs should report camera or microphone denial before capture. The granted preview should report inventory and three closures. Recording should report finalization, closure and playback completion. Read instrumentation output even when ADB exits successfully. The clip checker requires FFmpeg and ffprobe on PATH. It decodes the MP4, flags timeline offsets above 100 ms at start or 150 ms at end, and removes both temporary copies. These thresholds catch regressions such as the initial microphone startup gap.

Use Node 24 and Chrome on the same trusted LAN as the Realme. Set `CHROME_PATH` if Chrome is outside its default Program Files location. The debug receiver uses CDP on a fresh headless browser. It exchanges SDP over a temporary loopback ADB reverse and measures direct WebRTC media. No external signaling service is involved.

```powershell
node --test tools/webrtc-peer/receiver.test.mjs
node tools/webrtc-peer/run.mjs $phone FRONT live
node tools/webrtc-peer/run.mjs $phone FRONT live
foreach ($lens in 'FRONT','REAR') {
    node tools/webrtc-peer/run.mjs $phone $lens combined
    ./tools/check-clip.ps1 -Serial $phone
}
adb -s $phone shell dumpsys media.camera | Select-String 'Active Camera Clients'
adb -s $phone shell am force-stop $pkg
adb -s $phone shell pm revoke $pkg android.permission.CAMERA
adb -s $phone shell pm revoke $pkg android.permission.RECORD_AUDIO
```

The two live runs test teardown and reconnection. Combined mode samples first media, just before recording, twice during the clip, immediately after stop and again after 1.5 seconds. Expect increasing frame and audio sample counters, nonzero final energy, camera closure and successful playback. If interrupted, remove only the test file with `adb -s $phone shell run-as com.catcam.station rm -f cache/probe.mp4`. Keep raw ADB and SDP output private.

### Repeating the M2 device checks

Use the same environment, APK installation, serial and package variables as for M1. Run from the repository root. Keep the phone unlocked in a private test area. Intercom routes the caller to the Realme speaker and generates two short 997 Hz tones. The PC remains muted. The Android probes finish each recording in private cache and play it on the phone. Run the checker immediately after each successful probe to inspect and remove that test file.

```powershell
adb -s $phone shell am force-stop com.catcam.controller
adb -s $phone shell pm grant $pkg android.permission.CAMERA
adb -s $phone shell pm grant $pkg android.permission.RECORD_AUDIO
try {
    adb -s $phone shell am instrument -w -e mode timer -e lens FRONT $runner
    ./tools/check-clip.ps1 -Serial $phone
    adb -s $phone shell am instrument -w -e mode switch -e lens FRONT $runner
    foreach ($name in 'switch0','switch1','switch2') {
        ./tools/check-clip.ps1 -Serial $phone -Name $name
    }
    foreach ($lens in 'FRONT','REAR') {
        node tools/webrtc-peer/run.mjs $phone $lens reconnect
        if ($LASTEXITCODE) { throw 'Reconnect failed' }
        ./tools/check-clip.ps1 -Serial $phone
        node tools/webrtc-peer/run.mjs $phone $lens intercom
        if ($LASTEXITCODE) { throw 'Intercom failed' }
        ./tools/check-clip.ps1 -Serial $phone -Intercom
    }
} finally {
    adb -s $phone shell am force-stop $pkg
    adb -s $phone shell pm revoke $pkg android.permission.CAMERA
    adb -s $phone shell pm revoke $pkg android.permission.RECORD_AUDIO
}
```

| Mode | Expected result |
| --- | --- |
| timer | A custom four-second deadline expires with no call or preview. The file excludes startup time. |
| switch | Front → rear → front produces three separately playable files with one ID and deadline. The probe reports switch duration through encoder readiness. |
| reconnect | Two new Android and PC peer connections within one recording. Both hang-ups leave camera frames and microphone samples arriving. |
| intercom | Caller video renders on the Realme. Remote playout becomes quiet during mute and resumes. After teardown, recording continues for two seconds. The checker detects both tone intervals and rejects caller test frames in the MP4. |

The module tests run with `testDebugUnitTest`. They simulate camera and microphone failures, failed lens changes, duplicate commands, failed writes, timer expiry across switching, low storage, thermal warnings, audio timing and single-copy mixing. Do not fill storage or heat the device to exercise these paths.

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

**Use real authorization.** Follow the [operating guide](OPERATIONS.md) to authorize the headless PC against the signed Station and retire it before Galaxy validation. For earlier debug-only roles the private fixture still tests the legacy code protocol. Never embed administrator credentials or automate the desktop.

**Avoid resource conflicts.** Stop the other app before switching roles. Keep app data and test identities separate. Complete Controller checks before M5. After kiosk enrollment, keep the Realme in the Station role. Run Controller regression tests on the PC with the build and unit tests. If a later change needs an Android Controller rerun, record the gap until a planned maintenance window.

**Coverage limits.** Label results by actual app, device, peer and network. A forced relay on Wi-Fi exercises TURN. It cannot establish Galaxy A26 behavior, Android 16 permissions and background transfers, carrier network behavior or real Android-to-Android interoperability. Those observations are optional and never block M1–M5.

## Media validation

Use the Realme as the Station and the PC peer as the remote endpoint. Include the relevant measurements in the milestone report.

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

On the signed pair, start Live View on the Galaxy, choose Intercom and tap Start Video Intercom. Confirm that the Realme shows a moving picture from the Galaxy front camera. Hang up, verify the Station returns to Live View, and repeat the call in the same session.

For an isolated display regression check, build `:controller:assembleDebug` with `-PdisplayProbe=true`. Confirm the APK ID is `com.catcam.controller.displayprobe` and it is absent on the test device before installing alongside the signed Controller. Run `adb -s $galaxy shell am instrument -w -e displayOnly true com.catcam.controller.displayprobe/com.catcam.shared.PairProbe`. Expect `renderedMagenta=true`. As a negative control, add `-e unsharedControl true` before the component name. The old context setup should fail with `renderedMagenta=false`. Remove only the temporary displayprobe package afterward. No media permissions are needed for this check.

While recording on the Realme, start Video Intercom. Send a known video and voice sample from the PC and capture room audio on the Station. End the call normally, then repeat with a dropped connection. Play back the clips to check that both sides are audible and recording continues after the call. Test muting and voice-only mode where available.

### Google Cloud and privacy

**Google Cloud setup.** The owner selects the Google Cloud project and billing account, region near the Station and sign-in account. Enable Firebase Authentication, Realtime Database, Cloud Run, Compute Engine and secret storage as needed. Configure restricted service identities, billing alerts, a stable endpoint and firewall rules for coturn. Keep permanent relay secrets on the server and issue temporary credentials. Test renewal during long sessions.

**Connection test.** Use the Realme and PC on home Wi-Fi. Verify direct and forced TURN routes from the selected WebRTC candidate pair. Interrupt connectivity on the test endpoint and reconnect after idle. Leave the PC's system network and the home router unchanged. When cloud setup is unavailable, show the Station as unreachable for new sessions. Reject stale requests and reconcile live state on reconnect. Verify no long-lived media room or idle video uploads.

Verify expired pairing codes, wrong Station IDs, revoked devices, stale commands and unauthorized file access are rejected. Check temporary credential renewal and resumed downloads. Confirm that an internet outage blocks new session setup on home Wi-Fi while an active Local Recording continues.

### Unattended deployment

Back up wanted data before enrollment. Check the signed APKs and key backups. Test a short tap, hold and cancel, timeout, hold and confirm, and reactivation. Check the same exit during Intercom, offline and after a reboot. Confirm no kiosk credentials or pairing screens appear.

Test screen off and dimmed kiosk operation separately. Use a visible Station activity when starting camera or microphone capture where required by [Android foreground service rules](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start). Check Realme battery restrictions. Test loss of Wi-Fi, process death, force-stop and reboot separately. Record which cases recover automatically and which require local action.

Reboot with no one touching the Station. Confirm it reconnects, retains pairing and starts Live View with audio on a fresh request from the paired PC peer. Repeat after a prolonged idle period. If automatic recovery fails, document the exact blocker and required local step before declaring the Station fit for unattended use.

Test remote capture with a dimmed display and with the screen off. Test network loss, process termination and reboot separately. [Android 15 restricts camera and microphone startup at boot](https://developer.android.com/about/versions/15/behavior-changes-15). Check whether a paired Controller can actually start Live View before and after the [first unlock](https://developer.android.com/privacy-and-security/direct-boot).

**Recovery test.** After basic media tests, set Cat Cam Station as the [dedicated Home app](https://developer.android.com/work/dpc/dedicated-devices/cookbook) and test kiosk mode on the Realme C53. Try [ADB development enrollment](https://developer.android.com/work/guide) if the phone qualifies. Otherwise use [dedicated device provisioning](https://developer.android.com/work/dpc/dedicated-devices). Confirm recovery by opening Live View from the paired PC peer without touching the Station.

## Recording results

Maintain one short Markdown report per milestone under `_docs/results/`. Include the revision, reproducible steps, expected outcome, measurements, failures, targeted reruns, coverage gaps and next action. Link the report from [the handoff](HANDOFF.md). Keep raw recordings, device identifiers, local keys and verbose logs outside Git.
