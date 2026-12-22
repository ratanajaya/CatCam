package com.catcam.shared

import android.app.Application
import android.os.Build
import android.os.Process
import android.util.Log
import org.webrtc.PeerConnectionFactory

open class CatCamApp : Application() {
    internal val deviceApi by lazy { PairApi(DeviceIdentity(this, "catcam-device")) }

    open fun stationPolicy(activity: android.app.Activity): StationPolicy? = null
    open fun stationMedia(): StationMedia? = null

    override fun onCreate() {
        super.onCreate()
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(this).createInitializationOptions()
        )
        if (!BuildConfig.DEBUG) return
        val factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
        factory.dispose()
        Log.i("CatCam", "$packageName Android ${Build.VERSION.RELEASE} " +
            "API ${Build.VERSION.SDK_INT} ${Build.SUPPORTED_ABIS.first()} " +
            "64bit=${Process.is64Bit()} WebRTC initialized")
    }
}
