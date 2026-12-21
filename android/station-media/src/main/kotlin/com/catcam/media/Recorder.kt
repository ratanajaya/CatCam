package com.catcam.media

import android.content.Context
import java.time.Duration
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread

internal fun interface Encoder {
    fun write(file: File, ready: () -> Unit, stopping: () -> Boolean)
}

enum class StopReason { MANUAL, EXPIRED, STORAGE, THERMAL, FAILED }

data class Clip(val id: UUID, val lens: Lens, val file: File)
data class Recording(
    val id: UUID,
    val current: Clip?,
    val deadlineMs: Long?,
    val completed: List<Clip> = emptyList(),
    val reason: StopReason? = null
)

/** Serialize commands, never media callbacks. The writer owns both codecs and the muxer. */
class Recorder internal constructor(
    private val directory: File,
    private val lens: () -> Lens,
    private val limits: Limits,
    private val encoder: () -> Encoder,
    private val select: (Lens) -> Unit
) : AutoCloseable {
    constructor(context: Context, capture: StationCapture, directory: File = File(context.filesDir, "recordings")) :
        this(directory, { capture.lens }, Limits(context.applicationContext, directory), { Mp4Encoder(capture) }, capture::select)

    private val starts = mutableMapOf<UUID, UUID>()

    private var session: Recording? = null
    private var worker: Writer? = null

    fun safety() = limits.safety()

    @Synchronized fun state(): Recording? {
        val current = worker
        if (current != null && current.finished.isDone) finish(current)
        return session
    }

    @Synchronized fun start(requestId: UUID = UUID.randomUUID(), duration: Duration? = null): Recording {
        val active = state()
        starts[requestId]?.let { previous ->
            require(active?.id == previous) { "Stale start" }
            return checkNotNull(active)
        }
        check(active?.current == null) { "Already recording" }
        val deadline = limits.deadline(duration)
        val id = UUID.randomUUID()
        starts[requestId] = id
        return open(Recording(id, null, deadline))
    }

    private fun open(recording: Recording): Recording {
        val clipId = UUID.randomUUID()
        val clip = Clip(clipId, lens(), File(directory, "${recording.id}-$clipId.mp4"))
        val blocked = if (directory.isDirectory || directory.mkdirs()) limits.reason(recording.deadlineMs)
            else StopReason.FAILED
        if (blocked != null) {
            return recording.copy(current = null, reason = blocked).also { session = it }
        }
        val next = Writer(clip, recording.deadlineMs)
        session = recording.copy(current = clip)
        worker = next
        next.launch()
        if (!next.ready.get()) finish(next)
        return checkNotNull(session)
    }

    @Synchronized fun stop(id: UUID): Recording {
        val active = requireNotNull(state())
        require(id == active.id) { "Wrong recording ID" }
        worker?.let {
            it.stop = true
            finish(it)
        }
        return checkNotNull(session)
    }

    @Synchronized fun switchLiveLens(id: UUID?, target: Lens) {
        val active = state()?.takeIf { it.current != null }
        require(id == active?.id) { "Recording changed" }
        if (active == null) select(target) else switchLens(active.id, target)
    }

    @Synchronized fun switchLens(id: UUID, target: Lens): Recording {
        val active = requireNotNull(state())
        require(id == active.id)
        if (active.current == null || active.current.lens == target) return active
        val saved = stop(id)
        if (saved.reason != StopReason.MANUAL) return saved
        limits.reason(saved.deadlineMs)?.let { reason ->
            return saved.copy(reason = reason).also { session = it }
        }
        try {
            select(target)
        } catch (failure: Exception) {
            return saved.copy(reason = StopReason.FAILED).also { session = it }
        }
        return open(saved.copy(reason = null))
    }

    private fun finish(writer: Writer) {
        val previous = checkNotNull(session)
        val reason = writer.finished.get()
        val saved = if (reason == StopReason.FAILED) previous.completed
            else previous.completed + writer.clip
        session = previous.copy(current = null, completed = saved, reason = reason)
        worker = null
    }

    @Synchronized override fun close() {
        session?.let { stop(it.id) }
    }

    private inner class Writer(val clip: Clip, val deadline: Long?) {
        val ready = CompletableFuture<Boolean>()
        val finished = CompletableFuture<StopReason>()
        @Volatile var stop = false

        fun launch() = thread(name = "StationMP4") {
            val temporary = File(directory, "${clip.file.name}.part")
            try {
                check(temporary.createNewFile())
                var reason: StopReason? = null
                var nextPoll = 0L
                encoder().write(temporary, { ready.complete(true) }) {
                    val now = limits.now()
                    if (now >= nextPoll || (deadline != null && now >= deadline)) {
                        reason = limits.reason(deadline)
                        nextPoll = now + 250
                    }
                    stop || reason != null
                }
                check(temporary.length() > 0 && !clip.file.exists() && temporary.renameTo(clip.file))
                finished.complete(reason ?: StopReason.MANUAL)
            } catch (failure: Exception) {
                temporary.delete()
                finished.complete(StopReason.FAILED)
            } finally {
                ready.complete(false)
            }
        }
    }
}
