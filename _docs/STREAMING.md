# Streaming and Google Cloud costs

**Google Cloud hosts the services.** The proposed design uses Firebase for Station availability and commands, Cloud Run for short authorization requests, and [coturn](https://github.com/coturn/coturn) on Compute Engine for encrypted WebRTC relay when the two phones cannot connect directly. Verify direct and forced relay paths between the Realme and Windows PC over Wi-Fi. Carrier behavior remains unverified unless separately tested. No cloud recording is required.

**Decision.** Use Google Cloud for hosted infrastructure and require internet access to establish each session. Favor quality and reliability without a fixed monthly ceiling. [Local tests](results/M3.md#local-direct-and-relay-tests) verified direct media over Wi-Fi and forced TURN over a loopback relay. The [deployment guide](../infra/README.md) covers the hosted coturn test, cost checks and teardown. Neither phone needs to publish video while idle.

## Usage estimates

Plan for continuous viewing when requested. The Station sends no idle video. These 30-day estimates cover one-way video only. Add audio, protocol overhead, Video Intercom return video, retries and recording downloads.

| Viewing time | Video bitrate | Station upload | Google Cloud video transfer if fully relayed |
| --- | --- | --- | --- |
| 20 minutes per day | 2 Mbps | 9 GB | 8.4 GiB |
| 2 hours per day | 2 Mbps | 54 GB | 50.3 GiB |
| 24 hours per day | 2 Mbps | 648 GB | 603.5 GiB |
| 24 hours per day | 4 Mbps | 1,296 GB | 1,207 GiB |

**Relay cost example.** At the [Google Cloud Standard Tier example rate](https://cloud.google.com/network-tiers/pricing) of US$0.085 per GiB after the first 200 GiB per month, fully relayed video would cost about US$34 at 2 Mbps or US$86 at 4 Mbps for 30 days of continuous viewing. Assume the full allowance is available. Verify region and rates before deployment. [Premium Tier is the default](https://cloud.google.com/vpc/network-pricing). VM, disk, public IP, backend, ISP and mobile data costs are separate.

Calculate decimal GB as bitrate in Mbps × seconds ÷ 8,000. Convert GB to GiB by dividing by 1.073741824. Multiply by the measured fraction that uses the relay before applying the account's available allowance. Direct video still consumes Station upload and Controller network data.

## How to limit relay costs

Prefer [direct WebRTC](https://webrtc.org/getting-started/peer-connections) and authenticate the session through Station Pairing. Direct video uses no Google Cloud relay bandwidth. Use temporary relay credentials and test renewal during long sessions. Show the active route, track relay bytes and test switching networks without ending Local Recording.

Track the proportion of relayed sessions and bytes separately. Measure first-frame time, round-trip latency, frame loss, reconnect time and data usage on home Wi-Fi. Record mobile data separately only if available. Compare direct and forced relay paths. Review billing alerts and check the regional price sheet before provisioning.

## Keeping the Station reachable

Evaluate [Firebase Realtime Database](https://firebase.google.com/docs/database/android/offline-capabilities) for online status and short, expiring requests. Reject stale commands after reconnecting. [Firestore needs extra work for presence](https://firebase.google.com/docs/firestore/solutions/presence). Keep media and recordings out of the database.

Use a small backend to check authorization and issue temporary credentials. [Cloud Run WebSockets](https://docs.cloud.google.com/run/docs/triggering/websockets) keep an instance billable while connected. Prefer short requests and check [Firebase billing requirements](https://firebase.google.com/docs/projects/billing/firebase-pricing-plans) and [quotas](https://firebase.google.com/pricing) before deployment. Free allowances do not guarantee a zero bill.

## Alternatives considered

**LiveKit Cloud.** The [Build plan](https://docs.livekit.io/deploy/admin/quotas-and-limits/) limits usage to 5,000 participant minutes and 50 GB downstream per month. Two phones connected continuously for 30 days use 86,400 participant minutes. This conflicts with the goal of unrestricted viewing and the choice of Google Cloud hosting.

**Self-hosted LiveKit on Google Cloud.** A dedicated server gives control over hosting but needs a reachable address, TLS, firewall rules, monitoring, updates and ongoing compute and bandwidth costs. See [LiveKit deployment requirements](https://docs.livekit.io/transport/self-hosting/deployment/).

**YouTube Live.** [Ultra-low latency](https://support.google.com/youtube/answer/7444635?hl=en) can still mean several seconds of delay. The Station would need a separate path for the caller’s voice and video. [YouTube’s private video controls](https://support.google.com/youtube/answer/157177?hl=en) also differ from Station Pairing. This makes it a poor fit for Video Intercom.
