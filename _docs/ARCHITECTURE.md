# Cat Cam architecture

This describes the current design of Cat Cam. The two independently installable Android apps use Kotlin and Jetpack Compose.

## Connection and ownership

```mermaid
flowchart LR
    C[Cat Cam Controller]
    S[Cat Cam Station]
    F[(Station internal storage)]
    subgraph G[Google Cloud]
        A[Firebase Authentication]
        B[Cloud Run authorization]
        D[Firebase Realtime Database]
        T[Compute Engine TURN relay]
    end
    C -->|Device identity| A
    S -->|Device identity| A
    C <-->|Requests, status and signaling| B
    S <-->|Heartbeats and signaling| B
    B -->|Verify tokens| A
    B <-->|Grants and session feed| D
    C <-->|Encrypted WebRTC| S
    C <-.->|Fallback| T
    T <-.->|Fallback| S
    S -->|Local Recording| F
```

**Connection path.** The phones try direct, encrypted WebRTC first. When networks block it, a TURN relay on Google Compute Engine carries the encrypted media. Internet access is required for setup and reconnection even on home Wi-Fi. Control messages are small. Keep media and file bytes out of the database.

## Station Pairing and access

**Personal installation.** Both apps silently authenticate as distinct Firebase installations. The [owner PC installer](../backend/install.ts) reads public installation IDs from the signed apps using an explicit USB broadcast protected by android.permission.DUMP. It validates the accounts and atomically authorizes one Controller using the owner’s local cloud credentials. It refuses to replace an existing grant. The PC saves the verified public Station ID in the ignored build folder so the Controller can be installed without another USB connection to the Station. Supplying that ID cannot grant access. A failed final write can be retried with the same devices. No camera credential is embedded in either APK.

The Station inspects its existing grant on startup and waits for installation without requesting a ticket. Android Keystore protects refresh tokens. On HTTP 401 the client refreshes the same identity and retries once. Network failures and HTTP 403 never erase the saved Station. The Station checks its grant before tearing down recording on a denied session. Historical code and QR service endpoints remain for older builds and debug fixtures.

**Authorization.** Use separate device identities, [Firebase Realtime Database rules](https://firebase.google.com/docs/database/security) scoped to each pairing and server-side authorization for privileged operations. Deny unknown, expired, replayed and revoked requests. Bind WebRTC session negotiation to the authenticated devices. Test unpaired and revoked PC test identities. Keep credentials, raw media and private signaling details out of logs.

**Lost-device recovery.** Hold to exit kiosk, confirm and choose **Remove Controller access**. The service clears its feed and rejects the revoked identity. Use the installer for the replacement phone.

**Dedicated mode.** Only the Station declares an Android device administrator and a disabled Home alias. Activation requires Device Owner enrollment, backup confirmation and media permissions. Android applies lock task asynchronously. The Station waits for confirmation and reapplies lock task on resume. A long press and confirmation exits offline, including during Intercom. It leaves Device Owner enrollment and the Controller grant in place. Anyone with physical access can exit. The kiosk keeps the display awake even with dimming disabled.

The Controller has no Device Owner component. Startup retries pairing inspection after network failures. The Station uses the foreground activity for media and defaults to 5% brightness in dim standby. Android launches the preferred Home app after reboot. There is no camera boot receiver or keyguard override. The Realme required an awake display for continuous reachability.

## From idle to a recorded call

1. The Controller authenticates with Firebase. A small TypeScript service on Cloud Run checks its grant for the Station, opens a session and issues temporary relay credentials. The service keeps online status and session setup in Firebase Realtime Database. The apps never access the database directly.
2. The Station checks the request, opens the selected camera and microphone, and sends encrypted audio and video over WebRTC. Each request has a unique ID and a short expiry time, so a delayed request cannot start a stale call after an outage.
3. When the user taps Record, the Station starts a local file and acknowledges its recording ID and optional stop time. The Controller shows recording as active only after confirmation. If the connection drops, the Station retains the recording state and timer. On reconnection, the Controller fetches current state before issuing another command.
4. The Station owns capture independently of the WebRTC session. One camera session feeds live video and a local hardware encoder. The microphone is mixed after echo processing with incoming call audio for the file only. Disconnecting the peer must leave the recording and its microphone running.
5. Video Call adds the caller's video and speaker playback. On call end, remove those sources. Keep CCTV open if still requested. Keep any active recording until its own stop condition.
6. Close unused capture and network resources. Restore the Station's idle display and maintain lightweight presence. Show last contact separately from confirmed camera readiness.

### Command behavior

**Foreground transport.** While the paired Station is in the foreground it contacts the service every three seconds. A missed 15-second lease or a changed connection ID clears pending work. The Controller checks last contact, opens a scoped session, waits for Station state and sends `readStatus` or `liveView`. Later commands use the same session. All reads and writes go through the service. Database rules also limit reads of the feed to the Station and the current Controller. Transport errors rotate the Station connection ID. Neither phone has a LAN fallback.

**Live View.** The Controller negotiates send/receive transceivers with scoped ICE settings. It has no outgoing sources and keeps audio recording disabled until the user starts Intercom. The Station checks the request, acquires capture and sends the answer alongside its acknowledgment. Both use complete descriptions. The Controller waits for decoded video before reporting Live View. Its watch requests renew a 15-second lease. Hangup, revocation, transport failure or lease expiry releases the peer at the next Station check. A previously connected viewer retries while foregrounded. A failed initial request requires another user action. Before TURN credentials expire, open a fresh authorized session and replace the peer. This can briefly interrupt Live View. Keep the recorder outside the peer lifetime.

The [v1 session contract](../contracts/README.md) defines the wire format, time checks and ordering rules. Kotlin and TypeScript use the same [test cases](../contracts/fixtures/v1.json). A fresh session starts with a full Station snapshot. Commands name the revision they observed, so a delayed stop or lens change cannot silently act on a newer recording. The transport must supply verified scope, authorization and time. The Kotlin and TypeScript tests verify these rules locally.

| Request or event | Station responsibility | Controller behavior |
| --- | --- | --- |
| Start Local Recording | Validate authorization and free space. Start once per request ID. Return recording ID and deadline. | Show pending until acknowledged. Query current state on timeout. |
| Switch camera while recording | Finalize the first file, switch lens, open the next file under the same recording ID and deadline. | Show active lens, clip and actual recording state, including any failure. |
| Duplicate, delayed or revoked request | Return the previous result for a valid duplicate or reject an invalid request. | Never issue a second recording to resolve an uncertain result. |
| Stop or safety limit | Finalize the current file and retain the stop reason. | Refresh status and clip list, including on reconnect. |
| Disconnect | Keep active local capture independent of the peer, timer and safety checks running. | Restore the authoritative Station state before new commands. |

Use scoped IDs for the Station, Controller, session, request, recording and clip. Apply expiry and authorization before any side effect. Commands such as delete must name an exact clip. Keep voice, video and secrets out of diagnostic logs.

## Shared capture

**Station owns the media.** Use a single capture coordinator for the selected lens and microphone. A live session, a recorder and Video Intercom each request the sources they need. Release each source only after its last user finishes. Keep display and network lifetimes separate.

| Input | Live path | Local Recording path |
| --- | --- | --- |
| Station camera | WebRTC video track with adaptive quality | Hardware H.264 encoder and MP4 file |
| Station microphone | Echo processing and WebRTC audio | Same microphone samples with echo control |
| Controller microphone | Station speaker | Mix one copy into the recorded room audio |
| Controller camera | Full screen on Station | Excluded |

**Video.** Both apps use Kotlin and Compose. Tests on the Realme support sharing one Camera2 texture between preview, a MediaCodec input surface via EGL and a scaled WebRTC source. Keep recording at sensor output resolution and apply rotation in MP4 metadata. Use [MediaMuxer](https://developer.android.com/reference/android/media/MediaMuxer) for H.264 and AAC. A codec count is only an [upper bound](https://developer.android.com/reference/android/media/MediaCodecInfo.CodecCapabilities). Recording during Video Intercom runs the live encoder, the recording encoder and the incoming video decoder together. This passed a short test on the Realme.

**Audio.** Device testing selected `io.github.webrtc-sdk:android:150.7871.10` for explicit microphone ownership. The Station holds the audio device and factory across peer lifetimes. Dispose a peer at a microphone block boundary. Use the platform echo-controlled mono microphone stream for uplink and mix each decoded playout block once into a separate recording buffer. Never send the mix back to the caller. Incoming video has only a display sink.

**Module boundary.** Only the Station links `station-media`. Both apps link WebRTC. The ADB instrumentation, test signaling socket and PC fixtures stay outside release builds. Keep the capture and recorder instances alive independently of a call. Serialize recorder commands off the main thread and close consumers before closing capture.

**Recording state.** The Station owns the recording ID, monotonic deadline and clip list. The encoder writes a private partial file, then publishes the MP4 after muxer finalization. Finalize before switching and wait for both encoded tracks before acknowledging the new clip. If a switch fails, preserve completed clips and report the current state. Recording stops at 256 MiB free and Android severe thermal status. Never silently delete existing recordings.

**Live controls.** Three presets cap WebRTC output at 180p/10 fps/350 kbps, 360p/24 fps/1500 kbps (default) or 720p/30 fps/3000 kbps. WebRTC can deliver less. The viewer negotiates ordered data channel 0 (`catcam-quality-v1`) inside the authenticated peer. Only the peer's video limits use this channel. The Station checks the lease on heartbeat, applies the sender limits and adapts the live video source. It echoes `LOW`, `STANDARD` or `HIGH` on success, or replies `REJECTED`. One change can be outstanding. An uncertain reply retires the peer. Neither the camera format nor the MP4 encoder changes. Mute controls Controller playback only.

**Live camera changes.** The existing scoped `switchLens` request goes through the service with the last confirmed revision and active recording ID. The Station checks the recording again before switching. It returns the resulting lens and recording snapshot. The Controller never replays a pending switch on reconnect.

## Controller features

**Mode selection.** CCTV, Record Video and Video Call open different controls for the same live session. CCTV is live only and has no cloud archive. Starting a recording or sending Controller media requires a separate action. The Controller reports active calls and recordings from the Station snapshot, independently of the selected panel. The protocol names remain `liveView` and `intercom`.

**Recording controls.** Live View sends scoped `startRecording` and `stopRecording` commands through the service. The Controller serializes these with camera changes and waits for the resulting Station snapshot. Manual recording has no deadline. The 5, 15, 30 and 60 minute presets and positive whole-minute custom values use the Station timer. While a recording is active, the Station publishes a new state after an autonomous stop and the viewer checks for it on lease renewal. Ending the view closes the peer only. The Station app still needs to stay in the foreground.

**Recording safety.** During Live View the Station reports free bytes and any storage or thermal block on negotiated WebRTC channel 2 (`catcam-safety-v1`). Reports are advisory and expire after ten seconds. A missing or blocked report disables start. Stop remains available. The recorder independently enforces limits when opening each clip and throughout capture.

**Recording library.** During authorized Live View, negotiated ordered WebRTC channel 6 (`catcam-files-v1`) serves only finalized Station MP4s. Files have two canonical UUIDs for recording and clip. The Controller requests a page of 40 entries (LIST), a range at a byte offset (READ, up to 48 KiB) or a SHA-256 digest (HASH). Requests carry a sequence number. Each binary reply starts with that number as a big-endian 64-bit integer. No payload means failure. One request is outstanding at a time. The worker stops serving on peer closure or lease expiry. No bytes go through signaling.

Preview uses seekable in-memory ranges with Android MediaDataSource. Manual foreground downloads keep a private partial file, reserve 32 MiB locally and verify length and SHA-256 before publishing the copy. Use Resume after leaving the screen, a connection loss or an app restart. Station deletion uses the v1 `deleteClip` command after confirmation, with both IDs and the current revision. Controller copies remain separate and playable offline.

**Video Call.** The Controller requests permission on demand and attaches a microphone and optionally a front camera to its negotiated senders. The video track feeds a mirrored local preview over the Station picture. The Station accepts the scoped `intercom` command without a local prompt. Its renderer shares the decoder’s EGL context and leaves a separate strip for the kiosk exit gesture. Hangup detaches the Controller devices and returns to CCTV. Transport loss closes the call. Reconnection leaves the caller’s microphone and camera off.

**Call audio.** The Controller checks the WebRTC microphone start callback. The Station requests transient audio focus, selects the built-in speaker and confirms a playback callback and the active communication route. Both ends retry audio startup once. If Station playout fails, the Station rolls back the call and reports the actual state. When the Station speaker is enabled and Android call volume is at minimum, the app temporarily raises it to midrange. Hangup restores the previous level unless someone changed it during the call. The in-app speaker slider controls WebRTC gain independently.

**Remote Management.** Negotiated channel 4 (`catcam-management-v1`) carries health reports and one pending setting. Only a successful Station heartbeat processes changes. Camera changes check the supplied active lens and Camera2 ranges before updating the repeating request. The torch turns off on disconnect. Room uplink mute leaves recording audio intact. Intercom volume affects remote audio, and brightness is scoped to the Station window. Dim idle keeps the foreground display awake. Settings live for that Station activity's foreground lifetime. A connection restart retires the session while keeping the recorder alive. A stopped app cannot receive commands.

Health reports expire after ten seconds. They contain server last contact, battery level, charging state, battery temperature, Android thermal status, network type and validation, free bytes, supported controls and up to twelve event codes with timestamps. Check Station separately for reachability without opening the camera. Failure to contact the service is distinct from the service reporting the Station offline.

## Testing with one phone

The [headless Windows peer](../tools/webrtc-peer/) can supply the other end of a session, so each app can be tested without the second phone. Keep it outside the APKs, scripted and free of user-facing controls. Reuse the session contracts. The PC needs no access to the owner's camera, microphone or desktop input.

**Isolated call check.** Build both debug APKs with `-PdisplayProbe=true` and verify the `.displayprobe` package names before installing them. Only these temporary packages need camera and microphone grants for the test. From `backend/`, set `CATCAM_SCENARIO=call` for `npm run test:controls` with the local Firebase emulators. The call scenario targets only the isolated packages. The default fixture sends landscape video. Set `CATCAM_PORTRAIT=true` to check portrait video as well. Remove both temporary packages after testing. Leave the signed apps and their grants in place.

The Station check compares the rendered video bounds with the exit control, inspects the selected speaker and counts audible playback blocks during playback, mute and unmute. Each phone microphone reading reports the 997 Hz test tone and nearby noise in dBFS. The return path to the PC may suppress that tone through echo cancellation. The Controller check verifies a smaller preview inside the Station picture, then checks its removal on hangup and during a voice call. Neither check saves a clip or activates kiosk policy.

## Repository layout

Keep the names Cat Cam Station and Cat Cam Controller in app labels, documentation and user-facing messages.

| Path | Responsibility |
| --- | --- |
| `android/station` | Cat Cam Station app and dedicated (kiosk) mode |
| `android/controller` | Cat Cam Controller app, viewing and remote controls |
| `android/shared` | Shared Kotlin UI, pairing, WebRTC and session state |
| `android/station-media` | Camera, microphone, encoding and clip storage |
| `backend` | Node.js and TypeScript service on Cloud Run, database rules and the owner PC installer |
| `infra` | Terraform for Cloud Run, service identities and the TURN relay |
| `contracts` | Versioned commands, responses and test examples |
| `tools/webrtc-peer` | Development-only headless PC peer, excluded from both APKs |
| `tools/turn-peer` | Local TURN relay for media tests |
| `tools` | PowerShell checks, release signing and hosted test scripts |
| `_docs` | Architecture and README images |

Keep the Gradle Wrapper and build configuration with the Android project. Keep privileged configuration out of both APKs. Share data contracts and session behavior across the apps while retaining camera ownership in Cat Cam Station.
