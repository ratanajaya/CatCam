package com.catcam.station

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import com.catcam.shared.PairProbe
import com.catcam.shared.StationMedia
import java.io.File
import java.time.Duration
import java.util.UUID
import kotlin.math.*

class StationPairProbe : PairProbe() {
    override fun counters(source: StationMedia) = (source as CameraMedia).let { it.callerFrames to it.callerAudio }

    // The uplink cancels speaker echo. Sample the phone mic separately for the
    // PC's 997 Hz tone and nearby noise, retaining only the two levels in dBFS.
    override fun speakerTone(): String {
        if (targetContext.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return "denied"
        val input = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.UNPROCESSED)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(19200).build()
        val samples = ShortArray(4800)
        fun level(hz: Int): Double {
            val step = 2 * PI * hz / 48000
            var x = 0.0
            var y = 0.0
            for (i in samples.indices) {
                x += samples[i] * cos(step * i)
                y += samples[i] * sin(step * i)
            }
            return 20 * log10(max(1e-9, 2 * hypot(x, y) / samples.size / 32768))
        }
        try {
            input.startRecording()
            val levels = List(6) {
                check(input.read(samples, 0, samples.size) == samples.size)
                level(997) to (level(897) + level(1097)) / 2
            }.drop(1)
            return "${levels.map { it.first }.sorted()[2].roundToInt()}/${levels.map { it.second }.sorted()[2].roundToInt()}"
        } finally {
            samples.fill(0)
            input.release()
        }
    }

    override fun withRecording(block: (StationMedia) -> Unit) {
        val directory = File(targetContext.cacheDir, "live-test/${UUID.randomUUID()}")
        CameraMedia(targetContext, directory).use { source ->
            val recording = if (controls) null else source.recorder.start(duration = Duration.ofSeconds(150))
            try {
                block(source)
                val current = checkNotNull(source.recorder.state())
                if (controls) {
                    check(current.reason == com.catcam.media.StopReason.MANUAL)
                    check(current.completed.map { it.lens } == listOf(com.catcam.media.Lens.FRONT, com.catcam.media.Lens.REAR))
                } else check(recording == current)
                val clips = source.recorder.stop(current.id).completed
                check(clips.size == if (controls) 2 else 1)
                check(directory.listFiles()?.size == if (extended) 2 else if (controls) 3 else 1)
                for (clip in clips) {
                    check(clip.file.length() > 0)
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(clip.file.path)
                        check(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
                        check(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) == clip.lens.width.toString())
                        check(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT) == clip.lens.height.toString())
                        check(retriever.frameAtTime != null)
                    } finally {
                        retriever.release()
                    }
                }
            } finally {
                source.recorder.close()
                // A timer can leave a finalized file from an earlier recording in this run.
                if (directory.exists()) {
                    for (file in checkNotNull(directory.listFiles())) check(file.isFile && file.delete())
                    check(directory.delete())
                }
            }
        }
    }
}
