import { checkStandby } from "./standby.ts";
import { setTimeout as sleep } from "node:timers/promises";
import { existsSync, readFileSync, unlinkSync, writeFileSync } from "node:fs";

async function run() {
  let input = "";
  for await (const chunk of process.stdin) input += chunk;
  const { endpoint, stationId, token, action } = JSON.parse(input);
  if (!/^https:\/\/[a-z0-9.-]+\.run\.app$/.test(endpoint) || !token) throw Error("Configuration");
  await receiveStandby(stationId, async body => {
    const response = await fetch(endpoint + "/v1", {
      method: "POST", redirect: "error", headers: {
        "Content-Type": "application/json", Authorization: "Bearer " + token,
      }, body: JSON.stringify(body), signal: AbortSignal.timeout(8000),
    });
    if (!response.ok) throw Error("Station API error");
    return response.json();
  }, action);
}

export async function receiveStandby(stationId: string, post: Parameters<typeof checkStandby>[1], action = "check") {
  const tools = "../../tools/webrtc-peer/";
  const { headless } = await import(tools + "chrome.mjs");
  const { answer, checkProgress } = await import(tools + "receiver.mjs");
  const browser = await headless();
  const maintenance = action !== "check";
  const marker = new URL("../../build/standby-clip.json", import.meta.url);
  const list = (): Promise<{ name: string, bytes: number }[]> => browser.evaluate("window.listClips()");
  try {
    const result = await checkStandby(stationId, post, {
      offer: settings => browser.evaluate("(" + answer.toString() + ")(null,false," + JSON.stringify(settings) + "," + maintenance + ")"),
      maintain: !maintenance ? undefined : async ({ status }, send, watch) => {
        if (status.recording?.current || status.intercom) throw Error("Station busy");
        await sleep(2500);
        await watch();
        if (action === "dimon" || action === "dimoff") {
          const change = { setting: "DIM_IDLE", value: Number(action === "dimon"), lens: status.lens };
          await browser.evaluate("window.adjust(" + JSON.stringify(change) + ")");
          for (let i = 0; i < 15; i++) {
            await sleep(500);
            const reply = await browser.evaluate("window.reply");
            if (reply?.accepted && reply.dimIdle === !!change.value) {
              console.log({ dimIdle: reply.dimIdle });
              return;
            }
          }
          throw Error("Missing display confirmation");
        }
        const digest = (name: string): Promise<string> =>
          browser.evaluate("window.fetchBytes('HASH'," + JSON.stringify(name) + ",0)");
        if (action === "seedclip" || action === "interruptclip") {
          if (existsSync(marker) || (await list()).length) throw Error("Expected empty test library");
          const interrupted = action === "interruptclip";
          const started = await send({ type: "startRecording", durationMs: interrupted ? 90000 : 5000 });
          const recording = started.status.recording;
          if (!recording?.current) throw Error("Recording did not start");
          if (interrupted) {
            console.log("Interruption test started with 90 second safety limit");
            return;
          }
          const name = recording.recordingId + "-" + recording.current.clipId + ".mp4";
          await watch();
          await sleep(6500);
          await watch();
          const clip = (await list()).find(item => item.name === name);
          if (!clip || !clip.bytes) throw Error("Test clip not finalized");
          const hash = await digest(name);
          if (Buffer.from(hash, "base64").length !== 32) throw Error("No digest");
          writeFileSync(marker, JSON.stringify({ stationId, name, hash }), { flag: "wx" });
          console.log({ testClipBytes: clip.bytes, hashSaved: true });
          return;
        }
        if (action !== "verifyclip" && action !== "removeclip") throw Error("Unknown maintenance action");
        const reference = JSON.parse(readFileSync(marker, "utf-8"));
        const { name, hash } = reference;
        if (reference.stationId !== stationId || !(await list()).some(clip => clip.name === name) ||
            !hash || hash !== await digest(name)) throw Error("Test clip mismatch");
        console.log("Test clip digest matches");
        if (action === "removeclip") {
          await send({ type: "deleteClip", recordingId: name.slice(0, 36), clipId: name.slice(37, 73) });
          if ((await list()).some(clip => clip.name === name)) throw Error("Clip removal failed");
          unlinkSync(marker);
          console.log("Verified test clip removal");
        }
      },
      async sample(sdp) {
        await browser.evaluate("window.acceptAnswer(" + JSON.stringify(sdp) + ")");
        for (let attempt = 0; attempt < 70; attempt++) {
          const first = await browser.evaluate("window.sample()");
          if (first.frames && first.samples) {
            await sleep(1500);
            const next = await browser.evaluate("window.sample()");
            checkProgress(next, first);
            if (next.dtlsState !== "connected" || !next.route || !(next.energy > 0)) throw Error("Media");
            console.log({ route: next.route, frames: next.frames, audioSamples: next.samples, size: next.size });
            return;
          }
          await sleep(100);
        }
        throw Error("Missing media");
      },
    });
    console.log("Station answered a fresh request", result);
  } finally { await browser.close(); }
}

if (import.meta.main) run().catch(() => {
  console.error("Standby check failed. Check pairing, reachability, permissions and media.");
  process.exitCode = 1;
});
