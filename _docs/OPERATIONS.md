# Cat Cam Station operating guide

The Realme C53 is already enrolled. Keep its Device Owner enrollment and application data. Only the Realme runs managed mode. Keep the Galaxy A26 outside management.

## Install on the Realme and Galaxy

**Current installation** — Station v11 and Controller v3 are linked. Tap **Start Live View** on the Galaxy. To call, choose **Intercom** and then **Start Video Intercom**. **Hang up** returns to Live View. The following steps are for installation and recovery.

Use the owner PC, Node 24, the installed backend dependencies, ADB and the owner’s Google application default credentials. Keep `build/hosted-client.json` and both signed APKs on this PC. The installer checks the phone models and the installed APKs. It uses in-place upgrades and never enrolls, resets or clears either phone.

1. On **Station v9 only**, exit through **Administrator** → **Exit kiosk** with the existing PIN or recovery code. If necessary retrieve it privately with `./tools/recover-station.ps1 -Item Pin` or `-Item Recovery`. Enable USB debugging and leave it on. Authorize only this PC. Keep the Realme connected to Wi-Fi.
2. On the PC, use `adb devices -l` privately to identify each device. In PowerShell from the repository root set `$phone = Read-Host 'Realme serial'`. Run `node backend/install.ts station $phone` to install Station v11. Confirm enrollment, recordings and both media permissions remain. Check kiosk exit and recovery with the headless PC first as described below.
3. After retiring the PC test identity, connect the Galaxy A26 with USB debugging enabled. Set `$galaxy = Read-Host 'Galaxy serial'` and run `node backend/install.ts controller $galaxy`. This uses the verified public Station address saved by step 2 under `build/personal-station.json`. The installer installs Controller v3 and links the two installations. The Realme can stay mounted. If USB disconnects, reconnect the same Galaxy and repeat that command. If the saved address is missing, the two-device command `node backend/install.ts phones $phone $galaxy` requires both phones connected.
4. Tap **Start Live View** on the Galaxy. Confirm picture and sound. End the call and reconnect. Confirm the Station is in dedicated mode, then disconnect the USB cables and leave USB debugging enabled on both phones. The PC can be off during the trip.

No pairing screen, account prompt or kiosk code is needed on the new builds. The installer grants access only to this Controller. Installing APKs by hand on fresh devices skips the authorization step. An older existing grant and saved Station ID survive normal signed updates. Rebooting, losing internet and ending calls do not remove access. Avoid uninstalling or clearing either app’s storage.

## Kiosk and physical recovery

After checking the backups and media permissions, confirm the backup checkbox and choose **Activate dedicated mode**. The enrolled Station becomes Android Home and enters lock task mode. Check for `mLockTaskModeState=LOCKED` with `adb -s $phone shell dumpsys activity activities` before disconnecting the USB cable.

To leave, press and hold **Hold to exit kiosk** and tap **Exit kiosk**. The same control is at the top during Intercom. A tap alone does nothing. **Stay in kiosk**, Back or waiting 30 seconds cancels. Exiting works offline. It restores normal Android Home and keeps Device Owner, the Controller and recordings. Anyone who can touch the Realme can do this. If the UI fails, try a hardware restart. A signed USB recovery update needs working debugging access.

To retire a lost Controller, exit kiosk on the Realme and confirm **Remove Controller access** while online. Install a new Controller using the Controller installation command. An update of the same revoked installation will refuse to reconnect unless the owner deliberately appends `--restore-access` to the Controller installation command. No installation overwrites a different Controller grant.

## Before leaving

- Keep the Realme powered and on trusted Wi-Fi. Use dim standby. Kiosk mode keeps the screen awake even if dimming is disabled. Manually putting the screen to sleep made this phone unreachable in earlier tests.
- Reboot the Station and leave it untouched. From the Galaxy on mobile data, start a **fresh** Live View and confirm audio, picture and the final camera angle. Repeat after idle and after Wi-Fi recovers. Check heat, charging and storage at the mount. A reboot interrupts recording. It should restore standby.
- If the Station needs someone to unlock Android, restore power or restart the app, resolve that before relying on it while away. No app can stream without power and internet.

## Keep recovery access

The private files are deliberately uncommitted in **build/signing/**. Do not clean the root build directory, run `git clean -xfd` or overwrite the key files. This directory holds the Station key, legacy v9 administrator codes and local backup. **build/signing/controller/** has its own key and backup. **build/enrollment.clixml** contains the previous owner login. Current releases do not use it. **build/hosted-client.json** configures releases. Encrypted passwords and codes depend on this Windows account and PC. Both copies use the same disk. For recovery independent of this PC, copy the two PKCS12 files, certificate fingerprints and APKs to secure separate media and save the passwords and codes separately in a private password manager. Use the helper with `-Item Signing` and `-Item ControllerSigning` to retrieve each signing password. Keep private terminal output out of transcripts, screenshots and chat.

## Before changing the phone

1. Run `./tools/station-preflight.ps1`. It reports eligibility signals without exposing serials, user names or account details. Confirm the device is the intended RMX3760, the Controller is absent, the battery is charged and the phone is on trusted Wi-Fi. Read the result even if the script exits successfully. Android's [managed-device guide](https://developer.android.com/work/guide#provision_a_fully_managed_device) calls for one user, no work profile and no accounts. Resolve unknowns locally. Never delete user accounts or reset from a preflight result.
2. Have the owner select wanted photos, recordings, downloads, messages and app data. Copy those to a private independent destination. Open representative files there, compare sizes and hashes, verify account recovery and keep a second copy of anything irreplaceable. Cat Cam app storage is private and excluded from normal backup. Use the Controller to download wanted finalized clips before replacing or uninstalling an app. Preserve the existing Station installation if it has pairing data or irreplaceable files. An APK alone cannot restore its Android Keystore identity.
3. Keep physical access, power and the authorized USB debugging connection throughout recovery testing. Check that the phone can be unlocked and that Android Home and Settings are reachable. A secure keyguard may require a person to unlock after boot. The app never removes it. A choice to remove the phone lock belongs to the owner and carries physical theft risk.
4. Use [Android app signing](https://developer.android.com/studio/publish/app-signing) and the procedure below. Keep the original key, independently recoverable backup, password, certificate fingerprint and release APK. Verify restore from the backup before any provisioning. Leave recovery and the power menu available.

## Build and sign

Use PowerShell 7.4 and the [Android SDK and JDK 21 setup](TESTING.md#windows-11-arm64). Keep the hosted client file private. Increase the version for every update.

```powershell
$client = Get-Content build/hosted-client.json -Raw | ConvertFrom-Json
$env:ORG_GRADLE_PROJECT_catcamEndpoint = $client.endpoint
$env:ORG_GRADLE_PROJECT_catcamFirebaseKey = $client.apiKey
./android/gradlew.bat -p android -PstationVersion=12 :station:assembleRelease
if ($LASTEXITCODE) { throw 'Build failed' }
./tools/station-release.ps1 -Rehearse
```

Rehearsal uses a temporary key and copy, verifies both signed APKs and removes them. Never install a rehearsal artifact. For the next Station release use `./tools/station-release.ps1 -ProjectSigning -PreviousApk build/catcam-station-v11.apk` after building the next release. For Controller updates bump its version in Gradle, build `:controller:assembleRelease` and add `-Role Controller` with the previous Controller APK. The tool signs with both key copies, compares certificates and verifies the previous version. Update the APK filenames in `backend/install.ts` when shipping a new release. Never use `-CreateKey` for an existing installation.

Confirm the target model and signing fingerprint before `adb -s $phone install -r $apk`. After a successful install run `adb -s $phone shell am start -W -n com.catcam.station/com.catcam.shared.RuntimeActivity`. On this Realme, package replacement retained the Home preference but did not immediately restart the kiosk. Check for `mLockTaskModeState=LOCKED` with `adb -s $phone shell dumpsys activity activities`. Recheck pairing, recordings and live media. Roll back by rebuilding the last working revision with a **higher** version code, the same application ID, a compatible data format and the same signing key. Never clear app data or use downgrade flags to force a rollback.

## Realme acceptance with a headless PC

Use only on a Station without a Controller. On an already linked installation preserve the existing grant and use its Controller. Run `./tools/standby-peer.ps1 -Action Pair -Realme $phone` with Station v11 and the owner PC credentials. This creates a temporary PC identity and uses the same installer transaction. Repeat the command if interrupted before profile setup finishes. Run `./tools/standby-peer.ps1 -Action Check` to request fresh media from a muted headless browser. Repeat after an unattended reboot. Verify idle dimming, tap, hold, cancel, timeout, exit, reactivation, Home and unassisted reconnection. Check the Intercom gesture during final validation.

Run `./tools/standby-peer.ps1 -Action Retire` to revoke this PC, verify denial and delete only its test identity and local profile. If the PC was already revoked, use `-Action Forget`. Keep the PC profile private. Never remove the Galaxy grant for a fixture.

## Enrollment and shutdown

The Realme is enrolled already. Do not rerun enrollment. For a future replacement only, complete backups and preflight first. A clean replacement loses private data. Require an owner decision before any reset or removal. On a verified eligible Realme only, use `adb -s $phone shell dpm set-device-owner com.catcam.station/.StationAdmin` and confirm with `adb -s $phone shell dpm list-owners`. If refused, stop. Never enroll the Galaxy.

To stop monitoring, end Intercom and recording, check saved clips and power down the handset. Force-stop did not stop this managed app in testing. If retiring the service, follow [teardown](../infra/README.md#teardown) after confirming the project and reviewing the removal plan. Verify billing separately.
