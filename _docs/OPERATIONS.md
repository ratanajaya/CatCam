# Cat Cam Station operating guide

The Realme C53 is already enrolled. Keep its Device Owner enrollment and application data. Only the Realme runs managed mode. Keep the Galaxy A26 outside management.

## Pair the Galaxy A26

The Realme already has signed Station v9. Install **Controller v2** (`build/catcam-controller-v2.apk`) on the Galaxy. Update any existing Controller installation in place. See [release results](results/Pairing.md).

1. Open Cat Cam Station. The unpaired Station displays eight digits automatically, including in dedicated mode.
2. Enter those digits in Cat Cam Controller and tap **Pair**. The Station connects automatically within a few seconds.
3. Tap **Start Live View**. Check picture and audio, then end the call. Both apps stay paired.

No sign-in, scan, administrator PIN or local approval is needed to pair. Anyone with the current code can claim the unpaired Station. Keep it private. The code changes every ten minutes while waiting and disappears once used. The pairing itself has no time limit. Ending a call, losing network access, refreshing credentials and rebooting leave it intact. Clearing application data or reinstalling after uninstall can lose the saved identity.

To replace a Controller, choose **Unpair** on the current Controller. If that phone is lost, use **Administrator** → enter the kiosk PIN → **Maintenance** → **Unpair** on the Realme. Confirm the action. The Station shows a fresh code. Unpairing ends access and keeps saved clips. The Controller must be online to unpair.

Keep the Realme plugged in on trusted Wi-Fi. Use dim standby. The screen going fully to sleep makes this Station unreachable. If needed, wake it with the power button. Check framing and temperature in its final position.

## Keep recovery access

Use `./tools/recover-station.ps1 -Item Recovery` for the 20-digit fallback code. Both codes work locally under **Administrator** → **Exit kiosk**. Exiting retires them. Generate and store new codes before the next activation. The helper reads the saved copies and cannot detect a manual change on the phone.

The private files are deliberately uncommitted in **build/signing/**. Do not clean the root build directory, run `git clean -xfd` or overwrite the key files. This directory holds the Station key, administrator codes and local backup. **build/signing/controller/** has its own key and backup. **build/enrollment.clixml** contains the previous owner login. Code pairing does not use it. **build/hosted-client.json** configures releases. Encrypted passwords and codes depend on this Windows account and PC. Both copies use the same disk. For recovery independent of this PC, copy the two PKCS12 files, certificate fingerprints and APKs to secure separate media and save the passwords and codes separately in a private password manager. Use the helper with `-Item Signing` and `-Item ControllerSigning` to retrieve each signing password. Keep private terminal output out of transcripts, screenshots and chat.

## Before changing the phone

1. Run `./tools/station-preflight.ps1`. It reports eligibility signals without exposing serials, user names or account details. Confirm the device is the intended RMX3760, the Controller is absent, the battery is charged and the phone is on trusted Wi-Fi. Read the result even if the script exits successfully. Android's [managed-device guide](https://developer.android.com/work/guide#provision_a_fully_managed_device) calls for one user, no work profile and no accounts. Resolve unknowns locally. Never delete user accounts or reset from a preflight result.
2. Have the owner select wanted photos, recordings, downloads, messages and app data. Copy those to a private independent destination. Open representative files there, compare sizes and hashes, verify account recovery and keep a second copy of anything irreplaceable. Cat Cam app storage is private and excluded from normal backup. Use the Controller to download wanted finalized clips before replacing or uninstalling an app. Preserve the existing Station installation if it has pairing data or irreplaceable files. An APK alone cannot restore its Android Keystore identity.
3. Keep physical access, power and the authorized USB debugging connection throughout recovery testing. Check that the phone can be unlocked and that Android Home and Settings are reachable. A secure keyguard may require a person to unlock after boot. The app never removes it. A choice to remove the phone lock belongs to the owner and carries physical theft risk. An app PIN does not protect the whole device.
4. Use [Android app signing](https://developer.android.com/studio/publish/app-signing) and the procedure below. Keep the original key, independently recoverable backup, password, certificate fingerprint and release APK. Verify restore from the backup before any provisioning. Leave recovery and the power menu available.

## Build and sign

Use PowerShell 7.4 and the [Android SDK and JDK 21 setup](TESTING.md#windows-11-arm64). Keep the hosted client file private. Increase the version for every update.

```powershell
$client = Get-Content build/hosted-client.json -Raw | ConvertFrom-Json
$env:ORG_GRADLE_PROJECT_catcamEndpoint = $client.endpoint
$env:ORG_GRADLE_PROJECT_catcamFirebaseKey = $client.apiKey
./android/gradlew.bat -p android -PstationVersion=10 :station:assembleRelease
if ($LASTEXITCODE) { throw 'Build failed' }
./tools/station-release.ps1 -Rehearse
```

Rehearsal uses a temporary key and copy, verifies both signed APKs and removes them. Never install a rehearsal artifact. For this deployment use `./tools/station-release.ps1 -ProjectSigning -PreviousApk build/catcam-station-v9.apk` after building the next release. For Controller updates bump its version in Gradle, build `:controller:assembleRelease` and add `-Role Controller` with the previous Controller APK. The tool signs with both key copies, compares certificates and verifies the previous version. Never use `-CreateKey` for an existing installation.

Confirm the target model and signing fingerprint before `adb -s $phone install -r $apk`. After a successful install run `adb -s $phone shell am start -W -n com.catcam.station/com.catcam.shared.RuntimeActivity`. On this Realme, package replacement retained the Home preference but did not immediately restart the kiosk. Check for `mLockTaskModeState=LOCKED` with `adb -s $phone shell dumpsys activity activities`. Recheck pairing, recordings and live media. Roll back by rebuilding the last working revision with a **higher** version code, the same application ID, a compatible data format and the same signing key. Never clear app data or use downgrade flags to force a rollback.

## Enrollment and pairing

Complete all backup and recovery checks first. With the Realme connected, use `$phone = Read-Host 'Realme serial'` and verify `adb -s $phone shell getprop ro.product.model` returns RMX3760. A debug build cannot be upgraded in place with a different signing key. A clean replacement loses its private data. Check again for clips and identity, and get the owner's agreement before removing an existing installation or resetting. Install the signed Station only. Confirm its certificate and version, then launch it, grant camera and microphone, and check ordinary pairing and Live View before activating kiosk.

In **Dedicated Station setup**, choose a unique local PIN of 6–12 digits. Store the recovery code separately from the phone, confirm it, then use **Test recovery** with the PIN and the stored code. This rehearsal can run before Device Owner enrollment. Keep the codes and the protected key backup available.

If eligible, use `adb -s $phone shell dpm set-device-owner com.catcam.station/.StationAdmin` once. Confirm the owner with `adb -s $phone shell dpm list-owners`. If Android refuses, read the reason and stop enrollment. A reset requires a separate confirmed backup and owner decision. After a reset, recheck USB authorization, network and eligibility, install the signed package, configure new codes and pair again. Never enroll the everyday Controller.

For a PC acceptance identity, run `./tools/standby-peer.ps1 -Action Pair` in a private PowerShell 7 window. Enter the eight digits shown on the unpaired Station in the hidden prompt. Wait for the Station to connect, then run `./tools/standby-peer.ps1 -Action Check`. The checker starts a fresh authenticated session, checks decoded audio and video in a muted headless browser, then hangs up. It uses no ADB signaling. The PC refresh token is protected by Windows DPAPI under the ignored `build/` directory. Never share codes or raw logs.

## Kiosk and physical recovery

After a positive recovery rehearsal, confirm the backups on the phone and activate dedicated mode. Only the enrolled Station can enable its [Home alias](https://developer.android.com/work/dpc/dedicated-devices/cookbook) and [lock task policy](https://developer.android.com/work/dpc/dedicated-devices/lock-task-mode). Kiosk defaults to dimmed foreground standby. Check the actual screen, power menu, system restrictions, heat and framing at the mount.

During initial commissioning, test **Administrator** → **Exit kiosk** with a wrong code, then the correct PIN. During Intercom use **Administrator** at the top of the call. Three failed attempts introduce a 30-second wait and six introduce a five-minute wait. Exit clears the dedicated Home preference, removes the app from the lock task allowlist, disables the alias and retires the local codes. Device Owner enrollment remains. Verify ordinary Home is reachable. Repeat setup and exit with the stored 20-digit recovery code. Configure fresh codes before reactivation. If a code is lost, use the other. If the UI fails, try a normal hardware restart. A signed recovery upgrade over USB requires functioning debugging access. With debugging off, exit the kiosk first and enable USB debugging in Android Developer options for a maintenance window. Authorize only the intended PC. Disable debugging again when finished. Keep freshly generated codes safe when reactivating. If both codes or the key are lost, preserve wanted files and seek owner approval for physical recovery. There is no universal exit PIN.

## Acceptance and maintenance

- Compare dim standby with **Keep screen dim between views** off and actual screen-off. Use a fresh PC check each time. Android may stop foreground capture and heartbeats when the screen sleeps. Return to the verified mode after testing. Use the operating system's normal power button and restore Wi-Fi after each test.
- Test Wi-Fi loss, process death, force-stop and a restart independently. Record last contact, reconnection time, permissions, media, file state and whether unlocking or launching was necessary. Check a real reboot before touching the Station. Use the PC check again after idle. A force-stopped package may require local launch. Do not assume Home recovery overrides secure keyguard. A boot does not resume an interrupted recording. Only successfully finalized MP4s enter the library. The app preserves and counts interrupted partial files at startup for maintenance.
- After upgrade, repeat the PC check and compare pairing and clip inventory. Revoke the PC at the Station before running `./tools/standby-peer.ps1 -Action Forget`. This verifies denial before removing only that temporary anonymous identity and its saved profile. Pair and check a fresh identity with `-Profile replacement` and repeat retirement with the same profile. Pair the owner's Controller using the displayed code. Do not disable USB debugging until recovery and handover pass.
- To stop monitoring, end Intercom and recording, verify saved clips, then use **Unpair** on the Controller or **Administrator** → **Maintenance** → **Unpair** on the Station. Confirm the old Controller can no longer connect. Leave the kiosk unpaired for standby or power down the handset for complete shutdown. Force-stop did not stop this managed app in testing. Exit kiosk only when you need normal Android Home. If retiring hosted service, follow [teardown](../infra/README.md#teardown) after confirming the project and reviewing the removal plan. Verify billing separately. No phone command tears down Google Cloud. Preserve the owner's account, source, release backups and recovery material.
