package com.catcam.shared

import android.content.Context
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class ApiError(val status: Int) : IOException()

internal fun postJson(url: String, body: JSONObject, device: String? = null,
                      form: String? = null): JSONObject {
    val request = URL(url).openConnection() as HttpURLConnection
    try {
        request.instanceFollowRedirects = false
        request.connectTimeout = 5000
        request.readTimeout = 8000
        request.doOutput = true
        request.setRequestProperty("Content-Type", if (form == null) "application/json"
            else "application/x-www-form-urlencoded")
        device?.let { request.setRequestProperty("Authorization", "Bearer $it") }
        request.outputStream.use { it.write((form ?: body.toString()).toByteArray()) }
        if (request.responseCode != 200) throw ApiError(request.responseCode)
        return JSONObject(request.inputStream.bufferedReader().use { it.readText() })
    } finally {
        request.disconnect()
    }
}

// Renew the installation identity silently across calls and restarts.
internal class DeviceIdentity(context: Context, private val alias: String) {
    private val prefs = context.getSharedPreferences(alias, Context.MODE_PRIVATE)
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(): SecretKey {
        (keyStore.getKey(alias, null) as SecretKey?)?.let { return it }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }

    fun save(token: String, uid: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == 12)
        val value = Base64.encodeToString(cipher.iv + cipher.doFinal(token.toByteArray()), Base64.NO_WRAP)
        check(prefs.edit().putString("refresh", value).putString("uid", uid).commit())
    }

    fun load(): String? {
        val bytes = Base64.decode(prefs.getString("refresh", null) ?: return null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
    }

    fun clear() {
        prefs.edit { clear() }
        keyStore.deleteEntry(alias)
    }
}

internal class PairApi(
    private val identity: DeviceIdentity,
    private val endpoint: String = BuildConfig.ENDPOINT,
    private val apiKey: String = BuildConfig.FIREBASE_KEY,
    private val accounts: String = "https://identitytoolkit.googleapis.com",
    private val refresh: String = "https://securetoken.googleapis.com"
) {
    private var cached: String? = null
    private var validUntil = 0L

    private fun login(action: String, body: JSONObject) =
        postJson("$accounts/v1/accounts:$action?key=$apiKey", body.put("returnSecureToken", true))

    @Synchronized internal fun deviceToken(): String {
        val now = SystemClock.elapsedRealtime()
        cached?.takeIf { now < validUntil }?.let { return it }
        val saved = identity.load()
        val result = if (saved == null) {
            login("signUp", JSONObject())
        } else {
            val form = "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(saved, "UTF-8")
            postJson("$refresh/v1/token?key=$apiKey", JSONObject(), form = form)
        }
        identity.save(result.getString(if (saved == null) "refreshToken" else "refresh_token"),
            result.getString(if (saved == null) "localId" else "user_id"))
        val token = result.getString(if (saved == null) "idToken" else "id_token")
        cached = token
        validUntil = now + 50 * 60_000
        return token
    }

    fun call(action: String, data: JSONObject = JSONObject()): JSONObject {
        val body = data.put("action", action)
        return authenticated(::deviceToken, { rejected ->
            synchronized(this) { if (cached == rejected) cached = null }
        }) { token -> postJson("$endpoint/v1", body, token) }
    }
}

// The service returns 401 before processing the operation. Never replay an
// ambiguous write after a timeout, or retry an authorization denial as a new user.
internal fun <T> authenticated(token: () -> String, invalidate: (String) -> Unit, send: (String) -> T): T {
    val first = token()
    return try {
        send(first)
    } catch (e: ApiError) {
        if (e.status != 401) throw e
        invalidate(first)
        send(token())
    }
}
