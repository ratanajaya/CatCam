import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { once } from "node:events";
import { setTimeout as sleep } from "node:timers/promises";
import { createInterface } from "node:readline";
import type { Relay } from "../src/ice.ts";

export async function mediaPeer(localRelay = true) {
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
  let start = 0;
  async function negotiate(settings: object, offer?: string): Promise<string> {
    await chrome.evaluate("window.endCall?.()");
    start = performance.now();
    const args = JSON.stringify([offer ?? null, !!offer, settings]);
    return chrome.evaluate("(" + answer.toString() + ")(..." + args + ")");
  }
  async function sample(sdp: string) {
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
        else assert(/^(host|srflx|prflx)\/(host|srflx|prflx)$/.test(last.route), "Direct candidate pair required");
        console.log({ firstMs, ...last });
        await chrome.evaluate("window.endCall()");
        return;
      }
      await sleep(100);
    }
    throw new Error("No decoded video and audio");
  }
  async function close() {
    relayProcess?.stdin?.end();
    await chrome.close();
  }
  return { negotiate, sample, close, relay, port };
}
