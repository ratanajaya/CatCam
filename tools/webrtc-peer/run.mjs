import { spawn, execFileSync } from 'node:child_process'
import { once } from 'node:events'
import { mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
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

const profile = mkdtempSync(join(tmpdir(), 'catcam-peer-'))
const chrome = spawn(process.env.CHROME_PATH ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe', [
    '--headless=new', '--mute-audio', '--autoplay-policy=no-user-gesture-required',
    '--no-first-run', '--disable-background-networking',
    '--no-default-browser-check', '--remote-debugging-port=0', '--user-data-dir=' + profile, 'about:blank'
], { windowsHide: true, stdio: 'ignore' })
const server = createServer()
let reverse, socket, cdp, probe
try {
    for (let i = 0; i < 100; i++) {
        try {
            const port = parseInt(readFileSync(join(profile, 'DevToolsActivePort'), 'utf8'))
            const targets = await (await fetch('http://127.0.0.1:' + port + '/json/list')).json()
            const tab = targets.find(t => t.type === 'page' && t.url === 'about:blank')
            if (tab) {
                cdp = new WebSocket(tab.webSocketDebuggerUrl)
                await once(cdp, 'open')
                break
            }
        } catch { /* Chrome is starting. */ }
        await delay(100)
    }
    if (!cdp) throw Error('Headless Chrome unavailable')
    let id = 0
    async function evaluate(expression) {
        cdp.send(JSON.stringify({ id: ++id, method: 'Runtime.evaluate',
            params: { expression, returnByValue: true, awaitPromise: true, timeout: 10000 } }))
        for (;;) {
            const [event] = await once(cdp, 'message', { signal: AbortSignal.timeout(12000) })
            const reply = JSON.parse(event.data)
            if (reply.id !== id) continue
            if (reply.error || reply.result.exceptionDetails) throw Error('Receiver evaluation failed')
            return reply.result.result.value
        }
    }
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
        if (cdp?.readyState === WebSocket.OPEN) {
            cdp.send(JSON.stringify({ id: 0, method: 'Browser.close' }))
            cdp.close()
        }
        if (chrome.exitCode === null) {
            await Promise.race([once(chrome, 'close'), delay(2000, null, { ref: false })])
            if (chrome.exitCode === null) chrome.kill()
        }
        rmSync(profile, { recursive: true, force: true, maxRetries: 5 })
    }
}
