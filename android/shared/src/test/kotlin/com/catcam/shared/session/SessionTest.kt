package com.catcam.shared.session

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.*
import org.junit.Test

@Serializable private data class Examples(
    val messages: Map<String, JsonElement>,
    val invalid: List<JsonElement>,
    val clocks: List<ClockCase>,
    val deliveries: List<Delivery>,
    val controller: List<Step>,
    val reconnect: List<Step>
)

@Serializable private data class ClockCase(
    val serverMs: Long, val sampledAtMs: Long, val elapsedMs: Long, val expected: Long?
)

@Serializable private data class Delivery(
    val request: String, val atMs: Long?, val result: String,
    val execute: Boolean = false, val revoked: Boolean = false
)

@Serializable private data class Step(
    val message: String, val accepted: Boolean, val ready: Boolean, val snapshot: String?
)

class SessionTest {
    private val examples = Json.decodeFromString<Examples>(
        File(System.getProperty("sessionFixtures"), "v1.json").readText()
    )
    private val messages = examples.messages.mapValues { decodeMessage(it.value) }
    private val initial = messages.getValue("initial") as State
    private val start = messages.getValue("start") as Request
    private val resumed = messages.getValue("resumed") as State
    private val stop = messages.getValue("stop") as Request

    @Test fun wireFormat() {
        messages.forEach { (name, message) -> assertEquals(name, examples.messages[name], message.toJson()) }
        examples.invalid.forEach { value ->
            assertThrows(value.toString(), IllegalArgumentException::class.java) { decodeMessage(value) }
        }
    }

    @Test fun trustedClock() {
        for (case in examples.clocks) with(case) {
            assertEquals(expected, serverTimeMs(serverMs, sampledAtMs, elapsedMs))
        }
    }

    @Test fun deliveryOrderAndReplay() {
        val station = StationSession(initial.scope, initial.snapshot.status)
        for (delivery in examples.deliveries) with(delivery) {
            val input = messages.getValue(request) as Request
            val expected = messages[result] as? Ack
                ?: Rejection(1, input.scope, input.requestId, Code.valueOf(result))
            val before = station.snapshot
            var calls = 0
            val actual = station.handle(input, !revoked, atMs) {
                calls++
                assertEquals(input.command, it)
                (expected as Ack).snapshot.status
            }
            assertEquals(toString(), if (execute) 1 else 0, calls)
            assertEquals(toString(), expected, actual)
            assertEquals(if (execute) (expected as Ack).snapshot else before, station.snapshot)
        }
    }

    @Test fun reconnectAndStopOnce() {
        val station = StationSession(resumed.scope, resumed.snapshot.status)
        val stopped = messages.getValue("stopped") as Ack
        assertEquals(Code.DENIED, (station.handle(start, true, 100000) { error("old") } as Rejection).code)
        assertEquals(stopped, station.handle(stop, true, 100000) { stopped.snapshot.status })
        assertEquals(stopped, station.handle(stop, true, 100001) { error("duplicate") })
    }

    @Test fun timerInvalidatesPendingStop() {
        val station = StationSession(resumed.scope, resumed.snapshot.status)
        val timedOut = messages.getValue("timedOut") as State
        assertEquals(timedOut, station.publish(timedOut.snapshot.status))
        val last = messages.getValue("timedStop") as Request
        val reply = station.handle(last, true, 400000) { error("stale") }
        assertEquals(Code.STALE, (reply as Rejection).code)
    }

    @Test fun uncertainEffectRetiresSession() {
        val station = StationSession(initial.scope, initial.snapshot.status)
        assertEquals(Code.FAILED, (station.handle(start, true, 100000) { error("failed") } as Rejection).code)
        assertEquals(Code.DENIED, (station.handle(start, true, 100001) { error("retry") } as Rejection).code)
    }

    private fun runSteps(scope: Scope, steps: List<Step>): ControllerSession {
        val controller = ControllerSession(scope)
        for (step in steps) {
            val input = messages.getValue(step.message)
            val accepted = if (input is Request) controller.begin(input) else controller.receive(input)
            assertEquals(step.message, step.accepted, accepted)
            assertEquals(step.message, step.ready, controller.ready)
            val expected = step.snapshot?.let {
                when (val message = messages.getValue(it)) {
                    is State -> message.snapshot
                    is Ack -> message.snapshot
                    else -> error(it)
                }
            }
            assertEquals(step.message, expected, controller.snapshot)
        }
        return controller
    }

    @Test fun reconcileBeforeSendingAndIgnoreLateReplies() {
        val old = runSteps(initial.scope, examples.controller)
        old.close()
        assertFalse(old.receive(initial))
        assertFalse(old.ready)
        runSteps(resumed.scope, examples.reconnect)
    }

    @Test fun expiryRequiresFreshState() {
        val controller = ControllerSession(initial.scope)
        assertTrue(controller.receive(initial))
        assertTrue(controller.begin(start))
        assertTrue(controller.receive(messages.getValue("expired")))
        assertFalse(controller.receive(messages.getValue("started")))
        assertFalse(controller.ready)
    }
}
