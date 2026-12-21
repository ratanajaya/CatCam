import assert from "node:assert/strict";
import { test } from "node:test";
import { mkdtempSync, writeFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { hostedFixture } from "./hosted-fixture.ts";

test("hosted fixtures reject emulator environments before reading configuration", async () => {
  const key = "FIREBASE_AUTH_EMULATOR_HOST";
  const before = process.env[key];
  try {
    process.env[key] = "";
    await assert.rejects(hostedFixture("missing-config.json"), /must not inherit emulator/);
  } finally {
    if (before === undefined) delete process.env[key]; else process.env[key] = before;
  }
});

test("hosted fixtures refuse unsafe endpoints and unresolved cleanup without contacting cloud", async () => {
  const directory = mkdtempSync(join(tmpdir(), "catcam-fixture-"));
  const path = join(directory, "client.json");
  const config = { projectId: "catcam-example", endpoint: "https://catcam-example.run.app",
    databaseUrl: "https://catcam-example.firebaseio.com", apiKey: "test-client" };
  try {
    writeFileSync(path, JSON.stringify({ ...config, endpoint: "http://127.0.0.1:8080" }));
    await assert.rejects(hostedFixture(path), /Hosted origin/);
    writeFileSync(path, JSON.stringify(config));
    writeFileSync(join(directory, "hosted-phone-identities.json"), JSON.stringify({ uids: ["unfinished-test"] }));
    await assert.rejects(hostedFixture(path), /previous fixture/);
  } finally { rmSync(directory, { recursive: true, force: true }); }
});
