# Cat Cam development milestones

**The signed Station is deployed.** M5 remains open for the remaining recovery evidence and physical installation checks. Earlier checkboxes record completed work. The feature numbers below preserve references to the previous plan.

Read [HANDOFF.md](HANDOFF.md) first. Use [REQUIREMENTS.md](REQUIREMENTS.md) for product behavior and [TESTING.md](TESTING.md#milestone-verification) for verification.

## Available hardware

Use the Realme C53 and a headless Windows PC peer. Complete both Android role checks before kiosk provisioning. Reserve the Galaxy A26 running Android 16 for final validation after all Realme and PC work. No milestone requires a second handset, an emulator, mobile data or a timed endurance run. Record untested hardware and networks as unverified.

## Delivery workflow

1. Inspect Git status and the current implementation. Preserve unrelated work. Plan the full milestone across the apps, services, fixtures and documentation.
2. Implement all remaining features together. Write success, failure and regression tests as you go. Defer running builds, lint, tests and device checks until the complete milestone is ready. Continue through the feature list without pausing for individual acceptance runs or handoffs.
3. Run the milestone’s integrated verification pass. Combine overlapping scenarios and reuse the same build and setup. After fixes, rerun failed and affected checks only. Keep device safety prerequisites in their required order.
4. Review the diff and new files. Remove temporary code, unused dependencies, bypasses, credentials and generated output. Keep test tools out of release apps. Leave no placeholder controls or broken routes.
5. Mark the milestone complete only when its exit criteria pass. Update the results, affected docs and [handoff](HANDOFF.md) together. If commits are authorized, commit the delivery and check the working tree.

**If interrupted or blocked**, preserve work and record what is implemented, what remains and which checks are pending. Continue independent work where possible. Resume the same delivery without creating smaller milestones or repeating valid checks. Never mark unrun tests as passed.

## M1. Prove the toolchain and Realme C53 hardware

**Start here.** No cloud project, factory reset or production pairing is required. Consult [setup and testing](TESTING.md). Use debug-only probes with observable results. Build only the modules needed now.

- [x] **M1.1 — Reproducible builds.** Add the Gradle Wrapper, pinned build configuration, ignore rules and two independent minimal Kotlin apps. Each displays its own name and runtime information. Verify JDK 21, build both APKs, run lint and baseline tests. Document the exact commands.
- [x] **M1.2 — Physical deployment.** Install the two distinct packages on the Realme C53. Launch each separately, verify package identity, ABI, OS and native WebRTC library loading. Stop the Controller before testing the Station. Record results without serials.
- [x] **M1.3 — Camera inventory.** Add a debug capability report and working preview. Enumerate both lenses, supported outputs, controls and codecs. Test switching, permission denial and release after closing preview. Save a sanitized device profile.
- [x] **M1.4 — Local media baseline.** Capture a short hardware-encoded H.264 and AAC clip in private storage. Start at front 720p and test rear 1080p if available. Verify playback, audio sync, clean stop and a second recording. Report actual codec and frame rate.
- [x] **M1.5 — Live media baseline.** Connect the Realme Station to a headless WebRTC receiver on the Windows PC with explicit debug-only signaling. Verify decoded video, received audio, startup delay, teardown, reconnect and release of capture resources. Keep test signaling out of release builds.
- [x] **M1.6 — Simultaneous capture.** Start and stop Local Recording while the PC receives Live View from the Realme. Confirm frames keep arriving, play the local file, check audio sync and record actual frame rate. Test both lenses and document any fallback profile.

**Exit M1.** Both apps build and launch separately on the Realme. A short report identifies a working simultaneous profile, limitations and the media approach worth continuing. Keep useful diagnostics in debug sources. No paid infrastructure is needed.

## M2. Make the media engine independent of the call

**Requires M1 evidence.** Follow the [shared capture design](ARCHITECTURE.md). Promote only proven code from the probes.

- [x] **M2.1 — Capture ownership.** Move camera and microphone ownership into the Station media module. Test idle, preview, live, record and combined transitions, including failure to acquire a source. Verify the last consumer releases each resource.
- [x] **M2.2 — Independent recording.** Implement recording IDs, clip finalization and manual stop. Disconnect and recreate the entire peer session while recording. Play back the result to prove local audio and video survived.
- [x] **M2.3 — Timers and safety.** Implement the agreed durations, custom deadline and storage and thermal stops. Test expiry without a connected Controller, simulated warnings, failed writes and duplicate commands. Preserve completed files.
- [x] **M2.4 — Lens switching.** Finalize the old clip and open the next under the same timer. Test both directions and failure to open the new lens. Report the true recording state and verify both files.
- [x] **M2.5 — Video Intercom media.** Send a known audio and video sample from the PC. Add remote playback and mix the caller's voice once into the Station recording. Test remote mute, call teardown and reconnection, and verify the recording continues after the call. Exclude Controller video from the file.

**Exit M2.** The Realme Station and PC peer demonstrate the Station media lifecycle without production networking. Confirm the library choice or revise it using the evidence. Remove duplicate experimental capture paths.

## M3. Secure internet connectivity through Google Cloud

**Requires M2.** Use [the connection design](ARCHITECTURE.md) and [relay cost model](STREAMING.md). Keep local verification separate from creation of billable resources.

- [x] **M3.1 — Session contract.** Define versioned request, acknowledgment, expiry, error and state messages. Test duplicates, out-of-order delivery, clock handling and reconnect reconciliation in Kotlin and TypeScript using shared examples. [Verification](results/M3.md)
- [x] **M3.2 — Authorization backend.** Build the Cloud Run service and Firebase rules for scoped device identities. Prove allowed and denied access with test identities. Document local checks and configuration without secrets. [Emulator results](results/M3.md#m32--authorization-backend)
- [x] **M3.3 — Station Pairing.** Implement signed-in Controller enrollment, one-use QR challenge, Station confirmation and revocation. Use independent PC test identities to test expired challenges, denial and revocation. Test the Controller scanner separately on the Realme with a sample QR code. [QR image results](results/M3.md#m33--station-pairing)
- [x] **M3.4 — Reachability and commands.** Add online state, last contact, request expiry and acknowledgments. Verify no idle media, no delayed automatic call after an outage and no new session without internet, even on the same Wi-Fi. [Local endpoint outage results](results/M3.md#m34--reachability-and-commands)
- [x] **M3.5a — Local direct WebRTC.** Test authenticated signaling through the local service, verify a direct media route and reconcile the recording after a disconnect. Exercise both Realme roles separately. [Local results](results/M3.md#local-direct-and-relay-tests)
- [x] **M3.6a — Local TURN and deployment preparation.** Force relay, test temporary credentials, simulate renewal, record latency and traffic, and validate [deployment configuration](../infra/README.md).
- [x] **M3.P1 — Hosted configuration preflight (local).** Reject emulator settings, malformed deployment inputs and mismatched TURN secret formats before Firebase initialization. Provide a credential-safe configuration checker. [Verification](results/M3-preparation.md)
- [x] **M3.P2 — Deployment plan regression (local).** Test direct and relay policy, secret rotation, deployment limits and invalid inputs with a mocked Google provider. Make the documented subnet override configurable. [Verification](results/M3-preparation.md)
- [x] **M3.P3 — Repeatable deployment verification (local).** Add one command for backend, Firebase emulator, bootstrap syntax and mocked Terraform checks. Verify both Android packages remain buildable. These preparation checkpoints do not satisfy hosted acceptance. [Verification](results/M3-preparation.md)
- [x] **M3.D1 — Hosted deployment baseline.** Provision authorized project services, deploy the immutable backend and restricted Firebase configuration, verify hosted authorization and TURN listeners, and build configured APKs. This does not replace the phone/PC media acceptance checks below. [Deployment results](results/M3-hosted.md)
- [x] **M3.5b — Hosted direct WebRTC.** Use authorized Google Cloud signaling between the Realme and PC peer over Wi-Fi. Verify encrypted Live View, a direct route and correct recording state after reconnect. Exercise the actual Controller app separately against the PC acting as a Station. [Realme/PC results](results/M3-direct.md)
- [x] **M3.6b — Hosted relay fallback.** Configure coturn on Compute Engine with temporary credentials. Force relay between the Realme and PC, test connection loss and credential renewal, and measure latency and traffic. Confirm deployment, cost monitoring and teardown procedures. [Relay/renewal evidence](results/M3-relay.md); [final direct regression and exit checks passed](results/M3-exit.md).

**Exit M3.** The Realme and authorized PC peer connect directly and through a forced relay. Revoked identities cannot connect. Release builds contain no test shortcut. Document the deployed configuration and how to remove billable resources without exposing credentials.

**Passed 22 December 2026** for the agreed Realme C53 / headless PC scope. Both hosted direct roles passed after correcting the fixture's zero-port ADB forwarding bug. Revoked session/ICE requests were denied, release manifests were checked and a deletion-only runtime teardown plan was reviewed without applying it. [Evidence and limits](results/M3-exit.md).

## M4. Complete the two apps

**Requires M3.** The first two features are already verified. Include them in the integrated workflows where they interact with new features.

- [x] **M4.1 — Live View.** Add quality, audio and camera controls with status and retry behavior. Verify supported settings, rejected changes and continued local file quality. [Realme and PC results](results/M4.md)
- [x] **M4.2 — Recording controls.** Expose start, stop, timer, lens switching, space and safety feedback. Verify one user action creates one recording and reconnect displays the correct deadline and clips. [Realme and PC results](results/M4.md#m42-recording-controls)

- [x] **M4 delivery — Finish both apps and verify them together.** [Integrated Realme and PC results](results/M4.md#integrated-m4-delivery)

### Implementation scope

| Area | Complete before testing |
| --- | --- |
| Recording library and file management (M4.3–M4.4) | Browse and preview finalized private Station clips remotely. Support manual resumable downloads, integrity checks, Controller playback and confirmed deletion of the selected file. Keep recordings out of cloud storage. |
| Video Intercom (M4.5) | Start authorized calls without local acceptance, display the caller full screen, play audio and restore monitoring on hang-up or loss. Preserve active recording and mix both voices once. Evaluate voice-only and push-to-talk where feasible. |
| Remote Management (M4.6) | Expose supported camera, zoom, focus, exposure, torch, microphone, speaker, display and recording settings. Respect lens capabilities and permissions. Hide or explain unavailable actions. |
| Health and diagnostics (M4.7) | Show last contact, battery, thermal state, storage, connectivity and accurate offline status. Provide sanitized logs, recovery from service failures and remote restart where Android permits. |
| Integration | Complete both Android interfaces, shared contracts, any required service changes and the headless PC fixtures. Retire temporary user interfaces. |

### Integrated verification and exit

Use one build of both apps and group the following scenarios by [Realme role](TESTING.md#testing-with-one-phone). Run Station scenarios against the PC Controller first, then exercise the Android Controller against the PC Station.

- Pair, open Live View, change settings, start a timed recording, switch lenses and place an Intercom call. Check both voices, Station-only video, mute, normal hang-up, connection loss, restored monitoring and recording continuity. Document optional call-mode limitations.
- Reconnect, check the deadline and clips, preview, interrupt and resume a download, verify integrity and playback, then confirm deletion. Cover an empty library, interrupted preview, insufficient space, repeated requests and access denial. Confirm unrelated files survive and no cloud archive is created.
- Compare supported and unsupported settings by lens, deny permissions, interrupt connectivity and simulate service failures. Check health and last-contact accuracy, sanitized logs and permitted recovery actions.
- Verify release packaging and save both role results. Restore temporary grants and remove test data. Preserve wanted data and remove the Controller app from the Realme before enrollment.

## M5. Deploy and prove unattended operation

**Requires verified M4.** Use the Realme as Station and the paired PC as Controller. Never provision the everyday Controller as Device Owner.

- [ ] **M5 delivery — Deploy the signed Station release and verify unattended recovery.**

The Realme now runs signed Station v9 in kiosk mode. [Code pairing](results/Pairing.md) supersedes QR approval. The hosted service and Realme passed pairing, a hands-free reboot, Live View and unpair with a headless PC. Galaxy validation with Controller v2 remains pending. The earlier reboot checks, Wi-Fi recovery, administrator exits, upgrades, rollback and PC replacement passed. Android left the Station running after crash and force-stop requests. An actual independent process loss and the final mount are unverified. See the [operating guide](OPERATIONS.md) and [deployment results](results/M5.md). Do not repeat provisioning.

### Implementation scope

Prepare Device Owner enrollment, a dedicated Home activity, kiosk mode, administrator PIN exit and physical recovery (M5.1). Complete idle display behavior, reconnect and restart handling (M5.2). Prepare signed upgrades, signing-key backup, rollback, Controller replacement, service shutdown and the operating guide (M5.3). Finish the release and recovery tooling before the deployment run.

### Integrated verification and exit

1. **Protect data and recovery access.** Confirm the Realme C53 target, back up wanted files and signing keys, verify release signing and check administrator exit and recovery before lockdown. Try eligible ADB enrollment first. Reserve any necessary reset for the confirmed Realme. Pair the PC through the normal flow after a reset.
2. **Exercise the installed release.** Compare screen-off and dimmed operation. Test network loss, process death, force-stop and reboot separately. Check interrupted files and record any Android restrictions. On the mounted Realme, verify that a fresh paired PC request after reboot starts Live View with audio without touching the Station.
3. **Verify maintenance and handover.** Check signed upgrades preserve pairing and recordings. Exercise Controller replacement with a fresh PC identity, rollback and the service shutdown procedure. Include final regressions in this run. Revoke temporary PC access, remove diagnostic exports and disable development access after verification. Leave the owner a recovery and pairing guide. Keep release artifacts, private logs and credentials outside source control. Report any remaining hardware gaps separately.
