import assert from "node:assert/strict";
import { test } from "node:test";
import { spawnSync } from "node:child_process";
import { productionConfig } from "../src/config.ts";
import { ice, relayConfig } from "../src/ice.ts";

const base = { GCLOUD_PROJECT: "catcam-example", CATCAM_DATABASE_URL: "https://catcam-example-default-rtdb.asia-southeast1.firebasedatabase.app" };
const relay = { CATCAM_TURN_SECRET: "ab".repeat(32), CATCAM_TURN_URLS: "turn:192.0.2.1:3478?transport=udp,turn:192.0.2.1:3478?transport=tcp" };

test("configuration preflight exits without credentials or Firebase initialization", () => {
  const env: NodeJS.ProcessEnv = { ...process.env, ...base, ...relay };
  delete env.FIREBASE_AUTH_EMULATOR_HOST;
  delete env.FIREBASE_DATABASE_EMULATOR_HOST;
  delete env.CATCAM_FORCE_RELAY;
  delete env.PORT;
  const valid = spawnSync(process.execPath, ["src/check-config.ts"], { env, encoding: "utf8", windowsHide: true });
  assert.equal(valid.status, 0, valid.stderr);
  assert.equal(valid.stdout.trim(), "Hosted configuration valid; policy=all");
  const invalid = spawnSync(process.execPath, ["src/check-config.ts"], {
    env: { ...env, CATCAM_TURN_SECRET: "private-invalid-value" }, encoding: "utf8", windowsHide: true,
  });
  assert.equal(invalid.status, 1);
  assert.equal(invalid.stderr.trim(), "Invalid TURN configuration");
  assert(!invalid.stderr.includes("private-invalid-value"));
});

test("hosted startup accepts regional and legacy databases and direct-only operation", () => {
  assert.deepEqual(productionConfig(base), { projectId: base.GCLOUD_PROJECT, databaseURL: base.CATCAM_DATABASE_URL,
    port: 8080, host: "0.0.0.0", relay: undefined });
  assert.equal(productionConfig({ ...base, CATCAM_DATABASE_URL: "https://catcam-example.firebaseio.com", PORT: "443" }).port, 443);
  assert.equal(productionConfig({ ...base, ...relay, CATCAM_FORCE_RELAY: "true" }).relay?.force, true);
});

test("hosted startup refuses emulator environments, including empty settings", () => {
  for (const key of ["FIREBASE_AUTH_EMULATOR_HOST", "FIREBASE_DATABASE_EMULATOR_HOST"]) {
    for (const value of ["", "127.0.0.1:9099"]) assert.throws(() => productionConfig({ ...base, [key]: value }));
  }
  assert.throws(() => productionConfig({ ...base, GCLOUD_PROJECT: "demo-catcam" }));
  assert.throws(() => productionConfig({ ...base, GCLOUD_PROJECT: "" }));
});

test("hosted startup refuses malformed origins and listener ports without exposing inputs", () => {
  for (const value of ["", "http://catcam.firebaseio.com", "https://evil.example", "https://user:private@catcam.firebaseio.com",
    "https://catcam.firebaseio.com/path", "https://catcam.firebaseio.com?auth=private", "https://catcam.firebaseio.com/"]) {
    assert.throws(() => productionConfig({ ...base, CATCAM_DATABASE_URL: value }), { message: "Provide a Realtime Database HTTPS origin" });
  }
  for (const value of ["", "0", "65536", "-1", "1.5", "NaN"]) assert.throws(() => productionConfig({ ...base, PORT: value }));
});

test("relay configuration agrees with VM secret format and rejects partial or invalid settings", () => {
  assert.equal(relayConfig({ ...relay, CATCAM_FORCE_RELAY: "false" })?.force, false);
  for (const env of [
    { CATCAM_FORCE_RELAY: "true" }, { CATCAM_TURN_SECRET: relay.CATCAM_TURN_SECRET },
    { CATCAM_TURN_URLS: relay.CATCAM_TURN_URLS }, { ...relay, CATCAM_FORCE_RELAY: "yes" },
    ...["x".repeat(64), "ab".repeat(16), "AB".repeat(32), relay.CATCAM_TURN_SECRET + "\n"].map(CATCAM_TURN_SECRET => ({ ...relay, CATCAM_TURN_SECRET })),
    ...["turn:host:0", "turn:host:65536", "turn:host:3478,", "https://host:3478"].map(CATCAM_TURN_URLS => ({ ...relay, CATCAM_TURN_URLS })),
  ]) assert.throws(() => relayConfig(env));
});

test("TURN lifetime supports real-clock renewal tests and preserves the normal one-hour default", () => {
  const standard = relayConfig(relay)!;
  assert.equal(ice(standard, 1_000_123).expiresAtMs, 4_600_000);
  const short = relayConfig({ ...relay, CATCAM_TURN_TTL_SECONDS: "150" })!;
  const first = ice(short, 1_000_123);
  const next = ice(short, 1_031_123);
  assert.equal(first.expiresAtMs, 1_150_000);
  assert.equal(next.expiresAtMs, 1_181_000);
  assert.notEqual(first.iceServers[0]!.username, next.iceServers[0]!.username);
  for (const value of ["", "149", "3601", "150.5", "NaN"]) {
    assert.throws(() => relayConfig({ ...relay, CATCAM_TURN_TTL_SECONDS: value }));
  }
  assert.throws(() => relayConfig({ CATCAM_TURN_TTL_SECONDS: "150" }));
});
