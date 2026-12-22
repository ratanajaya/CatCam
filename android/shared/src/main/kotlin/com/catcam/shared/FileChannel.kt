package com.catcam.shared

import android.media.MediaDataSource
import android.os.SystemClock
import kotlinx.serialization.json.Json
import org.webrtc.DataChannel
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Stop-and-wait. No filesystem or blocking calls on the WebRTC signaling thread. */
internal class FileChannel(private val wire: DataChannel, private val store: ClipStore?) :
    DataChannel.Observer, ClipReader, AutoCloseable {
    private val packets = ArrayBlockingQueue<ByteArray>(2)
    private val sequence = AtomicLong()
    @Volatile private var validUntil = 0L
    @Volatile private var closed = false
    private val writeLock = Any()
    private val worker: Thread?

    init {
        wire.registerObserver(this)
        worker = if (store == null) null else thread(name = "StationFiles") {
            while (!closed) {
                val packet = packets.take()
                if (closed) break
                val request = runCatching { Json.decodeFromString<FileRequest>(packet.decodeToString()) }
                    .getOrNull() ?: continue
                val data = runCatching { checkNotNull(store).respond(request, ::authorized) }.getOrNull()
                if (authorized()) {
                    val response = ByteBuffer.allocate(8 + (data?.size ?: 0))
                    response.putLong(request.seq)
                    if (data != null) response.put(data)
                    response.flip()
                    send(response, true)
                }
            }
        }
    }

    fun authorize(until: Long) { validUntil = until }
    private fun authorized() = !closed && SystemClock.elapsedRealtime() < validUntil
    override fun onStateChange() {}
    override fun onBufferedAmountChange(previous: Long) {}
    override fun onMessage(buffer: DataChannel.Buffer) {
        val server = store != null
        if (closed || buffer.binary == server || (server && !authorized())) return
        if (buffer.data.remaining() !in 1..(if (server) 512 else RANGE + 8)) return
        packets.offer(ByteArray(buffer.data.remaining()).also { buffer.data.get(it) })
    }

    private fun send(data: ByteBuffer, binary: Boolean) = synchronized(writeLock) {
        !closed && wire.state() == DataChannel.State.OPEN && wire.bufferedAmount() < RANGE * 2L &&
            wire.send(DataChannel.Buffer(data, binary))
    }

    @Synchronized override fun fetch(action: FileAction, name: String, offset: Long): ByteArray {
        val id = sequence.incrementAndGet()
        val request = Json.encodeToString(FileRequest(id, action, name, offset))
        check(store == null && send(ByteBuffer.wrap(request.encodeToByteArray()), false))
        val until = SystemClock.elapsedRealtime() + if (action == FileAction.HASH) 120_000 else 8000
        while (!closed) {
            val timeout = until - SystemClock.elapsedRealtime()
            val packet = packets.poll(timeout, TimeUnit.MILLISECONDS) ?: break
            if (packet.size < 8) break
            if (ByteBuffer.wrap(packet).long == id) {
                if (packet.size == 8) throw IOException("Clip unavailable")
                return packet.copyOfRange(8, packet.size)
            }
        }
        throw IOException("Transfer interrupted")
    }

    override fun close() {
        synchronized(writeLock) {
            closed = true
            wire.unregisterObserver()
            wire.dispose()
        }
        packets.clear()
        packets.offer(ByteArray(0))
        worker?.join(1000)
    }
}

/** Android's extractor may seek directly to the MP4 metadata at the end of a clip. */
internal class Preview(private val source: ClipReader, private val clip: SavedClip) : MediaDataSource() {
    private var start = 0L
    private var bytes = ByteArray(0)
    @Volatile private var closed = false
    override fun getSize() = clip.bytes
    override fun close() { closed = true }

    @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (closed || position < 0 || position >= clip.bytes) return -1
        if (size == 0) return 0
        try {
            if (position < start || position - start >= bytes.size) {
                bytes = source.read(clip, position)
                start = position
            }
            val index = (position - start).toInt()
            val count = minOf(size, bytes.size - index)
            bytes.copyInto(buffer, offset, index, index + count)
            return count
        } catch (failure: Exception) {
            throw IOException("Preview interrupted", failure)
        }
    }
}
