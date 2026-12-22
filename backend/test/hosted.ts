// Explicit hosted smoke check. Never imported by the emulator or unit suites.
import assert from "node:assert/strict";
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { randomUUID } from "node:crypto";
import { initializeApp, deleteApp, applicationDefault } from "firebase-admin/app";

async function main() {
  assert(process.argv[2] === "--run-hosted" && process.argv[3], "Explicit hosted opt-in and configuration path required");
  assert(!process.env.FIREBASE_AUTH_EMULATOR_HOST && !process.env.FIREBASE_DATABASE_EMULATOR_HOST,
    "Remove emulator settings before hosted checks");
  const config = JSON.parse(readFileSync(process.argv[3], "utf8"));
  assert(typeof config.projectId === "string" && !config.projectId.startsWith("demo-"), "Hosted project required");
  assert(/^https:\/\/[a-z0-9.-]+\.run\.app$/.test(config.endpoint), "Cloud Run HTTPS origin required");
  assert(/^https:\/\/[a-z0-9-]+\.(?:firebaseio\.com|[a-z0-9-]+\.firebasedatabase\.app)$/.test(config.databaseUrl),
    "Realtime Database HTTPS origin required");
  assert(typeof config.apiKey === "string" && config.apiKey.length > 0, "Client API key required");

  const credential = applicationDefault();
  const app = initializeApp({ projectId: config.projectId, credential });
  const identities: { localId: string, idToken: string, refreshToken: string }[] = [];
  const manifest = join(dirname(process.argv[3]), "hosted-smoke-identities.json");
  async function account() {
    const response = await fetch("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=" + config.apiKey, {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ returnSecureToken: true }), signal: AbortSignal.timeout(15_000),
    });
    assert.equal(response.status, 200, "Anonymous sign-in");
    const identity = await response.json();
    assert(/^[A-Za-z0-9_-]{1,128}$/.test(identity.localId), "Fresh identity required");
    identities.push(identity);
    writeFileSync(manifest, JSON.stringify({ projectId: config.projectId, uids: identities.map(value => value.localId) }), { mode: 0o600 });
    return identity;
  }
  async function post(body: object, expected: number, token?: string) {
    const response = await fetch(config.endpoint + "/v1", {
      method: "POST", headers: { "content-type": "application/json", ...(token ? { authorization: "Bearer " + token } : {}) },
      body: JSON.stringify(body), signal: AbortSignal.timeout(30_000),
    });
    assert.equal(response.status, expected, "Hosted request status");
    return response.json();
  }
  async function access(path: string, token?: string, write = false) {
    const url = new URL(config.databaseUrl + "/" + path + ".json");
    if (token) url.searchParams.set("auth", token);
    const response = await fetch(url, { ...(write ? { method: "PUT", body: "true" } : {}), signal: AbortSignal.timeout(15_000) });
    await response.text();
    return response.status;
  }
  try {
    await post({ action: "inspect" }, 401);
    await post({ action: "inspect" }, 401, "invalid");
    const station = await account();
    const stranger = await account();
    const challenge = await post({ action: "challenge" }, 200, station.idToken);
    assert.equal(challenge.stationId, station.localId);
    assert.match(challenge.challenge, /^[a-f0-9-]{36}$/);
    assert(challenge.expiresAtMs > challenge.nowMs, "Challenge deadline");
    await post({ action: "inspect" }, 200, station.idToken);
    await post({ action: "heartbeat", connectionId: randomUUID() }, 403, station.idToken);
    await post({ action: "status", stationId: station.localId }, 403, stranger.idToken);
    await post({ action: "ice", stationId: station.localId, sessionId: randomUUID() }, 403, stranger.idToken);
    await post({ action: "unknown" }, 400, station.idToken);
    assert.equal(await access("stations/" + station.localId + "/feed", station.idToken), 200, "Station feed read");
    assert.equal(await access("stations/" + station.localId + "/feed", stranger.idToken), 401, "Cross-device read denied");
    assert.equal(await access("stations/" + station.localId + "/probe", station.idToken, true), 401, "Client writes denied");
    assert.equal(await access("stations/" + station.localId), 401, "Anonymous database read denied");
    const refreshed = await fetch("https://securetoken.googleapis.com/v1/token?key=" + config.apiKey, {
      method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: station.refreshToken }),
      signal: AbortSignal.timeout(15_000),
    });
    assert.equal(refreshed.status, 200, "Device token refresh");
    assert.equal((await refreshed.json()).user_id, station.localId);
    const controller = await account();
    const issued = await post({ action: "issueCode" }, 200, station.idToken);
    assert(/^[0-9]{8}$/.test(issued.code));
    assert.equal(await access("pairing", stranger.idToken), 401);
    const pair = { action: "pair", code: issued.code };
    const paired = await post(pair, 200, controller.idToken);
    assert(paired.stationId === station.localId && paired.controllerId === controller.localId);
    await post(pair, 403, stranger.idToken);
    const current = await post({ action: "inspect" }, 200, station.idToken);
    assert(!current.code && current.controllerId === controller.localId);
    await post({ action: "heartbeat", connectionId: randomUUID() }, 200, station.idToken);
    const status = { action: "status", stationId: station.localId };
    assert((await post(status, 200, controller.idToken)).online);
    await post({ action: "unpair", stationId: station.localId }, 200, controller.idToken);
    await post(status, 403, controller.idToken);
    await post(pair, 403, controller.idToken);
    console.log("Hosted pairing, replay denial, unpair, rules, legacy compatibility and refresh passed");
  } finally {
    // Administrator credentials remove only these fresh database nodes. Each
    // identity deletes itself. No grants or verified owners are forged.
    try {
      const { access_token } = await credential.getAccessToken();
      const results = await Promise.allSettled([
        ...identities.map(async identity => {
          const response = await fetch(config.databaseUrl + "/stations/" + identity.localId + ".json", {
            method: "DELETE", headers: { authorization: "Bearer " + access_token, "x-goog-user-project": config.projectId }, signal: AbortSignal.timeout(15_000),
          });
          await response.text();
          assert.equal(response.status, 200, "Temporary database node cleanup");
        }),
        ...identities.map(async identity => {
          const response = await fetch("https://identitytoolkit.googleapis.com/v1/accounts:delete?key=" + config.apiKey, {
            method: "POST", headers: { "content-type": "application/json" },
            body: JSON.stringify({ idToken: identity.idToken }), signal: AbortSignal.timeout(15_000),
          });
          await response.text();
          assert.equal(response.status, 200, "Temporary identity self-deletion");
        }),
      ]);
      assert(results.every(result => result.status === "fulfilled"), "Hosted test cleanup failed");
      writeFileSync(manifest, JSON.stringify({ projectId: config.projectId, uids: [], cleaned: true }), { mode: 0o600 });
      console.log("Temporary hosted identities and their database nodes removed");
    } finally { await deleteApp(app); }
  }
}

main().catch(() => {
  // Keep response bodies, tokens, account IDs and URLs with credentials out of logs.
  console.error("Hosted smoke check failed; inspect configuration, IAM and cleanup before retrying");
  process.exitCode = 1;
});
