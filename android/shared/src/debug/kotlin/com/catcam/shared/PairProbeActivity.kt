package com.catcam.shared

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import android.widget.TextView

/** Visible capture host for instrumentation; never loads the user's pairing profile. */
class PairProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_SECURE)
        setContentView(TextView(this).apply { setText(R.string.media_verification_in_progress) })
    }
}
