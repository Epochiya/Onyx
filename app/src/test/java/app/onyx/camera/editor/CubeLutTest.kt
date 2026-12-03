package app.onyx.camera.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CubeLutTest {

    private fun identity(n: Int) = buildString {
        appendLine("TITLE \"identity\"")
        appendLine("# a comment")
        appendLine("LUT_3D_SIZE $n")
        appendLine("DOMAIN_MIN 0 0 0")
        appendLine("DOMAIN_MAX 1 1 1")
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            appendLine("${r / (n - 1f)} ${g / (n - 1f)} ${b / (n - 1f)}")
        }
    }

    @Test
    fun parsesIdentity() {
        val lut = CubeLut.parse("id", identity(3))
        assertEquals(3, lut.size)
        assertEquals(27 * 3, lut.data.size)
        // Entry (r=2, g=1, b=0): red changes fastest.
        val i = ((0 * 3 + 1) * 3 + 2) * 3
        assertEquals(1f, lut.data[i], 1e-6f)
        assertEquals(0.5f, lut.data[i + 1], 1e-6f)
        assertEquals(0f, lut.data[i + 2], 1e-6f)
    }

    @Test
    fun clampsOutOfRangeColours() {
        val text = "LUT_3D_SIZE 2\n" + List(8) { "1.4 -0.2 0.5" }.joinToString("\n")
        val lut = CubeLut.parse("x", text)
        assertEquals(1f, lut.data[0], 0f)
        assertEquals(0f, lut.data[1], 0f)
    }

    @Test
    fun rejects1dLuts() {
        assertThrows(IllegalArgumentException::class.java) { CubeLut.parse("x", "LUT_1D_SIZE 16\n0 0 0") }
    }

    @Test
    fun rejectsWrongCount() {
        assertThrows(IllegalArgumentException::class.java) { CubeLut.parse("x", "LUT_3D_SIZE 2\n0 0 0\n1 1 1") }
    }

    @Test
    fun rejectsNonCubeFiles() {
        assertThrows(IllegalArgumentException::class.java) { CubeLut.parse("x", "hello world") }
    }
}
