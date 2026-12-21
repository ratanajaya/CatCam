# Hosted deployment in jayainternal

21 December 2026. The owner confirmed project ID `jayainternal`, linked billing and Indonesia operation, and instructed deployment to continue. This supersedes the earlier local-only restriction for this project. The owner completed Firebase enrollment in the console and separately approved temporary IAP diagnostics and deletion of the two reviewed initial smoke-test identities.

## Deployed

| Component | Configuration |
| --- | --- |
| API | `catcam-api`, Cloud Run, Jakarta `asia-southeast2`, zero minimum and two maximum instances per revision |
| API origin | `https://catcam-api-yqco37lacq-et.a.run.app` |
| Relay | `catcam-turn`, e2-small, Jakarta `asia-southeast2-a`, Debian 12, 10 GB balanced disk, Standard Tier IPv4 |
| Database | Dedicated `jayainternal-catcam`, Singapore `asia-southeast1`, restricted repository rules |
| Authentication | Identity Platform/Firebase Auth, anonymous devices and email/password enabled; automatic anonymous deletion disabled |
| Client key | `catcam-client`, restricted to Identity Toolkit and Secure Token APIs |
| Image repository | `catcam`, Artifact Registry in Jakarta |
| Build identity | `catcam-build`, repository-scoped image writer, staging-bucket object reader and project logs writer |
| Build staging | Private `jayainternal-catcam-build-source`, uniform access, public access prevention, seven-day object cleanup |
| Secret | `catcam-turn`, numbered version 1; generated directly into Secret Manager, never saved in source or Terraform |

Cloud Build `14b6f1c7-8fce-408a-86d5-b6ee671de529` succeeded using `backend/cloudbuild.yaml`, a Linux amd64 container and the backend upload allowlist (15 files, about 310 KiB). Runtime image:

```text
asia-southeast2-docker.pkg.dev/jayainternal/catcam/api@sha256:c56c5a58649be10a4490e1fcaebe18f18db0e9a14842dcb0167bbf4a7ca02bcf
```

Google Cloud CLI 596.0.1 was downloaded from Google's versioned archive, checksum-verified and extracted into ignored `build/google-cloud-sdk`. The existing native Python 3.13 runtime runs it. Sign-in and Application Default Credentials are in Google's normal local profile; quota project is `jayainternal`. No service account key was downloaded. Deployment inputs are in ignored `infra/terraform.tfvars`; local Terraform state and saved plans are also ignored. Protect and back up the state before relocating or deleting this checkout. Remote state backup has not been configured.

The API accepts authenticated JSON `POST /v1` requests; opening its origin in a browser is not an application homepage.

## Verification

- Real Terraform plan: 13 additions, no existing changes or deletions. Apply succeeded. Two subsequent replacements affected only the newly provisioned, unused relay VM to correct bootstrap settings. The final real `terraform plan -input=false -detailed-exitcode -no-color` returned **0, no changes**.
- **Hosted smoke passed:** anonymous sign-in, challenge issuance and inspection, missing/invalid token denial, unpaired heartbeat denial, cross-device status/ICE denial, malformed action rejection, own-feed read, denied cross-device read and client writes, anonymous database denial, and Secure Token refresh. Run from `backend/` with `node test/hosted.ts --run-hosted ../build/hosted-client.json`. This script is separate from emulator suites, requires explicit opt-in and tracks only its exact fresh IDs for cleanup. Administrator credentials remove only their database nodes; accounts delete themselves using their own ID tokens.
- The initial smoke checks passed but SDK-based cleanup failed. The checker was changed to bounded REST cleanup with an explicit quota project and exact identity tracking. The repeat passed including cleanup. Automatic approval review rejected a broad heuristic cleanup; the owner then approved exactly the two accounts recorded in the local review file. They were removed. Final inspection found **zero Firebase users and no Station database nodes**.
- **Relay listeners passed:** `node tools/check-turn.mjs <relay-ip>` checked STUN binding over UDP and TCP 3478 and a 401 authentication challenge for unauthenticated UDP allocations over both transports. It verifies the expected realm and nonce without printing them. This is listener/authentication-boundary evidence, not proof of authenticated relay media.
- Initial coturn startup failed because log-file rollover appended a date to `/dev/null`. `simple-log` fixed that. A second failure revealed coturn requires `max-bps` when `bps-capacity` is set. The bootstrap now sets 2,000,000 bytes/s per allocation and 5,000,000 bytes/s total, preserving the existing allocation quotas.
- User-approved IAP-only diagnostics temporarily allowed TCP 22 from `35.235.240.0/20` to the relay identity. Each diagnostic removed the firewall rule in a `finally` block. The temporary OS Login key was revoked and its local private/public/PPK files removed. The persistent relay firewall exposes only TCP/UDP 3478 and UDP 49160–49200. IAP and OS Login APIs remain enabled.
- Backend type checking, build and **13 unit tests** passed. All **nine mocked Terraform plan tests** and Bash bootstrap syntax passed after the fixes.
- Both Android debug and optimized release builds, unit tests and lint passed with the hosted endpoint and restricted client key supplied through process-scoped Gradle environment properties. No Android source changed or phone installation occurred. Build command: `:station:assembleDebug :controller:assembleDebug :station:assembleRelease :controller:assembleRelease testDebugUnitTest lintDebug` using JDK 21. Debug APKs are under each app's `build/outputs/apk/debug/`; release APKs remain unsigned.

## Ongoing costs and removal

Current public Jakarta catalog rates retrieved through the [Cloud Billing Catalog API](https://docs.cloud.google.com/billing/v1/how-tos/catalog-api): E2 CPU US$0.029331147 per vCPU-hour, memory US$0.003930474 per GiB-hour, and balanced disk US$0.13 per GiB-month. [E2-small provides 0.5 sustained vCPU with 2 GiB RAM](https://docs.cloud.google.com/compute/docs/general-purpose-machines). At 730 hours/month, compute is about **US$16.44**, the 10 GiB disk **US$1.30**, and [in-use IPv4 at US$0.005/hour](https://cloud.google.com/vpc/network-pricing) **US$3.65**, totaling roughly **US$21.40/month before traffic, backend/build/storage usage, taxes or billing-currency conversion**. This is a baseline estimate, not a cap or complete bill.

The existing Rp50,000 monthly billing alert was inspected and left unchanged. It is an alert, not a spending limit. The baseline exceeds that threshold. Continue watching costs and actual relay traffic.

To remove runtime resources, review and apply a destroy plan using this protected local Terraform state as described in [the deployment guide](../../infra/README.md#teardown). Repository/images, build account grants, staging bucket, database, client key, Authentication setup and secret were provisioned outside the runtime Terraform module and need separate, scoped removal. Do not disable shared APIs or remove unrelated project data blindly. Firebase enrollment itself cannot be fully undone.

## Remaining acceptance

**M3.5b and M3.6b remain unchecked.** No verified enrollment owner account has been created. Provision that account through normal verification, pair the actual apps/PC peer, then test hosted direct media, forced relay media, reconnection with recording continuity and real credential renewal. The existing media harness remains emulator-only. This deployment does not prove phone media, two-phone compatibility, Galaxy A26 behavior, Android 16 or unattended Station operation. Existing emulator identities on a previously used app may need a deliberate pairing reset before cloud enrollment; do not clear app data or recordings automatically.

All changes remain uncommitted. Existing unrelated work was preserved. No credentials, raw captures or device identifiers are included in this report.
