package com.catcam.media

enum class Lens(val width: Int, val height: Int) {
    FRONT(1280, 720), REAR(1920, 1080)
}

enum class Consumer { PREVIEW, LIVE, RECORD }

internal interface Sources {
    fun openCamera(lens: Lens)
    fun closeCamera()
    fun startMic()
    fun stopMic()
}

// All transitions run on the owner's monitor. Hardware callbacks never take it.
internal class CaptureOwners(private val sources: Sources, initial: Lens) : AutoCloseable {
    private val active = mutableSetOf<Consumer>()
    var lens = initial
        private set
    val camera get() = active.isNotEmpty()
    val mic get() = active.any { it != Consumer.PREVIEW }

    fun acquire(user: Consumer) {
        check(user !in active)
        if (!camera) sources.openCamera(lens)
        try {
            if (!mic && user != Consumer.PREVIEW) sources.startMic()
            active.add(user)
        } catch (failure: Throwable) {
            if (!camera) sources.closeCamera()
            throw failure
        }
    }

    fun release(user: Consumer) {
        val hadMic = mic
        if (!active.remove(user)) return
        try {
            if (hadMic && !mic) sources.stopMic()
        } finally {
            if (!camera) sources.closeCamera()
        }
    }

    fun select(next: Lens) {
        check(Consumer.RECORD !in active)
        if (next == lens) return
        if (camera) {
            sources.closeCamera()
            try {
                sources.openCamera(next)
            } catch (failure: Exception) {
                // Try to restore preview/live, but never silently resume recording.
                try {
                    sources.openCamera(lens)
                } catch (restore: Exception) {
                    failure.addSuppressed(restore)
                    close()
                }
                throw failure
            }
        }
        lens = next
    }

    override fun close() {
        active.toList().forEach(::release)
    }
}
