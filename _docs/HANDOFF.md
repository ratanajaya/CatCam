# Cat Cam session handoff

**Completed** — Hosted relay/renewal capability verified on 21 December 2026 after `6047ae4`; M3.6b remains open pending final regression/exit review. Both Realme roles passed three forced-relay sessions, real-clock credential renewal and transport-loss recovery; Station recording continued. [Results and limits](results/M3-relay.md). Owner requested early wrap-up to conserve quota.

**Verification** — `./tools/test-hosted-relay.ps1 -Run` passed on final settings. Relay/relay, connected DTLS, first media 2.58–3.17 seconds, sampled RTT 13–80 ms; sustained counters progressed during renewal. Partial Cloud Monitoring window: 5.05 MB sent / 6.84 MB received. Backend build/typecheck, 16 unit tests, Firebase emulator regression, ten mock plans, three reservation/receiver tests and Android debug/release builds, 24 unit tests and lint passed. Normal Terraform plan had no drift. Cloud routing restored to all/direct-first, credentials to 3600 seconds; only the owner remains and Station test data is empty.

**Outstanding** — Final direct-mode regression was blocked by ADB reverse failure before instrumentation; shell/device enumeration still worked. The temporary automatic-port experiment was reverted. Do not close M3 or start M4 until that regression and exit review pass. TCP-media and one-hour-duration coverage are not claimed. Existing cloud baseline remains about US$21.40/month plus usage; alert unchanged. Protect ignored state/DPAPI credentials. Physical scanning, Galaxy A26/two-phone behavior and prior rear-switch timestamp warning remain unverified.

**Next** — Resolve the ADB reverse-forwarding failure, rerun `node test/phone.ts --media --hosted ../build/hosted-client.json` from `backend/` with the documented temporary permissions, then finish M3.6b/M3 exit review. Refresh delayed traffic metrics if needed. Preserve normal app data and the verified owner.

**Decisions** — Both peers now bundle audio/video on one ICE transport. Coturn bandwidth reservation capacity matches its 16-allocation quota; per-allocation limit is 8 Mbps. Temporary 150-second credentials exercised the existing renewal margin on real clocks, then were restored to one hour. Realme foreground approval persists; PC stays muted/headless. Exact-ID cleanup excludes the verified owner. See the report for failed experiments and final capacity settings.

## Prompt for the next development session

> Read `_docs/HANDOFF.md` and the relevant section of `_docs/MILESTONES.md`. Implement only the next unfinished checkpoint. Preserve existing work, run its acceptance checks and leave a clean, buildable baseline. Update the checklist and replace the handoff with actual results, blockers and the exact next action. Stop before the following checkpoint.

## How to update this file

Replace the current state above after each session. Keep this file short. Put measurements in a linked report rather than pasting logs. Retain the reusable prompt and the following fields.

- **Completed** — Last verified checkpoint, revision if known, and working behavior.
- **Verification** — Exact commands, results, hardware tested and evidence links. Distinguish failed, skipped and passed checks.
- **Outstanding** — Remaining risks, manual setup, changes left uncommitted and any unrelated work to preserve.
- **Next** — One checkpoint ID, first action and expected result. If blocked, identify the smallest step that would unblock it.
- **Decisions** — Link any changed design or requirement and its supporting evidence. Never include credentials or private device data.
