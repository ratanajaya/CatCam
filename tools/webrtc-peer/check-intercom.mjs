// Detect the known caller fixtures without exporting pictures or audio.
import { execFileSync } from 'node:child_process'
import assert from 'node:assert/strict'

const decode = (...options) => execFileSync('ffmpeg', [
    '-nostdin', '-v', 'error', '-i', process.argv[2], ...options, 'pipe:1'
], { windowsHide: true, maxBuffer: 8 * 1024 * 1024 })

const pixels = decode('-an', '-vf', 'scale=16:16', '-pix_fmt', 'rgb24', '-f', 'rawvideo')
const frame = 16 * 16 * 3
assert.ok(pixels.length > frame)
for (let offset = 0; offset < pixels.length; offset += frame) {
    let magenta = 0
    for (let i = offset; i < offset + frame; i += 3) {
        if (pixels[i] > 180 && pixels[i+1] < 80 && pixels[i+2] > 180) magenta++
    }
    assert.ok(magenta < 200, 'Caller video found in Station recording')
}

const pcm = decode('-vn', '-ar', '48000', '-ac', '1', '-f', 's16le')
const block = 4800
const tone = []
for (let offset = 0; offset + 2 * block <= pcm.length; offset += 2 * block) {
    let sin = 0, cos = 0
    for (let i = 0; i < block; i++) {
        const sample = pcm.readInt16LE(offset + i * 2) / 32768
        const phase = 2 * Math.PI * 997 * i / 48000
        sin += sample * Math.sin(phase)
        cos += sample * Math.cos(phase)
    }
    tone.push(Math.hypot(sin, cos) * 2 / block)
}
const intervals = []
for (const [i, level] of tone.entries()) {
    if (level < 0.012) continue
    const last = intervals.at(-1)
    if (!last || i - last.end > 3) intervals.push({ start: i, end: i })
    else last.end = i
}
console.log('997 Hz intervals in tenths of a second', intervals, 'frames checked', pixels.length / frame)
assert.equal(intervals.length, 2, 'Expected two caller tones')
assert.ok(intervals.every(({ start, end }) => end - start >= 10))
assert.ok(intervals[1].start - intervals[0].end >= 10, 'Missing muted interval')
assert.ok(tone.length - intervals[1].end >= 12, 'No room-only tail after hang-up')
