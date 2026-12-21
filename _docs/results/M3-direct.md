# M3.5b hosted direct WebRTC

Passed on 21 December 2026, following baseline commit `ff74a6e`. Hardware: Realme C53 running Android 15, with each Android role tested separately against a muted headless Chrome PC peer. Signaling and authorization used the deployed HTTPS service in `jayainternal`. The existing Cloud Run image and Terraform resources were unchanged.

## Enrollment and isolation

The owner supplied their enrollment email and completed Firebase's normal email verification. `tools/enrollment.ps1` registered the password account through the client API, sent one verification email and confirmed verification through a fresh password login and account lookup. No administrator verification flag or grant bypass was used. The generated password is kept as a Windows user-bound DPAPI SecureString in ignored `build/enrollment.clixml`; it is never passed in ADB arguments or printed in normal status output. The fixture captures `Session` output privately in memory for the fresh owner token and normal Controller enrollment. Keep this state protected. Before everyday Controller setup, choose how the owner will recover/set their own password; resetting it will require updating the test fixture credential.

The hosted PC fixture rejects emulator variables, insecure configuration and a prior unresolved cleanup manifest. Only newly created test installation IDs are tracked. It uses administrator credentials solely for removal of those exact temporary database nodes and Android test accounts; PC identities delete themselves. The owner account is preserved. Final inspection found one verified owner, no temporary users and no Station database records.

The Android probe has a dedicated debug-only visible activity and its own `catcam-probe` credential alias. It does not load or clear the user's normal pairing profile. The owner explicitly approved foreground activity on the Realme. All PC activity stayed in the background; no desktop mouse, keyboard or window focus was used.

## Device results

**Controller on Realme:** a generated QR image was decoded, a fresh installation enrolled using the verified password account, and the PC Station confirmed the normal pending claim. Status reconciled successfully. Two independently established Live View sessions decoded generated PC video and received audio; both selected a direct local candidate (`host`). Viewer lease checks and teardown passed. Revocation denied the Controller's next request. This is QR bitmap coverage, not a physical optical scan or complete UI interaction test.

**Station on Realme:** the PC Controller claimed the Station's fresh challenge with the verified owner token, and the Station approved the pending claim through the normal API. Local Recording ran across two completely new peer sessions and an authorized hang-up. Both state snapshots had the same recording ID, current clip and original deadline. After the call, the file finalized with nonzero bytes, audio metadata and a retrievable video frame. The temporary test clip was deleted.

| PC receiver sample | First decoded media from negotiation start | Video | Frames decoded / dropped | Audio | Candidate route | RTT |
| --- | --- | --- | --- | --- | --- | --- |
| Session 1 | 2,527 ms | VP8, 640×360 | 45 / 0 | Opus, 92,640 samples | host/host | 7 ms |
| Session 2 | 2,652 ms | VP8, 640×360 | 46 / 0 | Opus, 95,040 samples | host/host | 7 ms |

Frame and audio sample counters increased during each observation interval and received audio energy was nonzero. WebRTC used authenticated SDP with the required DTLS fingerprint and secure RTP profile; no unencrypted media path was added. These short measurements do not establish sustained frame rate, long-session latency or the maximum supported quality.

Two early runs failed at setup with Android `UnknownHostException`. System-shell DNS resolution and the installed internet permission were healthy. Starting the dedicated phone activity before any networking resolved the failure; both roles then passed. No Wi-Fi, router, DNS or project authorization settings were changed to work around it.

## Reproduction and checks

With existing ignored client configuration, verified DPAPI enrollment state, authorized ADB connection and configured debug APKs installed, run from `backend/`:

```powershell
node test/phone.ts --media --hosted ../build/hosted-client.json
```

The Station test needs camera/microphone permissions. This session recorded their previous state, granted only the needed permissions and restored them in a `finally` block. Both apps were stopped after the run. No app data or recordings were cleared. Final checks found an empty active-camera list and zero ADB reverse mappings. The exact-ID cleanup manifest reported completion.

Passed: both debug APK builds, both optimized release builds, 24 Android unit tests and lint (five existing warnings, zero errors); backend type checking/build and 15 unit tests (including hosted isolation and unfinished-cleanup rejection), Firebase emulator authorization regression, and two receiver tests. Release builds contain neither the instrumentation nor the dedicated probe activity. Firebase's existing dependency deprecation warning remains.

## Next checkpoint and limits

M3.5b is complete for the agreed Realme/PC scope. M3.6b remains unchecked: run forced hosted relay, connection loss and actual credential renewal with traffic/latency measurements. The hosted direct fixture deliberately does not use the local relay, inject emulator authentication, or force production relay policy. The hang-up/reconnect check is not an internet-outage simulation. Galaxy A26, Android 16, two-phone interoperability and unattended recovery remain unverified. Preserve the prior rear-lens timestamp warning for the next lens-specific test.
