// Listener/authentication-boundary check, not proof of authenticated relay media.
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { createSocket } from 'node:dgram'
import { createConnection, isIP } from 'node:net'

const host = process.argv[2]
assert(isIP(host) === 4, 'Supply the deployed relay IPv4 address')

function exchange(transport, type) {
    const request = Buffer.alloc(type === 3 ? 28 : 20)
    request.writeUInt16BE(type)
    request.writeUInt16BE(request.length - 20, 2)
    request.writeUInt32BE(0x2112a442, 4)
    randomBytes(12).copy(request, 8)
    if (type === 3) {
        request.writeUInt16BE(0x0019, 20) // REQUESTED-TRANSPORT: UDP allocation
        request.writeUInt16BE(4, 22)
        request[24] = 17
    }
    return new Promise((resolve, reject) => {
        const socket = transport === 'udp' ? createSocket('udp4') : createConnection({ host, port: 3478 })
        const timeout = setTimeout(() => finish(new Error('TURN listener timeout')), 10000)
        let buffered = Buffer.alloc(0), settled = false
        function finish(error, result) {
            if (settled) return
            settled = true
            clearTimeout(timeout)
            if (transport === 'udp') socket.close()
            else socket.destroy()
            if (error) reject(error)
            else resolve(result)
        }
        function receive(data) {
            buffered = transport === 'udp' ? data : Buffer.concat([buffered, data])
            if (buffered.length < 20 || buffered.length < 20 + buffered.readUInt16BE(2)) return
            try {
                assert.equal(buffered.readUInt32BE(4), 0x2112a442)
                assert(buffered.subarray(8, 20).equals(request.subarray(8, 20)), 'Transaction mismatch')
                finish(null, buffered.subarray(0, 20 + buffered.readUInt16BE(2)))
            } catch (error) { finish(error) }
        }
        socket.once('error', error => finish(error))
        if (transport === 'udp') {
            socket.on('message', receive)
            socket.send(request, 3478, host, error => { if (error) finish(error) })
        } else {
            socket.on('data', receive)
            socket.once('connect', () => socket.write(request))
        }
    })
}

for (const transport of ['udp', 'tcp']) {
    const binding = await exchange(transport, 1)
    assert.equal(binding.readUInt16BE(0), 0x0101, 'STUN binding success required')
    const allocation = await exchange(transport, 3)
    assert.equal(allocation.readUInt16BE(0), 0x0113, 'Unauthenticated allocation must fail')
    const attributes = new Map()
    for (let offset = 20; offset + 4 <= allocation.length;) {
        const type = allocation.readUInt16BE(offset), length = allocation.readUInt16BE(offset + 2)
        assert(offset + 4 + length <= allocation.length, 'Invalid STUN attribute')
        attributes.set(type, allocation.subarray(offset + 4, offset + 4 + length))
        offset += 4 + Math.ceil(length / 4) * 4
    }
    const error = attributes.get(0x0009)
    assert(error?.length >= 4 && error[2] * 100 + error[3] === 401, 'TURN authentication must be required')
    assert.equal(attributes.get(0x0014)?.toString(), 'catcam', 'Expected TURN realm')
    assert(attributes.get(0x0015)?.length > 0, 'Authentication nonce required')
    console.log(transport.toUpperCase() + ' binding and unauthenticated allocation rejection passed')
}
