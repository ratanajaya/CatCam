import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { decodeMessage, type Message, type Scope } from "../src/messages.ts";
import { ControllerSession, serverTimeMs, StationSession } from "../src/session.ts";

type Step = { message: string, accepted: boolean, ready: boolean, snapshot: string | null };
type Examples = {
  messages: Record<string, unknown>;
  invalid: unknown[];
  clocks: { serverMs: number, sampledAtMs: number, elapsedMs: number, expected: number | null }[];
  deliveries: { request: string, atMs: number | null, result: string, execute?: boolean, revoked?: boolean }[];
  controller: Step[];
  reconnect: Step[];
};
const examples: Examples = JSON.parse(readFileSync("../contracts/fixtures/v1.json", "utf8"));

function message(name: string): Message {
  return decodeMessage(examples.messages[name]);
}

function snapshot(name: string) {
  const value = message(name);
  assert("snapshot" in value);
  return value.snapshot;
}

function request(name: string) {
  const value = message(name);
  assert.equal(value.type, "request");
  return value;
}

const start = request("start");
const stop = request("stop");
const unexpected = (): never => { throw new Error("unexpected effect"); };

test("wire format", () => {
  for (const [name, value] of Object.entries(examples.messages)) assert.deepEqual(message(name), value);
  for (const value of examples.invalid) assert.throws(() => decodeMessage(value), JSON.stringify(value));
});

test("trusted clock", () => {
  for (const { serverMs, sampledAtMs, elapsedMs, expected } of examples.clocks) {
    assert.equal(serverTimeMs(serverMs, sampledAtMs, elapsedMs), expected);
  }
});

test("delivery order and replay", () => {
  const station = new StationSession(start.scope, snapshot("initial").status);
  for (const row of examples.deliveries) {
    const input = request(row.request);
    const before = station.snapshot;
    let calls = 0;
    const reply = station.handle(input, !row.revoked, row.atMs, command => {
      calls++;
      assert.deepEqual(command, input.command);
      return snapshot(row.result).status;
    });
    assert.equal(calls, row.execute ? 1 : 0, row.request);
    const expected = examples.messages[row.result] ?? {
      v: 1, type: "error", scope: input.scope, requestId: input.requestId, code: row.result,
    };
    assert.deepEqual(reply, expected, row.request);
    assert.deepEqual(station.snapshot, row.execute ? snapshot(row.result) : before);
  }
});

test("reconnect and stop once", () => {
  const station = new StationSession(stop.scope, snapshot("resumed").status);
  assert.partialDeepStrictEqual(station.handle(start, true, 100000, unexpected), { code: "DENIED" });
  assert.deepEqual(station.handle(stop, true, 100000, () => snapshot("stopped").status), message("stopped"));
  assert.deepEqual(station.handle(stop, true, 100001, unexpected), message("stopped"));
});

test("timer invalidates pending stop", () => {
  const station = new StationSession(stop.scope, snapshot("resumed").status);
  assert.deepEqual(station.publish(snapshot("timedOut").status), message("timedOut"));
  assert.partialDeepStrictEqual(station.handle(request("timedStop"), true, 400000, unexpected), { code: "STALE" });
});

test("uncertain effect retires session", () => {
  const station = new StationSession(start.scope, snapshot("initial").status);
  assert.partialDeepStrictEqual(station.handle(start, true, 100000, unexpected), { code: "FAILED" });
  assert.partialDeepStrictEqual(station.handle(start, true, 100001, unexpected), { code: "DENIED" });
});

function runSteps(scope: Scope, steps: Step[]) {
  const controller = new ControllerSession(scope);
  for (const step of steps) {
    const input = message(step.message);
    const accepted = input.type === "request" ? controller.begin(input) : controller.receive(input);
    assert.equal(accepted, step.accepted, step.message);
    assert.equal(controller.ready, step.ready, step.message);
    assert.deepEqual(controller.snapshot, step.snapshot ? snapshot(step.snapshot) : undefined);
  }
  return controller;
}

test("reconcile before sending and ignore late replies", () => {
  const old = runSteps(start.scope, examples.controller);
  old.close();
  assert.equal(old.receive(message("initial")), false);
  assert.equal(old.ready, false);
  runSteps(stop.scope, examples.reconnect);
});

test("expiry requires fresh state", () => {
  const controller = new ControllerSession(start.scope);
  assert(controller.receive(message("initial")));
  assert(controller.begin(start));
  assert(controller.receive(message("expired")));
  assert(!controller.receive(message("started")));
  assert(!controller.ready);
});
