package app.onyx.camera.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProMathTest {

    // ---------- white-balance eyedropper ----------

    /** Applies the editor's WB model to linear rgb. */
    private fun applyWb(r: Float, g: Float, b: Float, t: Float, k: Float) =
        whiteBalanceGains(t, k).let { w -> floatArrayOf(r * w[0], g * w[1], b * w[2]) }

    @Test
    fun greyStaysGrey() {
        val (t, k) = neutralWb(0.4f, 0.4f, 0.4f)
        assertEquals(0f, t, 1e-5f)
        assertEquals(0f, k, 1e-5f)
    }

    @Test
    fun warmCastIsNeutralised() {
        val (r, g, b) = Triple(0.5f, 0.42f, 0.33f) // tungsten-ish: red high, blue low
        val (t, k) = neutralWb(r, g, b)
        assertTrue("should cool down", t < 0f)
        val out = applyWb(r, g, b, t, k)
        assertEquals(out[0], out[2], 1e-4f)
        assertEquals(out[0], out[1], 1e-4f)
    }

    @Test
    fun greenCastIsNeutralised() {
        val (r, g, b) = Triple(0.30f, 0.38f, 0.30f)
        val (t, k) = neutralWb(r, g, b)
        assertEquals(0f, t, 1e-4f)
        assertTrue("should add magenta", k > 0f)
        val out = applyWb(r, g, b, t, k)
        assertEquals(out[0], out[1], 1e-4f)
    }

    @Test
    fun extremeCastsAreClamped() {
        val (t, k) = neutralWb(0.9f, 0.05f, 0.01f)
        assertTrue(t in -1f..1f && k in -1f..1f)
    }

    // ---------- calibration ----------

    @Test
    fun calibrationAtZeroIsIdentity() {
        val m = ProParams().calibrationRows()
        for (i in 0..2) for (j in 0..2) assertEquals("[$i][$j]", if (i == j) 1f else 0f, m[i][j], 1e-5f)
    }

    @Test
    fun calibrationKeepsWhiteWhite() {
        val m = ProParams(calRedHue = 0.6f, calGreenSat = -0.4f, calBlueHue = -0.8f, calBlueSat = 0.5f).calibrationRows()
        for (i in 0..2) assertEquals("row $i sums to 1", 1f, m[i][0] + m[i][1] + m[i][2], 1e-4f)
    }

    @Test
    fun redSaturationMakesRedRedder() {
        val m = ProParams(calRedSat = 0.5f).calibrationRows()
        // Pure red in: the red channel out grows relative to the others.
        val out = FloatArray(3) { i -> m[i][0] }
        assertTrue(out[0] > out[1] && out[0] > out[2])
        val base = ProParams().calibrationRows()
        assertTrue(out[0] - out[1] > base[0][0] - base[1][0] - 1e-6f)
    }

    // ---------- parametric curve ----------

    @Test
    fun parametricAtZeroIsStraight() {
        val p = ProParams()
        for (i in 0..100) assertEquals(i / 100f, p.parametric(i / 100f), 1e-6f)
        assertTrue(!p.hasParametric)
    }

    @Test
    fun regionsMoveTheirOwnTones() {
        val p = ProParams(pShadows = 1f)
        assertTrue(p.parametric(0.12f) > 0.12f) // shadows lifted
        assertEquals(0.88f, p.parametric(0.88f), 1e-6f) // highlights untouched
        val q = ProParams(pHighlights = -1f)
        assertTrue(q.parametric(0.88f) < 0.88f)
        assertEquals(0.12f, q.parametric(0.12f), 1e-6f)
    }

    @Test
    fun parametricStaysInRangeAndKeepsEnds() {
        val p = ProParams(pHighlights = 1f, pLights = 1f, pDarks = -1f, pShadows = -1f)
        assertEquals(0f, p.parametric(0f), 1e-6f)
        assertEquals(1f, p.parametric(1f), 1e-6f)
        for (i in 0..100) assertTrue(p.parametric(i / 100f) in 0f..1f)
    }
}

class WhiteBalanceRangeTest {
    @org.junit.Test
    fun tungstenCastIsFullyNeutralised() {
        // Linear tungsten-ish patch: red nearly 3x blue.
        val (r, g, b) = Triple(0.40f, 0.27f, 0.143f)
        val (t, k) = neutralWb(r, g, b)
        val w = whiteBalanceGains(t, k)
        org.junit.Assert.assertEquals(r * w[0], b * w[2], 1e-4f)
        org.junit.Assert.assertEquals(r * w[0], g * w[1], 1e-4f)
        org.junit.Assert.assertTrue(t > -1f && k in -1f..1f) // within the slider, not clamped
    }

    @org.junit.Test
    fun zeroIsNoChange() {
        val w = whiteBalanceGains(0f, 0f)
        w.forEach { org.junit.Assert.assertEquals(1f, it, 0f) }
    }
}
