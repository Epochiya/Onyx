package app.onyx.camera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneProfileTest {

    @Test
    fun detectsS23Variants() {
        listOf("SM-S911B", "SM-S911U", "sm-s911n", "SM-S9110").forEach {
            assertEquals(it, PhoneProfile.GALAXY_S23, PhoneProfile.detect(it))
        }
    }

    @Test
    fun detectsS24Ultra() {
        assertEquals(PhoneProfile.GALAXY_S24_ULTRA, PhoneProfile.detect("SM-S928B"))
        assertEquals(PhoneProfile.GALAXY_S24_ULTRA, PhoneProfile.detect("SM-S928U1"))
    }

    @Test
    fun doesNotConfuseSiblings() {
        // S23+ (S916), S23 Ultra (S918) and S24 (S921) are different phones.
        listOf("SM-S916B", "SM-S918B", "SM-S921B", "Pixel 8").forEach { assertNull(it, PhoneProfile.detect(it)) }
    }

    @Test
    fun ultraHasFiveTimesLens() {
        assertTrue(5f in PhoneProfile.GALAXY_S24_ULTRA.zoomStops)
        assertTrue(5f !in PhoneProfile.GALAXY_S23.zoomStops)
    }
}

class PhoneProfileWordingTest {
    @org.junit.Test
    fun genericSetupReadsNaturally() {
        org.junit.Assert.assertEquals("None of these", PhoneProfile.OTHER.label)
        org.junit.Assert.assertEquals("your phone", PhoneProfile.OTHER.spoken)
        org.junit.Assert.assertEquals("Galaxy S23", PhoneProfile.GALAXY_S23.spoken)
    }
}
