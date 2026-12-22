import { spawn } from 'node:child_process'
import { once } from 'node:events'
import { mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'

export async function headless() {
    const profile = mkdtempSync(join(tmpdir(), 'catcam-peer-'))
    const chrome = spawn(process.env.CHROME_PATH ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe', [
        '--headless=new', '--mute-audio', '--autoplay-policy=no-user-gesture-required',
        '--no-first-run', '--disable-background-networking',
        '--no-default-browser-check', '--remote-debugging-port=0', '--user-data-dir=' + profile, 'about:blank'
    ], { windowsHide: true, stdio: 'ignore' })
    let cdp
    async function close() {
        if (cdp?.readyState === WebSocket.OPEN) {
            cdp.send(JSON.stringify({ id: 0, method: 'Browser.close' }))
            cdp.close()
        }
        if (chrome.exitCode === null) {
            await Promise.race([once(chrome, 'close'), delay(5000, null, { ref: false })])
            if (chrome.exitCode === null && chrome.signalCode === null) {
                const stopped = once(chrome, 'close')
                chrome.kill()
                await Promise.race([stopped, delay(5000, null, { ref: false })])
            }
        }
        // Windows can hold handles in child processes past the browser's close event.
        for (let attempt = 0; ; attempt++) {
            try {
                rmSync(profile, { recursive: true, force: true })
                break
            } catch (error) {
                if (attempt >= 20 || !['EPERM', 'EBUSY', 'ENOTEMPTY'].includes(error.code)) throw error
                await delay(250 + 50 * attempt)
            }
        }
    }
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
        return { evaluate, close }
    } catch (error) {
        await close()
        throw error
    }
}
