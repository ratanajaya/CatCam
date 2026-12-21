# Cat Cam development milestones

The five milestones are ordered by dependency. **Each checkbox is a separate stopping point.** A short session can finish just one. Read [HANDOFF.md](HANDOFF.md) first, then the relevant section below. Product behavior is in [REQUIREMENTS.md](REQUIREMENTS.md).

## Available hardware

Only the Realme C53 is required. M1.1 runs on the Windows PC alone. From M1.2, run each app separately on the Realme. From M1.5, use a headless PC peer for the opposite end of calls. Complete Controller device checks before kiosk provisioning. See [testing with one phone](TESTING.md#testing-with-one-phone).

No milestone requires a second handset, an emulator, mobile data or a timed endurance run. Keep the production target of a Galaxy A26 running Android 16. Record its coverage as unverified, never as a pass inferred from the PC or Realme.

## Rules for every checkpoint

1. Inspect Git status and the current implementation. Preserve unrelated work. Choose the first unchecked item whose prerequisites are verified. If it is too large, split it into smaller testable steps here before changing code.
2. Deliver one working capability. Keep earlier features usable. Add the tests that prove the behavior, including its failure path. Keep experimental tools in debug or test sources and remove abandoned alternatives.
3. Run [the applicable build, lint and test checks](TESTING.md) and the checkpoint's acceptance check. Build both Android apps once they exist. Retest affected earlier behavior. Never record an unrun test as passing.
4. Review the diff and all new files. Remove temporary code, unused dependencies, hidden bypasses, dead flags, generated output, private data and credentials from the proposed change. Keep necessary wrappers, manifests and lockfiles reproducible. No placeholder buttons, broken routes or empty modules for later work.
5. Update the checkbox, affected docs and [HANDOFF.md](HANDOFF.md) together. Leave one reviewable change that can be committed independently. If commits are authorized, keep checkpoint commits separate and check the final working tree. Otherwise leave only intended changes and identify them in the handoff.

**If blocked or low on context**, stop adding scope. Finish a smaller tested piece or undo only your own incomplete edits back to the last usable state. Preserve confirmed findings. Leave the unverified step unchecked and record the exact blocker, tests still needed and next action. A successful build alone cannot close a device test.

**Milestone exit rule.** All its checkpoints and the exit check must pass before moving to the next milestone. A documented failed experiment is useful evidence, but does not authorize building later features on an unverified assumption. Resolve the issue or agree on a revised target. Leave no broken builds or cleanup backlog for the next session.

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

**Requires M3.** Each step adds a complete interaction to the functioning apps. Keep unavailable actions hidden or clearly explained. Use the Realme as Station with scripted PC commands, then run Cat Cam Controller on the Realme against a PC Station fixture to verify the Android UI. Cover only the interactions relevant to each checkpoint.

- [x] **M4.1 — Live View.** Add quality, audio and camera controls with status and retry behavior. Verify supported settings, rejected changes and continued local file quality. [Realme and PC results](results/M4.md)
- [x] **M4.2 — Recording controls.** Expose start, stop, timer, lens switching, space and safety feedback. Verify one user action creates one recording and reconnect displays the correct deadline and clips. [Realme and PC results](results/M4.md#m42-recording-controls)
- [ ] **M4.3 — Recording library.** Browse and preview Station files remotely. Verify interrupted previews, empty storage and access denial. Confirm playback creates no cloud archive.
- [ ] **M4.4 — Downloads and deletion.** Add manual resumable transfer, integrity checks and confirmed deletion. Test interruption, insufficient space and repeat requests. Verify playback on the Controller and preservation of unrelated files.
- [ ] **M4.5 — Video Intercom.** Start an authorized call without local acceptance, display the caller full screen and restore monitoring on hang-up or loss. Verify recording behavior. Test voice-only and push-to-talk where feasible and document any limitation.
- [ ] **M4.6 — Remote Management.** Add supported camera, torch, microphone, speaker, display and recording settings. Verify capability checks by lens and denied permissions.
- [ ] **M4.7 — Health and diagnostics.** Show last contact, battery, thermal state, storage and connectivity. Test sanitized logs, recoverable service failures, remote restart where permitted and truthful offline status.

**Exit M4.** Cover pairing, a recorded call, camera switching, network loss, reconnect, download and deletion across the two separate role tests. Verify release packaging, retire temporary user interfaces and save Controller results before locking down the Realme. Remove test grants and the Controller app from the Station before enrollment.

## M5. Deploy and prove unattended operation

**Requires M4.** Back up wanted data before enrollment. Reserve any necessary reset for the confirmed Realme C53. Never provision the everyday Controller as Device Owner.

- [ ] **M5.1 — Dedicated Station.** Test eligible ADB enrollment before reset-based provisioning. Configure Device Owner, a dedicated Home activity, kiosk mode and administrator exit. Pair the PC through the normal flow after any reset. Verify authorized recovery and release signing before locking down access.
- [ ] **M5.2 — Idle and restart recovery.** Compare screen-off and dimmed operation. Test process death, network loss, force-stop and device restart separately. Use the paired PC to request Live View after reboot without touching the Station. Document any unavoidable Android restriction.
- [ ] **M5.3 — Release and recovery guide.** Verify signed upgrades, preserved pairing and recordings, replacement of a Controller identity using a fresh PC test identity, key backup, rollback and service shutdown. Disable development access and remove diagnostic exports. Run the final regression checks.

**Exit M5.** The mounted Realme runs the Station release unattended and serves a fresh Live View request from the paired PC after reboot. Revoke temporary PC access after testing. Leave the operating guide ready for the owner to pair the intended Controller. Report unverified target hardware separately. Keep release artifacts, private logs and credentials outside source control.
