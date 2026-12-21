package com.catcam.shared.session

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

internal const val MAX_SAFE = 9_007_199_254_740_991L
private val identifier = Regex("[a-zA-Z0-9_-]{1,128}")

@Serializable
data class Scope(val stationId: String, val controllerId: String, val sessionId: String) {
    init { require(listOf(stationId, controllerId, sessionId).all(identifier::matches)) }
}

@Serializable enum class Lens { FRONT, REAR }
@Serializable enum class StopReason { MANUAL, EXPIRED, STORAGE, THERMAL, FAILED }
@Serializable enum class Code { DENIED, CLOCK, FUTURE, EXPIRED, CONFLICT, STALE, FAILED }

@Serializable
data class Clip(val clipId: String, val lens: Lens) {
    init { require(identifier.matches(clipId)) }
}

@Serializable
data class Recording(
    val recordingId: String,
    val current: Clip? = null,
    val completed: List<Clip>,
    val deadlineMs: Long? = null,
    val reason: StopReason? = null
) {
    init {
        require(identifier.matches(recordingId))
        require((current == null) == (reason != null))
        require(deadlineMs == null || deadlineMs in 1..MAX_SAFE)
        val clips = completed + listOfNotNull(current)
        require(clips.distinctBy { it.clipId }.size == clips.size)
    }
}

@Serializable
data class Status(
    val lens: Lens,
    val liveView: Boolean,
    val intercom: Boolean,
    val recording: Recording? = null
) {
    init { require(recording?.current == null || recording.current.lens == lens) }
}

@Serializable
data class Snapshot(val revision: Long, val status: Status) {
    init { require(revision in 0..MAX_SAFE) }
}

@Serializable
sealed interface Command {
    @Serializable @SerialName("readStatus")
    data object ReadStatus : Command

    @Serializable @SerialName("liveView")
    data class LiveView(val enabled: Boolean) : Command

    @Serializable @SerialName("intercom")
    data class Intercom(val enabled: Boolean) : Command

    @Serializable @SerialName("startRecording")
    data class StartRecording(val durationMs: Long? = null) : Command {
        init { require(durationMs == null || durationMs in 1..MAX_SAFE) }
    }

    @Serializable @SerialName("stopRecording")
    data class StopRecording(val recordingId: String) : Command {
        init { require(identifier.matches(recordingId)) }
    }

    @Serializable @SerialName("switchLens")
    data class SwitchLens(val lens: Lens, val recordingId: String? = null) : Command {
        init { require(recordingId == null || identifier.matches(recordingId)) }
    }

    @Serializable @SerialName("deleteClip")
    data class DeleteClip(val recordingId: String, val clipId: String) : Command {
        init { require(identifier.matches(recordingId) && identifier.matches(clipId)) }
    }
}

@Serializable
sealed interface Message {
    val v: Int
    val scope: Scope
}

@Serializable @SerialName("request")
data class Request(
    override val v: Int,
    override val scope: Scope,
    val requestId: String,
    val baseRevision: Long,
    val issuedAtMs: Long,
    val expiresAtMs: Long,
    val command: Command
) : Message {
    init {
        require(v == 1 && identifier.matches(requestId))
        require(baseRevision in 0 until MAX_SAFE)
        require(issuedAtMs in 0..MAX_SAFE && expiresAtMs in 1..MAX_SAFE)
        require(expiresAtMs - issuedAtMs in 1..30_000)
    }
}

@Serializable @SerialName("state")
data class State(override val v: Int, override val scope: Scope, val snapshot: Snapshot) : Message {
    init { require(v == 1) }
}

@Serializable
sealed interface Reply : Message {
    val requestId: String
}

@Serializable @SerialName("ack")
data class Ack(
    override val v: Int,
    override val scope: Scope,
    override val requestId: String,
    val snapshot: Snapshot
) : Reply {
    init { require(v == 1 && identifier.matches(requestId)) }
}

@Serializable @SerialName("error")
data class Rejection(
    override val v: Int,
    override val scope: Scope,
    override val requestId: String,
    val code: Code
) : Reply {
    init { require(v == 1 && identifier.matches(requestId)) }
}

fun Message.toJson(): JsonElement = Json.encodeToJsonElement<Message>(this)

fun decodeMessage(value: JsonElement): Message {
    val message = Json.decodeFromJsonElement<Message>(value)
    // Do not accept coerced primitive types or explicit nulls for omitted fields.
    require(message.toJson() == value)
    return message
}
