package app.onyx.camera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.ln

class ZoomMathTest {

    // Lens indexes as the camera screen lists them (sorted by multiplier).
    // Galaxy S23: ultrawide and 3x streamed as hidden physical lenses (can't crop),
    // the main lens is the logical camera that can zoom 0.6x–30x.
    private val s23 = listOf(
        ZoomBase(0, 0.6f, 1f, 1f),
        ZoomBase(1, 1f, 0.6f, 30f),
        ZoomBase(2, 3f, 1f, 1f),
    )

    // Galaxy S24 Ultra: 0.6, 1, 3 and 5 lenses; logical main reaches 100x.
    private val s24u = listOf(
        ZoomBase(0, 0.6f, 1f, 1f),
        ZoomBase(1, 1f, 0.6f, 100f),
        ZoomBase(2, 3f, 1f, 1f),
        ZoomBase(3, 5f, 1f, 1f),
    )

    // A phone that lists every lens as its own camera, each able to crop.
    private val generic = listOf(
        ZoomBase(0, 0.5f, 1f, 2f),
        ZoomBase(1, 1f, 1f, 8f),
        ZoomBase(2, 3f, 1f, 4f),
    )

    private fun assertPick(bases: List<ZoomBase>, z: Float, index: Int, digital: Float) {
        val p = ZoomMath.pick(z, bases)
        assertEquals("lens for ${z}x", index, p.index)
        assertEquals("digital for ${z}x", digital, p.digital, 1e-3f)
    }

    // ---------------- lens choice ----------------

    @Test fun s23_ultrawideAtPointSix() = assertPick(s23, 0.6f, 0, 1f)
    @Test fun s23_betweenUltrawideAndMain_usesMainZoomedOut() = assertPick(s23, 0.8f, 1, 0.8f)
    @Test fun s23_mainAtOne() = assertPick(s23, 1f, 1, 1f)
    @Test fun s23_twoTimesIsMainCropped() = assertPick(s23, 2f, 1, 2f)
    @Test fun s23_teleAtThree() = assertPick(s23, 3f, 2, 1f)
    @Test fun s23_pastTele_teleCantCrop_soMainCarries() = assertPick(s23, 4.5f, 1, 4.5f)
    @Test fun s23_tenIsDigital() = assertPick(s23, 10f, 1, 10f)
    @Test fun s23_thirtyIsTheLimit() = assertPick(s23, 30f, 1, 30f)

    @Test fun s24u_fiveTimesIsTheFiveLens() = assertPick(s24u, 5f, 3, 1f)
    @Test fun s24u_threeIsTheThreeLens() = assertPick(s24u, 3f, 2, 1f)
    @Test fun s24u_fourUsesMain() = assertPick(s24u, 4f, 1, 4f)
    @Test fun s24u_hundredUsesMain() = assertPick(s24u, 100f, 1, 100f)

    @Test fun generic_prefersOpticsThatReach() {
        assertPick(generic, 0.9f, 0, 1.8f) // ultrawide cropped beats main zoomed out (main can't go below 1)
        assertPick(generic, 1.5f, 1, 1.5f)
        assertPick(generic, 3f, 2, 1f)
        assertPick(generic, 12f, 2, 4f) // tele cropped 4x = 12x, better than main at 8x max
    }

    @Test
    fun pickIsSmoothNearEveryLens() {
        // Just below and above each S24 Ultra lens, the chosen lens never reaches backwards.
        for (m in listOf(0.6f, 1f, 3f, 5f)) {
            val above = ZoomMath.pick(m * 1.01f, s24u)
            val base = s24u.first { it.index == above.index }
            assertTrue("above ${m}x picked a longer lens", base.multiplier <= m * 1.01f + 1e-3f || base.digitalMin < 1f)
        }
    }

    @Test
    fun zoomOutsideEveryLensFallsBackToNearest() {
        val p = ZoomMath.pick(500f, s23)
        assertEquals(1, p.index)
        assertEquals(30f, p.digital, 1e-3f)
        val q = ZoomMath.pick(0.1f, s23)
        assertEquals(0, q.index) // nothing reaches 0.1x: nearest optics, the ultrawide
    }

    @Test
    fun resultingZoomMatchesRequestWhenReachable() {
        var z = 0.6f
        while (z <= 30f) {
            val p = ZoomMath.pick(z, s23)
            val got = s23.first { it.index == p.index }.multiplier * p.digital
            assertEquals("zoom $z", z, got, z * 1e-3f)
            z *= 1.07f
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun noLensesIsAnError() { ZoomMath.pick(1f, emptyList()) }

    // ---------------- the dial ----------------

    @Test
    fun dialEndsAreMinAndMax() {
        assertEquals(0f, ZoomMath.position(0.6f, 0.6f, 30f), 1e-6f)
        assertEquals(1f, ZoomMath.position(30f, 0.6f, 30f), 1e-6f)
        assertEquals(0.6f, ZoomMath.zoomAt(0f, 0.6f, 30f), 1e-5f)
        assertEquals(30f, ZoomMath.zoomAt(1f, 0.6f, 30f), 1e-3f)
    }

    @Test
    fun dialIsLogScaled_everyDoublingIsTheSameDistance() {
        val a = ZoomMath.position(1f, 0.6f, 30f) - ZoomMath.position(0.5f.coerceAtLeast(0.6f), 0.6f, 30f)
        val d1 = ZoomMath.position(2f, 0.6f, 30f) - ZoomMath.position(1f, 0.6f, 30f)
        val d2 = ZoomMath.position(8f, 0.6f, 30f) - ZoomMath.position(4f, 0.6f, 30f)
        assertEquals(d1, d2, 1e-5f)
        assertTrue(a > 0f)
    }

    @Test
    fun dialRoundTrips() {
        for (i in 0..200) {
            val pos = i / 200f
            assertEquals(pos, ZoomMath.position(ZoomMath.zoomAt(pos, 0.6f, 100f), 0.6f, 100f), 1e-4f)
        }
    }

    @Test
    fun dialClampsOutOfRange() {
        assertEquals(0f, ZoomMath.position(0.1f, 0.6f, 30f), 0f)
        assertEquals(1f, ZoomMath.position(99f, 0.6f, 30f), 0f)
        assertEquals(30f, ZoomMath.zoomAt(1.7f, 0.6f, 30f), 1e-3f)
        assertEquals(0f, ZoomMath.position(5f, 3f, 3f), 0f) // degenerate range
    }

    @Test
    fun dialIsMonotonic() {
        var last = -1f
        var z = 0.6f
        while (z <= 30f) {
            val p = ZoomMath.position(z, 0.6f, 30f)
            assertTrue(p > last)
            last = p
            z *= 1.03f
        }
    }

    // ---------------- snapping and buttons ----------------

    @Test
    fun snapsOnlyWhenClose() {
        val stops = listOf(0.6f, 1f, 3f, 10f)
        assertEquals(3f, ZoomMath.snap(2.9f, stops), 0f)
        assertEquals(1f, ZoomMath.snap(1.03f, stops), 0f)
        assertEquals(2.2f, ZoomMath.snap(2.2f, stops), 0f)
        assertEquals(6f, ZoomMath.snap(6f, stops), 0f)
        // Tolerance is about a sixteenth of a doubling.
        assertTrue(abs(ln(2.9f / 3f) / ln(2f)) < 0.06f)
    }

    @Test
    fun activeButtonFollowsZoomBands() {
        val stops = listOf(0.6f, 1f, 3f, 10f)
        assertEquals(0, ZoomMath.activeStop(0.6f, stops))
        assertEquals(0, ZoomMath.activeStop(0.9f, stops))
        assertEquals(1, ZoomMath.activeStop(1f, stops))
        assertEquals(1, ZoomMath.activeStop(2.9f, stops))
        assertEquals(2, ZoomMath.activeStop(3f, stops))
        assertEquals(3, ZoomMath.activeStop(25f, stops))
        assertEquals(0, ZoomMath.activeStop(0.3f, stops)) // below the first: still the first
        assertEquals(-1, ZoomMath.activeStop(1f, emptyList()))
    }

    @Test
    fun labelsReadLikeACamera() {
        assertEquals(".6", ZoomMath.label(0.6f))
        assertEquals("1", ZoomMath.label(1f))
        assertEquals("1", ZoomMath.label(1.02f))
        assertEquals("2.4", ZoomMath.label(2.4f))
        assertEquals("3", ZoomMath.label(3f))
        assertEquals("10", ZoomMath.label(10.04f))
        assertEquals("30", ZoomMath.label(29.97f))
    }
}
