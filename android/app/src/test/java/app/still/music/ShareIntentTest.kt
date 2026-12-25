package app.still.music

import android.content.ComponentName
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercise the launcher activity itself, including singleTask delivery when the player is already open. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w412dp-h915dp-xxhdpi")
class ShareIntentTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun coldAndWarmShare() {
        fun share(url: String) = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
        Fixtures.load()
        // No real playback service in Robolectric. A synthetic null binder confuses Media3.
        val app = StillMusicApp.instance
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        Sync.pretend("Test", 7, "http://127.0.0.1:1")
        Home.hook = { _, _, _ -> JSONObject() }
        val controller = Robolectric.buildActivity(MainActivity::class.java, share("https://open.spotify.com/album/37i9dQZF1DX4WYpdgoIcn6"))
        try {
            controller.setup()
            rule.waitForIdle()
            rule.onNodeWithText("Spotify album").assertIsDisplayed()
            controller.newIntent(share("https://music.apple.com/de/song/fire/1234"))
            rule.waitForIdle()
            rule.onNodeWithText("Apple Music song").assertIsDisplayed()
            rule.onNodeWithText("Get song").assertIsDisplayed()
        } finally {
            controller.close()
            Home.hook = null
        }
    }
}
