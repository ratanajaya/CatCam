package com.catcam.shared

/** Ceilings for the WebRTC sender only. Camera and MP4 formats are independent. */
internal enum class LiveQuality(val height: Int, val fps: Int, val kbps: Int) {
    LOW(180, 10, 350),
    STANDARD(360, 24, 1500),
    HIGH(720, 30, 3000);

    val width get() = height * 16 / 9
    val label get() = "${height}p · $fps fps · $kbps kbps"
}

internal fun qualityReply(request: String, apply: (LiveQuality) -> Boolean): String {
    val quality = LiveQuality.entries.firstOrNull { it.name == request }
    return if (quality != null && apply(quality)) quality.name else "REJECTED"
}
