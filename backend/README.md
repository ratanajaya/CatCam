# Cat Cam authorization service

Run [the local checks](../_docs/TESTING.md#authorization-pairing-and-reachability) before configuring a hosted service. Local integration tests use `demo-catcam`, throwaway identities and loopback listeners. The separate hosted checks use disposable devices in the selected project. The Firebase CLI is a development dependency. The service entry point rejects emulator settings.

## Configuration for a hosted build

1. Select the owner's Firebase project and regional Realtime Database. Enable anonymous device authentication. Station v9 and Controller v2 require no owner sign-in. Email/password is only needed for older releases. Preserve anonymous device accounts across long idle periods. Apply [database.rules.json](database.rules.json) to the selected database before allowing clients. Client SDKs cannot write any data.
2. Use a dedicated Cloud Run service identity with access to the Cat Cam database and permission to look up Firebase Auth users. Use application default credentials. Keep service account keys and emulator variables out of the build. Set `GCLOUD_PROJECT` to the project ID and `CATCAM_DATABASE_URL` to the full HTTPS database URL.
3. Build from this directory with Node 24, `npm ci` and `npm run build`. Run `npm start` with production dependencies. The server listens on the supplied `PORT` on all interfaces. Only expose it behind HTTPS. Firebase bearer tokens must reach the application. Limit request rates and instance counts before making the endpoint public. Do not log request bodies, headers or database snapshots.
4. For Android builds supply `catcamEndpoint` (the HTTPS origin without a trailing slash) and `catcamFirebaseKey` (the project's Firebase client API key) as local Gradle properties. Both are client configuration. Without them the app explains that pairing is unavailable. Rebuild both APKs and test with separate devices or the authorized PC peer. Keep private deployment configuration out of Git.

No deployment command runs during builds or tests. The three-second foreground heartbeat and 500 ms status poll are initial test settings. Measure and reduce idle traffic before unattended deployment.

Before starting a hosted container, run `npm run check:config` with its environment. This validates the hosted project ID, database origin, listener port and relay settings without initializing Firebase, opening a listener or accessing the network. It exits nonzero on invalid input and never prints credentials. Emulator settings (even empty ones) and `demo-` projects are rejected. TURN secrets must be exactly 64 lowercase hex characters, matching the VM bootstrap; the optional relay flag accepts only `true` or `false`. Both deployment paths support direct-only operation with no relay configuration. The server runs the same validation before initialization.

## HTTP interface

Send JSON via `POST /v1`. Use the installation's Firebase ID token as a Bearer token in `Authorization`. The service verifies it with the [Firebase Admin SDK](https://firebase.google.com/docs/auth/admin/verify-id-tokens) and checks revocation. Each installation signs in anonymously and stores a refresh token encrypted by an Android Keystore key. Device IDs are Firebase UIDs. The Station's UID defines the database subtree. Only installation tokens are needed for code pairing. The Station requests an eight-digit code while unpaired. A Controller enters it once. The service resolves it in a private directory, then atomically grants access to one installation under the Station path. The grant has no expiry. Android keeps using its existing encrypted refresh token and saved Station ID across launches and signed upgrades.

The directory prunes expired tickets on use and counts each operation separately, limiting attempts to five per device and thirty across this personal deployment per minute. HTTP 429 means to wait a minute. A ten-minute code cannot be claimed by a second device, including after unpair. Only the original winner may retry a lost reply while the ticket remains valid. The older `challenge`, `claim` and `decide` endpoints remain compatible with v8/v1 during rollout. Issuing a numeric code replaces any unfinished legacy approval.

| Action | Caller and fields | Result |
| --- | --- | --- |
| `inspect` | Station | The current Controller ID when paired, otherwise any active code and its deadline. |
| `issueCode` | Station | Returns an eight-digit string including leading zeroes, or the current Controller ID if already paired. |
| `pair` | Controller, `code` | Returns `stationId` and `controllerId`. No separate approval. |
| `unpair` | Current Controller, `stationId` | Removes its grant and feed, allowing a fresh pairing. |
| `revoke` | Station, `controllerId` | Removes the grant and active feed atomically. |
| `heartbeat` | Paired Station, UUID `connectionId` | Updates last contact. A different connection or expired lease clears the old session and queued work. |
| `status` | Paired Controller, `stationId` | Online flag, last contact and current feed when reachable. |
| `open` | Paired Controller, `stationId` and observed `connectionId` | Creates a fresh session only during a matching 15-second lease. |
| `send` | Either paired device, `stationId` and [v1 message](../contracts/README.md) in `message` | Controller can send one pending request. Station publishes state and replies. |
| `ice` | Either paired device, `stationId` and current `sessionId` | Session-authorized ICE servers, policy and optional temporary credential expiry. |
| `watch` | Controller, `stationId` and current `sessionId` | Renew a live viewer lease and remove the consumed answer. |
| `hangup` | Either paired device, `stationId` and current `sessionId` | Clear that session, retaining Station presence. |

Every success includes server `nowMs`. The feed stores `request` and `response` as JSON strings to preserve empty arrays. HTTP 400 indicates invalid input, 401 invalid authentication, 403 denied access, 409 a stale operation or lease and 410 expiry. On connection loss discard the scope and retrieve fresh state. Never replay a queued request. The Android implementation supports `readStatus` and `liveView`.

For Live View, include the Controller offer in the `send` envelope's `sdp` field. The Station reads `offer` from its heartbeat and attaches the answer as `sdp` on the corresponding ack. The Controller reads `answer` from status. These descriptions contain sensitive networking details. Keep them out of logs and fixtures. While viewing, call `watch` every three seconds. A missing watch for 15 seconds retires the session on the next heartbeat.

For [hosted TURN](../infra/README.md), set `CATCAM_TURN_URLS` to comma-separated TURN URLs and mount `CATCAM_TURN_SECRET` from Secret Manager. Without both settings the default is direct-only. Partial configuration fails startup. The optional `CATCAM_FORCE_RELAY=true` is for controlled tests. The service issues one-hour coturn REST credentials with opaque usernames. The Controller reconnects two minutes before expiry. Grant revocation prevents new credential requests but cannot invalidate an already issued TURN password. No permanent secret is returned to a client.

`CATCAM_TURN_TTL_SECONDS` defaults to `3600` and accepts integer values from `150` through `3600`. A controlled hosted test can use `150` to exercise the normal two-minute renewal margin after about 30 seconds of real elapsed time. Clients cannot choose this value in requests. Restore `3600` after testing. Invalid, fractional or partial relay configuration fails startup.

The rules allow the Station and its current Controller to read only `stations/<stationId>/feed`. Grants, codes and the pairing directory are private. Authorize changes in a transaction under the Station path. Use Station revocation to terminate access immediately. The device refresh credential is a bearer secret. The kiosk PIN protects local maintenance separately from pairing.
