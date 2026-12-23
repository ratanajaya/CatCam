# Cat Cam session contract v1

[Shared wire examples and delivery sequences](fixtures/v1.json) drive the [Kotlin](../android/shared/src/main/kotlin/com/catcam/shared/session) and [TypeScript](../backend/src) implementations. Both apps use the Kotlin models. The [authorization service](../backend/src/service.ts) uses the TypeScript message types, and the TypeScript session model is a reference for tests. The transport must check device identity, current grant and direction separately, bind each message to its authenticated scope and reject messages from retired sessions.

## JSON messages

Every message carries `v: 1`, a `type` and a `scope` with `stationId`, `controllerId` and a fresh `sessionId`. Use opaque IDs of 1–128 ASCII letters, digits, underscores or hyphens. Use nonnegative integer JSON numbers up to 9,007,199,254,740,991 with no fractional or exponent notation. Omit absent fields. Preserve arrays, including empty ones. Reject unknown fields, types and versions before dispatch. Use `decodeMessage` at each input boundary. Keep file paths, credentials, media and exception text out of messages.

| Type | Direction | Additional fields |
| --- | --- | --- |
| `request` | Controller → Station | Fresh `requestId`, `baseRevision` of last observed state, `issuedAtMs`, `expiresAtMs`, `command` |
| `ack` | Station → Controller | Matching `requestId` and full `snapshot` after the command |
| `error` | Station → Controller | Matching `requestId` and `code` only. Expiry uses `EXPIRED`. |
| `state` | Station → Controller | Full `snapshot` on attachment and after independent changes |

Each command has its own `type`.

| Command | Arguments |
| --- | --- |
| `readStatus` | None. Return a fresh Station snapshot without opening media. |
| `liveView`, `intercom` | Boolean `enabled` for the respective consumer |
| `startRecording` | Optional positive `durationMs`. Omit for manual stop. Requires no active recording. |
| `stopRecording` | Active `recordingId` |
| `switchLens` | `lens` and, exactly when recording, the active `recordingId` |
| `deleteClip` | `recordingId` and exact `clipId`. The storage layer must validate ownership and finalization. |

A snapshot contains `revision` and `status`. Status includes `lens` (`FRONT` or `REAR`), boolean `liveView` and `intercom`, and optional latest `recording`. A recording carries `recordingId`, ordered `completed` clips, optional `deadlineMs`, and exactly one of the following.

- The `current` clip has the selected lens. All clips have a unique `clipId` within the recording and a `lens`.
- A stopped recording has a `reason` of `MANUAL`, `EXPIRED`, `STORAGE`, `THERMAL` or `FAILED`. Report only finalized clips.

## Expiry and delivery

1. Use a trusted online server time sample in Unix milliseconds plus monotonic elapsed time. The v1 model rejects a sample older than 60 seconds, elapsed time reversal and overflow. Discard samples on restart. A missing or regressing estimate returns `CLOCK`. Do not queue offline requests or re-stamp old ones.
2. Check live authorization and scope first (`DENIED`), including on retries. Requests last 1–30,000 ms. Accept only `issuedAtMs <= nowMs < expiresAtMs`. Earlier deliveries return `FUTURE`, later ones `EXPIRED`. Check at dispatch. Expiry never stops a command already admitted.
3. Serialize Station dispatch and local events on one queue. Within the validity window return the original response to an identical request, even after a newer revision. Reusing its ID with different contents returns `CONFLICT`. Retain results until expiry. Never reuse a request ID. Rotate the session after loss of in-memory history.
4. A mismatched base revision in either direction returns `STALE`. Wrong recording targets return `CONFLICT`. Each executed command advances the revision once. A timer or safety stop publishes a new revision independently. An acknowledgment reports actual state, including any known media failure. An exception with uncertain effects returns `FAILED` and retires the session.
5. Allow one pending request per Controller. Match replies by scope and request ID. An ack must advance its base by one. Older snapshots cannot overwrite newer ones. On timeout, disconnect or matched error, close the Controller session, retire the old transport scope and acquire a fresh session. Wait for its state before enabling new commands. Never repeat a start to discover its outcome.

Revisions start at zero per session. Reconnecting can reset the revision while preserving the Station recording ID, clips and original deadline. Convert a timed recording's remaining monotonic duration to a Unix deadline once at start for display. Keep the Station's monotonic timer authoritative across lens changes, disconnects and time corrections.

## Reading the fixtures

`messages` contains named wire objects. `invalid` must fail decoding. `clocks` checks the elapsed-time calculation. `deliveries` starts with `initial` and supplies Station receipt times, grant changes, expected replies or codes and whether the simulated media operation may run. `controller` and `reconnect` name outbound requests and inbound messages in delivery order with expected acceptance, readiness and last snapshot. The fixture IDs and times are synthetic.

When changing the contract, run both test suites: `npm test` in `backend/`, and `./gradlew.bat :shared:testDebugUnitTest` in `android/`.
