import { test } from 'node:test'
import assert from 'node:assert/strict'
import { checkProgress } from './receiver.mjs'

const sample = { state: 'connected', frames: 15, samples: 48000 }

test('both decoders progress', () => {
    checkProgress(sample)
    checkProgress({ ...sample, frames: 30, samples: 96000 }, sample)
})

test('a connection or one progressing track cannot pass', () => {
    assert.throws(() => checkProgress({ state: 'connected' }))
    assert.throws(() => checkProgress({ ...sample, state: 'failed' }))
    assert.throws(() => checkProgress({ ...sample, frames: 30 }, sample))
    assert.throws(() => checkProgress({ ...sample, samples: 96000 }, sample))
})
