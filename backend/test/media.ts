import { fileChecks, sampleClip } from "./clips.ts";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { once } from "node:events";
import { setTimeout as sleep } from "node:timers/promises";
import { createInterface } from "node:readline";
import type { Relay } from "../src/ice.ts";

export async function mediaPeer(localRelay = true, hostedRelay = false, controls = false, portrait = false) {
  const tools = "../../tools/webrtc-peer/";
  const { headless } = await import(tools + "chrome.mjs");
  const { answer, checkProgress } = await import(tools + "receiver.mjs");
  let relayProcess: ReturnType<typeof spawn> | undefined;
  let port: number | undefined;
  let relay: Relay | undefined;
  if (localRelay) {
    relayProcess = spawn("../build/turn-peer.exe", [], { windowsHide: true, stdio: ["pipe", "pipe", "ignore"] });
    const secret = randomBytes(32).toString("hex");
    const lines = createInterface({ input: relayProcess.stdout! });
    relayProcess.stdin!.write(secret + "\n");
    const [value] = await once(lines, "line", { signal: AbortSignal.timeout(5000) });
    assert(/^\d+$/.test(value));
    port = Number(value);
    relay = { secret, urls: ["turn:127.0.0.1:" + port + "?transport=tcp"], force: false };
  }
  const chrome = await headless();
  const clips = fileChecks(chrome);
  const fixture = controls ? sampleClip() : null;
  let start = 0;
  let lastStats: unknown;
  async function negotiate(settings: object, offer?: string): Promise<string> {
    await chrome.evaluate("window.endCall?.()");
    start = performance.now();
    const args = JSON.stringify([offer ?? null, !!offer, settings, controls, offer ? fixture : null, portrait]);
    return chrome.evaluate("(" + answer.toString() + ")(..." + args + ")");
  }
  async function sample(sdp: string, keepAlive = false) {
    await chrome.evaluate("window.acceptAnswer(" + JSON.stringify(sdp) + ")");
    for (let i = 0; i < 80; i++) {
      const stats = await chrome.evaluate("window.sample()");
      if (stats.frames && stats.samples) {
        const firstMs = Math.round(performance.now() - start);
        await sleep(1800);
        const last = await chrome.evaluate("window.sample()");
        checkProgress(last, stats);
        assert(last.energy > 0);
        if (localRelay) assert.equal(last.route, relay?.force ? "relay/relay" : "host/host");
        else if (hostedRelay) assert.equal(last.route, "relay/relay", "Hosted relay pair required");
        else assert(/^(host|srflx|prflx)\/(host|srflx|prflx)$/.test(last.route), "Direct candidate pair required");
        console.log({ firstMs, ...last });
        lastStats = last;
        if (!keepAlive) await drop();
        return;
      }
      await sleep(100);
    }
    throw new Error("No decoded video and audio");
  }
  async function drop() { await chrome.evaluate("window.endCall?.()"); }
  async function progress() {
    const next = await chrome.evaluate("window.sample()");
    checkProgress(next, lastStats);
    console.log({ sustained: true, ...next });
    lastStats = next;
  }
  async function close() {
    if (hostedRelay) {
      try { console.log({ finalPeer: await chrome.evaluate("window.sample?.()") }); }
      catch { console.log("Final peer statistics unavailable"); }
    }
    relayProcess?.stdin?.end();
    await chrome.close();
  }
  let pendingSize = "";
  async function quality(name: string) {
    pendingSize = "";
    await chrome.evaluate("window.setQuality(" + JSON.stringify(name) + ")");
  }
  async function confirmed(name: string, height: number) {
    const reply = await chrome.evaluate("window.qualityReply");
    if (!reply) return false;
    assert.equal(reply, name);
    const stats = await chrome.evaluate("window.sample()");
    if (!stats.size || Math.min(...stats.size) !== height) {
      const size = stats.size?.join("x") ?? "unknown";
      if (pendingSize !== size) console.log({ waitingFor: height, size, frames: stats.frames });
      pendingSize = size;
      return false;
    }
    checkProgress(stats, lastStats);
    lastStats = stats;
    console.log({ quality: name, size: stats.size, frames: stats.frames });
    return true;
  }
  async function checkSafety() {
    const sample = await chrome.evaluate("window.safety");
    assert(sample && sample.freeBytes > 256 * 1024 * 1024 && !sample.blocked);
  }
  const lowStorage = () => chrome.evaluate("window.lowStorage()");
  const adjust = (change: object) => chrome.evaluate("window.adjust(" + JSON.stringify(change) + ")");
  const reply = () => chrome.evaluate("window.reply");
  const health = () => chrome.evaluate("window.health");
  const mute = (value: boolean) => chrome.evaluate("window.muteCaller(" + value + ")");
  const measureTone = async (phase: string) => {
    // Echo cancellation can attenuate the return, so this is diagnostic only.
    console.log({ phase, ...await chrome.evaluate("window.returnTone()") });
  };
  const inbound = () => chrome.evaluate("window.sample()");
  const deleteSample = async (recording: string, clip: string) => {
    assert.equal(fixture?.clip.name, recording + "-" + clip + ".mp4");
    await chrome.evaluate("window.deleted = true");
  };
  return { clips, adjust, reply, health, mute, measureTone, inbound, deleteSample, negotiate, sample, close, relay, port, drop, progress, quality, confirmed, checkSafety, lowStorage };
}
