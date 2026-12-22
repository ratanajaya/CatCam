package com.catcam.shared

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.catcam.shared.session.Lens
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.webrtc.DataChannel
import org.webrtc.VideoSink
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

@Serializable
data class CameraSettings(
    val lens: Lens, val maxZoom: Int, val minExposure: Int, val maxExposure: Int,
    val flash: Boolean, val adjustableFocus: Boolean, val zoom: Int, val exposure: Int,
    val torch: Boolean, val infinity: Boolean
)

// Hardware-decoded frames carry texture IDs owned by the Station decoder's EGL share group.
class StationDisplay(internal val decoderContext: org.webrtc.EglBase.Context) {
    var caller by mutableStateOf(false)
    var brightness by mutableStateOf(-1)
    var dimIdle by mutableStateOf(false)
    var live by mutableStateOf(false)
    private var sink: VideoSink? = null
    @Synchronized fun attach(next: VideoSink?) { sink = next }
    val video = VideoSink { frame -> synchronized(this) { sink?.onFrame(frame) } }
}

internal enum class Setting { ZOOM, EXPOSURE, TORCH, INFINITY, MIC, SPEAKER, BRIGHTNESS, DIM_IDLE, RESTART }
internal enum class Network { WIFI, MOBILE, ETHERNET, OTHER, OFFLINE }
enum class Event { CONNECTED, LOST, LIVE, RECORDING, STOPPED, CALL, HANGUP, DELETED, CHANGED, REJECTED, RESTARTING }
@Serializable internal data class Entry(val event: Event, val at: Long)

/** A fixed vocabulary keeps identifiers, peer input, exceptions and media out of diagnostics. */
internal class Diagnostics {
    private val entries = ArrayDeque<Entry>()
    fun add(event: Event) {
        if (entries.size == 12) entries.removeFirst()
        entries.addLast(Entry(event, System.currentTimeMillis()))
    }
    fun recent() = entries.toList()
}

@Serializable internal data class Change(val setting: Setting, val value: Int, val lens: Lens) {
    fun toggle(): Boolean {
        require(value in 0..1)
        return value == 1
    }

    fun optics(camera: CameraSettings): CameraSettings {
        require(lens == camera.lens)
        return when (setting) {
            Setting.ZOOM -> camera.copy(zoom = value.also { require(it in 10..camera.maxZoom) })
            Setting.EXPOSURE -> camera.copy(exposure = value.also { require(it in camera.minExposure..camera.maxExposure) })
            Setting.TORCH -> camera.copy(torch = toggle().also { require(camera.flash) })
            Setting.INFINITY -> camera.copy(infinity = toggle().also { require(camera.adjustableFocus) })
            else -> error("Not a camera control")
        }
    }
}

@Serializable internal data class Health(
    val lastContact: Long, val battery: Int, val charging: Boolean, val tenthsC: Int?,
    val thermal: Int, val network: Network, val validated: Boolean, val freeBytes: Long,
    val camera: CameraSettings?, val microphone: Boolean, val speaker: Int, val brightness: Int,
    val dimIdle: Boolean, val events: List<Entry>, val accepted: Boolean? = null
)

private fun StationMedia.health(contact: Long, log: Diagnostics, accepted: Boolean?): Health {
    val power = context.getSystemService(PowerManager::class.java)
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val temperature = battery?.takeIf { it.hasExtra(BatteryManager.EXTRA_TEMPERATURE) }
        ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val caps = cm.getNetworkCapabilities(cm.activeNetwork)
    val network = when {
        caps == null -> Network.OFFLINE
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Network.WIFI
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Network.MOBILE
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Network.ETHERNET
        else -> Network.OTHER
    }
    return Health(contact, if (scale > 0 && level >= 0) level * 100 / scale else -1,
        context.getSystemService(BatteryManager::class.java).isCharging, temperature,
        power.currentThermalStatus, network, caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
        safety().freeBytes, camera, microphone, speaker, display.brightness, display.dimIdle, log.recent(), accepted)
}

internal class Management(private val wire: DataChannel, private val media: StationMedia?) :
    DataChannel.Observer, AutoCloseable {
    private val changes = ArrayBlockingQueue<Change>(1)
    private val replies = ArrayBlockingQueue<Boolean>(1)
    @Volatile private var report: Pair<Long, Health>? = null
    init { wire.registerObserver(this) }
    override fun onStateChange() {}
    override fun onBufferedAmountChange(previous: Long) {}
    override fun onMessage(buffer: DataChannel.Buffer) {
        if (buffer.binary || buffer.data.remaining() !in 1..(if (media == null) 4096 else 128)) return
        val text = Charsets.UTF_8.decode(buffer.data).toString()
        runCatching {
            if (media == null) {
                val sample = Json.decodeFromString<Health>(text)
                report = SystemClock.elapsedRealtime() to sample
                sample.accepted?.let { replies.offer(it) }
            } else changes.offer(Json.decodeFromString<Change>(text))
        }
    }
    fun latest() = report?.takeIf { SystemClock.elapsedRealtime() - it.first in 0..10000 }?.second
    private fun send(text: String) = wire.send(DataChannel.Buffer(ByteBuffer.wrap(text.encodeToByteArray()), false))

    fun request(change: Change): Boolean {
        if (wire.state() != DataChannel.State.OPEN || !send(Json.encodeToString(change))) return false
        return replies.poll(9, TimeUnit.SECONDS) ?: error("Change unconfirmed")
    }

    fun heartbeat(contact: Long, log: Diagnostics, apply: (Change) -> Unit): Boolean {
        if (wire.state() != DataChannel.State.OPEN || wire.bufferedAmount() > 0) return false
        val change = changes.poll()
        val accepted = change?.let {
            runCatching { apply(it) }.isSuccess.also { ok ->
                log.add(when {
                    !ok -> Event.REJECTED
                    change.setting == Setting.RESTART -> Event.RESTARTING
                    else -> Event.CHANGED
                })
            }
        }
        check(send(Json.encodeToString(checkNotNull(media).health(contact, log, accepted))))
        return accepted == true && change?.setting == Setting.RESTART
    }

    override fun close() {
        wire.unregisterObserver()
        wire.dispose()
    }
}
