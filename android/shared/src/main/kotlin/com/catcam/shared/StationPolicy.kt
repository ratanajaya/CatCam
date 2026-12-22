package com.catcam.shared

/** Implemented only by the Station. No device-management receiver in the Controller. */
interface StationPolicy {
    val enrolled: Boolean
    val locked: Boolean
    val ready: Boolean
    suspend fun enter()
    suspend fun resume()
    fun exit()
}
