package com.catcam.shared

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.journeyapps.barcodescanner.BarcodeEncoder

internal data class PairCode(val stationId: String, val challenge: String) {
    init {
        require(stationId.matches(Regex("[a-zA-Z0-9_-]{1,128}")))
        require(challenge.matches(Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")))
    }

    fun bitmap(): Bitmap = BarcodeEncoder().encodeBitmap(
        "catcam:1:$stationId:$challenge", BarcodeFormat.QR_CODE, 640, 640)

    companion object {
        fun parse(value: String): PairCode {
            val parts = value.split(':', limit = 4)
            require(parts.size == 4 && parts[0] == "catcam" && parts[1] == "1")
            return PairCode(parts[2], parts[3])
        }

        fun decode(image: Bitmap): PairCode {
            val pixels = IntArray(image.width * image.height)
            image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
            val source = RGBLuminanceSource(image.width, image.height, pixels)
            return parse(QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text)
        }
    }
}
