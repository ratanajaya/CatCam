import assert from "node:assert/strict";
import { execFile } from "node:child_process";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { createServer } from "node:http";
import { isDeepStrictEqual, promisify } from "node:util";
import { setTimeout as sleep } from "node:timers/promises";
import { hostedFixture } from "./hosted-fixture.ts";
import { decodeMessage, type Scope } from "../src/messages.ts";
import { StationSession } from "../src/session.ts";
import { mediaPeer } from "./media.ts";

const exec = promisify(execFile);
async function adb(...args: string[]) {
  try {
    return (await exec("adb", args, { windowsHide: true, timeout: 60_000 })).stdout;
  } catch {
    throw new Error("ADB failed. Check the authorized Realme connection and platform-tools.");
  }
}
const matches = [...(await adb("devices", "-l")).matchAll(/^(\S+)\s+device\s+.*model:RMX3760\b/gm)];
assert.equal(matches.length, 1, "Connect one Realme C53");
const phone = (...args: string[]) => adb("-s", matches[0]![1]!, ...args);
assert.equal((await phone("shell", "getprop", "ro.product.model")).trim(), "RMX3760");

const hostedIndex = process.argv.indexOf("--hosted");
const hosted = hostedIndex >= 0;
const media = process.argv.includes("--media") ? await mediaPeer(!hosted) : undefined;
const remote = hosted ? await hostedFixture(process.argv[hostedIndex + 1]!) : undefined;
const emulator = hosted ? undefined : await import("./emulators.ts");
const { port, owner, post, close, disconnect, reconnect } = remote ?? await emulator!.setup(Date.now, media?.relay);
const device = remote?.device ?? emulator!.device;
const account = await owner();
const station = await device();
const controller = await device();
const beat = { action: "heartbeat", connectionId: randomUUID() };
let stationId: string;
let scope: Scope;
let responder: Promise<void> | undefined;
const status = () => post(controller.token, { action: "status", stationId });
const send = (message: object) => ({ action: "send", stationId: scope.stationId, message });

async function respond(live = false) {
  let session: StationSession | undefined;
  for (let attempt = 0; attempt < 110; attempt++) {
    const feed = await post(station.token, beat);
    if (feed.sessionId && !session && feed.sessionId !== scope.sessionId) {
      scope.sessionId = feed.sessionId;
      session = new StationSession(scope, { lens: "FRONT", liveView: false, intercom: false });
      await post(station.token, send({ v: 1, type: "state", scope, snapshot: session.snapshot }));
    }
    if (session && feed.request) {
      const request = decodeMessage(JSON.parse(feed.request));
      assert(request.type === "request" && request.command.type === (live ? "liveView" : "readStatus"));
      const status = session.snapshot.status;
      const reply = session.handle(request, true, feed.nowMs, () => ({ ...status, liveView: live }));
      const sdp = live ? await media!.negotiate(await ice(station.token), feed.offer) : undefined;
      await post(station.token, { ...send(reply), sdp });
      return;
    }
    await sleep(250);
  }
  throw new Error("No status command");
}

const ice = (token: string) => post(token, { action: "ice", stationId: scope.stationId, sessionId: scope.sessionId });
let previousRecording: unknown;

async function handle(path: string, input: Record<string, string | boolean>) {
  switch (path) {
    case "/identity":
      assert(remote, "Hosted identity tracking only");
      remote.track(String(input.uid));
      break;
    case "/offline":
      await responder;
      await disconnect();
      break;
    case "/online":
      await reconnect();
      break;
    case "/challenge": {
      const qr = await post(station.token, { action: "challenge" });
      return { ...qr, email: account.email, password: account.password };
    }
    case "/confirm": {
      if (remote) remote.track(String(input.controllerId));
      const candidate = await post(station.token, { action: "inspect" });
      assert(candidate.controllerId === input.controllerId && candidate.email === account.email);
      await post(station.token, { action: "decide", pendingId: candidate.pendingId, approve: true });
      await post(station.token, beat);
      scope = { stationId: station.uid, controllerId: candidate.controllerId, sessionId: "" };
      responder = respond();
      responder.catch(() => {}); // Awaited by /revoke.
      break;
    }
    case "/revoke":
      await responder;
      await post(station.token, { action: "revoke", controllerId: scope.controllerId });
      break;
    case "/claim":
      stationId = String(input.stationId);
      remote?.track(stationId);
      return post(controller.token, { action: "claim", stationId, challenge: input.challenge }, 200, account.token);
    case "/open": {
      const online = await status();
      assert(online.online);
      const { sessionId } = await post(controller.token, { action: "open", stationId, connectionId: online.connectionId });
      scope = { stationId, controllerId: controller.uid, sessionId };
      break;
    }
    case "/sender":
      await responder;
      if (media?.relay) media.relay.force = input.relay === true;
      responder = respond(true);
      responder.catch(error => console.error("Sender failed", error.name, typeof error.actual === "number" ? error.actual : ""));
      break;
    case "/live": {
      if (media?.relay) media.relay.force = input.relay === true;
      const state = decodeMessage(JSON.parse((await status()).response));
      assert(state.type === "state" && !state.snapshot.status.liveView);
      const recording = state.snapshot.status.recording;
      assert(recording?.current && recording.deadlineMs);
      if (previousRecording) assert(isDeepStrictEqual(previousRecording, recording));
      previousRecording = recording;
      const sdp = await media!.negotiate(await ice(controller.token));
      const feed = await status();
      await post(controller.token, { ...send({ type: "request", v: 1, scope, requestId: randomUUID(),
        baseRevision: 0, issuedAtMs: feed.nowMs, expiresAtMs: feed.nowMs + 14000,
        command: { type: "liveView", enabled: true } }), sdp });
      break;
    }
    case "/sample": {
      const feed = await status();
      const ack = decodeMessage(JSON.parse(feed.response));
      assert(ack.type === "ack" && ack.snapshot.status.liveView && feed.answer);
      await media!.sample(feed.answer);
      if (media?.relay?.force) {
        await post(controller.token, { action: "hangup", stationId, sessionId: scope.sessionId });
      }
      break;
    }
    case "/request": {
      const feed = await status();
      const state = decodeMessage(JSON.parse(feed.response));
      assert(state.type === "state" && !state.snapshot.status.liveView && !state.snapshot.status.intercom);
      await post(controller.token, send({ type: "request", v: 1, scope, requestId: "check",
        baseRevision: 0, issuedAtMs: feed.nowMs, expiresAtMs: feed.nowMs + 10000, command: { type: "readStatus" } }));
      break;
    }
    case "/ack": {
      const feed = await status();
      const ack = decodeMessage(JSON.parse(feed.response));
      assert(ack.type === "ack" && ack.requestId === "check" && !ack.snapshot.status.liveView);
      await post(controller.token, { ...send({ type: "request", v: 1, scope, requestId: "queued",
        baseRevision: 1, issuedAtMs: feed.nowMs, expiresAtMs: feed.nowMs + 10000,
        command: { type: "liveView", enabled: true } }),
        sdp: "v=0\r\na=fingerprint:sha-256 test\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\n" });
      break;
    }
    case "/reconnect": {
      const feed = await status();
      assert(feed.online && !feed.request && !feed.sessionId);
      break;
    }
    case "/revoked":
      await post(controller.token, { action: "status", stationId }, 403);
      break;
    default: throw new Error("Unknown fixture step");
  }
  return {};
}

const fixture = createServer(async (req, res) => {
  try {
    let body = "";
    for await (const chunk of req) body += chunk;
    res.end(JSON.stringify(await handle(req.url!, JSON.parse(body))));
  } catch (error) {
    console.error("PC fixture failed", req.url, error instanceof Error ? error.name : "unknown");
    res.writeHead(500).end();
  }
});
const forwards: string[] = [];
async function reverse(hostPort: number) {
  const port = String(hostPort);
  await phone("reverse", "--no-rebind", "tcp:" + port, "tcp:" + hostPort);
  forwards.push(port);
  return port;
}

try {
  fixture.listen(0, "127.0.0.1");
  await once(fixture, "listening");
  const address = fixture.address();
  assert(address && typeof address !== "string");
  const args = ["-e", "fixture", await reverse(address.port)];
  if (hosted) args.push("-e", "hosted", "true");
  else args.push("-e", "api", await reverse(port), "-e", "auth", await reverse(9099));
  if (media) {
    if (media.port) await reverse(media.port);
    args.push("-e", "media", "true");
  }
  await phone("shell", "am", "force-stop", "com.catcam.station");
  for (const role of ["controller", "station"]) {
    const pkg = "com.catcam." + role;
    try {
      const runner = role === "station" ? ".StationPairProbe" : "com.catcam.shared.PairProbe";
      const result = await phone("shell", "am", "instrument", "-w", ...args, pkg + "/" + runner);
      if (!result.includes("PairProbe passed")) {
        throw new Error(result.match(/PairProbe failed[^\r\n]+/)?.[0] ?? "Instrumentation failed");
      }
      console.log(role + (hosted ? " hosted pairing, status, disconnect and revocation passed" : " pairing, status, endpoint outage and revocation passed"));
      if (media) console.log(result.match(/PairProbe passed[ a-z=]*/)?.[0]);
    } finally {
      await phone("shell", "am", "force-stop", pkg);
    }
  }
} finally {
  fixture.close();
  fixture.closeAllConnections();
  await media?.close();
  await close();
  for (const port of forwards) {
    const mappings = await phone("reverse", "--list");
    if (mappings.includes("tcp:" + port + " tcp:" + port)) {
      await phone("reverse", "--remove", "tcp:" + port);
    }
  }
}
