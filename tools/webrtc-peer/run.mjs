import { spawn, execFileSync } from 'node:child_process'
import { once } from 'node:events'
import { headless } from './chrome.mjs'
import { createServer } from 'node:net'
import { createInterface } from 'node:readline'
import { setTimeout as delay } from 'node:timers/promises'
import { answer, checkProgress } from './receiver.mjs'

const [serial, lens = 'FRONT', mode = 'live'] = process.argv.slice(2)
if (!['live', 'combined', 'reconnect', 'intercom'].includes(mode)) throw Error('Expected live, combined, reconnect or intercom')
if (!serial || !['FRONT', 'REAR'].includes(lens)) throw Error('Expected ADB serial and FRONT or REAR')
function adb(...args) {
    try {
        return execFileSync('adb', ['-s', serial, ...args],
            { windowsHide: true, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] }).trim()
    } catch {
        throw Error('ADB command failed. Check the Realme connection.')
    }
}
if (adb('shell', 'getprop', 'ro.product.model') !== 'RMX3760') throw Error('Unexpected handset')

const server = createServer()
let reverse, socket, probe
const browser = await headless()
try {
    const { evaluate } = browser
    console.log(await evaluate('navigator.userAgent.match(/HeadlessChrome[^ ]+/)?.[0]'))
    server.listen(0, '127.0.0.1')
    await once(server, 'listening')
    reverse = adb('reverse', 'tcp:0', 'tcp:' + server.address().port)
    if (!/^\d+$/.test(reverse)) throw Error('ADB reverse failed')
    const start = performance.now()
    probe = spawn('adb', ['-s', serial, 'shell', 'am', 'instrument', '-w',
        '-e', 'mode', mode, '-e', 'lens', lens, '-e', 'port', reverse,
        'com.catcam.station/.MediaProbe'], { windowsHide: true })
    const finished = once(probe, 'close')
    let output = ''
    probe.stdout.on('data', data => { output += data })
    const calls = mode === 'reconnect' ? 2 : 1
    for (let call = 0; call < calls; call++) {
        const connected = once(server, 'connection', { signal: AbortSignal.timeout(25000) })
        const connection = await Promise.race([connected, finished.then(() => null)])
        if (!connection) {
            console.error(output.trim())
            throw Error('Station exited before signaling. Check permissions and screen lock.')
        }
        socket = connection[0]
        socket.setTimeout(20000, () => socket.destroy())
        const opened = performance.now()
        const lines = createInterface({ input: socket })[Symbol.asyncIterator]()
        const offer = Buffer.from((await lines.next()).value, 'base64').toString()
        const sdp = await evaluate('(' + answer.toString() + ')(...' + JSON.stringify([offer, mode === 'intercom']) + ')')
        socket.write(Buffer.from(sdp).toString('base64') + '\n')
        let previous, count = 0
        for await (const line of lines) {
            if (mode === 'intercom' && (line === 'mute' || line === 'unmute')) {
                await evaluate('window.muteCaller(' + (line === 'mute') + ')')
            } else if (line !== 'sample') throw Error('Unknown signal')
            let stats
            for (let i = 0; i < 80; i++) {
                stats = await evaluate('window.sample()')
                if (stats.frames > 0 && stats.samples > 0) break
                await delay(100)
            }
            const now = performance.now()
            console.log({ ms: Math.round(now - start), peerMs: Math.round(now - opened), ...stats })
            checkProgress(stats, previous)
            previous = stats
            count++
            socket.write('ok\n')
        }
        await evaluate('window.endCall()')
        if (!(previous?.energy > 0) || count !== (mode === 'combined' ? 6 : mode === 'intercom' ? 4 : 2)) {
            throw Error('Incomplete session or no audio energy')
        }
    }
    await Promise.race([finished, delay(70000, null, { ref: false }).then(() => {
        throw Error('Station did not finish')
    })])
    console.log(output.trim())
    if (!output.includes('closed=true') || (mode !== 'live' && !output.includes('Playback complete'))) {
        throw Error('Station did not close or play the clip')
    }
} finally {
    socket?.destroy()
    server.close()
    try {
        if (probe && probe.exitCode === null) {
            probe.kill()
            adb('shell', 'am', 'force-stop', 'com.catcam.station')
        }
        if (/^\d+$/.test(reverse)) adb('reverse', '--remove', 'tcp:' + reverse)
    } finally {
        await browser.close()
    }
}
