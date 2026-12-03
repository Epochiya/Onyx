package app.onyx.camera.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryMathTest {

    @Test
    fun noZoomWhenStraight() = assertEquals(1f, Geometry.straightenZoom(4000f, 3000f, 0f), 1e-6f)

    @Test
    fun zoomGrowsWithAngle() {
        val a = Geometry.straightenZoom(4000f, 3000f, 2f)
        val b = Geometry.straightenZoom(4000f, 3000f, 10f)
        assertTrue(a > 1f && b > a)
        assertEquals(a, Geometry.straightenZoom(4000f, 3000f, -2f), 1e-6f)
    }

    @Test
    fun squareInLandscape() {
        // 1:1 inside a 4:3 frame is 3/4 as wide, full height, centred.
        val r = Geometry.fitAspect(4f / 3f, 1f)
        assertEquals(0.125f, r[0], 1e-5f); assertEquals(0f, r[1], 1e-5f)
        assertEquals(0.875f, r[2], 1e-5f); assertEquals(1f, r[3], 1e-5f)
    }

    @Test
    fun wideInPortrait() {
        // 16:9 inside a 3:4 frame is full width.
        val r = Geometry.fitAspect(3f / 4f, 16f / 9f)
        assertEquals(0f, r[0], 1e-5f); assertEquals(1f, r[2], 1e-5f)
        val h = r[3] - r[1]
        assertEquals((3f / 4f) / (16f / 9f), h, 1e-5f)
    }

    @Test
    fun quarterTurnSwapsAspect() {
        assertEquals(0.75f, Geometry.orientedAspect(4000, 3000, 1), 1e-6f)
        assertEquals(4f / 3f, Geometry.orientedAspect(4000, 3000, 2), 1e-6f)
    }
}
