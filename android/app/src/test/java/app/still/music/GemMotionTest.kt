package app.still.music

import app.still.music.ui.GemMotion
import app.still.music.ui.GemTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GemMotionTest {
    @Test fun turnThenRock() {
        assertEquals(820, GemTokens.likeMs)
        fun check(fraction: Float, y: Float, z: Float, scale: Float) {
            val frame = GemMotion.like(820f * fraction)
            assertEquals(y, frame.rotationY, 1e-4f)
            assertEquals(z, frame.rotationZ, 1e-4f)
            assertEquals(scale, frame.scale, 1e-5f)
            assertEquals(if (y == -180f) -scale else scale, frame.scaleX, 1e-5f)
        }
        check(0f, -180f, 0f, 0.85f)
        check(0.50f, 0f, 6f, 1.07f)
        check(0.72f, 0f, -2.5f, 0.99f)
        check(0.88f, 0f, 0.8f, 1.003f)
        check(1f, 0f, 0f, 1f)
        assertTrue(GemMotion.like(30f).scaleX < 0f)
        val turning = GemMotion.like(120f)
        assertTrue(turning.scaleX in 0f..turning.scale)
        for (ms in 410..820) {
            val f = GemMotion.like(ms.toFloat())
            assertEquals(f.scale, f.scaleX, 0f)
        }
    }

    @Test fun ringOnlyFrom160To680ms() {
        assertNull(GemMotion.ring(159f))
        assertEquals(0.6f to 0.55f, GemMotion.ring(160f))
        val (scale, alpha) = requireNotNull(GemMotion.ring(420f))
        assertTrue(scale in 1.3f..1.5f && alpha in 0.001f..0.1f)
        val last = requireNotNull(GemMotion.ring(679f))
        assertEquals(1.5f, last.first, 0.001f)
        assertEquals(0f, last.second, 0.001f)
        assertNull(GemMotion.ring(680f))
        assertNull(GemMotion.ring(820f))
    }

    @Test fun unlikeOnlySettles() {
        assertEquals(240, GemTokens.settleMs)
        assertEquals(0.82f, GemMotion.unlike(0f).scale, 0f)
        for (ms in 0..240) {
            val f = GemMotion.unlike(ms.toFloat())
            assertEquals(0f, f.rotationY, 0f)
            assertEquals(0f, f.rotationZ, 0f)
            assertEquals(f.scale, f.scaleX, 0f)
            assertTrue(f.scale in 0.82f..1f)
        }
        assertEquals(1f, GemMotion.unlike(240f).scale, 0f)
    }
}
