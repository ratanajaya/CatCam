import assert from "node:assert/strict";
import { execFile } from "node:child_process";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { createServer } from "node:http";
import { isDeepStrictEqual, promisify } from "node:util";
import { setTimeout as sleep } from "node:timers/promises";
import { hostedFixture } from "./hosted-fixture.ts";
import { decodeMessage, type Command, type Scope, type Status } from "../src/messages.ts";
import { StationSession } from "../src/session.ts";
import { mediaPeer } from "./media.ts";
import { phoneProbeArgs } from "./phone-options.ts";

const exec = promisify(execFile);
const controls = process.argv.includes("--controls");
const roleFilter = controls ? process.env.CATCAM_ROLE ?? "both" : "both";
const scenario = controls ? process.env.CATCAM_SCENARIO ?? "all" : "monitor";
assert(["both", "station", "controller"].includes(roleFilter));
assert(["all", "monitor", "features", "call"].includes(scenario));
// The focused call test can run alongside signed apps and never uses their grants.
const callOnly = scenario === "call";
const extended = controls && scenario !== "monitor";
async function adb(...args: string[]) {
  try {
    return (await exec("adb", args, { windowsHide: true, timeout: controls || process.argv.includes("--relay") ? 360_000 : 60_000 })).stdout;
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
const relayTest = process.argv.includes("--relay");
assert(!relayTest || (hosted && process.argv.includes("--media")), "Relay checks require hosted media");
assert(!controls || (!hosted && process.argv.includes("--media")), "Controls use local media");
const media = process.argv.includes("--media") ? await mediaPeer(!hosted, relayTest, controls,
  callOnly && process.env.CATCAM_PORTRAIT === "true") : undefined;
const remote = hosted ? await hostedFixture(process.argv[hostedIndex + 1]!) : undefined;
const emulator = hosted ? undefined : await import("./emulators.ts");
const { port, post, close, disconnect, reconnect } = remote ?? await emulator!.setup(Date.now, media?.relay);
const device = remote?.device ?? emulator!.device;
const station = await device();
const controller = await device();
const beat = { action: "heartbeat", connectionId: randomUUID() };
let stationId: string;
let scope: Scope;
let responder: Promise<void> | undefined;
let pulse: ReturnType<typeof setInterval> | undefined;
let pulseWork = Promise.resolve();
function keepAlive(work: () => Promise<unknown>) {
  clearInterval(pulse);
  pulse = setInterval(() => { pulseWork = pulseWork.then(work).then(() => {}).catch(() => { clearInterval(pulse); }); }, 2500);
}
async function stopPulse() { clearInterval(pulse); await pulseWork; }
const status = () => post(controller.token, { action: "status", stationId });
const send = (message: object) => ({ action: "send", stationId: scope.stationId, message });

let uiRecording: Status["recording"];
let uiStarts = 0;
let uiHangups = 0;
async function respond(live = false, ui = false) {
  let session: StationSession | undefined;
  for (let attempt = 0; attempt < (ui ? 700 : 110); attempt++) {
    const feed = await post(station.token, beat);
    if (feed.sessionId && feed.sessionId !== scope.sessionId) {
      scope.sessionId = feed.sessionId;
      const recording = ui && uiRecording ? { recording: uiRecording } : {};
      session = new StationSession(scope, { ...recording, lens: recording.recording?.current?.lens ?? "FRONT",
        liveView: false, intercom: false });
      await post(station.token, send({ v: 1, type: "state", scope, snapshot: session.snapshot }));
    }
    if (session && feed.request) {
      const request = decodeMessage(JSON.parse(feed.request));
      assert(request.type === "request");
      const status = session.snapshot.status;
      if (ui && status.liveView) {
        const cmd = request.command;
        if (cmd.type === "intercom" || cmd.type === "deleteClip") {
          if (cmd.type === "deleteClip") await media!.deleteSample(cmd.recordingId, cmd.clipId);
          const reply = session.handle(request, true, feed.nowMs, () => ({
            ...status, intercom: cmd.type === "intercom" ? cmd.enabled : status.intercom,
          }));
          assert.equal(reply.type, "ack");
          await post(station.token, send(reply));
          if (callOnly && cmd.type === "intercom" && !cmd.enabled && ++uiHangups === 2) {
            keepAlive(() => post(station.token, beat));
            return;
          }
          continue;
        }
        if (cmd.type === "startRecording") {
          assert.equal(++uiStarts, 1);
          assert.equal(cmd.durationMs, 300000);
          uiRecording = { recordingId: randomUUID(), completed: [], deadlineMs: feed.nowMs + 300000,
            current: { clipId: randomUUID(), lens: "FRONT" } };
        } else {
          assert(uiRecording?.current);
          assert(cmd.type === "switchLens" || cmd.type === "stopRecording");
          assert.equal(cmd.recordingId, uiRecording.recordingId);
          const { current, ...rest } = uiRecording;
          const completed = [...rest.completed, current];
          if (cmd.type === "switchLens") {
            assert.equal(cmd.lens, "REAR");
            uiRecording = { ...rest, completed, current: { clipId: randomUUID(), lens: "REAR" } };
          } else {
            assert.equal(completed.length, 2);
            uiRecording = { ...rest, completed, reason: "MANUAL" };
          }
        }
        const next: Status = { ...status, lens: uiRecording.current?.lens ?? status.lens, recording: uiRecording };
        const reply = session.handle(request, true, feed.nowMs, () => next);
        assert.equal(reply.type, "ack");
        await post(station.token, send(reply));
        if (cmd.type === "stopRecording") {
          keepAlive(() => post(station.token, beat));
          return;
        }
        continue;
      }
      assert(request.command.type === (live ? "liveView" : "readStatus"));
      const reply = session.handle(request, true, feed.nowMs, () => ({ ...status, liveView: live }));
      const sdp = live ? await media!.negotiate(await ice(station.token), feed.offer) : undefined;
      await post(station.token, { ...send(reply), sdp });
      if (ui) continue;
      return;
    }
    await sleep(250);
  }
  throw new Error("No status command");
}

let renewalAt = Infinity;
let previousIce: { username: string, expiry: number } | undefined;
async function ice(token: string) {
  const value = await post(token, { action: "ice", stationId: scope.stationId, sessionId: scope.sessionId });
  if (relayTest) {
    assert.equal(value.iceTransportPolicy, "relay");
    assert(value.expiresAtMs - value.nowMs > 140_000 && value.expiresAtMs - value.nowMs <= 150_000);
    const username = value.iceServers[0].username;
    if (previousIce) {
      assert.notEqual(username, previousIce.username, "Fresh credentials required");
      assert(value.expiresAtMs >= previousIce.expiry, "Credential expiry cannot go backwards");
    }
    console.log({ credentialLifetimeMs: value.expiresAtMs - value.nowMs,
      renewed: previousIce !== undefined, expiryAdvanceMs: previousIce ? value.expiresAtMs - previousIce.expiry : 0 });
    previousIce = { username, expiry: value.expiresAtMs };
    renewalAt = performance.now() + value.expiresAtMs - value.nowMs - 120_000;
  }
  return value;
}
let previousRecording: unknown;

async function liveCommand(command: Command, duplicate = false) {
  const feed = await status();
  const snapshot = decodeMessage(JSON.parse(feed.response));
  assert((snapshot.type === "ack" || snapshot.type === "state") && snapshot.snapshot.status.liveView);
  await post(controller.token, { action: "watch", stationId, sessionId: scope.sessionId });
  const body = send({ type: "request", v: 1, scope, requestId: randomUUID(),
    baseRevision: snapshot.snapshot.revision, issuedAtMs: feed.nowMs, expiresAtMs: feed.nowMs + 14000, command });
  await post(controller.token, body);
  if (duplicate) await post(controller.token, body);
}

const watch = () => post(controller.token, { action: "watch", stationId, sessionId: scope.sessionId });

async function handle(path: string, input: Record<string, string | boolean>) {
  switch (path) {
    case "/caller": {
      const stats = await media!.inbound();
      if (!stats.frames || !stats.samples || !(stats.energy > 0)) return { ready: false };
      console.log({ callerFrames: stats.frames, callerSamples: stats.samples, callerAudio: stats.energy > 0 });
      return { ready: true };
    }
    case "/call":
      await liveCommand({ type: "intercom", enabled: !!input.enabled });
      break;
    case "/calling": {
      const ack = decodeMessage(JSON.parse((await status()).response));
      assert(ack.type === "ack" && ack.snapshot.status.intercom === input.enabled);
      assert.deepEqual(ack.snapshot.status.recording, previousRecording);
      await media!.mute(!input.enabled);
      if (callOnly && input.enabled) await media!.measureTone("playing");
      break;
    }
    case "/mute":
      if (callOnly) await watch();
      await media!.mute(!!input.muted);
      if (callOnly) await media!.measureTone(input.muted ? "muted" : "resumed");
      break;
    case "/health": {
      await watch();
      const report = await media!.health();
      if (!report || report.camera?.lens !== input.lens) return { ready: false };
      assert(report.battery >= 0 && report.battery <= 100 && report.thermal >= 0 && report.freeBytes > 0);
      assert(Math.abs(report.lastContact - Date.now()) < 10000);
      assert(!/uid|password|token|@|https:|stationId|controllerId/i.test(JSON.stringify(report.events)));
      assert.equal(report.camera.flash, input.lens === "REAR");
      if (input.lens === "FRONT") assert.equal((await media!.clips.list()).length, 0);
      console.log({ camera: report.camera, thermal: report.thermal, network: report.network, events: report.events.length });
      return { ready: true };
    }
    case "/adjust":
      await watch();
      await media!.adjust({ setting: input.setting, lens: input.lens, value: Number(input.value) });
      break;
    case "/adjusted": {
      const report = await media!.reply();
      if (!report) return { ready: false };
      assert.equal(report.accepted, input.allowed, String(input.setting));
      const key = String(input.setting);
      const actual = ({ ZOOM: report.camera.zoom, EXPOSURE: report.camera.exposure, TORCH: +report.camera.torch,
        INFINITY: +report.camera.infinity, MIC: +report.microphone, SPEAKER: report.speaker,
        BRIGHTNESS: report.brightness, DIM_IDLE: +report.dimIdle } as Record<string, number>)[key];
      if (input.allowed) assert.equal(actual, Number(input.value), key);
      return { ready: true };
    }
    case "/files": {
      await watch();
      const recording = (previousRecording as Status["recording"])!;
      await media!.clips.begin(recording.recordingId);
      break;
    }
    case "/download":
      await watch();
      return { ready: await media!.clips.read(!!input.resume) };
    case "/delete":
      await liveCommand({ type: "deleteClip", ...media!.clips.target() }, true);
      break;
    case "/deleted":
      await media!.clips.deleted();
      await media!.progress();
      break;
    case "/lowStorage":
      assert(controls && uiRecording?.reason === "MANUAL");
      await media!.lowStorage();
      break;
    case "/deadline":
      assert(controls && uiRecording?.deadlineMs);
      return { deadlineMs: uiRecording.deadlineMs };
    case "/interrupt": {
      assert(controls && uiRecording?.current?.lens === "REAR" && uiRecording.deadlineMs);
      await post(station.token, { action: "hangup", stationId: scope.stationId, sessionId: scope.sessionId });
      await media!.drop();
      break;
    }
    case "/identity":
      assert(remote, "Hosted identity tracking only");
      remote.track(String(input.uid));
      break;
    case "/drop":
      assert(relayTest && media);
      await media.drop(); // Drop transport without sending a signaling hang-up.
      if (stationId === scope.stationId) keepAlive(() => post(controller.token,
        { action: "watch", stationId, sessionId: scope.sessionId }));
      break;
    case "/renewal":
      assert(relayTest);
      await post(controller.token, { action: "watch", stationId, sessionId: scope.sessionId });
      if (performance.now() >= renewalAt) await media!.progress();
      return { due: performance.now() >= renewalAt };
    case "/offline":
      await responder;
      await stopPulse();
      await disconnect();
      break;
    case "/online":
      await reconnect();
      break;
    case "/challenge":
      return post(station.token, { action: "issueCode" });
    case "/confirm": {
      if (remote) remote.track(String(input.controllerId));
      const candidate = await post(station.token, { action: "inspect" });
      assert(candidate.controllerId === input.controllerId && !candidate.code);
      await post(station.token, beat);
      if (relayTest) keepAlive(() => post(station.token, beat));
      scope = { stationId: station.uid, controllerId: candidate.controllerId, sessionId: "" };
      responder = respond();
      responder.catch(() => {}); // Awaited by /revoke.
      break;
    }
    case "/revoke":
      await responder;
      if (callOnly) assert(uiHangups === 2 && uiStarts === 0);
      else if (controls) assert(uiStarts === 1 && uiRecording?.reason === "MANUAL");
      await stopPulse();
      await post(station.token, { action: "revoke", controllerId: scope.controllerId });
      break;
    case "/claim":
      stationId = String(input.stationId);
      remote?.track(stationId);
      return post(controller.token, { action: "pair", code: input.code });
    case "/open": {
      await stopPulse();
      const online = await status();
      assert(online.online);
      const { sessionId } = await post(controller.token, { action: "open", stationId, connectionId: online.connectionId });
      scope = { stationId, controllerId: controller.uid, sessionId };
      break;
    }
    case "/sender":
      await responder;
      if (media?.relay) media.relay.force = input.relay === true;
      responder = respond(true, controls && input.ui === true);
      responder.catch(error => console.error("Sender failed", error.name, typeof error.actual === "number" ? error.actual : ""));
      break;
    case "/live": {
      if (media?.relay) media.relay.force = input.relay === true;
      const state = decodeMessage(JSON.parse((await status()).response));
      assert(state.type === "state" && !state.snapshot.status.liveView);
      const recording = state.snapshot.status.recording;
      if (controls && !previousRecording) assert(!recording);
      else assert(recording?.current && recording.deadlineMs);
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
      await media!.sample(feed.answer, relayTest || controls);
      if (controls) break;
      if (media?.relay?.force) {
        await post(controller.token, { action: "hangup", stationId, sessionId: scope.sessionId });
      }
      break;
    }
    case "/quality":
      await media!.quality(String(input.name));
      break;
    case "/qualityReply":
      await post(controller.token, { action: "watch", stationId, sessionId: scope.sessionId });
      return { confirmed: await media!.confirmed(String(input.name), Number(input.height)) };
    case "/timer":
      await liveCommand({ type: "startRecording", durationMs: 3000 });
      break;
    case "/expired": {
      const state = decodeMessage(JSON.parse((await status()).response));
      assert(state.type === "state" && state.snapshot.revision === 3 && state.snapshot.status.liveView);
      const timed = state.snapshot.status.recording;
      assert(timed?.reason === "EXPIRED" && timed.completed.length === 1);
      break;
    }
    case "/start":
      await liveCommand({ type: "startRecording", durationMs: 300000 }, true);
      break;
    case "/started": {
      const ack = decodeMessage(JSON.parse((await status()).response));
      assert(ack.type === "ack" && ack.snapshot.revision === 4);
      const first = ack.snapshot.status.recording;
      assert(first?.current?.lens === "FRONT" && !first.completed.length && first.deadlineMs);
      previousRecording = first;
      break;
    }
    case "/switch": {
      const feed = await status();
      const ack = decodeMessage(JSON.parse(feed.response));
      assert(ack.type === "ack");
      const recording = ack.snapshot.status.recording;
      assert(recording?.current);
      await liveCommand({ type: "switchLens", lens: "REAR", recordingId: recording.recordingId });
      break;
    }
    case "/switched": {
      const feed = await status();
      const ack = decodeMessage(JSON.parse(feed.response));
      assert(ack.type === "ack" && ack.snapshot.status.lens === input.lens);
      const next = ack.snapshot.status.recording;
      assert(next?.current && next.completed.length === 1);
      assert.deepEqual({ ...next, current: next.completed[0], completed: [] }, previousRecording);
      previousRecording = next;
      await media!.checkSafety();
      await sleep(1800);
      await media!.progress();
      break;
    }
    case "/stop": {
      const ack = decodeMessage(JSON.parse((await status()).response));
      assert(ack.type === "ack" && ack.snapshot.status.recording?.current);
      assert.deepEqual(ack.snapshot.status.recording, previousRecording);
      await liveCommand({ type: "stopRecording", recordingId: ack.snapshot.status.recording.recordingId });
      break;
    }
    case "/stopped": {
      const ack = decodeMessage(JSON.parse((await status()).response));
      assert(ack.type === "ack" && ack.snapshot.status.liveView);
      const stopped = ack.snapshot.status.recording;
      assert(stopped?.reason === "MANUAL" && stopped.completed.length === 2);
      const { reason, completed, ...rest } = stopped;
      assert.deepEqual({ ...rest, current: completed[1], completed: [completed[0]] }, previousRecording);
      await sleep(700);
      await media!.progress();
      if (!extended) await post(controller.token, { action: "hangup", stationId, sessionId: scope.sessionId });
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
      await post(controller.token, { action: "open", stationId, connectionId: randomUUID() }, 403);
      await post(controller.token, { action: "ice", stationId, sessionId: scope.sessionId }, 403);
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
    const location = error instanceof Error ? error.stack?.match(/\b(?:media|phone)\.ts:\d+:\d+/)?.[0] : undefined;
    console.error("PC fixture failed", req.url, error instanceof Error ? error.name : "unknown", location ?? "");
    res.writeHead(500).end();
  }
});
const forwards: string[] = [];
async function reverse(hostPort: number) {
  assert(Number.isInteger(hostPort) && hostPort > 0 && hostPort <= 65535, "ADB reverse requires a listening port");
  const port = String(hostPort);
  await phone("reverse", "--no-rebind", "tcp:" + port, "tcp:" + port);
  forwards.push(port);
  return port;
}

try {
  fixture.listen(0, "127.0.0.1");
  await once(fixture, "listening");
  const address = fixture.address();
  assert(address && typeof address !== "string");
  const args = await phoneProbeArgs({ hosted, relayTest, media: !!media,
    fixturePort: address.port, apiPort: port, mediaPort: media?.port }, reverse);
  if (controls) args.push("-e", "controls", "true", "-e", "scenario", scenario);
  const suffix = callOnly ? ".displayprobe" : "";
  await phone("shell", "am", "force-stop", "com.catcam.station" + suffix);
  await phone("shell", "am", "force-stop", "com.catcam.controller" + suffix);
  const failures: string[] = [];
  for (const role of controls ? ["station", "controller"] : ["controller", "station"]) {
    if (roleFilter !== "both" && roleFilter !== role) continue;
    const pkg = "com.catcam." + role + suffix;
    try {
      const runner = role === "station" ? "com.catcam.station.StationPairProbe" : "com.catcam.shared.PairProbe";
      const result = await phone("shell", "am", "instrument", "-w", ...args, pkg + "/" + runner);
      if (!result.includes("PairProbe passed")) {
        throw new Error(result.match(/PairProbe failed[^\r\n]+/)?.[0] ?? "Instrumentation failed");
      }
      console.log(role + (callOnly ? " isolated call passed" :
        hosted ? " hosted pairing, status, disconnect and revocation passed" : " pairing, status, endpoint outage and revocation passed"));
      if (media) console.log(result.match(/PairProbe passed[^\r\n]*/)?.[0]);
    } catch (error) {
      if (!controls) throw error;
      const failure = role + " " + (error instanceof Error ? error.message : "failed");
      failures.push(failure);
      console.error(failure);
      await stopPulse();
      await media?.drop();
      await reconnect().catch(() => {});
    } finally {
      await phone("shell", "am", "force-stop", pkg);
    }
  }
  assert.equal(failures.length, 0, failures.join(" / "));
} finally {
  await stopPulse();
  fixture.close();
  fixture.closeAllConnections();
  for (const port of forwards) {
    const mappings = await phone("reverse", "--list");
    if (mappings.includes("tcp:" + port + " tcp:" + port)) {
      await phone("reverse", "--remove", "tcp:" + port);
    }
  }
  await close();
  await media?.close();
}
