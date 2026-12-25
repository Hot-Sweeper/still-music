package app.still.music

import android.content.Context
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CopyOnWriteArrayList

/** Disconnect gives the device token back: it stops working at home too (DELETE /api/pair). */
@RunWith(AndroidJUnit4::class)
class DisconnectTest {
    private val app get() = StillMusicApp.instance
    private val still get() = app.getSharedPreferences("still", Context.MODE_PRIVATE)

    @After fun tearDown() {
        Home.hook = null
        still.edit().clear().commit()
        Fixtures.load()
    }

    @Test fun disconnectGivesTheTokenBack() {
        val asked = CopyOnWriteArrayList<String>()
        Home.hook = { route, method, _ -> asked += "$method $route"; org.json.JSONObject() }
        still.edit().clear().putString("home-base", "https://ares.tail1234.ts.net:4747").putString("home-name", "Ares")
            .putString("home-token", "secret-device-token").commit()
        Sync.init(app, app.library)
        Sync.leave()
        val end = System.currentTimeMillis() + 5_000
        while ("DELETE /api/pair" !in asked && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        assertTrue(asked.toString(), "DELETE /api/pair" in asked)
        assertNull(Sync.token)
        assertFalse(still.all.values.any { it.toString().contains("secret-device-token") })
    }
}
