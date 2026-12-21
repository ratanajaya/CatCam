# Cat Cam session handoff

**Completed** — M2.1–M2.5 on 20–21 December 2026. Station owns capture. Recording survives peer destruction and recreation, honors timers and safety limits, and splits on lens changes. Video Intercom plays remote video and audio, mixing only voice into the clip.

**Verification** — [M2 measurements](results/M2.md) and [commands](TESTING.md#repeating-the-m2-device-checks). Both debug apps launched separately on Realme C53 Android 15. Windows headless Chrome received VP8 and Opus and returned generated media. Both lens profiles, disconnects, timer, switching and caller mute passed. Temporary grants revoked, apps stopped, clips removed.

**Outstanding** — Inspect the repeated rear switch FFmpeg timestamp warning on the next device run. Low space, high temperature and resource failures were simulated. Galaxy A26, two-phone operation, endurance, cloud and enrollment remain untested.

**Next** — [M3.1](MILESTONES.md#m3-secure-internet-connectivity-through-google-cloud). Define shared versioned command and state fixtures with Kotlin and TypeScript tests. No billing setup is needed for the contract.

**Decisions** — See [shared capture](ARCHITECTURE.md#shared-capture). Keep the pinned WebRTC SDK and audio callback boundary during teardown. The Station links the media library in debug only until production session setup is available.

## Prompt for the next development session

> Read `_docs/HANDOFF.md` and the relevant section of `_docs/MILESTONES.md`. Implement only the next unfinished checkpoint. Preserve existing work, run its acceptance checks and leave a clean, buildable baseline. Update the checklist and replace the handoff with actual results, blockers and the exact next action. Stop before the following checkpoint.

## How to update this file

Replace the current state above after each session. Keep this file short. Put measurements in a linked report rather than pasting logs. Retain the reusable prompt and the following fields.

- **Completed** — Last verified checkpoint, revision if known, and working behavior.
- **Verification** — Exact commands, results, hardware tested and evidence links. Distinguish failed, skipped and passed checks.
- **Outstanding** — Remaining risks, manual setup, changes left uncommitted and any unrelated work to preserve.
- **Next** — One checkpoint ID, first action and expected result. If blocked, identify the smallest step that would unblock it.
- **Decisions** — Link any changed design or requirement and its supporting evidence. Never include credentials or private device data.
