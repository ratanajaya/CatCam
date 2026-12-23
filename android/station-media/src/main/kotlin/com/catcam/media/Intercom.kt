package com.catcam.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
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
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setOnAudioFocusChangeListener { change ->
            synchronized(this) {
                if (!closed) capture.muteSpeaker(change != AudioManager.AUDIOFOCUS_GAIN)
            }
        }.build()
    private var raisedVolume: Pair<Int, Int>? = null
    private val frames = AtomicInteger()
    private val sink = VideoSink {
        display.onFrame(it)
        frames.incrementAndGet()
    }
    private var track: VideoTrack? = null
    private var closed = false
    val displayedFrames get() = frames.get()

    init {
        check(manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        try {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            selectSpeaker()
            capture.intercom(true)
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    @Suppress("DEPRECATION")
    private fun selectSpeaker() {
        if (Build.VERSION.SDK_INT >= 31) {
            val speaker = manager.availableCommunicationDevices.first {
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            }
            check(manager.setCommunicationDevice(speaker))
        } else manager.isSpeakerphoneOn = true
    }

    @Suppress("DEPRECATION")
    private fun onSpeaker() = if (Build.VERSION.SDK_INT >= 31) {
        manager.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    } else manager.isSpeakerphoneOn

    fun awaitPlayout(volume: Int): Boolean {
        if (!capture.awaitPlayout()) return false
        // The route request is asynchronous and can be superseded when AudioTrack opens.
        if (!onSpeaker()) {
            selectSpeaker()
            for (attempt in 1..15) {
                if (onSpeaker()) break
                Thread.sleep(50)
            }
            if (!onSpeaker()) return false
        }
        ensureAudible(volume)
        return true
    }

    fun ensureAudible(volume: Int) {
        // WebRTC gain cannot raise Android's separate in-call volume from minimum.
        if (volume == 0 || manager.isVolumeFixed || raisedVolume != null) return
        val stream = AudioManager.STREAM_VOICE_CALL
        val before = manager.getStreamVolume(stream)
        val minimum = manager.getStreamMinVolume(stream)
        if (before > minimum) return
        val target = (minimum + manager.getStreamMaxVolume(stream) + 1) / 2
        try {
            manager.setStreamVolume(stream, target, 0)
            raisedVolume = before to target
        } catch (_: SecurityException) {
            // Device policy can restrict volume changes even when speaker routing works.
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
        capture.muteSpeaker(false)
        try {
            raisedVolume?.let { (before, target) ->
                val stream = AudioManager.STREAM_VOICE_CALL
                // Leave any manual volume change made during the call in place.
                if (onSpeaker() && manager.getStreamVolume(stream) == target) manager.setStreamVolume(stream, before, 0)
            }
        } catch (_: SecurityException) {
            // Still release routing and focus if the volume policy changed mid-call.
        } finally {
            if (Build.VERSION.SDK_INT >= 31) manager.clearCommunicationDevice()
            else {
                @Suppress("DEPRECATION")
                manager.isSpeakerphoneOn = previousSpeaker
            }
            manager.mode = previousMode
            manager.abandonAudioFocusRequest(focus)
        }
    }
}
