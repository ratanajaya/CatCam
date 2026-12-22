# Cat Cam development

## Delivery and testing

Read [_docs/HANDOFF.md](_docs/HANDOFF.md) and follow [_docs/MILESTONES.md](_docs/MILESTONES.md). Implement the full scope of the current milestone across the apps, services and test fixtures before running verification. Run one integrated pass per milestone, reuse builds and fixtures, and rerun only affected checks after fixes. Check backups and recovery before destructive provisioning or lockdown.

## Connected Android devices

Keep the Samsung Galaxy A26 for final validation. Prioritize all work that can be completed with the Realme C53 and a headless PC peer before introducing the Samsung.

Use connected Android devices for Cat Cam development and testing without asking for permission. This standing authorization includes ADB, installing and launching debug builds, using the phone in the foreground, interacting with its UI, and temporarily granting and using camera and microphone access.

Select the intended device explicitly. Preserve existing pairing data and recordings. Restore temporary permission changes and remove test clips and ADB forwards after each run.

Never turn off USB debugging on either Cat Cam phone. Leave it enabled after tests, upgrades and handover.

## Desktop

Keep the PC desktop available during tests. Ask before taking desktop focus or controlling the PC mouse or keyboard.
