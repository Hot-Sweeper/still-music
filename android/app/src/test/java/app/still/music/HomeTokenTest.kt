package app.still.music

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import javax.crypto.KeyGenerator

/**
 * The device token opens the whole library at home. On the phone it is kept sealed with a Keystore key,
 * an update from 0.9.25 keeps its pairing, and a phone whose Keystore says no keeps working.
 */
@RunWith(AndroidJUnit4::class)
class HomeTokenTest {
    private val app get() = StillMusicApp.instance
    private val still get() = app.getSharedPreferences("still", Context.MODE_PRIVATE)
    private val mirror get() = app.getSharedPreferences("mirror", Context.MODE_PRIVATE)
    private val secret = "secret-device-token"
    private val before = HomeToken.sealer

    /** Robolectric has no AndroidKeyStore: AES-GCM with a key that lives in memory stands in for it. */
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun plainAnywhere(): Boolean = (still.all.values + mirror.all.values).any { it.toString().contains(secret) }

    /** What 0.9.25 left on the phone: home's address, name and the token, plain. */
    private fun from0925() {
        still.edit().clear().putString("home-base", "https://ares.tail1234.ts.net:4747").putString("home-name", "Ares")
            .putString("home-token", secret).putLong("home-rev", 41).putLong("home-at", 1).commit()
    }

    @Before fun setUp() { HomeToken.sealer = Accounts.Sealer { key } }

    @After fun tearDown() {
        HomeToken.sealer = before
        Home.hook = null
        still.edit().clear().commit()
        mirror.edit().clear().commit()
        Fixtures.load()
    }

    @Test fun anUpdateFrom0925KeepsItsPairingAndSealsTheToken() {
        from0925()
        Sync.init(app, app.library)
        assertEquals(secret, Sync.token)
        assertTrue(Sync.connected)
        assertEquals(41L, still.getLong("home-rev", 0))
        // Nothing plain is left in the prefs; the next start opens the sealed copy.
        assertFalse(plainAnywhere())
        assertTrue(still.contains("home-token-sealed"))
        Sync.init(app, app.library)
        assertEquals(secret, Sync.token)
    }

    @Test fun aPhoneWhoseKeystoreSaysNoKeepsItsPairing() {
        HomeToken.sealer = Accounts.Sealer { throw java.security.KeyStoreException("no keystore") }
        from0925()
        Sync.init(app, app.library)
        assertEquals(secret, Sync.token)
        // Kept as before, so the next start still has it.
        assertEquals(secret, still.getString("home-token", null))
        Sync.init(app, app.library)
        assertEquals(secret, Sync.token)
    }

    @Test fun aSealThatNoLongerOpensLeavesTheHomeToPairAgain() {
        from0925()
        Sync.init(app, app.library)
        assertTrue(still.contains("home-token-sealed"))
        // The key is gone (a new phone, a reset Keystore): no token, but home's address and the rest stay.
        HomeToken.sealer = Accounts.Sealer { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }
        Sync.init(app, app.library)
        assertNull(Sync.token)
        assertEquals("https://ares.tail1234.ts.net:4747", still.getString("home-base", null))
        assertFalse(still.getBoolean("home-left", false))
    }

    @Test fun theMirrorKeepsItsCopySealedToo() {
        // 0.9.25's mirror kept its own plain copy: read once, sealed.
        mirror.edit().clear().putString("base", "http://127.0.0.1:9").putString("token", secret).commit()
        assertEquals(secret, HomeToken.read(mirror, "token"))
        assertFalse(plainAnywhere())
        Mirror.configure(base = "http://127.0.0.1:9", token = secret)
        assertFalse(plainAnywhere())
        assertEquals(secret, HomeToken.read(mirror, "token"))
        Mirror.configure(on = false)
        assertNull(HomeToken.read(mirror, "token"))
        Mirror.configure(on = true)
    }
}
