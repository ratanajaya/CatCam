# Cat Cam

**I wanted to video call my cats. They’re terrible at picking up.**

![A ginger tabby high-fives a smiling man through a wall-mounted phone during a video call.](_docs/assets/cat-cam.png)

Cat Cam turns a spare Android phone into a pet camera that answers video calls automatically. I can check in from my everyday phone, talk to the cats face to face, and save a clip even if my connection drops halfway through.

The **Station** stays at home. The **Controller** is my everyday phone. Both run signed Kotlin apps built with Jetpack Compose. The cats have no account, no password, and full discretion to walk away.

[Architecture](_docs/ARCHITECTURE.md) · [Deployment](infra/README.md)

## Choose a mode on the Controller

1. **CCTV** lets me watch and listen while connected. I can switch lenses, adjust zoom and exposure, or lower the stream quality. Watching alone saves nothing.
2. **Record Video** saves clips on the Station. I can choose **Until stopped** or set a timer. Recording continues after I disconnect, subject to storage and temperature limits.
3. **Video Call** puts my face on the Station’s screen and my voice on its speaker. I see the room with my own camera in a small mirrored window. I can also start a voice call. Hanging up leaves the live view open.

The controls work together. During a video call, tap **Controls** → **Record Video**, choose a duration, then tap **Start recording on Station**. The clip includes the room and both voices. My face stays out of the saved video. Downloading a clip leaves the original on the Station until I delete it.

## The recording outlives the call

The most useful design decision was giving the Station ownership of the camera, microphone, and recording timer. A WebRTC call is just one consumer of those resources.

The [capture engine](android/station-media/src/main/kotlin/com/catcam/media/StationCapture.kt) feeds the same Camera2 frames to WebRTC and a hardware H.264 encoder. That lets me watch at 360p while saving a 720p clip. If the network disappears, the encoder keeps writing. When I reconnect, the Controller reads the recording ID, clips, and deadline from the Station.

The phones try a direct encrypted WebRTC connection first. A TURN relay carries media when a direct route fails. Cloud Run and Firebase handle device authorization and signaling. **There’s no cloud video archive.** Starting or reconnecting a session requires internet access.

## What I tested on real hardware

| Test | Observed result |
| --- | --- |
| Reboot the Station unattended | The Station finished booting in 34 seconds. At the 44-second check it was online in kiosk mode, and a fresh PC request delivered video and audio. |
| Drop the connection while recording | The rear camera kept recording through the outage. The replacement session reported the same recording and deadline. |
| Interrupt a clip download | The transfer resumed at byte 49,152. The completed file passed SHA-256 verification. |
| Force the relay path | Both Android roles, tested separately against a headless PC, recovered from a transport drop and renewed TURN credentials. |

## Explore the project

| Area | Where to start |
| --- | --- |
| Android apps | [Station](android/station/) · [Controller](android/controller/) · [Shared UI and WebRTC](android/shared/src/main/kotlin/com/catcam/shared/) |
| Camera and recording | [Capture ownership](android/station-media/src/main/kotlin/com/catcam/media/CaptureOwners.kt) · [MP4 encoder](android/station-media/src/main/kotlin/com/catcam/media/Mp4Encoder.kt) · [Voice mixer](android/station-media/src/main/kotlin/com/catcam/media/VoiceMixer.kt) |
| Session protocol | [Kotlin and TypeScript contract](contracts/README.md) · [Shared test cases](contracts/fixtures/v1.json) · [Authorization service](backend/README.md) |
| Deployment and testing | [Terraform](infra/) · [Headless WebRTC peer](tools/webrtc-peer/) · [Architecture](_docs/ARCHITECTURE.md) |

To try the session and authorization tests locally, use Node.js 24 or newer. No phones or cloud credentials are needed.

```sh
cd backend
npm ci
npm test
```

This is a personal deployment for one Station and one Controller. The [installer](backend/install.ts) links the devices using the owner’s PC. Running your own setup requires a Firebase project, a Cloud Run service, and your own signing keys.

The next field test is a fresh call over mobile data with the Station in its final wall mount.
