# Cat Cam session handoff

**Last completed work** — Planning documents only. No app, backend, infrastructure, enrollment or device test has been performed in this repository.

**Next checkpoint** — [M1.1 in development milestones](MILESTONES.md). Start with a reproducible Windows ARM64 build for the two minimal Android apps. Read [the setup notes](TESTING.md) first. No phone, billing setup or factory reset is needed for M1.1.

**Known constraints** — Use Microsoft ARM64 JDK 21, the installed Android SDK and command-line Gradle. Keep the Oracle JDK installation unchanged. Use only the Realme C53 over ADB from M1.2 onward. Test the apps in separate runs before kiosk enrollment. Use the Windows PC as the other peer from M1.5. No second phone or Android emulator is required. The owner has verified individual tools only.

**Evidence** — No build or hardware results yet. Check `git status --short --branch` and actual files before starting. Do not infer completion from a planned command or dependency table.

**Coverage limits** — Label PC peer, Realme Station and Realme Controller results separately. Galaxy A26, Android 16, carrier data and a call between two Android phones remain unverified unless separately observed. These checks are optional throughout M1–M5.

## Prompt for the next development session

> Read `_docs/HANDOFF.md` and the relevant section of `_docs/MILESTONES.md`. Implement only the next unfinished checkpoint. Preserve existing work, run its acceptance checks and leave a clean, buildable baseline. Update the checklist and replace the handoff with actual results, blockers and the exact next action. Stop before the following checkpoint.

## How to update this file

Replace the current state above after each session. Keep this file short. Put measurements in a linked report rather than pasting logs. Retain the reusable prompt and the following fields.

- **Completed** — Last verified checkpoint, revision if known, and working behavior.
- **Verification** — Exact commands, results, hardware tested and evidence links. Distinguish failed, skipped and passed checks.
- **Outstanding** — Remaining risks, manual setup, changes left uncommitted and any unrelated work to preserve.
- **Next** — One checkpoint ID, first action and expected result. If blocked, identify the smallest step that would unblock it.
- **Decisions** — Link any changed design or requirement and its supporting evidence. Never include credentials or private device data.
