package com.catcam.shared

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Implemented only by the Station. No device-management receiver in the Controller. */
interface StationPolicy {
    val enrolled: Boolean
    val locked: Boolean
    val ready: Boolean
    suspend fun enter()
    suspend fun resume()
    fun exit()
}

internal object AdminCode {
    private val random = SecureRandom()
    fun recovery() = buildString { repeat(20) { append(random.nextInt(10)) } }
    fun validPin(pin: String) = pin.matches(Regex("[0-9]{6,12}")) && pin.toSet().size > 1

    private fun derive(value: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(value.toCharArray(), salt, 600_000, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    fun encode(value: String): String {
        val salt = ByteArray(16).also(random::nextBytes)
        return Base64.getEncoder().encodeToString(salt + derive(value, salt))
    }

    fun matches(value: String, verifier: String): Boolean {
        val data = Base64.getDecoder().decode(verifier)
        require(data.size == 48)
        return MessageDigest.isEqual(data.copyOfRange(16, 48), derive(value, data.copyOfRange(0, 16)))
    }

    fun delayMs(failures: Int): Long = when {
        failures < 3 -> 0L
        failures < 6 -> 30_000L
        else -> 300_000L
    }
}

internal class Administrator(context: Context) {
    private val prefs = context.getSharedPreferences("station-admin", Context.MODE_PRIVATE)
    val configured get() = prefs.contains("pin") && prefs.contains("recovery")

    fun prepare(pin: String, recovery: String) {
        require(!configured && AdminCode.validPin(pin) && recovery.matches(Regex("[0-9]{20}")))
        val first = AdminCode.encode(pin)
        val second = AdminCode.encode(recovery)
        check(prefs.edit().putString("pin", first).putString("recovery", second).commit())
    }

    /** Called on a worker. Lockouts are persisted across activity and process restarts. */
    @Synchronized fun verify(value: String, allowRecovery: Boolean): Boolean {
        val now = System.currentTimeMillis()
        val wait = prefs.getLong("retry", 0) - now
        if (wait in 1..300_000) return false
        val key = if (allowRecovery && value.length == 20) "recovery" else "pin"
        val valid = value.isNotEmpty() && AdminCode.matches(value, checkNotNull(prefs.getString(key, null)))
        val count = if (valid) 0 else (prefs.getInt("failures", 0) + 1).coerceAtMost(6)
        check(prefs.edit().putInt("failures", count).putLong("retry", now + AdminCode.delayMs(count)).commit())
        return valid
    }

    fun clear() { check(prefs.edit().clear().commit()) }
}
