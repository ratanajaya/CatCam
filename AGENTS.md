# Cat Cam development

Start with [README.md](README.md) for the product and [_docs/ARCHITECTURE.md](_docs/ARCHITECTURE.md) for the design.

## Repository

| Path | Contents |
| --- | --- |
| `android/station` | Station app and dedicated (kiosk) mode |
| `android/controller` | Controller app |
| `android/shared` | UI, pairing, WebRTC and session code used by both apps |
| `android/station-media` | Camera, microphone, encoding and clip storage |
| `backend` | TypeScript authorization service, and `install.ts`, the owner's phone installer |
| `contracts` | Session contract v1 and its shared test cases |
| `infra` | Terraform for Cloud Run and the TURN relay |
| `tools` | PowerShell checks and release scripts, headless WebRTC peer, Go TURN peer |

Rules that are easy to break:

- The Station owns the camera, microphone and recording timer. A recording must survive the call ending or the connection dropping.
- Change the session contract in Kotlin, TypeScript and `contracts/fixtures/v1.json` together.
- Keep test signaling, probes and fixtures out of release builds. Keep credentials and private configuration out of both APKs, logs and Git.

## Toolchain

- Node 24 or newer for `backend` and `tools`
- JDK 21 for Android builds, Java 25 or newer for the Firebase emulators
- Android SDK platform 37 and Build Tools 36.0.0, with `ANDROID_HOME` set. Use the Gradle wrapper.
- PowerShell 7.4 or newer for `tools/*.ps1`
- Terraform 1.9 or newer (1.x), Go 1.27.5, ffmpeg and Chrome for the checks that use them

The root `build/` folder is ignored by Git and local to each PC. It can hold portable tools, the hosted client configuration, signed APKs and the only copies of the signing keys (`build/signing/`). Never delete or clean it, including with `git clean -x`. If `build/env.ps1` exists, dot-source it in PowerShell 7 to put the local tools on PATH. Add `-Firebase` for the emulator tests.

## Delivery and testing

Implement the full scope of a change across the apps, services and test fixtures before running verification. Then run one integrated pass, reuse builds and fixtures, and rerun only affected checks after fixes. Check backups and recovery before destructive provisioning or lockdown.

These checks need no phone or cloud account. Run `npm ci --ignore-scripts` in `backend/` first.

| Area | Command, from the repository root |
| --- | --- |
| Backend and infrastructure | `./tools/check-deployment.ps1` (add `-WithFirebase` with Java 25 to include the emulator tests) |
| Headless peer | `node --test tools/webrtc-peer/receiver.test.mjs` |
| Android | `./android/gradlew.bat -p android :station:assembleDebug :controller:assembleDebug testDebugUnitTest lintDebug` |

Hosted tests, deployments and `terraform apply` affect live, billable resources. Run them only when asked.

## Connected Android devices

| Phone | Role | Model |
| --- | --- | --- |
| Realme C53 | Station, enrolled as Device Owner | `RMX3760` |
| Samsung Galaxy A26 | Controller, the owner's everyday phone | `SM-A266B` |

Keep the Samsung for final validation. Prioritize all work that can be completed with the Realme and a headless PC peer before introducing the Samsung.

Use connected Android devices for Cat Cam development and testing without asking for permission. This standing authorization includes ADB, installing and launching debug builds, using the phone in the foreground, interacting with its UI, and temporarily granting and using camera and microphone access.

Select the intended device explicitly. Preserve existing pairing data and recordings. Restore temporary permission changes and remove test clips and ADB forwards after each run.

Never turn off USB debugging on either Cat Cam phone. Leave it enabled after tests, upgrades and handover.

**Both phones run signed, paired releases.** Check what is installed before you install anything. A debug build cannot update a signed app, and uninstalling or clearing the signed app destroys its pairing and recordings. Never do that to make a debug build fit. `tools/check-controls.ps1`, `tools/test-hosted-relay.ps1` and the `test:phone`, `test:media` and `test:controls` scripts need debug builds on the Realme, so they cannot run while the signed Station is installed.

To update a signed app, raise its version, build the release with the hosted configuration, and sign it with `tools/station-release.ps1` and the original key. That needs the private files in `build/`.

The apps set `FLAG_SECURE`, so screenshots are black. Read the screen with `uiautomator dump` instead.

## Desktop

Keep the PC desktop available during tests. Ask before taking desktop focus or controlling the PC mouse or keyboard.
