package com.catcam.shared

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

// The USB installer exchanges public IDs only. Authorization lives on the server.
// android.permission.DUMP restricts this explicit broadcast to privileged callers.
class InstallationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.catcam.INSTALL" || !isOrderedBroadcast) return
        val device = context.getSharedPreferences("catcam-device", Context.MODE_PRIVATE)
        val uid = device.getString("uid", null) ?: return
        val prefs = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)
        val current = prefs.getString("station", null)
        val target = intent.getStringExtra("station")
        if (target != null) {
            if (context.packageName != "com.catcam.controller" ||
                !canConfigure(uid, intent.getStringExtra("controller"), current, target)) return
            if (!prefs.edit().putString("station", target).commit()) return
        }
        resultData = "catcam/$uid/${target ?: current ?: ""}"
    }
}

internal fun canConfigure(uid: String, expected: String?, current: String?, target: String) =
    uid == expected && uid != target && (current == null || current == target) &&
        target.matches(Regex("[a-zA-Z0-9_-]{1,128}"))
