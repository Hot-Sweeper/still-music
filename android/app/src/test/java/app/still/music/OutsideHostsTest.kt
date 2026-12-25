package app.still.music

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Hosts outside the tailnet (covers and faces from search, Hugging Face for the listening models) hear only
 * the app's name and version, like an update check: not Android's default agent with the phone's model and build.
 */
@RunWith(AndroidJUnit4::class)
class OutsideHostsTest {
    @Test fun requestsNameOnlyTheApp() {
        StillMusicApp.instance
        assertEquals("StillMusic/${BuildConfig.VERSION_NAME}", System.getProperty("http.agent"))
    }
}
