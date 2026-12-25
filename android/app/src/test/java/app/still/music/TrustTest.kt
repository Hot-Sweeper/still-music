package app.still.music

import app.still.music.plugins.Trust
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plugins on the phone: nothing trusted by itself, the signer pinned, more permissions shown again, greedy APKs refused (plugins/Trust.kt). */
class TrustTest {
    private val net = setOf("music.example.org", "*.cdn.example.org")
    private fun seen(cert: String = "AA:BB", perms: Set<String> = setOf(Trust.INTERNET), hosts: Set<String> = net, version: String = "1.0.0") =
        Trust.Seen("org.example.radio", cert, perms, hosts, version)

    @Test fun nothingIsTrustedJustBecauseItIsInstalled() {
        assertEquals(Trust.Verdict.New, Trust.judge(null, seen()))
    }

    @Test fun addedIsTrustedWhileNothingChanges() {
        val pin = Trust.pinOf(seen(cert = "aa:bb"))
        assertEquals(Trust.Verdict.Trusted, Trust.judge(pin, seen()))
        // A new version from the same signer asking for nothing more stays trusted.
        assertEquals(Trust.Verdict.Trusted, Trust.judge(pin, seen(version = "1.1.0")))
        // Asking for less is fine too.
        assertEquals(Trust.Verdict.Trusted, Trust.judge(pin, seen(hosts = setOf("music.example.org"))))
    }

    @Test fun anotherSignerIsLookedAtAgain() {
        val pin = Trust.pinOf(seen())
        val v = Trust.judge(pin, seen(cert = "CC:DD"))
        assertTrue(v is Trust.Verdict.Review && v.otherSigner)
    }

    @Test fun grownPermissionsAreLookedAtAgain() {
        val pin = Trust.pinOf(seen())
        val v = Trust.judge(pin, seen(hosts = net + "tracker.example.com"))
        assertEquals(Trust.Verdict.Review(false, setOf("tracker.example.com"), emptySet()), v)
        val offline = Trust.pinOf(seen(perms = emptySet(), hosts = emptySet()))
        val grown = Trust.judge(offline, seen())
        assertTrue(grown is Trust.Verdict.Review && grown.newPermissions == setOf(Trust.INTERNET) && grown.newHosts == net)
    }

    @Test fun moreAndroidPermissionsThanTheManifestSaysAreRefused() {
        // INTERNET without any declared host.
        assertEquals(Trust.Verdict.Refused(setOf(Trust.INTERNET)), Trust.judge(null, seen(hosts = emptySet())))
        // Contacts, whatever it says.
        val v = Trust.judge(Trust.pinOf(seen()), seen(perms = setOf(Trust.INTERNET, "android.permission.READ_CONTACTS")))
        assertEquals(Trust.Verdict.Refused(setOf("android.permission.READ_CONTACTS")), v)
        // Its own permissions (AndroidX adds one) and the network state with hosts are fine.
        assertEquals(Trust.Verdict.New, Trust.judge(null, seen(perms = setOf(Trust.INTERNET, Trust.NETWORK_STATE, "org.example.radio.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"))))
        // Another package's permission is not its own.
        assertEquals(Trust.Verdict.Refused(setOf("org.example.radiox.SECRET")), Trust.judge(null, seen(perms = setOf("org.example.radiox.SECRET"))))
    }

    @Test fun fingerprintsReadLikeApksigner() {
        val f = Trust.fingerprint("abc".toByteArray())
        assertEquals("BA:78:16:BF:8F:01:CF:EA:41:41:40:DE:5D:AE:22:23:B0:03:61:A3:96:17:7A:9C:B4:10:FF:61:F2:00:15:AD", f)
    }
}
