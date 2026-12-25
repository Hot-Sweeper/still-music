package app.still.music

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioDeviceInfo.*
import android.media.AudioManager
import android.media.MediaRoute2Info
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/** A local music route is not a second Connect player. Keep names on the phone,
 * independent of the phone's network identity and of other phones in the picker. */
internal data class PhoneOutput(val kind: Kind, val product: String? = null) {
    /**
     * [label]: its name when the product has none ("Headphones"). [out]: the kind Still Connect sends for it
     * (server/connect.mjs OUT_KINDS), also the shared glyph's id. [spoken]: what the glyph says to TalkBack.
     */
    enum class Kind(@StringRes val label: Int, val out: String, @StringRes val spoken: Int = label) {
        Phone(R.string.this_phone, "speaker"), AirPods(R.string.output_airpods, "airpods"),
        AirPodsMax(R.string.output_airpods_max, "airpods-max"), Earbuds(R.string.output_earbuds, "earbuds"),
        Headphones(R.string.output_headphones, "headphones"), WiredHeadphones(R.string.output_headphones, "headphones-wired", R.string.output_headphones_wired),
        SpeakerBluetooth(R.string.output_speaker_bluetooth, "speaker-bluetooth"), Speaker(R.string.output_speaker, "speaker"),
        Car(R.string.output_car, "car"), HearingAid(R.string.output_hearing_aid, "hearing-aid"), Tv(R.string.output_tv, "tv"),
    }

    val name get() = product ?: StillMusicApp.text(kind.label)
    val playing get() = if (kind == Kind.Phone) StillMusicApp.text(R.string.playing_on_phone)
        else StillMusicApp.text(R.string.playing_on, name)

    /** What Still Connect is told this phone plays through (`out`), or null for its own speaker. */
    val out: JSONObject? get() = if (kind == Kind.Phone) null
        else JSONObject().put("kind", kind.out).apply { product?.let { put("name", it.take(60)) } }

    companion object {
        private val phone = PhoneOutput(Kind.Phone)
        var current by mutableStateOf(phone)
            private set
        /** When [current] last changed (elapsed realtime): a level that moved around it was Android's, not a hand (Touches). */
        @Volatile var changedAt = Long.MIN_VALUE / 2
            internal set
        /** Told when [current] changes (Connect sends it to the home). */
        internal var onChange: (() -> Unit)? = null
        private val music = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

        // Bluetooth audio profiles describe transport, not the shape of the device.
        // Leave the actual product name intact even when its icon is an estimate.
        private val car = Regex(
            """\b(car|carplay|carkit|auto|autoradio|bmw|audi|mercedes|tesla|volkswagen|vw|ford|toyota|volvo|mazda|honda|hyundai|kia|skoda|škoda|opel|renault|peugeot|porsche|nissan|seat|cupra|fiat|mini connected)\b""",
            RegexOption.IGNORE_CASE,
        )
        private val buds = Regex("pods|buds|earphones|in[ -]?ear", RegexOption.IGNORE_CASE)
        private val loudspeaker = Regex("speaker|boom|flip|charge|soundlink|soundcore|lautsprecher", RegexOption.IGNORE_CASE)
        private val bluetooth = setOf(TYPE_BLUETOOTH_A2DP, TYPE_BLUETOOTH_SCO, TYPE_BLE_HEADSET, TYPE_BLE_SPEAKER, TYPE_BLE_BROADCAST)

        /**
         * What an output is, as exactly as Android lets the phone tell (December 2026: AirPods, AirPods Max,
         * wired headphones, a Bluetooth speaker, a TV each with its own glyph). [name] is the product name, [major] the
         * bonded device's BluetoothClass device class when it can be read (it needs BLUETOOTH_CONNECT, which the app
         * does not ask for: without it the name decides). The name's AirPods win over the class (Apple's report as
         * plain headphones); "buds" in the name wins over a headphone class, which cannot tell in-ear from over-ear.
         */
        internal fun classify(type: Int, name: String?, major: Int? = null): Kind {
            val n = name.orEmpty()
            return when (type) {
                TYPE_BUILTIN_SPEAKER, TYPE_BUILTIN_EARPIECE, TYPE_BUILTIN_SPEAKER_SAFE, TYPE_TELEPHONY -> Kind.Phone
                TYPE_WIRED_HEADSET, TYPE_WIRED_HEADPHONES, TYPE_USB_HEADSET -> Kind.WiredHeadphones
                TYPE_AUX_LINE, TYPE_BUS -> Kind.Car
                TYPE_HEARING_AID, TYPE_BLE_HEARING_AID -> Kind.HearingAid
                TYPE_HDMI, TYPE_HDMI_ARC, TYPE_HDMI_EARC -> Kind.Tv
                TYPE_DOCK, TYPE_LINE_DIGITAL -> Kind.Speaker
                in bluetooth -> when {
                    n.contains("AirPods Max", true) -> Kind.AirPodsMax
                    n.contains("AirPods", true) -> Kind.AirPods
                    car.containsMatchIn(n) -> Kind.Car
                    major == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO -> Kind.Car
                    major == BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER || major == BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO ||
                        major == BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO -> Kind.SpeakerBluetooth
                    major == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES || major == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET ->
                        if (buds.containsMatchIn(n)) Kind.Earbuds else Kind.Headphones
                    type == TYPE_BLE_SPEAKER || type == TYPE_BLE_BROADCAST -> Kind.SpeakerBluetooth
                    buds.containsMatchIn(n) -> Kind.Earbuds
                    loudspeaker.containsMatchIn(n) -> Kind.SpeakerBluetooth
                    else -> Kind.Headphones
                }
                // Other wired outputs (a USB DAC, an analog line): wired headphones unless the name says otherwise.
                TYPE_USB_ACCESSORY, TYPE_USB_DEVICE, TYPE_LINE_ANALOG -> when {
                    car.containsMatchIn(n) -> Kind.Car
                    loudspeaker.containsMatchIn(n) -> Kind.Speaker
                    else -> Kind.WiredHeadphones
                }
                else -> Kind.Phone
            }
        }

        /** The bonded Bluetooth device's class, only when the app may read it (never asks for a permission). */
        private fun majorOf(device: AudioDeviceInfo): Int? {
            if (device.type !in bluetooth) return null
            val app = StillMusicApp.instance
            if (app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return null
            return runCatching {
                app.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(device.address)?.bluetoothClass?.deviceClass
            }.getOrNull()
        }

        fun describe(device: AudioDeviceInfo): PhoneOutput {
            val name = device.productName?.toString()?.trim()?.takeUnless {
                it.isEmpty() || it == Build.MODEL || it.equals("unknown", true)
            }
            return when (val kind = classify(device.type, name, majorOf(device))) {
                Kind.Phone -> phone
                // A headphone jack or USB headset reports the phone's own name or a chip's, never the headphones'.
                Kind.WiredHeadphones -> PhoneOutput(kind, name.takeUnless { device.type == TYPE_WIRED_HEADSET || device.type == TYPE_WIRED_HEADPHONES || device.type == TYPE_USB_HEADSET })
                else -> PhoneOutput(kind, name)
            }
        }

        /** Prefer the selected media route over the inventory. A connected headset
         * can stay paired while Android is explicitly playing through the speaker. */
        fun refresh(system: MediaRoute2Info? = null): PhoneOutput {
            val audio = StillMusicApp.instance.getSystemService(AudioManager::class.java)
            val selected = if (Build.VERSION.SDK_INT >= 33) runCatching {
                audio.getAudioDevicesForAttributes(music).firstOrNull()
            }.getOrNull() else null
            val output = when {
                selected != null -> describe(selected)
                // Android can expose only a generic default controller to an app.
                // On 13+ the music query above is authoritative for speaker selection.
                Build.VERSION.SDK_INT < 33 && system?.type == MediaRoute2Info.TYPE_BUILTIN_SPEAKER -> phone
                else -> {
                    val devices = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    // Local MediaRoute2Info type values correspond to AudioDeviceInfo.
                    val route = system?.takeUnless { it.type == MediaRoute2Info.TYPE_BUILTIN_SPEAKER }?.let { r ->
                        devices.firstOrNull { it.type == r.type && it.productName == r.name }
                            ?: devices.firstOrNull { it.type == r.type }
                    }
                    route?.let(::describe) ?: devices.firstNotNullOfOrNull {
                        describe(it).takeUnless { output -> output == phone }
                    } ?: phone
                }
            }
            if (output != current) {
                val kindChanged = output.kind != current.kind
                current = output; changedAt = Profile.elapsedRealtime(); onChange?.invoke()
                if (kindChanged) Touches.output(output.kind)
            }
            return output
        }
    }
}
