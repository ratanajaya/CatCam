package com.catcam.media

// AAC is paced by sample count. An Android route change can interrupt capture,
// so re-anchor to the camera's monotonic clock after a sustained discontinuity.
// Wait for buffered reads to catch up before treating a delay as missing time.
internal class AudioClock {
    private var delayed = 0
    private var minDelay = Long.MAX_VALUE
    var nextUs = 0L
        private set

    fun advance(elapsedUs: Long, samples: Int): Long {
        val duration = samples * 1_000_000L / 48000
        val delay = elapsedUs - duration - nextUs
        if (delay > 35_000) {
            minDelay = minOf(minDelay, delay)
            delayed++
            if (delayed == 20) {
                nextUs += minDelay
                delayed = 0
                minDelay = Long.MAX_VALUE
            }
        } else {
            delayed = 0
            minDelay = Long.MAX_VALUE
        }
        val start = nextUs
        nextUs += duration
        return start
    }
}
