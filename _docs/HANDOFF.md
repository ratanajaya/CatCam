# Cat Cam session handoff

**Completed** — M3.1–M3.4, local M3.5a/M3.6a, preparation M3.P1–P3 and hosted deployment baseline M3.D1 on 21 December 2026, based on `250fa94`. Cloud Run, restricted Firebase/Identity Platform configuration and coturn are deployed in `jayainternal`. Configured APKs build. Hosted media milestones remain open.

**Verification** — [Hosted deployment report](results/M3-hosted.md): real Terraform apply and final no-drift plan, hosted sign-in/challenge/access/rules/refresh smoke checks with successful cleanup, UDP/TCP TURN bindings and unauthenticated allocation denial. Backend build/typecheck and 13 unit tests, nine mocked plans and Bash syntax passed. Both configured Android debug/release builds, unit tests and lint passed with JDK 21. Earlier [local emulator and media evidence](results/M3-preparation.md) remains separate; no phone test reruns.

**Outstanding** — All M3 changes remain uncommitted; preserve pre-existing work. The owner authorized deployment to `jayainternal`, superseding local-only scope. Billable resources are running: relay baseline about US$21.40/month before traffic/backend/storage/taxes; existing Rp50,000 alert unchanged. Protect ignored Terraform state and inputs; remote state backup is not configured. No verified enrollment owner account or phone pairing exists yet. Hosted media, renewal, physical scanning, Galaxy A26 and two-phone behavior remain unverified. Revisit the [M2](results/M2.md) rear-switch timestamp warning on the next lens test.

**Next** — [M3.5b](MILESTONES.md#m3-secure-internet-connectivity-through-google-cloud): provision the owner's email/password enrollment identity through normal verification, adapt the emulator-only PC peer to hosted authentication/pairing, then run actual Controller and Station direct-media checks separately. Use `build/hosted-client.json` locally for configured client metadata. Do not clear old app data automatically; account for emulator pairing state. Forced-relay media and renewal follow direct acceptance. M4 remains gated on the M3 exit checks.

**Decisions** — See [command behavior](ARCHITECTURE.md#command-behavior). The Controller sends a receive-only offer; capture ownership stays outside the peer. API/relay/build are in Jakarta; the dedicated database is in Singapore. The restricted client key permits only authentication and token refresh. Coturn bootstrap now uses `simple-log` and paired per-allocation/total bandwidth limits. Temporary IAP firewall access and SSH key were removed; all smoke identities/data were deleted. Listener checks do not establish authenticated relay media acceptance.

## Prompt for the next development session

> Read `_docs/HANDOFF.md` and the relevant section of `_docs/MILESTONES.md`. Implement only the next unfinished checkpoint. Preserve existing work, run its acceptance checks and leave a clean, buildable baseline. Update the checklist and replace the handoff with actual results, blockers and the exact next action. Stop before the following checkpoint.

## How to update this file

Replace the current state above after each session. Keep this file short. Put measurements in a linked report rather than pasting logs. Retain the reusable prompt and the following fields.

- **Completed** — Last verified checkpoint, revision if known, and working behavior.
- **Verification** — Exact commands, results, hardware tested and evidence links. Distinguish failed, skipped and passed checks.
- **Outstanding** — Remaining risks, manual setup, changes left uncommitted and any unrelated work to preserve.
- **Next** — One checkpoint ID, first action and expected result. If blocked, identify the smallest step that would unblock it.
- **Decisions** — Link any changed design or requirement and its supporting evidence. Never include credentials or private device data.
