package app.onyx.camera.editor

import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.sin

/**
 * The professional controls. Sliders are -1..1 (0 = untouched) unless noted.
 * Stored inside each edit; older edits without them load as all-zero.
 */
data class ProParams(
    // Detail: output sharpening (unsharp mask) and noise reduction
    val sharpen: Float = 0f, // 0..1
    val sharpenRadius: Float = 1f, // 0.5..3 px at 2000 px
    val sharpenMask: Float = 0f, // 0..1, protects flat areas
    val nrLuma: Float = 0f, // 0..1
    val nrColor: Float = 0f, // 0..1
    // Optics
    val distortion: Float = 0f, // + fixes barrel, - fixes pincushion
    val chroma: Float = 0f, // lateral chromatic aberration: shifts red and blue radially
    val lensVignette: Float = 0f, // + brightens dark lens corners
    // Effects
    val vigMid: Float = 0.5f, // 0..1, where the vignette starts
    val vigFeather: Float = 0.5f, // 0..1, how soft
    val vigRound: Float = 0f, // -1 follows the frame, +1 is a circle
    val grainSize: Float = 0.35f, // 0..1
    val grainRough: Float = 0.5f, // 0..1
    val bloom: Float = 0f, // 0..1, glow around highlights
    val fade: Float = 0f, // 0..1, matte blacks
    // Parametric tone curve
    val pHighlights: Float = 0f,
    val pLights: Float = 0f,
    val pDarks: Float = 0f,
    val pShadows: Float = 0f,
    // Calibration: hue and saturation of the red, green and blue primaries
    val calRedHue: Float = 0f,
    val calRedSat: Float = 0f,
    val calGreenHue: Float = 0f,
    val calGreenSat: Float = 0f,
    val calBlueHue: Float = 0f,
    val calBlueSat: Float = 0f,
) {
    val hasParametric get() = pHighlights != 0f || pLights != 0f || pDarks != 0f || pShadows != 0f
    val hasCalibration get() = calRedHue != 0f || calRedSat != 0f || calGreenHue != 0f || calGreenSat != 0f || calBlueHue != 0f || calBlueSat != 0f

    private val fields: Map<String, Float>
        get() = mapOf(
            "sharpen" to sharpen, "sharpenRadius" to sharpenRadius, "sharpenMask" to sharpenMask,
            "nrLuma" to nrLuma, "nrColor" to nrColor,
            "distortion" to distortion, "chroma" to chroma, "lensVignette" to lensVignette,
            "vigMid" to vigMid, "vigFeather" to vigFeather, "vigRound" to vigRound,
            "grainSize" to grainSize, "grainRough" to grainRough, "bloom" to bloom, "fade" to fade,
            "pHighlights" to pHighlights, "pLights" to pLights, "pDarks" to pDarks, "pShadows" to pShadows,
            "calRedHue" to calRedHue, "calRedSat" to calRedSat, "calGreenHue" to calGreenHue,
            "calGreenSat" to calGreenSat, "calBlueHue" to calBlueHue, "calBlueSat" to calBlueSat,
        )

    fun toJson() = JSONObject().apply { fields.forEach { (k, v) -> put(k, v.toDouble()) } }

    /**
     * Calibration as a 3×3 matrix (rows), applied to linear RGB. Each primary's hue is turned
     * by up to ±30° and its saturation scaled; rows are then normalised so white stays white.
     */
    fun calibrationRows(): Array<FloatArray> {
        fun primary(rgb: FloatArray, hue: Float, sat: Float): FloatArray {
            // Rotate about the grey axis by up to 30°, then scale distance from grey.
            val a = Math.toRadians(hue * 30.0)
            val k = cos(a).toFloat()
            val s = sin(a).toFloat()
            val third = 1f / 3f
            val sq = 0.57735026f // 1/sqrt(3)
            val m = arrayOf(
                floatArrayOf(k + (1 - k) * third, third * (1 - k) - sq * s, third * (1 - k) + sq * s),
                floatArrayOf(third * (1 - k) + sq * s, k + third * (1 - k), third * (1 - k) - sq * s),
                floatArrayOf(third * (1 - k) - sq * s, third * (1 - k) + sq * s, k + third * (1 - k)),
            )
            val r = FloatArray(3) { i -> m[i][0] * rgb[0] + m[i][1] * rgb[1] + m[i][2] * rgb[2] }
            val grey = (r[0] + r[1] + r[2]) / 3f
            return FloatArray(3) { grey + (r[it] - grey) * (1f + sat) }
        }
        val cr = primary(floatArrayOf(1f, 0f, 0f), calRedHue, calRedSat)
        val cg = primary(floatArrayOf(0f, 1f, 0f), calGreenHue, calGreenSat)
        val cb = primary(floatArrayOf(0f, 0f, 1f), calBlueHue, calBlueSat)
        // Columns are the new primaries; rows are what the shader multiplies by.
        val rows = Array(3) { i -> floatArrayOf(cr[i], cg[i], cb[i]) }
        for (i in 0..2) {
            val sum = rows[i][0] + rows[i][1] + rows[i][2]
            if (sum > 1e-4f) for (j in 0..2) rows[i][j] /= sum
        }
        return rows
    }

    /**
     * Parametric curve: four tonal regions pushed up or down with smooth weights,
     * like Lightroom's region curve. Input and output 0..1.
     */
    fun parametric(x: Float): Float {
        fun bump(x: Float, centre: Float, width: Float): Float {
            val d = (x - centre) / width
            return if (kotlin.math.abs(d) >= 1f) 0f else (1f - d * d).let { it * it }
        }
        val y = x +
            pShadows * 0.18f * bump(x, 0.12f, 0.22f) +
            pDarks * 0.18f * bump(x, 0.35f, 0.25f) +
            pLights * 0.18f * bump(x, 0.65f, 0.25f) +
            pHighlights * 0.18f * bump(x, 0.88f, 0.22f)
        return y.coerceIn(0f, 1f)
    }

    companion object {
        fun fromJson(o: JSONObject): ProParams {
            fun f(k: String, d: Float) = o.optDouble(k, d.toDouble()).toFloat()
            val d = ProParams()
            return ProParams(
                f("sharpen", d.sharpen), f("sharpenRadius", d.sharpenRadius), f("sharpenMask", d.sharpenMask),
                f("nrLuma", d.nrLuma), f("nrColor", d.nrColor),
                f("distortion", d.distortion), f("chroma", d.chroma), f("lensVignette", d.lensVignette),
                f("vigMid", d.vigMid), f("vigFeather", d.vigFeather), f("vigRound", d.vigRound),
                f("grainSize", d.grainSize), f("grainRough", d.grainRough), f("bloom", d.bloom), f("fade", d.fade),
                f("pHighlights", 0f), f("pLights", 0f), f("pDarks", 0f), f("pShadows", 0f),
                f("calRedHue", 0f), f("calRedSat", 0f), f("calGreenHue", 0f),
                f("calGreenSat", 0f), f("calBlueHue", 0f), f("calBlueSat", 0f),
            )
        }
    }
}
