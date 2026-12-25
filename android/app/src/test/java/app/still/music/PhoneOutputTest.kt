package app.still.music

import android.media.AudioAttributes
import android.media.AudioDeviceInfo.*
import android.media.AudioManager
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.collect.ImmutableList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class PhoneOutputTest {
    private val audio get() = shadowOf(StillMusicApp.instance.getSystemService(AudioManager::class.java))
    private val speaker = headphones(TYPE_BUILTIN_SPEAKER, "Pixel")
    private val pods = headphones(TYPE_BLUETOOTH_A2DP, "AirPods Pro")

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        audio.setOutputDevices(listOf(speaker))
        Connect.attach(FakeHere())
    }

    @After fun reset() = Connect.reset()

    private fun expect(name: String, kind: PhoneOutput.Kind) {
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(name, PhoneOutput.current.name)
        assertEquals(kind, PhoneOutput.current.kind)
    }

    @Test fun connectionAndRemovalUpdateTheLocalDestination() {
        expect("This phone", PhoneOutput.Kind.Phone)
        audio.addOutputDevice(pods, true)
        expect("AirPods Pro", PhoneOutput.Kind.AirPods)
        audio.removeOutputDevice(pods, true)
        expect("This phone", PhoneOutput.Kind.Phone)
        val wired = headphones(TYPE_WIRED_HEADSET, "Pixel")
        audio.addOutputDevice(wired, true)
        expect("Headphones", PhoneOutput.Kind.WiredHeadphones)
        audio.removeOutputDevice(wired, true)
        expect("This phone", PhoneOutput.Kind.Phone)
    }

    @Test fun theMusicRouteWinsOverTheInventory() {
        val music = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        audio.setOutputDevices(listOf(speaker, pods))
        audio.setAudioDevicesForAttributes(music, ImmutableList.of(speaker))
        Connect.refreshOutput()
        expect("This phone", PhoneOutput.Kind.Phone)
        audio.setAudioDevicesForAttributes(music, ImmutableList.of(pods))
        Connect.refreshOutput()
        expect("AirPods Pro", PhoneOutput.Kind.AirPods)
    }

    @Test fun namesAndIconsUseTheOutputTypeAndBluetoothProduct() {
        fun check(type: Int, product: String, name: String, kind: PhoneOutput.Kind) {
            audio.setOutputDevices(listOf(speaker, headphones(type, product)))
            Connect.refreshOutput()
            expect(name, kind)
        }
        check(TYPE_BLE_HEADSET, " Pixel Buds Pro ", "Pixel Buds Pro", PhoneOutput.Kind.Earbuds)
        check(TYPE_BLUETOOTH_A2DP, "AirPods Max", "AirPods Max", PhoneOutput.Kind.AirPodsMax)
        check(TYPE_BLUETOOTH_A2DP, "BMW 320i", "BMW 320i", PhoneOutput.Kind.Car)
        check(TYPE_BUS, "", "Car", PhoneOutput.Kind.Car)
        check(TYPE_WIRED_HEADPHONES, "Android", "Headphones", PhoneOutput.Kind.WiredHeadphones)
        check(TYPE_USB_HEADSET, "", "Headphones", PhoneOutput.Kind.WiredHeadphones)
        check(TYPE_BLE_SPEAKER, "Kitchen", "Kitchen", PhoneOutput.Kind.SpeakerBluetooth)
        check(TYPE_HDMI, "Living room", "Living room", PhoneOutput.Kind.Tv)
    }

    @Test @Config(qualifiers = "de")
    fun germanLabelsPreserveBluetoothNames() {
        expect("Dieses Handy", PhoneOutput.Kind.Phone)
        audio.addOutputDevice(pods, true)
        expect("AirPods Pro", PhoneOutput.Kind.AirPods)
        assertEquals("Läuft auf AirPods Pro", PhoneOutput.current.playing)
        audio.setOutputDevices(listOf(headphones(TYPE_WIRED_HEADPHONES, "")))
        Connect.refreshOutput()
        expect("Kopfhörer", PhoneOutput.Kind.WiredHeadphones)
        audio.setOutputDevices(listOf(headphones(TYPE_AUX_LINE, "")))
        Connect.refreshOutput()
        expect("Auto", PhoneOutput.Kind.Car)
    }
}
