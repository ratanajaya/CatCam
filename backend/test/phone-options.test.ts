import assert from "node:assert/strict";
import { test } from "node:test";
import { phoneProbeArgs } from "./phone-options.ts";

for (const relayTest of [false, true]) {
  test(`hosted ${relayTest ? "relay" : "direct"} reverses only the private fixture, never API port zero or Auth emulator`, async () => {
    const ports: number[] = [];
    const args = await phoneProbeArgs({ hosted: true, relayTest, media: true, fixturePort: 42001, apiPort: 0 }, async port => {
      assert(port > 0);
      ports.push(port);
      return String(port);
    });
    assert.deepEqual(ports, [42001]);
    assert.deepEqual(args, ["-e", "fixture", "42001", "-e", "hosted", "true",
      ...(relayTest ? ["-e", "relay", "true"] : []), "-e", "media", "true"]);
  });
}

test("local media retains fixture, API, Auth and local relay forwarding", async () => {
  const ports: number[] = [];
  const args = await phoneProbeArgs({ hosted: false, relayTest: false, media: true,
    fixturePort: 42001, apiPort: 42002, mediaPort: 42003 }, async port => {
    ports.push(port);
    return String(port);
  });
  assert.deepEqual(ports, [42001, 42002, 9099, 42003]);
  assert.deepEqual(args, ["-e", "fixture", "42001", "-e", "api", "42002", "-e", "auth", "9099", "-e", "media", "true"]);
});
