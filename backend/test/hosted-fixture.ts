import assert from "node:assert/strict";
import { readFileSync, writeFileSync, existsSync } from "node:fs";
import { resolve, dirname, join } from "node:path";
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { applicationDefault } from "firebase-admin/app";

const exec = promisify(execFile);
export async function hostedFixture(path: string) {
  assert(process.env.FIREBASE_AUTH_EMULATOR_HOST === undefined && process.env.FIREBASE_DATABASE_EMULATOR_HOST === undefined,
    "Hosted fixtures must not inherit emulator settings");
  const config = JSON.parse(readFileSync(path, "utf8"));
  assert(typeof config.projectId === "string" && /^[a-z][a-z0-9-]{4,28}[a-z0-9]$/.test(config.projectId) &&
    !config.projectId.startsWith("demo-"), "Hosted project required");
  assert(/^https:\/\/[a-z0-9.-]+\.run\.app$/.test(config.endpoint), "Hosted origin required");
  assert(/^https:\/\/[a-z0-9-]+\.(?:firebaseio\.com|[a-z0-9-]+\.firebasedatabase\.app)$/.test(config.databaseUrl), "Database HTTPS origin required");
  assert(typeof config.apiKey === "string" && config.apiKey.length > 0, "Client configuration required");
  const ids = new Set<string>();
  const manifest = join(dirname(resolve(path)), "hosted-phone-identities.json");
  if (existsSync(manifest)) assert.deepEqual(JSON.parse(readFileSync(manifest, "utf8")).uids, [],
    "Resolve the previous fixture's exact-ID cleanup before starting another run");
  const tokens = new Map<string, string>();
  let current: { token: string, stationId: string, sessionId: string } | undefined;
  function track(uid: string) {
    assert(/^[A-Za-z0-9_-]{1,128}$/.test(uid));
    ids.add(uid);
    writeFileSync(manifest, JSON.stringify({ projectId: config.projectId, uids: [...ids] }));
  }
  async function post(token: string, data: object, expected = 200, ownerToken?: string) {
    const response = await fetch(config.endpoint + "/v1", {
      method: "POST", headers: { "content-type": "application/json", authorization: "Bearer " + token,
        ...(ownerToken ? { "x-owner-authorization": "Bearer " + ownerToken } : {}) },
      body: JSON.stringify(data), signal: AbortSignal.timeout(15_000),
    });
    assert.equal(response.status, expected, "Hosted operation " + (data as { action: string }).action);
    const body = await response.json();
    if ((data as { action: string }).action === "open") current = { token, stationId: body.stationId, sessionId: body.sessionId };
    return body;
  }
  async function device() {
    const response = await fetch("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=" + config.apiKey, {
      method: "POST", headers: { "content-type": "application/json" }, body: '{"returnSecureToken":true}',
      signal: AbortSignal.timeout(15_000),
    });
    assert.equal(response.status, 200);
    const value = await response.json();
    track(value.localId);
    tokens.set(value.localId, value.idToken);
    return { uid: value.localId as string, token: value.idToken as string };
  }
  async function owner() {
    const result = await exec("pwsh", ["-NoProfile", "-File", resolve("../tools/enrollment.ps1"), "-Action", "Session"],
      { windowsHide: true, timeout: 30_000 });
    return JSON.parse(result.stdout) as { email: string, password: string, token: string };
  }
  async function disconnect() {
    assert(current);
    await post(current.token, { action: "hangup", stationId: current.stationId, sessionId: current.sessionId });
    current = undefined;
  }
  async function close() {
    const credential = await applicationDefault().getAccessToken();
    const headers = { authorization: "Bearer " + credential.access_token, "x-goog-user-project": config.projectId };
    const results = await Promise.allSettled([...ids].map(async uid => {
      const removed = await fetch(config.databaseUrl + "/stations/" + uid + ".json", {
        method: "DELETE", headers, signal: AbortSignal.timeout(15_000),
      });
      assert.equal(removed.status, 200, "Exact fixture node cleanup");
      await removed.text();
      const token = tokens.get(uid);
      const response = await fetch(token
        ? "https://identitytoolkit.googleapis.com/v1/accounts:delete?key=" + config.apiKey
        : "https://identitytoolkit.googleapis.com/v1/projects/" + config.projectId + "/accounts:delete", {
        method: "POST", headers: { "content-type": "application/json", ...(!token ? headers : {}) },
        body: JSON.stringify(token ? { idToken: token } : { localId: uid }), signal: AbortSignal.timeout(15_000),
      });
      assert.equal(response.status, 200, "Exact fixture identity cleanup");
      await response.text();
    }));
    assert(results.every(value => value.status === "fulfilled"), "Fixture cleanup failed; retain exact-ID manifest");
    writeFileSync(manifest, JSON.stringify({ projectId: config.projectId, uids: [], cleaned: true }));
  }
  return { port: 0, owner, post, close, device, track, disconnect, reconnect: async () => {} };
}
