# Hosted relay and renewal verification

21 December 2026, following `6047ae4`. The owner authorized this checkpoint and then requested an early wrap-up to conserve quota.

## Passed

- Both Realme roles, tested separately against muted headless Chrome, completed three forced hosted relay sessions: initial media, a replacement after real-clock credential renewal, and recovery after a peer transport drop without signaling hang-up. The Controller reported three relay routes, `realRenewal=true` and `transportLoss=true`. The Station reported the same renewal/loss checks while retaining its recording ID, current clip and deadline; the finalized temporary clip had audio and a video frame and was removed.
- Cloud Run issued genuine 150-second coturn credentials for this controlled test. The normal Viewer clock reached its existing two-minute renewal margin after about 30 seconds. Subsequent credentials had different usernames and later expiries; observed advances included 30, 34 and 14 seconds. No clock simulation, permanent secret export or administrator pairing bypass was used.
- PC receiver samples selected `relay/relay`, UDP TURN transport and connected DTLS. First media: **2,577 / 2,761 / 3,170 ms**. Sample RTT: **13–80 ms**. VP8 640×360 and Opus decoded successfully. During the renewal wait, video progressed from 46 to 680 decoded frames with zero sampled drops, and audio from 92,640 to 1,361,280 samples.
- Cloud Monitoring returned **5,051,608 sent bytes and 6,841,081 received bytes** across two available points for the successful test window, 15:13:18–15:15:49 UTC. Latest available point ended at 15:15:00 UTC, so these are partial-window measurements, including VM background/boundary traffic, not a complete billing total. `tools/relay-traffic.ps1` can refresh delayed results.
- Backend build/typecheck and **16 unit tests**, Firebase emulator authorization regression, **10 mocked Terraform plans**, **three receiver/reservation tests**, Bash syntax, both Android debug/release builds, **24 Android unit tests** and lint passed. No test shortcut was added to release packages.

## Corrections

Forced relay exposed TURN error 486. Increasing allocation-count quotas alone did not resolve it: coturn reserves `max-bps` from `bps-capacity` for each allocation. The old 2,000,000 / 5,000,000 bytes/s settings admitted only two reservations. A 1,000,000 / 5,000,000 trial allowed initial media but failed renewal overlap. Final settings retain user/global quotas **4/16** and the original relay port range, with **1,000,000 bytes/s per allocation and 16,000,000 bytes/s reservation capacity**. These correspond to 8 Mbps and 128 Mbps per direction; capacity is not a spending cap. Both clients now use maximum audio/video bundling to reduce ICE allocations. A regression test checks reservation capacity against the configured quota. See [coturn reservation behavior](https://github.com/coturn/coturn/wiki/diff2projects/09f978b4634bb51591be66fb7d82845b61716ac5).

The test runner permits only updates to the existing API revision, restores normal settings in a `finally` block and restores phone permissions. Reviewed bootstrap corrections replaced only the unused relay VM, retaining its public IP/network; the ineffective quota-count experiment was removed. No diagnostic SSH/firewall access was opened in this checkpoint.

Runtime image is now pinned to `sha256:a85f2f2d1330b02aeab1e7eb0e37ac583ac36e57d212a807c3c5dd2276689ef3` in the existing Jakarta repository (Cloud Build `ff63b86f-26e3-4817-800c-b84962bbdba4`). Final checks confirmed `CATCAM_FORCE_RELAY=false`, `CATCAM_TURN_TTL_SECONDS=3600`, one owner account, no Station database records and a completed exact-ID cleanup manifest. A normal Terraform plan reported no drift. Existing VM baseline cost is unchanged; actual traffic charges depend on use.

## Remaining before closing M3

M3.6b remains unchecked. The final direct-mode phone regression after bundling was blocked by ADB reverse-forwarding failure before instrumentation. A trial automatic-port workaround also failed and was reverted. ADB still enumerated the Realme and shell access worked. Do not infer a direct-media pass from the restored cloud policy; resolve forwarding and rerun the previously documented hosted direct command first. Review remaining teardown/coverage checks before closing the M3 exit gate. TCP listeners were previously verified, but this run measured UDP relay media; full TCP-media and one-hour-duration coverage are not claimed.

Reproduce the controlled relay check with `./tools/test-hosted-relay.ps1 -Run` after applying any reviewed VM changes, then refresh counters with `./tools/relay-traffic.ps1`. Keep client configuration, Terraform inputs/state and DPAPI enrollment credentials in ignored local storage. No private footage, account credentials or device identifiers are committed.
