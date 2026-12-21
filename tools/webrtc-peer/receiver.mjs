export function checkProgress(stats, previous) {
    if (stats.state !== 'connected' || !(stats.frames > (previous?.frames ?? 0)) ||
        !(stats.samples > (previous?.samples ?? 0))) throw Error('No media progress')
}

// Executed in a fresh, muted, headless Chrome tab. Never request local devices.
export async function answer(offer, intercom, settings = { iceServers: [] }, controls = false) {
    const pc = new RTCPeerConnection({ ...settings, bundlePolicy: 'max-bundle' })
    const iceErrors = []
    pc.onicecandidateerror = event => iceErrors.push(event.errorCode)
    let audio, timer, outbound, safetyTimer
    if (controls) {
        const channel = pc.createDataChannel('catcam-quality-v1', { negotiated: true, id: 0 })
        const safety = pc.createDataChannel('catcam-safety-v1', { negotiated: true, id: 2 })
        window.safety = null
        if (offer) {
            let sample = { freeBytes: 1073741824 }
            const report = () => {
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
    pc.ontrack = ({ streams }) => {
        video.srcObject = streams[0]
        video.play()
    }
    if (offer) await pc.setRemoteDescription({ type: 'offer', sdp: offer })
    else {
        for (const kind of ['video', 'audio']) pc.addTransceiver(kind, { direction: 'recvonly' })
        window.acceptAnswer = sdp => pc.setRemoteDescription({ type: 'answer', sdp })
    }
    if (intercom) {
        const canvas = document.createElement('canvas')
        canvas.width = 320
        canvas.height = 180
        const context = canvas.getContext('2d')
        let x = 0
        timer = setInterval(() => {
            context.fillStyle = '#ff00ff'
            context.fillRect(0, 0, 320, 180)
            context.fillStyle = '#00ffff'
            context.fillRect(x++ % 300, 0, 20, 180)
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
