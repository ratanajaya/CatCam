package com.catcam.station

import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics.*
import android.hardware.camera2.CameraManager
import android.media.MediaCodec
import android.media.MediaCodecList

internal fun inventory(manager: CameraManager) = buildString {
    for (id in manager.cameraIdList) {
        val c = manager.getCameraCharacteristics(id)
        val map = c[SCALER_STREAM_CONFIGURATION_MAP] ?: continue
        val facing = if (c[LENS_FACING] == LENS_FACING_FRONT) "front" else "rear"
        appendLine("$facing $id sensor=${c[SENSOR_ORIENTATION]} flash=${c[FLASH_INFO_AVAILABLE]} " +
            "AF=${c[CONTROL_AF_AVAILABLE_MODES]?.toList()} AE=${c[CONTROL_AE_AVAILABLE_MODES]?.toList()} " +
            "EV=${c[CONTROL_AE_COMPENSATION_RANGE]} maxZoom=${c[SCALER_AVAILABLE_MAX_DIGITAL_ZOOM]}")
        appendLine("AE fps=${c[CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES]?.toList()}")
        appendLine("Texture=${map.getOutputSizes(SurfaceTexture::class.java)?.toList()}")
        appendLine("Encoder=${map.getOutputSizes(MediaCodec::class.java)?.toList()}")
    }
    for (codec in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
        val types = codec.supportedTypes.filter { it.startsWith("video/") || it == "audio/mp4a-latm" }
        if (types.isNotEmpty() && !codec.isAlias) {
            appendLine("${codec.name} encode=${codec.isEncoder} hw=${codec.isHardwareAccelerated} $types")
        }
    }
}
