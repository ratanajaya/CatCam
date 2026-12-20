# Cat Cam development milestones

The five milestones are ordered by dependency. **Each checkbox is a separate stopping point.** A short session can finish just one. Read [HANDOFF.md](HANDOFF.md) first, then the relevant section below. Product behavior is in [REQUIREMENTS.md](REQUIREMENTS.md).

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

- [ ] **M1.1 — Reproducible builds.** Add the Gradle Wrapper, pinned build configuration, ignore rules and two independent minimal Kotlin apps. Each displays its own name and runtime information. Verify JDK 21, build both APKs, run lint and baseline tests. Document the exact commands.
- [ ] **M1.2 — Physical deployment.** Install and launch Cat Cam Station on the Realme C53 and Cat Cam Controller on the Galaxy A26. Verify package identity, ABI and OS. Prove the selected prebuilt WebRTC library loads on both devices. Record results without serials.
- [ ] **M1.3 — Camera inventory.** Add a debug capability report and working preview. Enumerate both lenses, supported outputs, controls and codecs. Test switching, permission denial and release after closing preview. Save a sanitized device profile.
- [ ] **M1.4 — Local media baseline.** Capture a short hardware-encoded H.264 and AAC clip in private storage. Start at front 720p and test rear 1080p if available. Verify playback, audio sync, clean stop and a second recording. Report actual codec and frame rate.
- [ ] **M1.5 — Live media baseline.** Establish a test-only two-phone WebRTC session with explicit setup. Verify picture and sound, latency, teardown, reconnect and release of camera and microphone. Keep test connection code out of release builds.
- [ ] **M1.6 — Simultaneous capture.** Start and stop Local Recording while Live View runs. Verify both outputs, file integrity and sustained frame rate. Test both lenses and document any fallback profile.
- [ ] **M1.7 — Thermal decision.** Compare idle, live-only and simultaneous operation while plugged in. Run the proposed 30-minute and two-hour trials in [TESTING.md](TESTING.md). Record heat, throttling, battery trend, frame loss and the chosen operating profile.

**Exit M1.** Both apps build and run on the intended phones. A reproducible report identifies a stable simultaneous profile, limitations and the media approach worth continuing. Retain useful diagnostics only in debug sources. No paid infrastructure is needed for this result.

## M2. Make the media engine independent of the call

**Requires M1 evidence.** Follow the [shared capture design](ARCHITECTURE.md). Promote only proven code from the probes.

- [ ] **M2.1 — Capture ownership.** Move camera and microphone ownership into the Station media module. Test idle, preview, live, record and combined transitions, including failure to acquire a source. Verify the last consumer releases each resource.
- [ ] **M2.2 — Independent recording.** Implement recording IDs, clip finalization and manual stop. Disconnect and recreate the entire peer session while recording. Play back the result to prove local audio and video survived.
- [ ] **M2.3 — Timers and safety.** Implement the agreed durations, custom deadline and storage and thermal stops. Test expiry without a connected Controller, simulated warnings, failed writes and duplicate commands. Preserve completed files.
- [ ] **M2.4 — Lens switching.** Finalize the old clip and open the next under the same timer. Test both directions and failure to open the new lens. Report the true recording state and verify both files.
- [ ] **M2.5 — Video Intercom media.** Add remote playback and mix the caller's voice once into the Station recording. Test echo, two people speaking, remote mute, call teardown, reconnection and continuity of room audio. Exclude Controller video from the file.

**Exit M2.** The test harness proves the complete media lifecycle without production networking. Confirm the library choice or revise it using the evidence. Remove duplicate experimental capture paths.

## M3. Secure internet connectivity through Google Cloud

**Requires M2.** Use [the connection design](ARCHITECTURE.md) and [relay cost model](STREAMING.md). Keep local verification separate from creation of billable resources.

- [ ] **M3.1 — Session contract.** Define versioned request, acknowledgment, expiry, error and state messages. Test duplicates, out-of-order delivery, clock handling and reconnect reconciliation in Kotlin and TypeScript using shared examples.
- [ ] **M3.2 — Authorization backend.** Build the Cloud Run service and Firebase rules for scoped device identities. Prove allowed and denied access with test identities. Document local checks and configuration without secrets.
- [ ] **M3.3 — Station Pairing.** Implement signed-in Controller enrollment, one-use QR challenge, Station confirmation and revocation. Test expired challenges, a second unauthorized device and a lost Controller recovery path.
- [ ] **M3.4 — Reachability and commands.** Add online state, last contact, request expiry and acknowledgments. Verify no idle media, no delayed automatic call after an outage and no new session without internet, even on the same Wi-Fi.
- [ ] **M3.5 — Direct WebRTC.** Replace test signaling in the normal app path with authorized Google Cloud signaling. Verify encrypted Live View on both home Wi-Fi and mobile data and confirm reconnect restores actual recording state.
- [ ] **M3.6 — Relay fallback.** Configure coturn on Compute Engine with temporary credentials. Force relay, test network changes and credential renewal, and measure latency and traffic. Record deployment, cost monitoring and teardown procedures.

**Exit M3.** Paired devices connect directly and through a forced relay. Revoked devices cannot connect. Release builds contain no test shortcut. Document the deployed configuration and how to remove billable resources without exposing credentials.

## M4. Complete the two apps

**Requires M3.** Each step adds a complete interaction to the functioning apps. Keep unavailable actions hidden or clearly explained.

- [ ] **M4.1 — Live View.** Add quality, audio and camera controls with status and retry behavior. Verify supported settings, rejected changes and continued local file quality.
- [ ] **M4.2 — Recording controls.** Expose start, stop, timer, lens switching, space and safety feedback. Verify one user action creates one recording and reconnect displays the correct deadline and clips.
- [ ] **M4.3 — Recording library.** Browse and preview Station files remotely. Verify interrupted previews, empty storage and access denial. Confirm playback creates no cloud archive.
- [ ] **M4.4 — Downloads and deletion.** Add manual resumable transfer, integrity checks and confirmed deletion. Test interruption, insufficient space and repeat requests. Verify playback on the Controller and preservation of unrelated files.
- [ ] **M4.5 — Video Intercom.** Start an authorized call without local acceptance, display the caller full screen and restore monitoring on hang-up or loss. Verify recording behavior. Test voice-only and push-to-talk where feasible and document any limitation.
- [ ] **M4.6 — Remote Management.** Add supported camera, torch, microphone, speaker, display and recording settings. Verify capability checks by lens and denied permissions.
- [ ] **M4.7 — Health and diagnostics.** Show last contact, battery, thermal state, storage and connectivity. Test sanitized logs, recoverable service failures, remote restart where permitted and truthful offline status.

**Exit M4.** Run the owner journey from pairing through a recorded call, a camera switch, network loss, reconnect, download and deletion. Verify release packaging and retire temporary user interfaces.

## M5. Deploy and prove unattended operation

**Requires M4.** Back up wanted data before enrollment. Reserve any necessary reset for the confirmed Realme C53. Never provision the everyday Controller as Device Owner.

- [ ] **M5.1 — Dedicated Station.** Test eligible ADB enrollment before reset-based provisioning. Configure Device Owner, a dedicated Home activity, kiosk mode and administrator exit. Verify authorized recovery and release signing before locking down access.
- [ ] **M5.2 — Idle and restart recovery.** Compare screen-off and dimmed operation. Test process death, network loss, force-stop and device restart separately. Verify paired Live View after reboot without touching the Station. Document any unavoidable Android restriction.
- [ ] **M5.3 — Mounted endurance.** Run a 24-hour mixed-use test while powered and mounted. Check thermal trends, file integrity, connection recovery and extended viewing. Repeat failed scenarios after fixes.
- [ ] **M5.4 — Release and recovery guide.** Verify signed upgrades, preserved pairing and recordings, device replacement, key backup, rollback and service shutdown. Disable development access and remove diagnostic exports. Run the final regression checks.

**Exit M5.** A release build works unattended on the actual mount and a fresh session can follow the operating guide. Report unresolved hardware limits explicitly. Keep every release artifact, private log and credential outside source control.
