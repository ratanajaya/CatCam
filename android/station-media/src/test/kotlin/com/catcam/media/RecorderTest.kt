package com.catcam.media

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class RecorderTest {
    @get:Rule val folder = TemporaryFolder()
    private val clock = java.util.concurrent.atomic.AtomicLong(1000)
    @Volatile private var hot = false
    @Volatile private var free = Long.MAX_VALUE
    private val limits = Limits(clock::get, { free }, { hot })
    private val writer = Encoder { file, ready, stopping ->
        file.writeText("test")
        ready()
        while (!stopping()) Thread.sleep(1)
    }

    @Test fun manualStopPublishesOnlyTheFinalFile() {
        Recorder(folder.root, { Lens.FRONT }, limits, { writer }, {}).use {
            val start = it.start()
            assertNotNull(start.current)
            assertFalse(start.current!!.file.exists())
            assertThrows(IllegalArgumentException::class.java) { it.stop(UUID.randomUUID()) }
            val result = it.stop(start.id)
            assertEquals(StopReason.MANUAL, result.reason)
            assertEquals("test", result.completed.single().file.readText())
            assertEquals(result, it.stop(start.id))
            assertNotEquals(start.id, it.start().id)
        }
    }

    private fun recorder() = Recorder(folder.root, { Lens.FRONT }, limits, { writer }, {})

    private fun awaitStop(recorder: Recorder): Recording {
        repeat(200) {
            val result = checkNotNull(recorder.state())
            if (result.current == null) return result
            Thread.sleep(5)
        }
        error("No autonomous stop")
    }

    @Test fun customExpiry() {
        assertThrows(IllegalArgumentException::class.java) { limits.deadline(java.time.Duration.ZERO) }
        recorder().use {
            val request = UUID.randomUUID()
            val first = it.start(request, java.time.Duration.ofMillis(50))
            assertEquals(1050L, first.deadlineMs)
            assertEquals(first, it.start(request))
            clock.set(1050)
            val done = awaitStop(it)
            assertEquals(StopReason.EXPIRED, done.reason)
            assertEquals(done, it.start(request))
            assertEquals(done, it.stop(done.id))
            it.start()
            assertThrows(IllegalArgumentException::class.java) { it.start(request) }
        }
    }

    @Test fun safetyStopsFinalizeAndBlockRestart() {
        recorder().use {
            it.start()
            hot = true
            assertEquals(RecordingSafety(free, StopReason.THERMAL), it.safety())
            clock.addAndGet(300)
            assertEquals(StopReason.THERMAL, awaitStop(it).reason)
            assertNull(it.start().current)
            hot = false
            it.start()
            free = 256L * 1024 * 1024
            assertEquals(RecordingSafety(free, StopReason.STORAGE), it.safety())
            clock.addAndGet(300)
            assertEquals(StopReason.STORAGE, awaitStop(it).reason)
            assertEquals(StopReason.STORAGE, it.start().reason)
            assertEquals(2, folder.root.listFiles()!!.size)
        }
    }

    @Test fun failedWriteLeavesPreviousClipAlone() {
        val original = recorder().use { it.stop(it.start().id).completed.single().file }
        val failing = Encoder { file, _, _ ->
            file.writeText("partial")
            throw java.io.IOException()
        }
        Recorder(folder.root, { Lens.REAR }, limits, { failing }, {}).use {
            assertEquals(StopReason.FAILED, it.start().reason)
            assertEquals(listOf(original), folder.root.listFiles()!!.toList())
            assertEquals("test", original.readText())
        }
    }

    @Test fun liveSwitchChecksTheActualRecordingAndPreservesItsDeadline() {
        var lens = Lens.FRONT
        Recorder(folder.root, { lens }, limits, { writer }, { lens = it }).use {
            it.switchLiveLens(null, Lens.REAR)
            assertEquals(Lens.REAR, lens)
            val first = it.start(duration = java.time.Duration.ofMinutes(5))
            assertThrows(IllegalArgumentException::class.java) { it.switchLiveLens(null, Lens.FRONT) }
            assertEquals(first, it.state())
            it.switchLiveLens(first.id, Lens.FRONT)
            val next = checkNotNull(it.state())
            assertEquals(first.deadlineMs, next.deadlineMs)
            assertEquals(first.current, next.completed.single())
            assertEquals(Lens.FRONT, next.current?.lens)
            it.stop(first.id)
            assertThrows(IllegalArgumentException::class.java) { it.switchLiveLens(first.id, Lens.REAR) }
            assertEquals(Lens.FRONT, lens)
        }
    }

    @Test fun failedLensPreservesFirstClip() {
        Recorder(folder.root, { Lens.FRONT }, limits, { writer }, { error("busy") }).use {
            val first = it.start()
            val end = it.switchLens(first.id, Lens.REAR)
            assertNull(end.current)
            assertEquals(StopReason.FAILED, end.reason)
            assertEquals("test", end.completed.single().file.readText())
        }
    }

    @Test fun expiryWhileOpeningLensDoesNotResetTimer() {
        var lens = Lens.FRONT
        Recorder(folder.root, { lens }, limits, { writer }, { next ->
            lens = next
            clock.addAndGet(500)
        }).use {
            val start = it.start(duration = java.time.Duration.ofMillis(400))
            val end = it.switchLens(start.id, Lens.REAR)
            assertEquals(start.deadlineMs, end.deadlineMs)
            assertNull(end.current)
            assertEquals(StopReason.EXPIRED, end.reason)
            assertEquals(start.current, end.completed.single())
        }
    }
}
