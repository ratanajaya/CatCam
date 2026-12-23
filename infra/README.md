# Cat Cam deployment guide

The templates prepare a public HTTPS Cloud Run endpoint with Firebase authentication inside the app, plus a single IPv4 coturn VM. Hosted direct and forced-relay acceptance passed in `jayainternal` for the Realme C53 / headless PC scope. Billable resources remain running.

## Local checks

From this directory use Terraform 1.9 or later in the 1.x series. The lockfile pins the Google provider. These checks require no Google account.

```powershell
terraform init -backend=false
terraform fmt -check
terraform validate
terraform test
```

The plan tests use a [mocked Google provider](https://developer.hashicorp.com/terraform/language/tests/mocking). They check deployment limits, firewall exposure, secret-version agreement, relay policy and invalid inputs without Google credentials or resource creation. They do not prove hosted IAM, routing or bootstrap behavior.

From the repository root, run `./tools/check-deployment.ps1` for backend type checking, build, unit tests, Bash syntax, Terraform initialization (read-only lockfile), formatting, validation and mocked plans. Install backend dependencies first with `npm ci --ignore-scripts --no-fund --no-audit` in `backend/`. Add `-WithFirebase` in a fresh shell using Java 25 or newer to include the existing authorization emulator regression. Use JDK 21 for Android builds. Optional `-TerraformPath` and `-BashPath` select installed tools. The script stops at the first failure and never runs a real cloud plan or apply. Initial provider installation may require internet access.

Use `bash -n turn.sh` for shell syntax. Never run the startup script on a development machine. The local media tests use [a separate loopback relay](../tools/turn-peer/).

## Before a hosted test

All subsequent steps require a selected project, region, zone, owner account and approval for billable resources. Use a dedicated project. The API identity has Firebase Auth viewer and Realtime Database administrator rights across the project. The VM has access to one secret. Only the service identities should be able to read that secret. Review changes to IAM, firewall exposure and artifact storage before proceeding.

If adding Firebase returns 403 despite the required IAM permissions, open the Firebase console and choose **Create a new Firebase project → Add Firebase to Google Cloud project → existing project**. Accept Firebase terms if prompted. Terms acceptance is account-specific and [cannot be performed through the CLI or API](https://firebase.google.com/docs/projects/use-firebase-with-existing-cloud-project). Analytics and Gemini are optional. Confirm enrollment before initializing Authentication and the dedicated database.

For an Indonesia Station, Jakarta (`asia-southeast2`, initially zone `asia-southeast2-a`) supports Cloud Run, Cloud Build and E2 VMs. Realtime Database's nearest available region is Singapore (`asia-southeast1`); choose its location independently. The existing `jayainternal` billing account has a Rp50,000 monthly alert, which is a notification threshold rather than a spending cap. Leave that existing budget unchanged.

1. Link billing. Set [budget alerts](https://cloud.google.com/billing/docs/how-to/budgets) for the project with actual and forecast thresholds. Alerts do not cap spending. Enable Cloud Build, Artifact Registry, Cloud Run, Compute Engine, IAM, Firebase Auth, Realtime Database and Secret Manager. Use the chosen region for the image repository, API and VM. Confirm Standard Tier availability and pricing there.
2. Follow the [Firebase setup](../backend/README.md) using a new Realtime Database dedicated to Cat Cam. Review `backend/database.rules.json` before replacing rules. From `backend/`, deploy with `npx firebase deploy --project PROJECT_ID --only database`. Confirm reads and writes outside the approved scope are denied with non-administrator accounts. Do not point emulator fixtures at a live project.
3. Create the Secret Manager secret `catcam-turn` and add a version containing exactly 64 random lowercase hex characters without a newline. Use a secure generator and send the value directly to Secret Manager. Never save the value in Terraform inputs, VM metadata, Android, shell history or logs. The startup script and Cloud Run reference the same numbered version. Review [Cloud Run secret integration](https://cloud.google.com/run/docs/configuring/services/secrets).
4. Build the [Dockerfile](../backend/Dockerfile) from `backend/` and publish a Linux amd64 image to the selected private Artifact Registry repository. For example, after confirming the target project and build permissions, run `gcloud builds submit --project PROJECT_ID --region REGION --tag REGION-docker.pkg.dev/PROJECT_ID/REPOSITORY/catcam:REVISION .`. Review the build and use the immutable image digest.

   The committed `backend/cloudbuild.yaml` supports a dedicated build account: pass `--config=cloudbuild.yaml`, `--substitutions=_IMAGE=REGION-docker.pkg.dev/PROJECT_ID/REPOSITORY/api:REVISION`, `--service-account=projects/PROJECT_ID/serviceAccounts/catcam-build@PROJECT_ID.iam.gserviceaccount.com` and `--gcs-source-staging-dir=gs://YOUR_PRIVATE_SOURCE_BUCKET/source` instead of `--tag`. Grant that account Artifact Registry Writer on this repository, Storage Object Viewer on this staging bucket, and Logs Writer on the project. Use uniform bucket access, public access prevention and a seven-day object cleanup rule for the dedicated staging bucket. The upload allowlist in `.gcloudignore` excludes dependencies, logs, tests and local configuration. Review with `gcloud meta list-files-for-upload` from `backend/` before submission. Repository and staging bucket storage, builds and logs can incur charges before the runtime deployment.
5. Authenticate Terraform using application default credentials. Protect the state and plan files. Supply `project`, `region`, `zone`, `image` (Artifact Registry URI in the selected project and region ending in `@sha256:…`), `database_url` (HTTPS origin) and `secret_version` in a private `terraform.tfvars`. Keep `force_relay = false` for normal operation. Set `subnet_cidr` to a non-overlapping IPv4 /20–/29 subnet if the default `10.82.0.0/28` conflicts.
6. Run `terraform init` and `terraform plan -out=catcam.tfplan` here. Review the saved plan before `terraform apply catcam.tfplan`. Expect a dedicated VPC and subnet, Standard Tier regional IPv4 address, e2-small VM with a 10 GB boot disk, firewall, service identities and permissions, and Cloud Run with zero minimum and two maximum instances per revision. The service permits public invocation and verifies device tokens on every request. Review request throttling before sustained use.
7. Inspect VM startup and coturn service health without printing its config. The VM retrieves the current secret directly from Secret Manager and writes a restricted file. The [coturn settings](https://github.com/coturn/coturn/blob/master/examples/etc/turnserver.conf) map the public address to the VM interface. Allow TURN on TCP/UDP 3478 and UDP allocations on 49160–49200. No SSH or administration port is opened. WebRTC media uses DTLS-SRTP. TURN over TLS and TCP relay allocations are outside this configuration.
8. Configure the APKs with the HTTPS origin from `terraform output -raw endpoint` and the Firebase client key. Install on the test phone. Test expired, denied and revoked enrollment before sending private media.

## Hosted acceptance and costs

The phone tests in this section need a Realme C53 running debug builds. They cannot run on the deployed Realme while the signed Station is installed, and removing that app would destroy its pairing and recordings.

For the configured Realme/PC setup, `./tools/test-hosted-relay.ps1 -Run` from the root temporarily applies `force_relay=true` and `turn_ttl_seconds=150`, runs the isolated hosted relay fixture, then restores direct-first routing and one-hour credentials in a `finally` block. It accepts plans that update only the existing API revision; apply any reviewed VM changes separately first. It preserves app data, tracks exact test identities, restores Station permissions and records an ignored measurement window. `./tools/relay-traffic.ps1` reads Cloud Monitoring's VM sent/received byte counters for that window. Metrics may arrive late and include boundary/background traffic; zero points are not evidence of zero usage.

Coturn's `bps-capacity` reserves `max-bps` for each allocation, rather than simply throttling aggregate traffic after allocation. The current 1,000,000 bytes/s per allocation and 16,000,000 bytes/s capacity cover the existing 16-allocation quota, including overlap during renewal and reconnects. The per-allocation ceiling is 8 Mbps per direction; total reservation capacity is 128 Mbps per direction. These are capacity limits, not cost estimates. Both clients bundle audio/video on one ICE transport. The local deployment check verifies that bandwidth reservations do not silently reduce the allocation quota. The port range and authentication remain independently bounded.

Use independent test identities and the same HTTPS service for the PC and Realme. The harness selects the isolated hosted fixture with `--hosted ../build/hosted-client.json`; the default local fixture requires emulators. Hosted direct media uses `node test/phone.ts --media --hosted ../build/hosted-client.json` from `backend/` with camera and microphone access granted temporarily. Keep local scope and hosted evidence separate.

- Start with normal ICE. Confirm a selected pair with no relay candidate. Measure time to first decoded media, RTT, video and audio bytes, drops and reconnect time. Keep a short Station recording running across a connection interruption and compare ID, clip and deadline.
- In the isolated test project set `force_relay = true`, review a fresh plan and deploy. Start a new session and verify a relay pair on both endpoints. Test UDP and TCP reachability, disconnection, revocation and credential renewal. Record actual VM transfer from Cloud Monitoring alongside media stats. Restore `force_relay = false` after the test.
- Monitor Compute Engine sent bytes, public IPv4 hours, disk, Cloud Run request counts and CPU, Realtime Database traffic, logs and image storage. Stop if traffic continues after teardown. For secret rotation change the pinned version in a reviewed update. A VM replacement can interrupt calls. Existing TURN credentials may remain usable until expiry.

## Teardown

Revoke test grants and end all calls. Review `terraform plan -destroy -out=remove.tfplan` against the intended project and state. Apply only the reviewed removal plan with `terraform apply remove.tfplan`. Confirm that the service, VM, boot disk, reserved IP, network, firewall and test IAM grants are gone. Separately remove disposable images, build artifacts, test accounts, database contents and secret versions created outside Terraform. Preserve unrelated data and the owner's identity. Check billing reports for residual usage and account for reporting delays.
