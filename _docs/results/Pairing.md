# Pair once by code

22 December 2026. This change follows [the Station v8 deployment](M5.md) in the working tree based on `f7c5f0f`. The owner requested one code and a lasting pairing. This flow was superseded by [personal installation](Personal.md).

## Current behavior

Station v9 shows eight digits automatically when unpaired, including while locked in kiosk mode. Controller v2 accepts digits with or without spaces. Tap **Pair** once. No owner account, QR scan, PIN or approval screen is involved. A waiting code is valid for ten minutes. A successful pairing hides the code. Pairing has no timer and survives hangup, network loss, service reconnection, credential renewal and normal application restarts as long as the same installation identities and app data remain. The Controller can unpair, or the Station can revoke a lost Controller through local maintenance.

The original app identification, Android Keystore storage, signed upgrade path, encryption and short-lived media sessions remain in place. The service still accepts legacy pairing from Station v8 and Controller v1 during rollout. Existing grants require no migration. Do not share the displayed code.

## Evidence

- Built both debug and optimized APKs, ran Android lint and all 24 shared tests, including leading zeroes, grouped digits, incomplete input and rejected invalid input. Both release signatures matched their predecessors and verified from the local backup copies. The signed APKs are `build/catcam-station-v9.apk` and `build/catcam-controller-v2.apk`.
- TypeScript build and 22 backend tests passed. Both Firebase emulator integration tests passed. A simulated year without a heartbeat left the pairing intact. A fresh heartbeat restored online state. Two simultaneous Controllers yielded one winner. Checks also covered expiry, attempt limits, idempotent retries, rejection after unpair and the legacy API. A stale keep-alive connection during a forced listener restart caused the first test failure. The emulator client now uses a fresh HTTP connection for each test request.
- The local two-peer headless test decoded 18 frames and 77,280 audio samples. The hosted smoke check verified code pairing, rejection of another Controller, credential refresh, private database paths, unpair, replay denial and old-client compatibility. Two fresh muted headless peers paired through the hosted API and decoded 17 frames and 77,280 audio samples at 320×180. The pairing survived hangup. After revocation a new request was denied. Both fixtures cleaned up their temporary identities and Station records.
- Cloud Build `21e8c239-ac33-4684-b480-b6771e1bbfac` produced the reviewed API image. Terraform updated only the Cloud Run container image. Revision `catcam-api-00012-q6n` served 100% of traffic. A follow-up plan found no changes.

## Device handover

After the owner exited kiosk mode and enabled USB debugging, the verified Realme C53 received signed Station v9 in place over v8. Device Owner enrollment, app data and both media permissions were retained. Restored the same administrator PIN, stored a new recovery code in both protected local copies and tested both credentials from backup before activation. Android confirmed Station Home and locked kiosk mode.

The Realme displayed the eight-digit code without administrator access. A temporary PC Controller entered that code through the deployed service. The code disappeared automatically without Station approval. Live View delivered 36 front-camera frames at 640×360 and 76,800 audio samples over direct Wi-Fi.

An unattended reboot finished in 35 seconds. At the 44-second check Station was online, locked and dimmed to 5%. The same PC opened a fresh Live View without code entry, receiving 38 frames at 640×360 and 75,360 audio samples. The Controller then unpaired through the service. The Station returned to its code display without leaving kiosk mode. Verified HTTP 403 for the old PC, retired the temporary login and checked that camera and microphone capture had ended. No ADB tunnels remained. Wireless debugging was off and USB debugging was disabled after verification.

The Galaxy A26 and Android-to-Android pairing have not yet been tested. The previous [M5 limitations](M5.md#handover) for physical placement and independent process death still apply.
