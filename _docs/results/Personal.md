# Personal Station and Controller

The owner requested code-free local exit and automatic setup for one Station and one Controller. Station v10 and Controller v3 replace the [v9 code workflow](Pairing.md). [Installation and trip checks](../OPERATIONS.md).

## Verified on the PC

- Built both debug and optimized APKs. Android lint completed with warnings and no errors. All 23 shared tests passed, including an expired token, repeated denial, ambiguous network failure and installer target checks. Both release manifests contain the permission-protected installation receiver. Both signatures matched the previous versions and the backup keys. Outputs are `build/catcam-station-v10.apk` and `build/catcam-controller-v3.apk`.
- TypeScript build, 22 backend tests and three Firebase emulator tests passed. The new scenario verified one authorized Controller, legacy ticket rejection, denial of a second Controller, eight days of simulated server time without contact, resumed heartbeats, revocation and replacement. This advances the service clock, not the lifetime of real handset credentials. The affected scenario passed again after adding interrupted USB setup, repeat installation and explicit restoration tests.
- A new grant through the installer transaction led to a fresh muted headless Live View. Local peers decoded 19 frames and 73,920 audio samples. Two temporary hosted peers decoded 21 frames and 78,240 audio samples. Both checked access after hangup and denial after revocation. Hosted cleanup completed with no remaining test identities in the fixture manifest. No change to the deployed service was needed.

## Realme C53

The connected RMX3760 matched the signed v9 APK byte for byte. The owner exited kiosk and enabled USB debugging. The installer upgraded it in place, verified the v10 APK digest and obtained its installation ID through the restricted USB broadcast. Device Owner, camera and microphone grants and the existing Controller authorization remained. The Station connected and showed no pairing prompt. Activation entered LOCKED mode with 5% standby brightness. A short tap stayed locked. Holding opened confirmation. Waiting for timeout and selecting **Stay in kiosk** both kept Android locked.

The owner did not recognize the existing code-based grant. No active session was visible. A login timestamp cannot identify the phone or determine prior viewing. With explicit owner approval, holding and confirming exited to normal Android (lock task NONE). The Station’s **Remove Controller access** action revoked the old grant. No recordings or app data were cleared. Reactivation returned to LOCKED without a local code.

The installer authorized a temporary PC using the same transaction as a fresh Galaxy. A muted headless PC received the following fresh 640×360 front-camera sessions through the hosted service.

| Realme check | Frames | Audio samples |
| --- | ---: | ---: |
| First connection | 38 | 30,240 |
| Unattended reboot | 40 | 25,920 |
| Wi-Fi restored | 37 | 48,480 |

Boot completed in 34 seconds with a new boot ID. By the 44-second check the Station was online and locked at 5% brightness without a local unlock. With Wi-Fi disabled, status was offline at 20.4 seconds since contact. After restoring Wi-Fi, the Station resumed heartbeats and responded to a fresh request. The PC revoked its own access, verified denial and retired its temporary account and profile. No test clips or ADB forwards remained. Both media permissions were unchanged.

The verified public Station address is saved locally in ignored `build/personal-station.json`. The installer’s Controller-only mode needs the owner PC credentials and the Galaxy. The targeted emulator test and TypeScript checks passed with address reuse, cross-project and wrong-device rejection. The Realme finished locked at 5% brightness, waiting for Controller installation. Wireless debugging was off and disabling USB debugging disconnected the Realme.

## Video Intercom on the Galaxy A26 and Realme C53

The Android 16 Galaxy SM-A266B matched the signed v2 APK. The installer upgraded it in place to Controller v3 and authorized it for the Realme using the saved Station address and the explicit access restoration option. The Galaxy remains unmanaged. Both devices already had camera and microphone grants.

On Station v10 the owner saw a black picture with **Intercom active** while WebRTC reported 120 rendered frames in four seconds. The Station dialog had created an unrelated EGL root. Station v11 passes the decoder’s EGL context to the display renderer and keeps the screen awake during calls. The dialog releases its own renderer when the call ends.

- The Android build, shared tests (23), lint and signing checks passed with nonblocking warnings. The signed v11 upgrade kept Device Owner, permissions and Controller access.
- The Galaxy started a call and hung up. Live View stayed active. A second call in the same session reopened the display at 29–30 fps. Opening the kiosk exit prompt and choosing **Stay in kiosk** returned to Intercom and resumed rendering. On a fresh call the owner confirmed the moving Galaxy camera picture on the Realme.
- An isolated debug test on the Galaxy sent an external texture through the same Station display component. With separate EGL roots it failed the color assertion. With the shared context it detected the expected magenta pixels. The test used no camera or microphone. The temporary test package was removed. The full debug PC fixture was not rerun over the deployed apps.
- Final state was locked, connected 5% standby on the Realme, with the Galaxy ready to start Live View. Camera and microphone use ended on both. Both USB debugging settings remained enabled. No ADB forwards were left.

## Remaining checks

The prior unattended reboot and Wi-Fi outage evidence used Station v10 with a headless PC. Fresh off-network mobile data, the final mount and independent process loss remain unverified. No week-long endurance run was performed.
