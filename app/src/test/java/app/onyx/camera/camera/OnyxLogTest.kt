package app.onyx.camera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnyxLogTest {

    @Test
    fun encodeAndDecodeRoundTrip() {
        for (i in 0..100) {
            val x = i / 100f
            assertEquals(x, OnyxLog.decode(OnyxLog.encode(x)), 1e-4f)
        }
    }

    @Test
    fun logLiftsShadows() {
        // The point of log: dark tones get far more code values than a straight line.
        assertTrue(OnyxLog.encode(0.05f) > 0.25f)
        assertEquals(0f, OnyxLog.encode(0f), 1e-6f)
        assertEquals(1f, OnyxLog.encode(1f), 1e-6f)
    }

    @Test
    fun monitorCurveRisesFromBlackToWhite() {
        val c = OnyxLog.monitorCurve()
        assertEquals(0f, c.first().y, 1e-4f)
        assertEquals(1f, c.last().y, 1e-3f)
        for (i in 1 until c.size) assertTrue(c[i].y >= c[i - 1].y)
    }
}
