import { randomUUID } from "node:crypto";
import assert from "node:assert/strict";
import { setTimeout as sleep } from "node:timers/promises";
import { readFileSync } from "node:fs";
import { initializeApp, deleteApp } from "firebase-admin/app";
import { authorize } from "../install.ts";
import { hostedFixture } from "./hosted-fixture.ts";
import { mediaPeer } from "./media.ts";
import { receiveStandby } from "./standby-cli.ts";

const hosted = process.argv[2] === "--run-hosted" && process.argv[3]
  ? await hostedFixture(process.argv[3]) : undefined;
const local = hosted ? undefined : await import("./emulators.ts");
const service = hosted ?? await local!.setup();
const device = hosted?.device ?? local!.device;
const source = await mediaPeer(false);
try {
  const station = await device();
  const controller = await device();
  const post = (body: object) => service.post(station.token, body);
  const stationId = station.uid;
  if ("app" in service) {
    await authorize(service.app, stationId, controller.uid);
  } else {
    const config = JSON.parse(readFileSync(process.argv[3]!, "utf8"));
    const app = initializeApp({ projectId: config.projectId, databaseURL: config.databaseUrl });
    try { await authorize(app, stationId, controller.uid); }
    finally { await deleteApp(app); }
  }
  assert((await post({ action: "inspect" })).controllerId === controller.uid);
  const beat = { action: "heartbeat", connectionId: randomUUID() };
  await post(beat);
  const status = { liveView: false, intercom: false, lens: "FRONT" };
  let ended = false;
  async function answer() {
    let initialized = false;
    while (!ended) {
      const feed = await post(beat);
      if (feed.sessionId) {
        const scope = { stationId, controllerId: controller.uid, sessionId: feed.sessionId };
        if (!initialized) {
          await post({ action: "send", stationId, message: { v: 1, scope, type: "state", snapshot: { revision: 0, status } } });
          initialized = true;
        } else if (feed.request) {
          const request = JSON.parse(feed.request);
          assert(request.command.type === "liveView" && request.command.enabled);
          const settings = await post({ action: "ice", stationId, sessionId: feed.sessionId });
          const sdp = await source.negotiate(settings, feed.offer);
          await post({ action: "send", stationId, sdp, message: { v: 1, scope, type: "ack",
            requestId: request.requestId, snapshot: { revision: 1, status: { ...status, liveView: true } } } });
          return;
        }
      }
      await sleep(150);
    }
  }
  try {
    await Promise.all([answer(), receiveStandby(stationId, body => service.post(controller.token, body))]);
    assert(!(await post(beat)).sessionId, "Standby client must hang up");
    assert((await post({ action: "inspect" })).controllerId === controller.uid, "Hangup must retain the pairing");
    await post({ action: "revoke", controllerId: controller.uid });
    await service.post(controller.token, { action: "status", stationId }, 403);
  } finally { ended = true; }
} finally {
  await service.close();
  await source.close();
}
