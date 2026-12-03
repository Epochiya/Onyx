package app.onyx.camera.editor

import android.graphics.Bitmap
import android.graphics.Color

/**
 * A 3D colour lookup table read from an Adobe/Resolve .cube file.
 * [data] holds size³ RGB triples with red changing fastest, values 0..1.
 */
class CubeLut(val name: String, val size: Int, val data: FloatArray) {

    /**
     * The table as a 2D strip for the GPU: blue slices side by side,
     * so pixel (r + b·size, g) holds entry (r, g, b).
     */
    fun toBitmap(): Bitmap {
        val n = size
        val bmp = Bitmap.createBitmap(n * n, n, Bitmap.Config.ARGB_8888)
        val row = IntArray(n * n)
        for (g in 0 until n) {
            for (b in 0 until n) for (r in 0 until n) {
                val i = ((b * n + g) * n + r) * 3
                row[r + b * n] = Color.argb(
                    255,
                    (data[i] * 255f + 0.5f).toInt().coerceIn(0, 255),
                    (data[i + 1] * 255f + 0.5f).toInt().coerceIn(0, 255),
                    (data[i + 2] * 255f + 0.5f).toInt().coerceIn(0, 255),
                )
            }
            bmp.setPixels(row, 0, n * n, 0, g, n * n, 1)
        }
        return bmp
    }

    companion object {
        const val MAX_SIZE = 65

        /** Parses a .cube file. Throws [IllegalArgumentException] with a readable reason. */
        fun parse(name: String, text: String): CubeLut {
            var size = 0
            var min = floatArrayOf(0f, 0f, 0f)
            var max = floatArrayOf(1f, 1f, 1f)
            val values = ArrayList<Float>()
            text.lineSequence().forEach { raw ->
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) return@forEach
                val parts = line.split(Regex("\\s+"))
                when (parts[0].uppercase()) {
                    "TITLE" -> {}
                    "LUT_1D_SIZE" -> throw IllegalArgumentException("1D LUTs aren't supported, only 3D .cube files")
                    "LUT_3D_SIZE" -> size = parts.getOrNull(1)?.toIntOrNull() ?: throw IllegalArgumentException("Bad LUT_3D_SIZE")
                    "DOMAIN_MIN" -> min = triple(parts)
                    "DOMAIN_MAX" -> max = triple(parts)
                    "LUT_3D_INPUT_RANGE" -> {
                        val lo = parts.getOrNull(1)?.toFloatOrNull() ?: 0f
                        val hi = parts.getOrNull(2)?.toFloatOrNull() ?: 1f
                        min = floatArrayOf(lo, lo, lo); max = floatArrayOf(hi, hi, hi)
                    }
                    else -> {
                        if (parts.size < 3) return@forEach
                        val r = parts[0].toFloatOrNull()
                        val g = parts[1].toFloatOrNull()
                        val b = parts[2].toFloatOrNull()
                        if (r == null || g == null || b == null) return@forEach // unknown keyword
                        values += r; values += g; values += b
                    }
                }
            }
            require(size in 2..MAX_SIZE) { if (size == 0) "Not a 3D .cube file" else "LUT size $size is too large (max $MAX_SIZE)" }
            require(values.size == size * size * size * 3) {
                "Expected ${size * size * size} colours, found ${values.size / 3}"
            }
            // Only the standard 0..1 input domain is supported; output values are colours, clamped.
            require(min.all { it == 0f } && max.all { it == 1f }) { "Only LUTs with a 0–1 input range are supported" }
            val data = FloatArray(values.size) { values[it].coerceIn(0f, 1f) }
            return CubeLut(name, size, data)
        }

        private fun triple(p: List<String>) = floatArrayOf(
            p.getOrNull(1)?.toFloatOrNull() ?: 0f,
            p.getOrNull(2)?.toFloatOrNull() ?: 0f,
            p.getOrNull(3)?.toFloatOrNull() ?: 1f,
        )
    }
}
