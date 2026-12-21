import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'

test('relay bandwidth reservations leave room for both peers and ICE transports', () => {
    const source = readFileSync(new URL('../infra/turn.sh', import.meta.url), 'utf8')
    const number = name => Number(source.match(new RegExp('^' + name + '=(\\d+)$', 'm'))?.[1])
    const allocation = number('max-bps'), capacity = number('bps-capacity')
    assert(allocation > 0 && capacity >= allocation * 4,
        'Reserve at least four allocations for two peers gathering UDP and TCP candidates')
    assert(capacity >= allocation * number('total-quota'),
        'Bandwidth reservations must not silently reduce the configured allocation quota during renewal')
    assert(number('user-quota') >= 2)
    assert(number('total-quota') >= 4 && number('total-quota') <= number('max-port') - number('min-port') + 1)
})
