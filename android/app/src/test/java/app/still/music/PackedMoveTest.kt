package app.still.music

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The settings a pack may change moved once from the phone's own keys into the packs engine (Packs.kt, Packed.move):
 * the old value becomes your own choice, the old key goes, defaults stay no choice at all, and what is this
 * phone's own (the playlists' own order, the theme) stays where it was.
 */
@RunWith(AndroidJUnit4::class)
class PackedMoveTest {
    private val app get() = StillMusicApp.instance
    private val prefs get() = app.getSharedPreferences("still-move-test", Context.MODE_PRIVATE)
    private val engine get() = Packs.engine()!!

    @After fun reset() {
        for ((_, key) in Packed.MOVED) engine.setUserSetting(key, null)
        engine.setUserSetting("player.coverLight", null)
        prefs.edit().clear().commit()
        Packed.changed()
    }

    @Test fun oldValuesBecomeYourOwnAndTheOldKeysGo() {
        prefs.edit().putBoolean("haptics", false).putString("xfade-style", "reverb").putString("np-light", "deep")
            .putFloat("bounce", 1.5f).putString("lib-sort", "name").putBoolean("lib-missing", false).putString("theme", "light").commit()
        Packed.move(prefs)
        assertEquals(false, engine.setting("feel.haptics"))
        assertTrue(Packed.yours("feel.haptics"))
        assertEquals("reverb", engine.setting("playback.crossfadeStyle"))
        assertEquals("deep", engine.setting("player.coverLight"))
        assertEquals(1.5, (engine.setting("cover.bounce") as Number).toDouble(), 1e-6)
        assertEquals("name", engine.setting("library.sort"))
        assertEquals(false, engine.setting("library.missing"))
        assertFalse(Sound.haptics)
        val left = prefs.all.keys
        for (old in listOf("haptics", "xfade-style", "np-light", "bounce", "lib-sort", "lib-missing")) assertFalse(old, old in left)
        // This phone's own: not a pack's to change.
        assertEquals("light", prefs.getString("theme", null))
    }

    @Test fun cleanDefaultsAreNoChoiceAndYourOwnOrderStays() {
        prefs.edit().putString("np-light", "").putString("lib-sort", "custom").commit()
        Packed.move(prefs)
        assertFalse(Packed.yours("player.coverLight"))
        assertFalse(Packed.yours("library.sort"))
        assertEquals("custom", prefs.getString("lib-sort", null))
        assertNull(prefs.getString("np-light", null))
    }

    @Test fun theOldNowPlayingSwitchOffMeansCoverLightOff() {
        prefs.edit().putBoolean("np-cover", false).commit()
        Packed.move(prefs)
        assertEquals("off", engine.setting("player.coverLight"))
        assertFalse(prefs.contains("np-cover"))
    }

    @Test fun aChoiceAlreadyMadeIsNeverOverwritten() {
        engine.setUserSetting("feel.haptics", true)
        prefs.edit().putBoolean("haptics", false).commit()
        Packed.move(prefs)
        assertEquals(true, engine.setting("feel.haptics"))
        assertFalse(prefs.contains("haptics"))
    }
}
