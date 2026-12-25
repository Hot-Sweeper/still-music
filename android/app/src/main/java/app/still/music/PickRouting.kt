package app.still.music

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.Build
import android.view.KeyEvent
import org.json.JSONObject

/** New selections and phone transport controls share the same manual choice and output check. */
internal class PickRouting {
    private var chosen: String? = null
    private var chosenAt = 0L
    private var pausedAt: Long? = null

    fun choose(id: String, now: Long) {
        chosen = id
        chosenAt = now
    }

    private fun choice(now: Long) = chosen?.takeIf { now - chosenAt in 0 until 5 * 60_000L }

    /** Old homes change at even on a volume report. Keep the first pause we observed. */
    fun observe(session: JSONObject?, samePlayer: Boolean) {
        pausedAt = if (session == null || session.optBoolean("playing")) null
        else (session.opt("pausedAt") as? Number)?.toLong()
            ?: pausedAt?.takeIf { samePlayer }
            ?: (session.opt("at") as? Number)?.toLong()
    }

    /** A null target means this phone. Only the live owner can accept a load. */
    fun target(owner: Device?, devices: List<Device>, session: JSONObject?, homeNow: Long, now: Long): Device? {
        if (owner == null || session == null || devices.none { it.id == owner.id }) return null
        when (choice(now)) {
            Connect.id -> return null
            owner.id -> return owner
        }
        if (outputs().isNotEmpty()) return null
        if (session.optBoolean("playing")) return owner
        val pause = pausedAt ?: return null
        return owner.takeIf { homeNow - pause <= 15 * 60_000L && session.optLong("idle") < 15 * 60 }
    }

    /** Resume stays with the owner on speaker, even after a long pause. */
    fun resumeOutput(owner: Device, now: Long) = if (choice(now) == owner.id) null else outputs().firstOrNull()?.id
    fun connected(id: Int) = outputs().any { it.id == id }

    class Connection(val id: Int, val name: String?, val at: Long, val destination: PhoneOutput)
    private var recent: Connection? = null
    private var known = emptySet<Int>()
    private var callback: AudioDeviceCallback? = null
    private val audio get() = StillMusicApp.instance.getSystemService(AudioManager::class.java)

    private var router: MediaRouter2? = null
    private val controllers = object : MediaRouter2.ControllerCallback() {
        override fun onControllerUpdated(controller: MediaRouter2.RoutingController) {
            if (controller == router?.systemController) refreshOutput()
        }
    }

    // Route switches between already connected outputs need not change the inventory.
    fun refreshOutput() = PhoneOutput.refresh(runCatching {
        router?.systemController?.selectedRoutes?.firstOrNull()
    }.getOrNull())

    /** Android immediately sends the entire inventory at registration. Only actual arrivals count. */
    fun watch(changed: (Connection?) -> Unit) {
        if (callback != null) return
        val app = StillMusicApp.instance
        router = runCatching {
            MediaRouter2.getInstance(app).also { it.registerControllerCallback(app.mainExecutor, controllers) }
        }.getOrNull()
        refreshOutput()
        known = outputs().map { it.id }.toSet()
        val listener = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = refresh()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = refresh()

            private fun refresh() {
                if (callback !== this) return
                refreshOutput()
                val before = recent
                sample(Connect.clock())
                if (recent !== before) changed(recent)
            }
        }
        callback = listener
        audio.registerAudioDeviceCallback(listener, null)
    }

    fun stopWatching() {
        router?.unregisterControllerCallback(controllers)
        router = null
        callback?.let(audio::unregisterAudioDeviceCallback)
        callback = null
        recent = null
    }

    /** A media key can arrive before the main thread delivers the device callback. */
    private fun sample(now: Long): Connection? {
        val current = outputs()
        val added = current.firstOrNull { it.id !in known }
        known = current.map { it.id }.toSet()
        if (added != null) {
            val name = added.productName?.toString()?.trim()?.takeUnless { it.isBlank() || it == Build.MODEL }
            recent = Connection(added.id, name, now, PhoneOutput.describe(added))
        } else if (recent?.id !in known) recent = null
        return recent
    }

    fun offered(owner: Device, output: Connection, now: Long) =
        choice(now) != owner.id && sample(now) === output

    /** AVRCP often supplies a virtual key without an input device. A known keyboard isn't a headset. */
    fun headset(owner: Device, key: KeyEvent, now: Long): Connection? {
        if (choice(now) == owner.id || key.action != KeyEvent.ACTION_DOWN || key.repeatCount != 0) return null
        if (key.keyCode != KeyEvent.KEYCODE_HEADSETHOOK && key.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE &&
            key.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY) return null
        val output = sample(now) ?: return null
        if (now - output.at !in 0 until 60_000L) return null
        if (key.keyCode != KeyEvent.KEYCODE_HEADSETHOOK && key.deviceId > 0 && key.device?.name != output.name) return null
        return output
    }

    /** Read Android's connected outputs at the tap, including hands-free car audio and USB adapters. */
    private fun outputs() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
        when (it.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_AUX_LINE, AudioDeviceInfo.TYPE_BUS,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST, AudioDeviceInfo.TYPE_BLE_HEARING_AID,
            AudioDeviceInfo.TYPE_HEARING_AID -> true
            else -> false
        }
    }
}
