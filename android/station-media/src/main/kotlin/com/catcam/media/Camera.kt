package com.catcam.media

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.Rect
import android.hardware.camera2.*
import android.hardware.camera2.CameraCharacteristics as Info
import android.hardware.camera2.CaptureRequest as Request
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import org.webrtc.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS

data class Optics(
    val maxZoom: Int, val minExposure: Int, val maxExposure: Int, val flash: Boolean,
    val adjustableFocus: Boolean, val zoom: Int = 10, val exposure: Int = 0,
    val torch: Boolean = false, val infinity: Boolean = false
) {
    init {
        require(zoom in 10..maxZoom && exposure in minExposure..maxExposure)
        require(!torch || flash)
        require(!infinity || adjustableFocus)
    }
}

/** One repeating request and one texture for all consumers. Zoom is in tenths. */
internal class Camera(context: Context, egl: EglBase.Context, private val lens: Lens,
    private val consume: (VideoFrame) -> Unit) : AutoCloseable {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val facing = if (lens == Lens.FRONT) Info.LENS_FACING_FRONT else Info.LENS_FACING_BACK
    private val id = manager.cameraIdList.first { manager.getCameraCharacteristics(it)[Info.LENS_FACING] == facing }
    private val info = manager.getCameraCharacteristics(id)
    private val sensor = checkNotNull(info[Info.SENSOR_ORIENTATION])
    private val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    private val area = checkNotNull(info[Info.SENSOR_INFO_ACTIVE_ARRAY_SIZE])
    private val af = info[Info.CONTROL_AF_AVAILABLE_MODES] ?: intArrayOf()
    private val continuous = Request.CONTROL_AF_MODE_CONTINUOUS_VIDEO in af
    private val ev = info[Info.CONTROL_AE_COMPENSATION_RANGE]
    private val fps = info[Info.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES]?.filter { it.contains(30) }
        ?.minByOrNull { it.upper - it.lower }
    var optics = Optics(((info[Info.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM] ?: 1f) * 10).toInt(),
        ev?.lower ?: 0, ev?.upper ?: 0, info[Info.FLASH_INFO_AVAILABLE] == true,
        continuous && Request.CONTROL_AF_MODE_OFF in af && (info[Info.LENS_INFO_MINIMUM_FOCUS_DISTANCE] ?: 0f) > 0)
        private set
    private val helper = checkNotNull(SurfaceTextureHelper.create("StationCamera", egl))
    private val surface = Surface(helper.surfaceTexture)
    private val ready = CompletableFuture<Unit>()
    private val closed = CountDownLatch(1)
    @Volatile private var stopping = false
    @Volatile private var device: CameraDevice? = null
    @Volatile private var session: CameraCaptureSession? = null
    @Volatile var rotation = 0
        private set

    @Suppress("DEPRECATION")
    fun start(context: Context) {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            throw SecurityException("Camera permission required")
        helper.setTextureSize(lens.width, lens.height)
        val transform = Matrix().apply {
            preTranslate(.5f, .5f)
            if (lens == Lens.FRONT) preScale(-1f, 1f)
            preRotate(-sensor.toFloat())
            preTranslate(-.5f, -.5f)
        }
        helper.startListening { raw ->
            if (stopping) return@startListening
            val angle = (display?.rotation ?: 0) * 90
            rotation = (sensor + if (lens == Lens.FRONT) angle else 360 - angle) % 360
            val buffer = (raw.buffer as TextureBufferImpl).applyTransformMatrix(transform, lens.width, lens.height)
            val frame = VideoFrame(buffer, rotation, raw.timestampNs)
            try {
                ready.complete(Unit)
                consume(frame)
            } finally {
                frame.release()
            }
        }
        manager.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                device = camera
                if (stopping) return camera.close()
                try {
                    camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(value: CameraCaptureSession) {
                            if (stopping) return value.close()
                            session = value
                            try { repeatRequest(optics) } catch (e: Exception) { ready.completeExceptionally(e) }
                        }
                        override fun onConfigureFailed(value: CameraCaptureSession) {
                            ready.completeExceptionally(IllegalStateException("Camera setup failed"))
                        }
                    }, helper.handler)
                } catch (e: Exception) { ready.completeExceptionally(e) }
            }
            override fun onClosed(camera: CameraDevice) = closed.countDown()
            override fun onError(camera: CameraDevice, error: Int) = onDisconnected(camera)
            override fun onDisconnected(camera: CameraDevice) {
                ready.completeExceptionally(IllegalStateException("Camera unavailable"))
                camera.close()
            }
        }, helper.handler)
        ready.get(10, SECONDS)
    }

    private fun repeatRequest(next: Optics, callback: CameraCaptureSession.CaptureCallback? = null) {
        val request = checkNotNull(device).createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            addTarget(surface)
            fps?.let { set(Request.CONTROL_AE_TARGET_FPS_RANGE, it) }
            set(Request.CONTROL_AE_MODE, Request.CONTROL_AE_MODE_ON)
            if (ev != null) set(Request.CONTROL_AE_EXPOSURE_COMPENSATION, next.exposure)
            if (next.flash) set(Request.FLASH_MODE, if (next.torch) Request.FLASH_MODE_TORCH else Request.FLASH_MODE_OFF)
            if (next.infinity) {
                set(Request.CONTROL_AF_MODE, Request.CONTROL_AF_MODE_OFF)
                set(Request.LENS_FOCUS_DISTANCE, 0f)
            } else if (continuous) set(Request.CONTROL_AF_MODE, Request.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            val crop = Rect(area)
            crop.inset((area.width() - area.width() * 10 / next.zoom) / 2,
                (area.height() - area.height() * 10 / next.zoom) / 2)
            set(Request.SCALER_CROP_REGION, crop)
        }.build()
        checkNotNull(session).setRepeatingRequest(request, callback, helper.handler)
    }

    fun adjust(zoom: Int, exposure: Int, torch: Boolean, infinity: Boolean) {
        val next = optics.copy(zoom = zoom, exposure = exposure, torch = torch, infinity = infinity)
        val applied = CompletableFuture<Unit>()
        repeatRequest(next, object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(session: CameraCaptureSession, request: Request, result: TotalCaptureResult) {
                applied.complete(Unit)
            }
        })
        try {
            applied.get(2, SECONDS)
            optics = next
        } catch (failure: Exception) {
            repeatRequest(optics)
            throw failure
        }
    }

    override fun close() {
        stopping = true
        try {
            helper.stopListening()
            session?.close()
            device?.let { it.close(); check(closed.await(6, SECONDS)) { "Camera did not close" } }
        } finally {
            surface.release()
            helper.dispose()
        }
    }
}
