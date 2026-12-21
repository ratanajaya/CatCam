package com.catcam.station

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import org.webrtc.EglBase
import org.webrtc.SurfaceViewRenderer
import java.util.concurrent.CountDownLatch

class PreviewActivity : Activity() {
    val egl = EglBase.create()
    lateinit var view: SurfaceViewRenderer
    val visible = CountDownLatch(1)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_SECURE)
        view = SurfaceViewRenderer(this)
        view.init(egl.eglBaseContext, null)
        setContentView(view)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) visible.countDown()
    }

    override fun onDestroy() {
        view.release()
        egl.release()
        super.onDestroy()
    }
}
