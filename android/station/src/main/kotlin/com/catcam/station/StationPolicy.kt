package com.catcam.station

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import com.catcam.shared.StationPolicy
import kotlinx.coroutines.delay

class StationAdmin : DeviceAdminReceiver()

/** Explicit local activation only. Never dismiss keyguard or restrict physical recovery. */
internal class DedicatedStation(private val activity: Activity) : StationPolicy {
    private val name = activity.packageName
    private val admin = ComponentName(activity, StationAdmin::class.java)
    private val home = ComponentName(name, "$name.StationHome")
    private val policy = activity.getSystemService(DevicePolicyManager::class.java)
    private val manager = activity.getSystemService(ActivityManager::class.java)
    private val keyguard = activity.getSystemService(KeyguardManager::class.java)
    private val prefs = activity.getSharedPreferences("station-mode", Context.MODE_PRIVATE)
    init {
        // Retire only the old PIN and recovery verifiers and their lockout state.
        activity.deleteSharedPreferences("station-admin")
    }

    override val enrolled get() = policy.isDeviceOwnerApp(name) && policy.isAdminActive(admin)
    override val locked get() = prefs.getBoolean("dedicated", false)
    override val ready get() = Build.MODEL == "RMX3760" && enrolled && !keyguard.isDeviceLocked &&
        listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).all {
            activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }

    private fun homeEnabled(enabled: Boolean) {
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        activity.packageManager.setComponentEnabledSetting(home, state, PackageManager.DONT_KILL_APP)
    }

    override suspend fun enter() {
        check(ready && !locked)
        check(prefs.edit().putBoolean("dedicated", true).commit())
        try {
            homeEnabled(true)
            val filter = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            policy.addPersistentPreferredActivity(admin, filter, home)
            policy.setLockTaskPackages(admin, arrayOf(name))
            policy.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS)
            resume()
        } catch (failure: Exception) {
            exit()
            throw failure
        }
    }

    override suspend fun resume() {
        if (!locked || keyguard.isDeviceLocked) return
        check(enrolled && policy.isLockTaskPermitted(name))
        if (manager.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_LOCKED) return
        activity.startLockTask()
        // Android posts the lock transition. An immediate read can still return NONE
        // and cause activation to undo a valid Home/allowlist configuration.
        repeat(40) {
            if (manager.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_LOCKED) return
            delay(50)
        }
        check(manager.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_LOCKED)
    }

    override fun exit() {
        if (enrolled) {
            policy.clearPackagePersistentPreferredActivities(admin, name)
            // Allowlist removal also exits a task started by an earlier activity instance.
            policy.setLockTaskPackages(admin, emptyArray())
        }
        homeEnabled(false)
        check(prefs.edit().putBoolean("dedicated", false).commit())
    }
}
