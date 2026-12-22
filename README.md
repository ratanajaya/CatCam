# Cat Cam

**I wanted to video call my cats. They’re terrible at picking up.**

![A ginger tabby high-fives a smiling man through a wall-mounted phone during a video call.](_docs/assets/cat-cam.png)

Cat Cam turns a spare Android phone into a pet camera that answers video calls automatically. I can check in from my everyday phone, talk to the cats face to face, and save a clip even if my connection drops halfway through.

The **Station** is a Realme C53 running Android 15 at home. The **Controller** is a Samsung Galaxy A26 running Android 16. Both run signed Kotlin apps built with Jetpack Compose. The cats have no account, no password, and full discretion to walk away.

[Architecture](_docs/ARCHITECTURE.md) · [Device tests](_docs/results/Personal.md) · [Build and test](_docs/TESTING.md) · [Deployment](infra/README.md)

## What happens when I call

1. **Look in.** Live View opens the Station’s camera and microphone. I can switch lenses, adjust zoom and exposure, or lower the stream quality on a slow connection.
2. **Say hello.** Video Intercom puts my face on the Station’s screen and my voice on its speaker. Hanging up takes me straight back to watching the room.
3. **Keep the good part.** A recording captures the room and both sides of the conversation. My face stays out of the saved video. Clips live on the Station until I choose to download or delete them.

## The recording outlives the call

The most useful design decision was giving the Station ownership of the camera, microphone, and recording timer. A WebRTC call is just one consumer of those resources.

The [capture engine](android/station-media/src/main/kotlin/com/catcam/media/StationCapture.kt) feeds the same Camera2 frames to WebRTC and a hardware H.264 encoder. That lets me watch at 360p while saving a 720p clip. If the network disappears, the encoder keeps writing. When I reconnect, the Controller reads the recording ID, clips, and deadline from the Station.

The phones try a direct encrypted WebRTC connection first. A TURN relay carries media when a direct route fails. Cloud Run and Firebase handle device authorization and signaling. **There’s no cloud video archive.** Starting or reconnecting a session requires internet access.

## What I tested on real hardware

| Test | Observed result |
| --- | --- |
| [Reboot the Station unattended](_docs/results/Personal.md#realme-c53) | The Realme finished booting in 34 seconds. At the 44-second check it was online in kiosk mode, and a fresh PC request delivered video and audio. |
| [Drop the connection while recording](_docs/results/M4.md#station-on-realme) | The rear camera kept recording through the outage. The replacement session reported the same recording and deadline. |
| [Interrupt a clip download](_docs/results/M4.md#station-on-realme) | The transfer resumed at byte 49,152. The completed file passed SHA-256 verification. |
| [Force the relay path](_docs/results/M3-relay.md#passed) | Both Android roles, tested separately against a headless PC, recovered from a transport drop and renewed TURN credentials. |

### The black screen that ran at 30 fps

During a call from the Galaxy, the Realme reported **120 frames rendered in four seconds**. The screen was black.

The decoder produced GPU textures in one EGL context. The call dialog created a separate context that couldn’t read them. The renderer could still count every frame it presented.

I [made the renderer share the decoder’s context](android/shared/src/main/kotlin/com/catcam/shared/RemotePanel.kt) and added a [test that checks the pixels](android/shared/src/debug/kotlin/com/catcam/shared/PairProbe.kt). It sends a magenta test image through the display code. The old setup failed the color check. The fix passed, and the [Galaxy-to-Realme call showed a moving picture](_docs/results/Personal.md#video-intercom-on-the-galaxy-a26-and-realme-c53).

## Explore the project

| Area | Where to start |
| --- | --- |
| Android apps | [Station](android/station/) · [Controller](android/controller/) · [Shared UI and WebRTC](android/shared/src/main/kotlin/com/catcam/shared/) |
| Camera and recording | [Capture ownership](android/station-media/src/main/kotlin/com/catcam/media/CaptureOwners.kt) · [MP4 encoder](android/station-media/src/main/kotlin/com/catcam/media/Mp4Encoder.kt) · [Voice mixer](android/station-media/src/main/kotlin/com/catcam/media/VoiceMixer.kt) |
| Session protocol | [Kotlin and TypeScript contract](contracts/README.md) · [Shared test cases](contracts/fixtures/v1.json) · [Authorization service](backend/README.md) |
| Deployment and testing | [Terraform](infra/) · [Headless WebRTC peer](tools/webrtc-peer/) · [Operating guide](_docs/OPERATIONS.md) |

To try the session and authorization tests locally, use Node.js 24 or newer. No phones or cloud credentials are needed.

```sh
cd backend
npm ci
npm test
```

This is a personal deployment for one Station and one Controller. The [installer](backend/install.ts) links the devices using the owner’s PC. Running your own setup requires a Firebase project, a Cloud Run service, and your own signing keys. The dedicated kiosk is specific to the Realme C53.

The next field test is a fresh call over mobile data with the Station in its final wall mount.
