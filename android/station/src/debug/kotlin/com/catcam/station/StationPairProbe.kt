package com.catcam.station

import android.media.MediaMetadataRetriever
import com.catcam.shared.PairProbe
import com.catcam.shared.StationMedia
import java.io.File
import java.time.Duration
import java.util.UUID

class StationPairProbe : PairProbe() {
    override fun counters(source: StationMedia) = (source as CameraMedia).let { it.callerFrames to it.callerAudio }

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
