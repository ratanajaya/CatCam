# Cat Cam session handoff

**Station v11 and Controller v3 are deployed and connected.** [Realme and Galaxy results](results/Personal.md#video-intercom-on-the-galaxy-a26-and-realme-c53) and [operating guide](OPERATIONS.md). The owner confirmed a moving caller picture on the Realme after the EGL fix. The Realme is locked in 5% standby. USB debugging is enabled on both devices. Never turn it off. Keep both signed apps and their data. Do not repeat provisioning or replace them with debug packages.

**Remaining checks** — Confirm a fresh Live View over mobile data from the final mount, along with framing, power and temperature. Unattended reboot and Wi-Fi recovery passed on Station v10 with a PC. Independent process loss remains unverified as described in [M5](results/M5.md).

**Private files** — The project owner chose ignored, uncommitted local storage under `build/signing/`. The key copies were tested, but losing the Windows profile or PC may lose access to both. Preserve the whole root `build/` folder. Follow [recovery](OPERATIONS.md#keep-recovery-access) for independent backup. Never paste private terminal output in chat.

**Earlier work** — [M4 passed](results/M4.md#integrated-m4-delivery) on both Android roles with the Realme and a headless PC. Keep the [M2 rear-switch timestamp caveat](results/M2.md). Use JDK 21 for Android and Java 26 for Firebase emulators. The working tree is based on `f7c5f0f`. The hosted service remains available. The prior cost estimate was approximately US$21.40/month plus usage, with no fresh billing measurement. [M3 exit and teardown review](results/M3-exit.md).
