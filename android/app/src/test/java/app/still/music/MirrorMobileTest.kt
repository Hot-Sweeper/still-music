package app.still.music

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.Context
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * "Also over mobile data" is on unless switched off (December 2026: "Yes, also over mobile data, straight
 * onto the phone."): new songs reach the phone at once wherever it is. The switch is stored only when changed,
 * so whoever turned it off keeps it off, through every sync after.
 */
@RunWith(AndroidJUnit4::class)
class MirrorMobileTest {
    private val app get() = StillMusicApp.instance
    private val prefs get() = app.getSharedPreferences("mirror", Context.MODE_PRIVATE)
    @Suppress("DEPRECATION")
    private fun network() = app.getSystemService(JobScheduler::class.java).getPendingJob(4747)?.networkType

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun onByDefault() {
        assertFalse(prefs.contains("mobile"))
        assertTrue(Mirror.mobile)
        // A sync turns the mirror on: the background job may run on any network.
        Mirror.configure(base = "http://127.0.0.1:9", token = "t")
        idle()
        assertEquals(JobInfo.NETWORK_TYPE_ANY, network())
        // The default is not written down: a later default can still change it.
        assertFalse(prefs.contains("mobile"))
    }

    @Test fun switchedOffStaysOff() {
        Mirror.configure(base = "http://127.0.0.1:9", token = "t", mobile = false)
        idle()
        assertFalse(Mirror.mobile)
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, network())
        // Every sync after configures home again and leaves the choice alone.
        Mirror.configure(base = "http://127.0.0.1:9", token = "t")
        idle()
        assertFalse(Mirror.mobile)
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, network())
        // And back on.
        Mirror.configure(mobile = true)
        idle()
        assertTrue(Mirror.mobile)
        assertEquals(JobInfo.NETWORK_TYPE_ANY, network())
    }
}
