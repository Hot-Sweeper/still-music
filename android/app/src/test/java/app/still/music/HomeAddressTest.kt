package app.still.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeAddressTest {
    /** "ares" typed on the phone: only a Tailscale name may stand for it, never someone's own domain. */
    @Test fun aShortNameOnlyBecomesATailnetName() {
        assertEquals("ares.tail1234.ts.net", Home.tailnetName("ares", listOf("ares.tail1234.ts.net")))
        assertEquals("ares.tail1234.ts.net", Home.tailnetName("Ares", listOf("*.example.com", "ARES.tail1234.ts.net.")))
        assertNull(Home.tailnetName("ares", listOf("ares.evil.example.com")))
        assertNull(Home.tailnetName("ares", listOf("ares.ts.net.evil.com", "ares.a.b.ts.net")))
        assertNull(Home.tailnetName("ares", listOf("aresx.tail1234.ts.net")))
    }
}
