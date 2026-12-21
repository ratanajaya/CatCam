# M3.6b and M3 exit verification

22 December 2026 local time (21 December UTC), continuing clean commit `a175fb3`. M3 is complete for the agreed Realme C53 / muted headless PC scope. M4 has not started. The [hosted relay report](M3-relay.md) supplies the forced-relay, real-clock renewal, transport-loss and recording-continuity evidence from the preceding session; those media checks were not repeated here.

## ADB diagnosis and correction

The failure was in the test harness's mode selection. `else` belonged to `if (relayTest)`, so hosted direct mode attempted emulator forwarding using the hosted fixture's unused API port `0`. Reproducing that exact request with ADB 37.0.3 returned exit 1 and `Invalid destination port: '0'`. A normal nonzero reverse mapping succeeded and was removed. Device enumeration and shell access were healthy.

`phoneProbeArgs` now selects emulator API/Auth forwarding only when `hosted` is false. Both hosted modes reverse only the private coordination fixture. Local media retains its fixture, API, Auth and loopback relay mappings. Three regression tests exercise these paths with a hosted API port of zero; the actual reverse helper also rejects invalid listening ports before calling ADB. The fixture now explicitly checks that a revoked PC Controller receives HTTP 403 for status, new session creation and ICE credentials.

Separately, the tool sandbox could not communicate with the existing ADB server. Running the authorized diagnostics/test commands outside that sandbox resolved this environmental restriction. No handset reboot, USB reconnection, Wi-Fi change, ADB server reset or automatic-port workaround was needed.

## Hosted direct regression

Command from `backend/`:

```powershell
node test/phone.ts --media --hosted ../build/hosted-client.json
```

Station camera and microphone grants were recorded first, granted only as needed, and restored in `finally`. Each Android role ran separately against the PC's fresh muted headless Chrome/CDP peer. Normal app data, pairing profiles and recordings were preserved; the probe uses its separate credential alias and temporary cache recording.

Both roles passed. The Controller decoded two independently established direct sessions (`host`) with audio. The Station retained its recording ID, current clip and original deadline across two new peer sessions and authorized disconnect/reconnect, then finalized a file with audio metadata and a retrievable video frame. Its temporary clip was removed. Pairing, status reconciliation and revocation passed.

The first complete regression measured PC receive startup at **2,593 / 2,277 ms**, direct `host/host`, connected DTLS, RTT **8 / 7 ms**, VP8 640×360, **37 / 36** decoded frames with zero sampled drops, and **93,600 / 90,240** Opus audio samples. Counters progressed and received audio energy was nonzero. A second run verified the final explicit revoked-session/ICE assertions as well: startup **2,494 / 2,700 ms**, RTT **5 / 11 ms**, **38 / 39** decoded frames with zero sampled drops and **94,560 / 92,640** audio samples, again direct with connected DTLS.

## Exit checks

- Backend typecheck, build and **19 unit tests** passed, including the three forwarding regressions. `./tools/check-deployment.ps1 -WithFirebase` passed Firebase authorization regression, Bash syntax, Terraform formatting/validation and **10 mocked plans**, plus the reservation test. The two receiver tests also passed: **three receiver/reservation tests** in total.
- Both hosted Android debug APKs and optimized release APKs built with process-scoped private configuration; **24 Android unit tests**, lint and release checks passed. Lint has five existing warnings and zero errors. Manifest inspection of both release APKs found no instrumentation, probe activity, debuggable flag or cleartext test setting; the debug manifests were positive controls. Probe sources remain under debug source sets. Release APKs are unsigned, as before.
- Hosted checks confirmed direct-first routing (`CATCAM_FORCE_RELAY=false`), **3600-second** credentials, Cloud Run scaling **0 minimum / 2 maximum**, and a normal Terraform plan with **no drift**. No deployment or cloud-setting change was needed.
- UDP and TCP TURN binding and unauthenticated-allocation rejection passed again. This is listener coverage; forced authenticated UDP relay media is covered by the prior report.
- The delayed relay metric refresh still returned only the original two points: **5,051,608 sent / 6,841,081 received bytes**, latest point 15:15:00 UTC. These remain partial-window measurements. Between the two direct regressions, the available post-teardown minute ending 18:54:00 UTC showed only **9,442 sent / 16,697 received bytes** (VM background/boundary traffic included), with both apps stopped and no active camera clients.
- A fresh destroy plan was generated and reviewed without applying it: exactly **13 runtime resources**, all deletion-only, covering the service/invoker, relay VM/boot disk, reserved address, network/subnet/firewall and runtime IAM/service identities. The [teardown guide](../../infra/README.md#teardown) also lists resources provisioned outside Terraform. Billable resources remain running. The existing alert was not changed; the prior approximately US$21.40/month baseline estimate plus usage is unchanged, not a new price quotation or spending cap.
- Final exact-ID manifests were complete, no ADB reverse mappings remained, temporary Station permissions were restored, the test recording cache was empty and both apps were stopped. Read-only cloud inspection confirmed only the original verified owner and no Station database records. No broad account cleanup or app-data reset was used.

Private client configuration, DPAPI enrollment, Terraform state/plans, metrics and verbose logs stay in ignored local storage. Only test-harness changes and sanitized documentation are proposed for Git.

## Limits and next checkpoint

TCP media, a full one-hour session, carrier/mobile-data paths, physical optical QR scanning, a second handset, Galaxy A26/Android 16 behavior and unattended recovery are not claimed. The prior rear-lens timestamp warning remains for the next lens-specific test. These do not change the documented M3 Realme/PC acceptance scope; no endurance run or second handset is required by the milestone.

Stop here. The next implementation checkpoint is **M4.1 — Live View**, starting with an inspection of the existing Controller/Station controls and supported media settings. Preserve normal data and the verified owner.
