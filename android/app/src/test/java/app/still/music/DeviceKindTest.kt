package app.still.music

import app.still.kit.*
import android.bluetooth.BluetoothClass
import android.media.AudioDeviceInfo.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.PhoneOutput.Kind
import app.still.kit.StillGlyph
import app.still.music.ui.deviceGlyph
import app.still.music.ui.glyph
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Devices and outputs as exactly as Android lets the phone tell (December 2026): what this phone plays through
 * (PhoneOutput.classify), which shared glyph a device in Play on gets (app/connect-sync.js deviceIcon), and whether
 * this device is a phone or a tablet.
 */
@RunWith(AndroidJUnit4::class)
class DeviceKindTest {
    @After fun back() { Connect.kind = "phone" }

    private fun bt(name: String, major: Int? = null, type: Int = TYPE_BLUETOOTH_A2DP) = PhoneOutput.classify(type, name, major)

    @Test fun wiredHdmiHearingAidsAndTheBuiltInSpeaker() {
        assertEquals(Kind.WiredHeadphones, PhoneOutput.classify(TYPE_WIRED_HEADPHONES, null))
        assertEquals(Kind.WiredHeadphones, PhoneOutput.classify(TYPE_WIRED_HEADSET, "Pixel 10"))
        assertEquals(Kind.WiredHeadphones, PhoneOutput.classify(TYPE_USB_HEADSET, "USB-C to 3.5mm"))
        assertEquals(Kind.WiredHeadphones, PhoneOutput.classify(TYPE_USB_DEVICE, "FiiO KA3"))
        assertEquals(Kind.Tv, PhoneOutput.classify(TYPE_HDMI, null))
        assertEquals(Kind.Tv, PhoneOutput.classify(TYPE_HDMI_ARC, "LG TV"))
        assertEquals(Kind.Tv, PhoneOutput.classify(TYPE_HDMI_EARC, null))
        assertEquals(Kind.HearingAid, PhoneOutput.classify(TYPE_HEARING_AID, "Phonak"))
        assertEquals(Kind.HearingAid, PhoneOutput.classify(TYPE_BLE_HEARING_AID, "Oticon"))
        assertEquals(Kind.Car, PhoneOutput.classify(TYPE_BUS, null))
        assertEquals(Kind.Phone, PhoneOutput.classify(TYPE_BUILTIN_SPEAKER, "Pixel"))
    }

    @Test fun airPodsByName() {
        assertEquals(Kind.AirPodsMax, bt("Ada's AirPods Max"))
        assertEquals(Kind.AirPodsMax, bt("airpods max", BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES))
        assertEquals(Kind.AirPods, bt("AirPods Pro"))
        assertEquals(Kind.AirPods, bt("Ada’s AirPods", type = TYPE_BLE_HEADSET))
        // AirPods report themselves as headphones; the name wins.
        assertEquals(Kind.AirPods, bt("AirPods (4th generation)", BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET))
    }

    @Test fun theBluetoothClassWhenItCanBeRead() {
        assertEquals(Kind.Headphones, bt("WH-1000XM5", BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES))
        assertEquals(Kind.Headphones, bt("Momentum 4", BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET))
        // A headphone class cannot tell in-ear from over-ear: "buds" in the name can.
        assertEquals(Kind.Earbuds, bt("Galaxy Buds3 Pro", BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET))
        assertEquals(Kind.SpeakerBluetooth, bt("Kitchen", BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER))
        assertEquals(Kind.SpeakerBluetooth, bt("Beosound A1", BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO))
        assertEquals(Kind.SpeakerBluetooth, bt("Living room", BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO))
        assertEquals(Kind.Car, bt("My ride", BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO))
    }

    @Test fun withoutTheClassTheTypeAndNameDecide() {
        assertEquals(Kind.SpeakerBluetooth, bt("Kitchen", type = TYPE_BLE_SPEAKER))
        assertEquals(Kind.SpeakerBluetooth, bt("Party", type = TYPE_BLE_BROADCAST))
        assertEquals(Kind.Earbuds, bt("Pixel Buds Pro"))
        assertEquals(Kind.Earbuds, bt("Nothing Ear (a) in-ear"))
        assertEquals(Kind.Earbuds, bt("Beats Powerbeats Pro earphones"))
        assertEquals(Kind.SpeakerBluetooth, bt("JBL Flip 6"))
        assertEquals(Kind.SpeakerBluetooth, bt("JBL Charge 5"))
        assertEquals(Kind.SpeakerBluetooth, bt("UE BOOM 3"))
        assertEquals(Kind.SpeakerBluetooth, bt("Bose SoundLink Flex"))
        assertEquals(Kind.SpeakerBluetooth, bt("Kitchen speaker"))
        assertEquals(Kind.Car, bt("BMW 320i"))
        assertEquals(Kind.Car, bt("CarKit"))
        assertEquals(Kind.Headphones, bt("WH-1000XM5"))
        assertEquals(Kind.Headphones, bt(""))
    }

    @Test fun theOutputAsStillConnectSendsIt() {
        assertNull(PhoneOutput(Kind.Phone).out)
        assertEquals("""{"kind":"airpods-max","name":"Ada's AirPods Max"}""", PhoneOutput(Kind.AirPodsMax, "Ada's AirPods Max").out.toString())
        assertEquals("""{"kind":"headphones-wired"}""", PhoneOutput(Kind.WiredHeadphones).out.toString())
        assertEquals(60, PhoneOutput(Kind.SpeakerBluetooth, "x".repeat(80)).out!!.getString("name").length)
        // Every kind is one the home takes (server/connect.mjs OUT_KINDS) and one the shared set draws.
        val home = setOf("speaker", "airpods", "airpods-max", "earbuds", "headphones", "headphones-wired", "speaker-bluetooth", "car", "hearing-aid", "tv")
        for (k in Kind.entries) {
            assert(k.out in home) { "$k" }
            assertEquals(k.out, StillGlyph.of(k.out)!!.id)
        }
    }

    @Test fun whatItPlaysThroughWinsThenWhatItIs() {
        fun g(kind: String, out: String? = null) = deviceGlyph(kind, out)
        assertEquals(StillGlyph.AirpodsMax, g("phone", "airpods-max"))
        assertEquals(StillGlyph.Airpods, g("laptop", "airpods"))
        assertEquals(StillGlyph.HeadphonesWired, g("desktop", "headphones-wired"))
        assertEquals(StillGlyph.SpeakerBluetooth, g("tablet", "speaker-bluetooth"))
        assertEquals(StillGlyph.Tv, g("desktop", "tv"))
        // Its own speaker, or an output this app has no glyph for: what the device is.
        assertEquals(StillGlyph.Laptop, g("laptop", "speaker"))
        assertEquals(StillGlyph.Desktop, g("desktop", "jetpack"))
        assertEquals(StillGlyph.Phone, g("phone"))
        assertEquals(StillGlyph.Tablet, g("tablet"))
        assertEquals(StillGlyph.Laptop, g("laptop"))
        assertEquals(StillGlyph.Desktop, g("desktop"))
        assertEquals(StillGlyph.Watch, g("watch"))
        assertEquals(StillGlyph.Computer, g("computer"))
        assertEquals(StillGlyph.Computer, g(""))
        assertEquals(StillGlyph.Computer, g("toaster"))
        assertEquals(StillGlyph.Watch, deviceGlyph("computer", null, "watch-1", "Still Watch · Remote"))
    }

    @Test fun devicesFromTheHomeCarryTheirOutput() {
        val d = Device.of(JSONObject("""{"id":"mac-1","name":"MacBook","kind":"laptop","run":"r1","out":{"kind":"airpods-max","name":"AirPods Max"}}"""))
        assertEquals(Device("mac-1", "MacBook", "laptop", "r1", "airpods-max", "AirPods Max"), d)
        assertEquals(StillGlyph.AirpodsMax, d.deviceGlyph)
        val own = Device.of(JSONObject("""{"id":"pc","name":"Desk","kind":"desktop","out":{"kind":"speaker"}}"""), withRun = false)
        assertNull(own.out)
        assertEquals(StillGlyph.Desktop, own.deviceGlyph)
        assertEquals(StillGlyph.Computer, Device.of(JSONObject("""{"id":"old","name":"Old","kind":"computer"}""")).deviceGlyph)
    }

    @Test fun aPhone() {
        Connect.init(StillMusicApp.instance)
        assertEquals("phone", Connect.kind)
        assertEquals(StillGlyph.Phone, Kind.Phone.glyph())
        assertEquals(StillGlyph.Airpods, Kind.AirPods.glyph())
    }

    @Test @Config(qualifiers = "sw600dp-w800dp-h1280dp")
    fun aTablet() {
        Connect.init(StillMusicApp.instance)
        assertEquals("tablet", Connect.kind)
        assertEquals(StillGlyph.Tablet, Kind.Phone.glyph())
        assertEquals(StillGlyph.HeadphonesWired, Kind.WiredHeadphones.glyph())
        assertEquals("phone", Device.kindFor(599))
        assertEquals("tablet", Device.kindFor(600))
    }
}
