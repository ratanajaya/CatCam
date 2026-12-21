package com.catcam.media

import android.media.*
import android.media.MediaCodec.*
import android.media.MediaFormat.*
import android.view.Surface
import org.webrtc.*
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue

private const val RATE = 48000
private const val AAC = MIMETYPE_AUDIO_AAC
private const val AVC = MIMETYPE_VIDEO_AVC

internal class Mp4Encoder(private val camera: StationCapture) : CaptureSink, Encoder {
    private lateinit var muxer: MediaMuxer
    private var started = false
    private val pending = mutableListOf<Packet>()
    private val renderer = EglRenderer("MP4")
    private class Block(val data: ByteArray, val timeNs: Long)
    private val pcm = ArrayBlockingQueue<Block>(100)
    private val video = Track()
    private val audio = Track()
    @Volatile private var epoch = 0L
    @Volatile private var overflow = false

    override fun onFrame(frame: VideoFrame) {
        if (epoch == 0L) return
        // Keep the sensor resolution and put the rotation in the container.
        renderer.onFrame(VideoFrame(frame.buffer, 0, System.nanoTime() - epoch))
    }

    override fun onPcm(data: ByteArray) {
        if (!pcm.offer(Block(data, System.nanoTime()))) overflow = true
    }

    override fun write(file: File, ready: () -> Unit, stopping: () -> Boolean) {
        muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            encodeTracks(ready, stopping)
            check(started && video.count > 0 && audio.count > 0) { "No playable tracks" }
            muxer.stop()
        } finally {
            muxer.release()
        }
    }

    private fun encodeTracks(ready: () -> Unit, stopping: () -> Boolean) {
        val lens = camera.lens
        val format = createVideoFormat(AVC, lens.width, lens.height).apply {
            setInteger(KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(KEY_BIT_RATE, if (lens == Lens.FRONT) 4_000_000 else 8_000_000)
            setInteger(KEY_FRAME_RATE, 30)
            setInteger(KEY_I_FRAME_INTERVAL, 1)
        }
        val sound = createAudioFormat(AAC, RATE, 1).apply {
            setInteger(KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(KEY_BIT_RATE, 96_000)
        }
        val hw = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.first {
            it.isEncoder && it.isHardwareAccelerated && AVC in it.supportedTypes &&
                it.getCapabilitiesForType(AVC).isFormatSupported(format)
        }
        val v = MediaCodec.createByCodecName(hw.name)
        try {
            val a = MediaCodec.createEncoderByType(AAC)
            try {
                v.configure(format, null, null, CONFIGURE_FLAG_ENCODE)
                a.configure(sound, null, null, CONFIGURE_FLAG_ENCODE)
                val surface = v.createInputSurface()
                try {
                    v.start()
                    a.start()
                    encode(v, a, surface, ready, stopping)
                    v.stop()
                    a.stop()
                } finally {
                    surface.release()
                }
            } finally {
                a.release()
            }
        } finally {
            v.release()
        }
    }

    private fun encode(v: MediaCodec, a: MediaCodec, surface: Surface, ready: () -> Unit, stopping: () -> Boolean) {
        renderer.init(camera.egl, EglBase.CONFIG_RECORDABLE, GlRectDrawer(), true)
        try {
            renderer.createEglSurface(surface)
            camera.record(this)
            try {
                // Warm up the mic before starting either timeline.
                val first = checkNotNull(pcm.poll(2, java.util.concurrent.TimeUnit.SECONDS)) { "Microphone startup failed" }
                epoch = first.timeNs
                val clock = AudioClock()
                muxer.setOrientationHint(camera.rotation)
                while (!stopping()) {
                    video.drain(v)
                    audio.drain(a)
                    if (video.count > 0 && audio.count > 0) ready()
                    check(System.nanoTime() - epoch - video.lastUs * 1000 < 3_000_000_000L) {
                        "Camera or video encoder stalled"
                    }
                    val block = checkNotNull(pcm.poll(1, java.util.concurrent.TimeUnit.SECONDS)) {
                        "Missing microphone samples"
                    }
                    val index = a.dequeueInputBuffer(100_000)
                    check(index >= 0 && !overflow) { "Audio encoder stalled" }
                    val data = block.data
                    val pts = clock.advance((block.timeNs - epoch) / 1000, data.size / 2)
                    a.getInputBuffer(index)!!.put(data)
                    a.queueInputBuffer(index, 0, data.size, pts, 0)
                }
                val index = a.dequeueInputBuffer(100_000)
                check(index >= 0)
                a.queueInputBuffer(index, 0, 0, clock.nextUs, BUFFER_FLAG_END_OF_STREAM)
            } finally {
                camera.record(null)
            }
        } finally {
            renderer.release()
        }
        v.signalEndOfInputStream()
        video.drain(v, true)
        audio.drain(a, true)
    }

    // Buffer just the codec startup interval. The worker is the only muxer writer.
    private fun submit(track: Track, buffer: ByteBuffer, info: BufferInfo) {
        if (!started && video.index >= 0 && audio.index >= 0) {
            muxer.start()
            started = true
            for (packet in pending) {
                muxer.writeSampleData(packet.track.index, ByteBuffer.wrap(packet.bytes), packet.info)
            }
            pending.clear()
        }
        if (started) {
            muxer.writeSampleData(track.index, buffer, info)
        } else {
            check(pending.size < 150) { "Timed out waiting for both codec formats" }
            val bytes = ByteArray(info.size)
            buffer.get(bytes)
            info.offset = 0
            pending.add(Packet(track, bytes, info))
        }
        track.lastUs = info.presentationTimeUs
        track.count++
    }

    private class Packet(val track: Track, val bytes: ByteArray, val info: BufferInfo)

    private inner class Track {
        var index = -1
        var count = 0
        var lastUs = 0L

        fun drain(codec: MediaCodec, finish: Boolean = false) {
            while (true) {
                val info = BufferInfo()
                val output = codec.dequeueOutputBuffer(info, if (finish) 2_000_000 else 0)
                when (output) {
                    INFO_TRY_AGAIN_LATER -> {
                        check(!finish) { "Encoder did not finish" }
                        return
                    }
                    INFO_OUTPUT_FORMAT_CHANGED -> index = muxer.addTrack(codec.outputFormat)
                    else -> if (output >= 0) {
                        if (info.size > 0 && info.flags and BUFFER_FLAG_CODEC_CONFIG == 0) {
                            submit(this, codec.getOutputBuffer(output)!!, info)
                        }
                        codec.releaseOutputBuffer(output, false)
                        if (info.flags and BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }
    }
}
