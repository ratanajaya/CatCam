package com.catcam.station

import android.media.MediaMetadataRetriever
import com.catcam.shared.PairProbe
import com.catcam.shared.StationMedia
import java.io.File
import java.time.Duration

class StationPairProbe : PairProbe() {
    override fun withRecording(block: (StationMedia) -> Unit) {
        val directory = File(targetContext.cacheDir, "live-test")
        CameraMedia(targetContext, directory).use { source ->
            val recording = source.recorder.start(duration = Duration.ofSeconds(150))
            val first = checkNotNull(recording.current)
            try {
                block(source)
                val current = checkNotNull(source.recorder.state())
                if (controls) {
                    check(current.completed.single() == first && current.current?.lens == com.catcam.media.Lens.REAR)
                    check(current.deadlineMs == recording.deadlineMs)
                } else check(recording == current)
                val clips = source.recorder.stop(recording.id).completed
                check(clips.size == if (controls) 2 else 1)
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
                for (clip in checkNotNull(source.recorder.state()).completed) {
                    check(!clip.file.exists() || clip.file.delete())
                }
            }
        }
    }
}
