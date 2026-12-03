package app.onyx.camera.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CurveMathTest {

    @Test
    fun identityCurveIsStraight() {
        val s = CurveMath.sample(IDENTITY_CURVE)
        assertEquals(256, s.size)
        s.forEachIndexed { i, v -> assertEquals(i / 255f, v, 0.002f) }
    }

    @Test
    fun passesThroughControlPoints() {
        val pts = listOf(CurvePoint(0f, 0.1f), CurvePoint(0.5f, 0.7f), CurvePoint(1f, 0.9f))
        val s = CurveMath.sample(pts, 101)
        assertEquals(0.1f, s[0], 0.001f)
        assertEquals(0.7f, s[50], 0.001f)
        assertEquals(0.9f, s[100], 0.001f)
    }

    @Test
    fun rising_points_never_dip() {
        // A steep S-curve must stay monotonic: no overshoot, no reversal.
        val pts = listOf(CurvePoint(0f, 0f), CurvePoint(0.25f, 0.05f), CurvePoint(0.3f, 0.9f), CurvePoint(1f, 1f))
        val s = CurveMath.sample(pts)
        for (i in 1 until s.size) assertTrue("dip at $i", s[i] >= s[i - 1] - 1e-5f)
        assertTrue(s.all { it in 0f..1f })
    }

    @Test
    fun unsortedPointsWork() {
        val s = CurveMath.sample(listOf(CurvePoint(1f, 1f), CurvePoint(0f, 0f)))
        assertEquals(0.5f, s[128], 0.01f)
    }

    @Test
    fun identityCheck() {
        assertTrue(CurveMath.isIdentity(IDENTITY_CURVE))
        assertTrue(!CurveMath.isIdentity(listOf(CurvePoint(0f, 0.2f), CurvePoint(1f, 1f))))
    }
}
