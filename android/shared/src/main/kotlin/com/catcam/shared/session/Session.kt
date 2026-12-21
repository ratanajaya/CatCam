package com.catcam.shared.session

/** Project a trusted time sample using elapsed time, independent of handset wall-clock edits. */
fun serverTimeMs(serverMs: Long, sampledAtMs: Long, elapsedMs: Long): Long? {
    if (serverMs !in 0..MAX_SAFE || sampledAtMs < 0 || elapsedMs < sampledAtMs) return null
    val age = elapsedMs - sampledAtMs
    return if (age <= 60_000 && age <= MAX_SAFE - serverMs) serverMs + age else null
}

private fun Command.targets(status: Status): Boolean {
    val activeId = status.recording?.takeIf { it.current != null }?.recordingId
    return when (this) {
        is Command.StartRecording -> activeId == null
        is Command.StopRecording -> activeId == recordingId
        is Command.SwitchLens -> activeId == recordingId
        else -> true
    }
}

/** One authorized transport session. Serialize calls with Station media events. */
class StationSession(private val scope: Scope, initial: Status) {
    private val history = mutableMapOf<String, Pair<Request, Reply>>()
    private var lastTime = 0L
    private var closed = false
    var snapshot = Snapshot(0, initial)
        private set

    fun close() {
        closed = true
        history.clear()
    }

    fun publish(status: Status): State {
        check(!closed)
        snapshot = Snapshot(snapshot.revision + 1, status)
        return State(1, scope, snapshot)
    }

    fun handle(request: Request, authorized: Boolean, nowMs: Long?, execute: (Command) -> Status): Reply {
        fun reject(code: Code) = Rejection(1, request.scope, request.requestId, code)
        if (closed || !authorized || request.scope != scope) return reject(Code.DENIED)
        if (nowMs == null || nowMs !in lastTime..MAX_SAFE) return reject(Code.CLOCK)
        lastTime = nowMs
        history.values.removeAll { it.first.expiresAtMs <= nowMs }
        if (nowMs < request.issuedAtMs) return reject(Code.FUTURE)
        if (nowMs >= request.expiresAtMs) return reject(Code.EXPIRED)
        history[request.requestId]?.let { (previous, reply) ->
            return if (previous == request) reply else reject(Code.CONFLICT)
        }

        val reply = when {
            request.baseRevision != snapshot.revision -> reject(Code.STALE)
            !request.command.targets(snapshot.status) -> reject(Code.CONFLICT)
            else -> try {
                val updated = publish(execute(request.command))
                Ack(1, scope, request.requestId, updated.snapshot)
            } catch (_: Exception) {
                // An effect may have happened. Retire this session and fetch actual state.
                close()
                return reject(Code.FAILED)
            }
        }
        history[request.requestId] = request to reply
        return reply
    }
}

/** A fresh scope starts empty. A timeout or disconnect retires it permanently. */
class ControllerSession(private val scope: Scope) {
    private var closed = false
    private var pending: Request? = null
    var snapshot: Snapshot? = null
        private set

    val ready: Boolean get() = !closed && snapshot != null && pending == null

    fun close() {
        closed = true
        pending = null
        snapshot = null
    }

    fun begin(request: Request): Boolean {
        if (!ready || request.scope != scope || request.baseRevision != snapshot?.revision) return false
        pending = request
        return true
    }

    fun receive(message: Message): Boolean {
        if (closed || message.scope != scope) return false
        when (message) {
            is Request -> return false
            is State -> {
                if (message.snapshot.revision <= (snapshot?.revision ?: -1)) return false
                snapshot = message.snapshot
            }
            is Reply -> {
                val request = pending ?: return false
                if (message.requestId != request.requestId) return false
                when (message) {
                    is Rejection -> close()
                    is Ack -> {
                        if (message.snapshot.revision != request.baseRevision + 1) return false
                        pending = null
                        if (message.snapshot.revision > checkNotNull(snapshot).revision) snapshot = message.snapshot
                    }
                }
            }
        }
        return true
    }
}
