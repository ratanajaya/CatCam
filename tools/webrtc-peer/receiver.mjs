export function checkProgress(stats, previous) {
    if (stats.state !== 'connected' || !(stats.frames > (previous?.frames ?? 0)) ||
        !(stats.samples > (previous?.samples ?? 0))) throw Error('No media progress')
}

// Executed in a fresh, muted, headless Chrome tab. Never request local devices.
export async function answer(offer, intercom, settings = { iceServers: [] }, controls = false, fixture = null, portrait = false) {
    const pc = new RTCPeerConnection({ ...settings, bundlePolicy: 'max-bundle' })
    const iceErrors = []
    pc.onicecandidateerror = event => iceErrors.push(event.errorCode)
    let audio, timer, outbound, safetyTimer
    if (controls) {
        const channel = pc.createDataChannel('catcam-quality-v1', { negotiated: true, id: 0 })
        const safety = pc.createDataChannel('catcam-safety-v1', { negotiated: true, id: 2 })
        const management = pc.createDataChannel('catcam-management-v1', { negotiated: true, id: 4 })
        const files = pc.createDataChannel('catcam-files-v1', { negotiated: true, id: 6 })
        files.binaryType = 'arraybuffer'
        window.safety = null
        window.health = window.reply = null
        if (offer) {
            const camera = { lens: 'FRONT', maxZoom: 100, minExposure: -30, maxExposure: 30, zoom: 10,
                exposure: 0, flash: false, adjustableFocus: false, infinity: false, torch: false }
            const report = { camera, microphone: true, speaker: 100, brightness: -1, dimIdle: false,
                battery: 76, charging: true, tenthsC: 310, thermal: 0, network: 'WIFI', validated: true,
                freeBytes: 1073741824, events: [{ event: 'CONNECTED', at: Date.now() }] }
            window.sendHealth = (accepted) => {
                if (management.readyState === 'open') {
                    management.send(JSON.stringify({ ...report, lastContact: Date.now(), accepted }))
                }
            }
            management.onopen = () => window.sendHealth()
            management.onmessage = ({ data }) => {
                const request = JSON.parse(data)
                if (request.setting === 'MIC') report.microphone = !!request.value
                window.sendHealth(request.setting === 'MIC')
            }
            if (fixture) {
                const bytes = Uint8Array.from(atob(fixture.data), c => c.charCodeAt(0))
                const hash = Uint8Array.from(atob(fixture.hash), c => c.charCodeAt(0))
                window.deleted = false
                files.onmessage = ({ data }) => {
                    const { seq, action, name, offset } = JSON.parse(data)
                    let result = new Uint8Array()
                    if (action === 'LIST') result = new TextEncoder().encode(JSON.stringify(
                        window.deleted || offset ? [] : [fixture.clip]))
                    else if (name === fixture.clip.name && !window.deleted) {
                        if (action === 'READ') result = bytes.slice(offset, offset + 49152)
                        if (action === 'HASH') result = hash
                    }
                    const response = new Uint8Array(8 + result.length)
                    new DataView(response.buffer).setBigInt64(0, BigInt(seq))
                    response.set(result, 8)
                    files.send(response)
                }
            }
        } else {
            management.onmessage = ({ data }) => {
                window.health = JSON.parse(data)
                if ('accepted' in window.health) window.reply = window.health
            }
            window.adjust = change => {
                window.reply = null
                management.send(JSON.stringify(change))
            }
            let seq = 0
            window.fetchRange = (action, name = '', offset = 0) => new Promise((resolve, reject) => {
                const id = ++seq
                const timeout = setTimeout(() => reject(Error('Missing reply')), 5000)
                files.onmessage = ({ data }) => {
                    if (Number(new DataView(data).getBigInt64(0)) !== id) return
                    clearTimeout(timeout)
                    resolve(new Uint8Array(data, 8))
                }
                files.send(JSON.stringify({ seq, action, name, offset }))
            })
            window.listClips = async () => JSON.parse(new TextDecoder().decode(await window.fetchRange('LIST')))
            window.fetchBytes = async (action, name, offset) => {
                const bytes = await window.fetchRange(action, name, offset)
                return btoa(String.fromCharCode(...bytes))
            }
        }
        if (offer) {
            let sample = { freeBytes: 1073741824 }
            const report = () => {
                window.sendHealth()
                if (safety.readyState === 'open') safety.send(JSON.stringify(sample))
            }
            window.lowStorage = () => {
                sample = { freeBytes: 134217728, blocked: 'STORAGE' }
                report()
            }
            safety.onopen = report
            safetyTimer = setInterval(report, 2000)
            // PC Station fixture deliberately refuses the highest profile.
            channel.onmessage = ({ data }) => channel.send(['LOW', 'STANDARD'].includes(data) ? data : 'REJECTED')
        } else {
            safety.onmessage = ({ data }) => { window.safety = JSON.parse(data) }
            channel.onmessage = ({ data }) => { window.qualityReply = data }
            window.setQuality = name => {
                window.qualityReply = null
                channel.send(name)
            }
        }
    }
    window.endCall = () => {
        clearInterval(timer)
        clearInterval(safetyTimer)
        outbound?.getTracks().forEach(track => track.stop())
        audio?.close()
        pc.close()
        video.srcObject = null
        video.remove()
    }
    const video = document.createElement('video')
    // The Chrome process is muted. Keep the element playing audio for WebRTC stats.
    document.body.appendChild(video)
    const remote = new MediaStream()
    pc.ontrack = ({ track }) => {
        remote.addTrack(track)
        video.srcObject = remote
        video.play()
    }
    if (offer) await pc.setRemoteDescription({ type: 'offer', sdp: offer })
    else {
        if (!controls) for (const kind of ['video', 'audio']) pc.addTransceiver(kind, { direction: 'recvonly' })
        window.acceptAnswer = sdp => pc.setRemoteDescription({ type: 'answer', sdp })
    }
    if (intercom || (!offer && controls)) {
        const canvas = document.createElement('canvas')
        canvas.width = portrait ? 180 : 320
        canvas.height = portrait ? 320 : 180
        const context = canvas.getContext('2d')
        let x = 0
        timer = setInterval(() => {
            context.fillStyle = '#ff00ff'
            context.fillRect(0, 0, canvas.width, canvas.height)
            context.fillStyle = '#00ffff'
            context.fillRect(x++ % (canvas.width - 20), 0, 20, canvas.height)
        }, 100)
        outbound = canvas.captureStream(10)
        audio = new AudioContext({ sampleRate: 48000 })
        await audio.resume()
        const tone = audio.createOscillator()
        tone.frequency.value = 997
        const gain = audio.createGain()
        gain.gain.value = 0.08
        const destination = audio.createMediaStreamDestination()
        tone.connect(gain).connect(destination)
        tone.start()
        const voice = destination.stream.getAudioTracks()[0]
        window.muteCaller = muted => { voice.enabled = !muted }
        // Compare the Station microphone's return at the test frequency with nearby
        // frequencies. Only the two levels leave the browser, never samples.
        window.returnTone = async () => {
            const source = audio.createMediaStreamSource(remote)
            const analyser = audio.createAnalyser()
            analyser.fftSize = 4096
            analyser.smoothingTimeConstant = 0
            source.connect(analyser)
            const spectrum = new Float32Array(analyser.frequencyBinCount)
            const bin = Math.round(tone.frequency.value * analyser.fftSize / audio.sampleRate)
            const readings = []
            try {
                for (let i = 0; i < 10; i++) {
                    await new Promise(resolve => setTimeout(resolve, i === 0 ? 350 : 50))
                    analyser.getFloatFrequencyData(spectrum)
                    readings.push([spectrum[bin], (spectrum[bin - 8] + spectrum[bin + 8]) / 2])
                }
            } finally { source.disconnect() }
            const median = index => Math.round(readings.map(row => row[index]).sort((a, b) => a - b)[5])
            return { return997HzDb: median(0), adjacentDb: median(1) }
        }
        if (!offer && controls) voice.enabled = false
        outbound.addTrack(voice)
        for (const track of outbound.getTracks()) pc.addTrack(track, outbound)
    }
    await pc.setLocalDescription(offer ? await pc.createAnswer() : await pc.createOffer())
    if (pc.iceGatheringState !== 'complete') {
        await new Promise(resolve => {
            pc.onicegatheringstatechange = () => {
                if (pc.iceGatheringState === 'complete') resolve()
            }
        })
    }

    window.sample = async () => {
        const stats = await pc.getStats()
        const result = { state: pc.connectionState, iceState: pc.iceConnectionState, iceErrors,
            localCandidates: [...stats.values()].filter(s => s.type === 'local-candidate').map(s => s.candidateType),
            gatheredRelayProtocols: [...new Set([...stats.values()].filter(s => s.type === 'local-candidate' && s.candidateType === 'relay').map(s => s.relayProtocol))] }
        for (const s of stats.values()) {
            if (s.type === 'transport') {
                const pair = stats.get(s.selectedCandidatePairId)
                if (pair) {
                    result.route = [pair.localCandidateId, pair.remoteCandidateId]
                        .map(id => stats.get(id)?.candidateType).join('/')
                    result.rttMs = pair.currentRoundTripTime * 1000
                    result.relayProtocol = stats.get(pair.localCandidateId)?.relayProtocol
                    result.dtlsState = s.dtlsState
                }
            }
            if (s.type === 'outbound-rtp') result[s.kind + 'SentBytes'] = s.bytesSent
            if (s.type !== 'inbound-rtp') continue
            if (s.kind === 'video') {
                result.video = stats.get(s.codecId)?.mimeType
                result.frames = s.framesDecoded
                result.dropped = s.framesDropped
                result.size = [s.frameWidth, s.frameHeight]
                result.videoBytes = s.bytesReceived
            } else {
                result.audio = stats.get(s.codecId)?.mimeType
                result.samples = s.totalSamplesReceived
                result.energy = s.totalAudioEnergy
                result.audioBytes = s.bytesReceived
            }
        }
        return result
    }
    return pc.localDescription.sdp
}
