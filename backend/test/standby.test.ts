import assert from "node:assert/strict";
import { test } from "node:test";
import { checkStandby } from "./standby.ts";

const scope = { stationId: "station", controllerId: "controller", sessionId: "session" };
const idle = { lens: "FRONT", liveView: false, intercom: false };

test("no delayed call to an offline or already watched Station", async () => {
  for (const state of [{ online: false }, { online: true, watchingMs: 100, nowMs: 200 }]) {
    await assert.rejects(checkStandby("station", async () => state, {
      offer: async () => assert.fail(), sample: async () => assert.fail(),
    }), /offline|active/);
  }
});

test("fresh request, matched acknowledgment and hangup even on decode failure", async () => {
  const actions: string[] = [];
  let requestId: string | undefined;
  await assert.rejects(checkStandby("station", async (op: any) => {
    actions.push(op.action);
    if (op.action === "open") return scope;
    if (op.action === "send") {
      assert.equal(op.message.command.type, "liveView");
      requestId = op.message.requestId;
    }
    const message = requestId ? { v: 1, type: "ack", scope, requestId, snapshot: {
      revision: 1, status: { ...idle, liveView: true },
    } } : { v: 1, type: "state", scope, snapshot: { revision: 0, status: idle } };
    return { ...scope, online: true, nowMs: 100, response: JSON.stringify(message), answer: "answer" };
  }, {
    offer: async () => "offer",
    sample: async sdp => { assert.equal(sdp, "answer"); throw Error("Decode failed"); },
  }), /Decode failed/);
  assert.deepEqual(actions, ["status", "open", "ice", "status", "send", "status", "watch", "hangup"]);
});

test("maintenance uses the acknowledged revision and refuses another session's reply", async () => {
  let latest: any;
  let ended = false;
  await assert.rejects(checkStandby("station", async (op: any) => {
    if (op.action === "open") return scope;
    if (op.action === "hangup") ended = true;
    if (op.action === "send") {
      latest = op.message;
      assert.equal(latest.baseRevision, latest.command.type === "liveView" ? 0 : 1);
    }
    const message = latest ? {
      v: 1, type: "ack", requestId: latest.requestId,
      scope: latest.command.type === "liveView" ? scope : { ...scope, sessionId: "other" },
      snapshot: { revision: 1, status: { ...idle, liveView: true } },
    } : { v: 1, type: "state", scope, snapshot: { revision: 0, status: idle } };
    return { ...scope, online: true, nowMs: 100, response: JSON.stringify(message), answer: "answer" };
  }, {
    offer: async () => "offer", sample: async () => {},
    async maintain(snapshot, send) {
      assert.equal(snapshot.revision, 1);
      await send({ type: "readStatus" });
    },
  }), /Wrong scope/);
  assert(ended);
});
