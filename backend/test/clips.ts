import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { createHash, randomUUID } from "node:crypto";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

export function sampleClip() {
  const directory = mkdtempSync(join(tmpdir(), "catcam-sample-"));
  let data: Buffer;
  try {
    const path = join(directory, "fixture.mp4");
    execFileSync("ffmpeg", ["-nostdin", "-loglevel", "error", "-f", "lavfi", "-i",
      "testsrc2=size=320x180:rate=15", "-f", "lavfi", "-i", "sine=frequency=500", "-t", "4",
      "-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac", path], { windowsHide: true });
    data = readFileSync(path);
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
  assert(data.length > 49152);
  const clip = { name: randomUUID() + "-" + randomUUID() + ".mp4", bytes: data.length, modified: Date.now() };
  return { clip, data: data.toString("base64"), hash: createHash("sha256").update(data).digest("base64") };
}

type Clip = { name: string, bytes: number };
type Browser = { evaluate: (expression: string) => Promise<any> };

export function fileChecks(browser: Browser) {
  const list = async (): Promise<Clip[]> => browser.evaluate("window.listClips()");
  const fetch = async (name: string, offset: number, action = "READ") => Buffer.from(
    await browser.evaluate("window.fetchBytes(..." + JSON.stringify([action, name, offset]) + ")"), "base64");

  let timer: Clip;
  let front: Clip;
  let prefix: Buffer;
  let blocks: Buffer[] = [];
  let received = 0;
  async function begin(recordingId: string) {
    const clips = await list();
    assert.equal(clips.length, 2);
    front = clips.find(c => c.name.startsWith(recordingId))!;
    timer = clips.find(c => !c.name.startsWith(recordingId))!;
    assert(front && timer && timer.bytes > 49152);
    assert.equal((await fetch("../" + timer.name, 0)).length, 0);
    prefix = await fetch(timer.name, 0);
    assert.equal(prefix.length, 49152);
    assert.deepEqual(await fetch(timer.name, 0), prefix);
    assert.equal((await fetch(front.name, front.bytes - 20)).length, 20);
    console.log({ previewRange: 20, interruptedAt: prefix.length });
  }

  async function read(resuming: boolean) {
    const clip = resuming ? timer : front;
    if (!received && resuming) {
      blocks.push(prefix);
      received = prefix.length;
    }
    for (let i = 0; i < 12 && received < clip.bytes; i++) {
      const range = await fetch(clip.name, received);
      assert.equal(range.length, Math.min(49152, clip.bytes - received));
      blocks.push(range);
      received += range.length;
    }
    if (received < clip.bytes) return false;
    const data = Buffer.concat(blocks);
    assert.equal(data.length, clip.bytes);
    assert.deepEqual(createHash("sha256").update(data).digest(), await fetch(clip.name, 0, "HASH"));
    blocks = [];
    received = 0;
    const directory = mkdtempSync(join(tmpdir(), "catcam-check-"));
    try {
      const path = join(directory, "clip.mp4");
      writeFileSync(path, data);
      const video = execFileSync("ffprobe", ["-v", "error", "-show_entries",
        "stream=codec_name,width,height,avg_frame_rate,start_time,duration", "-of", "json", path], { windowsHide: true });
      console.log({ verifiedBytes: data.length, resumed: resuming, tracks: JSON.parse(video.toString()).streams });
      if (!resuming) execFileSync(process.execPath, ["../tools/webrtc-peer/check-intercom.mjs", path],
        { windowsHide: true, stdio: "inherit" });
      else execFileSync("ffmpeg", ["-nostdin", "-v", "error", "-xerror", "-i", path, "-f", "null", "-"],
        { windowsHide: true });
    } finally {
      rmSync(directory, { recursive: true, force: true });
    }
    return true;
  }

  async function deleted() {
    const clips = await list();
    assert.equal(clips.length, 2);
    assert(!clips.some(c => c.name === timer.name));
    assert(clips.some(c => c.name === front.name));
    assert.equal((await fetch(timer.name, 0)).length, 0);
  }
  return { list, begin, read, deleted, target: () => ({
    recordingId: timer.name.slice(0, 36), clipId: timer.name.slice(37, 73),
  }) };
}
