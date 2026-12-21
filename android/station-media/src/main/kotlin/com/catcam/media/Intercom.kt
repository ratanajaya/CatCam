package com.catcam.media

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import java.util.concurrent.atomic.AtomicInteger

/** Incoming video has only a display sink. Audio playout belongs to WebRTC. */
class Intercom(context: Context, private val capture: StationCapture, display: VideoSink) : AutoCloseable {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val previousMode = manager.mode
    @Suppress("DEPRECATION")
    private val previousSpeaker = if (Build.VERSION.SDK_INT < 31) manager.isSpeakerphoneOn else false
    private val frames = AtomicInteger()
    private val sink = VideoSink {
        display.onFrame(it)
        frames.incrementAndGet()
    }
    private var track: VideoTrack? = null
    private var closed = false
    val displayedFrames get() = frames.get()

    init {
        try {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= 31) {
                val speaker = manager.availableCommunicationDevices.first {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                }
                check(manager.setCommunicationDevice(speaker))
            } else {
                @Suppress("DEPRECATION")
                manager.isSpeakerphoneOn = true
            }
            capture.intercom(true)
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    @Synchronized fun incoming(video: VideoTrack) {
        if (closed) return
        track?.removeSink(sink)
        track = video
        video.addSink(sink)
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        track?.removeSink(sink)
        capture.intercom(false)
        if (Build.VERSION.SDK_INT >= 31) manager.clearCommunicationDevice()
        else {
            @Suppress("DEPRECATION")
            manager.isSpeakerphoneOn = previousSpeaker
        }
        manager.mode = previousMode
    }
}
