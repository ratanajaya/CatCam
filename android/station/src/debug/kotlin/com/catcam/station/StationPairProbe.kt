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
            val file = checkNotNull(recording.current).file
            try {
                block(source)
                check(recording == source.recorder.state())
                val clip = source.recorder.stop(recording.id).completed.single()
                check(clip.file == file && file.length() > 0)
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.path)
                    check(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
                    check(retriever.frameAtTime != null)
                } finally {
                    retriever.release()
                }
            } finally {
                source.recorder.close()
                check(!file.exists() || file.delete())
            }
        }
    }
}
