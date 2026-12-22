# Cat Cam session handoff

**Station v9 is deployed on the Realme C53.** The code pairing service is live. [Realme results](results/Pairing.md) and [owner instructions](OPERATIONS.md#pair-the-galaxy-a26). The signed in-place upgrade kept Device Owner and both media permissions. The same local kiosk PIN and a new recovery code were verified from backup. The Station is locked, dimmed and showing a new eight-digit code. USB and wireless debugging are off.

**Next** — Install `build/catcam-controller-v2.apk` on the Galaxy A26, enter the displayed digits and tap Pair. No account sign-in, QR, administrator PIN or Station approval is needed. Only the Realme should be managed. A temporary PC paired with the code, retained access across an unattended reboot and received video and audio. Controller unpair and subsequent denial passed. The PC test identity was removed.

Check the Galaxy and Android 16, then confirm framing, temperature, power and Wi-Fi at the final mount. Independent process loss remains unverified as described in [M5](results/M5.md). Do not repeat provisioning or replace signed apps with debug packages.

**Private files** — The project owner chose ignored, uncommitted local storage under `build/signing/`. The key copies were tested, but losing the Windows profile or PC may lose access to both. Preserve the whole root `build/` folder. Follow [recovery](OPERATIONS.md#keep-recovery-access) for independent backup. Never paste private terminal output in chat.

**Earlier work** — [M4 passed](results/M4.md#integrated-m4-delivery) on both Android roles with the Realme and a headless PC. Keep the [M2 rear-switch timestamp caveat](results/M2.md). Use JDK 21 for Android and Java 26 for Firebase emulators. The working tree is based on `f7c5f0f`. The hosted service remains available. The prior cost estimate was approximately US$21.40/month plus usage, with no fresh billing measurement. [M3 exit and teardown review](results/M3-exit.md).
