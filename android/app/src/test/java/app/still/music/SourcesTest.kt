package app.still.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Where music comes from: which places a call goes to, and handing over when one cannot answer (Sources.kt, Plan). */
class SourcesTest {
    private val phone = listOf("tones", "other")

    @Test fun homeOnlyNeverAsksThePhone() {
        assertEquals(listOf(Hop.AtHome), Plan.hops(MusicFrom.Home, homeLinked = true, homeAway = false, phone = phone))
        // Away just now: still the home (there is nowhere else to go), so it is tried again.
        assertEquals(listOf(Hop.AtHome), Plan.hops(MusicFrom.Home, homeLinked = true, homeAway = true, phone = phone))
        assertEquals(emptyList<Hop<String>>(), Plan.hops(MusicFrom.Home, homeLinked = false, homeAway = false, phone = phone))
    }

    @Test fun onlyThisPhoneNeverAsksTheHome() {
        for (linked in listOf(true, false)) for (away in listOf(true, false)) {
            val hops = Plan.hops(MusicFrom.Phone, linked, away, phone)
            assertTrue(hops.none { it is Hop.AtHome })
            assertEquals(phone, hops.map { (it as Hop.OnPhone).plugin })
        }
        assertEquals(emptyList<Hop<String>>(), Plan.hops(MusicFrom.Phone, true, false, emptyList<String>()))
    }

    @Test fun homeThenPhone() {
        assertEquals(listOf(Hop.AtHome, Hop.OnPhone("tones"), Hop.OnPhone("other")), Plan.hops(MusicFrom.HomeThenPhone, true, false, phone))
        // The home was just found away: straight to the phone, no waiting on it.
        assertEquals(listOf(Hop.OnPhone("tones"), Hop.OnPhone("other")), Plan.hops(MusicFrom.HomeThenPhone, true, true, phone))
        // No home at all: the phone alone.
        assertEquals(listOf(Hop.OnPhone("tones"), Hop.OnPhone("other")), Plan.hops(MusicFrom.HomeThenPhone, false, false, phone))
        assertEquals(listOf(Hop.AtHome), Plan.hops(MusicFrom.HomeThenPhone, true, false, emptyList<String>()))
    }

    @Test fun theFirstAnswerWins() {
        val asked = mutableListOf<String>()
        val got = Plan.first(Plan.hops(MusicFrom.HomeThenPhone, true, false, phone),
            home = { asked += "home"; "from home" }, phone = { asked += it; "from $it" })
        assertEquals("from home", got!!.value)
        assertEquals(Hop.AtHome, got.hop)
        assertEquals(listOf("home"), asked)
    }

    @Test fun anUnreachableHomeHandsOverAtOnceAndQuickly() {
        val asked = mutableListOf<String>()
        var fastAtHome: Boolean? = null
        val got = Plan.first(Plan.hops(MusicFrom.HomeThenPhone, true, false, phone),
            home = { fast -> fastAtHome = fast; asked += "home"; throw HomeError(0, "away") },
            phone = { asked += it; "from $it" })
        assertEquals("from tones", got!!.value)
        assertEquals(Hop.OnPhone("tones"), got.hop)
        assertEquals(listOf("home", "tones"), asked)
        // With somewhere to go next, the home is asked with short timeouts.
        assertEquals(true, fastAtHome)
    }

    @Test fun aHomeWithNothingToSayHandsOver() {
        val got = Plan.first(Plan.hops(MusicFrom.HomeThenPhone, true, false, phone), home = { null }, phone = { "from $it" })
        assertEquals("from tones", got!!.value)
    }

    @Test fun aFailingPluginHandsOverToTheNext() {
        val got = Plan.first(Plan.hops(MusicFrom.Phone, true, false, phone),
            home = { fail("never the home"); null }, phone = { if (it == "tones") throw RuntimeException("stopped") else "from $it" })
        assertEquals("from other", got!!.value)
    }

    @Test fun whenEverythingFailsTheLastFailureComesBack() {
        try {
            Plan.first(Plan.hops(MusicFrom.HomeThenPhone, true, false, listOf("tones")),
                home = { throw HomeError(0, "away") }, phone = { throw IllegalStateException("tones stopped") })
            fail("should throw")
        } catch (e: IllegalStateException) {
            assertEquals("tones stopped", e.message)
        }
        assertNull(Plan.first(emptyList<Hop<String>>(), home = { "x" }, phone = { "y" }))
    }

    @Test fun homeAloneIsNotRushed() {
        var fastAtHome: Boolean? = null
        Plan.first(Plan.hops(MusicFrom.Home, true, false, phone), home = { fast -> fastAtHome = fast; "ok" }, phone = { "no" })
        assertEquals(false, fastAtHome)
    }

    @Test fun theSettingIsReadBack() {
        assertEquals(MusicFrom.Phone, MusicFrom.of("phone"))
        assertEquals(MusicFrom.Home, MusicFrom.of("home"))
        // Nothing chosen yet: the home when it answers, else this phone.
        assertEquals(MusicFrom.HomeThenPhone, MusicFrom.of(null))
        assertEquals(MusicFrom.HomeThenPhone, MusicFrom.of("something else"))
    }
}
