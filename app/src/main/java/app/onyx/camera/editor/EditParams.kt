package app.onyx.camera.editor

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** One curve control point, both axes 0..1. */
data class CurvePoint(val x: Float, val y: Float)

enum class CurveChannel(val label: String) { RGB("RGB"), RED("R"), GREEN("G"), BLUE("B") }

/** Lightroom's eight colour bands, in hue order. */
enum class HslBand(val label: String, val hueDeg: Float, val swatch: Long) {
    RED("Red", 0f, 0xFFE25B5B),
    ORANGE("Orange", 30f, 0xFFE8955A),
    YELLOW("Yellow", 58f, 0xFFE6CF5A),
    GREEN("Green", 120f, 0xFF6CC46C),
    AQUA("Aqua", 180f, 0xFF5EC8D8),
    BLUE("Blue", 225f, 0xFF5A7FE6),
    PURPLE("Purple", 275f, 0xFF9C6CE6),
    MAGENTA("Magenta", 320f, 0xFFE05AB8),
}

/** One colour grading wheel: hue in degrees, strength 0..1, luminance -1..1. */
data class Wheel(val hue: Float = 0f, val sat: Float = 0f, val lum: Float = 0f)

val IDENTITY_CURVE = listOf(CurvePoint(0f, 0f), CurvePoint(1f, 1f))

enum class Aspect(val label: String, val ratio: Float?) {
    FREE("Free", null),
    ORIGINAL("Original", -1f),
    SQUARE("1:1", 1f),
    R4_5("4:5", 4f / 5f),
    R3_2("3:2", 3f / 2f),
    R16_9("16:9", 16f / 9f),
    R9_16("9:16", 9f / 16f),
}

/**
 * Geometry, applied before any colour work. The crop rectangle is in 0..1 of the
 * rotated and straightened frame.
 */
data class Crop(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
    val turns: Int = 0, // quarter turns clockwise
    val flip: Boolean = false,
    val angle: Float = 0f, // straighten, degrees -45..45
    val aspect: Aspect = Aspect.FREE,
    /** Keystone correction, -1..1: vertical (converging verticals) and horizontal. */
    val perspV: Float = 0f,
    val perspH: Float = 0f,
) {
    val isIdentity get() = left <= 0f && top <= 0f && right >= 1f && bottom >= 1f && turns % 4 == 0 && !flip && angle == 0f && perspV == 0f && perspH == 0f
    val width get() = right - left
    val height get() = bottom - top
}

/**
 * A complete, non-destructive edit. Every slider is -1..1 (0 = untouched) unless noted.
 * The photo itself is never changed; this recipe is stored beside it.
 */
data class EditParams(
    // Light
    val exposure: Float = 0f, // stops, -4..4
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    // Colour
    val temp: Float = 0f,
    val tint: Float = 0f,
    val vibrance: Float = 0f,
    val saturation: Float = 0f,
    // HSL, one value per band
    val hslHue: List<Float> = List(8) { 0f },
    val hslSat: List<Float> = List(8) { 0f },
    val hslLum: List<Float> = List(8) { 0f },
    // Curves
    val curves: Map<CurveChannel, List<CurvePoint>> = emptyMap(),
    // Colour grading
    val shadowWheel: Wheel = Wheel(),
    val midWheel: Wheel = Wheel(),
    val highWheel: Wheel = Wheel(),
    val gradeBlend: Float = 0.5f, // 0..1
    val gradeBalance: Float = 0f,
    // Effects
    val vignette: Float = 0f,
    val grain: Float = 0f, // 0..1
    val mono: Boolean = false,
    // Detail
    val clarity: Float = 0f,
    val texture: Float = 0f,
    val dehaze: Float = 0f,
    // Imported .cube LUT (file name in the app's LUT folder) and its strength 0..1
    val lut: String? = null,
    val lutAmount: Float = 1f,
    // Geometry
    val crop: Crop = Crop(),
    // Professional controls: sharpening, noise, optics, parametric curve, calibration, effects
    val pro: ProParams = ProParams(),
) {
    fun curve(ch: CurveChannel) = curves[ch] ?: IDENTITY_CURVE

    val isIdentity get() = this == EditParams()

    /** True when the colour shader has nothing to do (geometry may still change). */
    val isShaderIdentity get() = copy(crop = Crop()) == EditParams()

    /** Everything the curve table is built from (point curves plus the parametric regions). */
    val curveKey get() = curves to listOf(pro.pHighlights, pro.pLights, pro.pDarks, pro.pShadows)

    /** The look without geometry: what a preset stores and compares. */
    val look get() = copy(crop = Crop())

    fun toJson(): JSONObject = JSONObject().apply {
        put("v", 1)
        put("exposure", exposure); put("contrast", contrast); put("highlights", highlights)
        put("shadows", shadows); put("whites", whites); put("blacks", blacks)
        put("temp", temp); put("tint", tint); put("vibrance", vibrance); put("saturation", saturation)
        put("hslHue", JSONArray(hslHue)); put("hslSat", JSONArray(hslSat)); put("hslLum", JSONArray(hslLum))
        put("curves", JSONObject().apply {
            curves.forEach { (ch, pts) ->
                put(ch.name, JSONArray(pts.map { JSONArray(listOf(it.x, it.y)) }))
            }
        })
        put("shadowWheel", wheelJson(shadowWheel)); put("midWheel", wheelJson(midWheel)); put("highWheel", wheelJson(highWheel))
        put("gradeBlend", gradeBlend); put("gradeBalance", gradeBalance)
        put("vignette", vignette); put("grain", grain); put("mono", mono)
        put("clarity", clarity); put("texture", texture); put("dehaze", dehaze)
        if (lut != null) put("lut", lut)
        put("lutAmount", lutAmount)
        put("crop", JSONObject().apply {
            put("l", crop.left); put("t", crop.top); put("r", crop.right); put("b", crop.bottom)
            put("turns", crop.turns); put("flip", crop.flip); put("angle", crop.angle); put("aspect", crop.aspect.name)
            put("pv", crop.perspV); put("ph", crop.perspH)
        })
        put("pro", pro.toJson())
    }

    companion object {
        private fun wheelJson(w: Wheel) = JSONArray(listOf(w.hue, w.sat, w.lum))

        fun fromJson(o: JSONObject): EditParams {
            fun f(k: String, d: Float = 0f) = o.optDouble(k, d.toDouble()).toFloat()
            fun list(k: String) = o.optJSONArray(k)?.let { a -> List(8) { a.optDouble(it, 0.0).toFloat() } } ?: List(8) { 0f }
            fun wheel(k: String) = o.optJSONArray(k)?.let {
                Wheel(it.optDouble(0).toFloat(), it.optDouble(1).toFloat(), it.optDouble(2, 0.0).toFloat())
            } ?: Wheel()
            val curves = mutableMapOf<CurveChannel, List<CurvePoint>>()
            o.optJSONObject("curves")?.let { c ->
                CurveChannel.entries.forEach { ch ->
                    c.optJSONArray(ch.name)?.let { a ->
                        curves[ch] = List(a.length()) { i ->
                            val p = a.getJSONArray(i)
                            CurvePoint(p.getDouble(0).toFloat(), p.getDouble(1).toFloat())
                        }
                    }
                }
            }
            return EditParams(
                f("exposure"), f("contrast"), f("highlights"), f("shadows"), f("whites"), f("blacks"),
                f("temp"), f("tint"), f("vibrance"), f("saturation"),
                list("hslHue"), list("hslSat"), list("hslLum"),
                curves,
                wheel("shadowWheel"), wheel("midWheel"), wheel("highWheel"),
                f("gradeBlend", 0.5f), f("gradeBalance"),
                f("vignette"), f("grain"), o.optBoolean("mono", false),
                f("clarity"), f("texture"), f("dehaze"),
                if (o.has("lut")) o.getString("lut") else null, f("lutAmount", 1f),
                o.optJSONObject("crop")?.let { c ->
                    Crop(
                        c.optDouble("l", 0.0).toFloat(), c.optDouble("t", 0.0).toFloat(),
                        c.optDouble("r", 1.0).toFloat(), c.optDouble("b", 1.0).toFloat(),
                        c.optInt("turns", 0), c.optBoolean("flip", false), c.optDouble("angle", 0.0).toFloat(),
                        Aspect.entries.firstOrNull { it.name == c.optString("aspect") } ?: Aspect.FREE,
                        perspV = c.optDouble("pv", 0.0).toFloat(), perspH = c.optDouble("ph", 0.0).toFloat(),
                    )
                } ?: Crop(),
                pro = o.optJSONObject("pro")?.let { ProParams.fromJson(it) } ?: ProParams(),
            )
        }
    }
}

data class Preset(val name: String, val params: EditParams)

private fun s(vararg p: Pair<Float, Float>) = p.map { CurvePoint(it.first, it.second) }

val BUILT_IN_PRESETS = listOf(
    Preset("Original", EditParams()),
    Preset(
        "Soft film",
        EditParams(
            contrast = -0.15f, highlights = -0.3f, shadows = 0.2f, saturation = -0.15f, grain = 0.25f,
            curves = mapOf(CurveChannel.RGB to s(0f to 0.06f, 0.25f to 0.24f, 0.75f to 0.78f, 1f to 0.96f)),
            shadowWheel = Wheel(200f, 0.25f), highWheel = Wheel(40f, 0.2f),
        ),
    ),
    Preset(
        "Punch",
        EditParams(contrast = 0.3f, vibrance = 0.35f, whites = 0.15f, blacks = -0.15f, vignette = -0.2f),
    ),
    Preset(
        "Warm gold",
        EditParams(temp = 0.3f, tint = 0.05f, highlights = -0.2f, highWheel = Wheel(42f, 0.35f), midWheel = Wheel(30f, 0.15f)),
    ),
    Preset(
        "Cool night",
        EditParams(
            temp = -0.3f, exposure = -0.2f, contrast = 0.15f, shadowWheel = Wheel(215f, 0.4f),
            saturation = -0.2f, vignette = -0.35f,
        ),
    ),
    Preset(
        "Faded",
        EditParams(
            contrast = -0.25f, saturation = -0.3f,
            curves = mapOf(CurveChannel.RGB to s(0f to 0.12f, 0.5f to 0.52f, 1f to 0.92f)),
        ),
    ),
    Preset("Mono", EditParams(mono = true, contrast = 0.1f)),
    Preset(
        "Mono hard",
        EditParams(
            mono = true, contrast = 0.4f, blacks = -0.25f, grain = 0.4f, vignette = -0.3f,
            curves = mapOf(CurveChannel.RGB to s(0f to 0f, 0.25f to 0.18f, 0.75f to 0.84f, 1f to 1f)),
        ),
    ),
)

object CurveMath {
    /**
     * Monotone cubic interpolation (Fritsch–Carlson) through the control points,
     * so curves never overshoot or reverse. Returns [n] samples, 0..1.
     */
    fun sample(points: List<CurvePoint>, n: Int = 256): FloatArray {
        val p = points.sortedBy { it.x }
        val out = FloatArray(n)
        if (p.size < 2) {
            for (i in 0 until n) out[i] = i / (n - 1f)
            return out
        }
        val k = p.size
        val dx = FloatArray(k - 1) { p[it + 1].x - p[it].x }
        val slope = FloatArray(k - 1) { if (dx[it] == 0f) 0f else (p[it + 1].y - p[it].y) / dx[it] }
        val m = FloatArray(k)
        m[0] = slope[0]; m[k - 1] = slope[k - 2]
        for (i in 1 until k - 1) m[i] = if (slope[i - 1] * slope[i] <= 0f) 0f else (slope[i - 1] + slope[i]) / 2f
        for (i in 0 until k - 1) {
            if (slope[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
            val a = m[i] / slope[i]
            val b = m[i + 1] / slope[i]
            val h = a * a + b * b
            if (h > 9f) {
                val t = 3f / kotlin.math.sqrt(h)
                m[i] = t * a * slope[i]; m[i + 1] = t * b * slope[i]
            }
        }
        var seg = 0
        for (i in 0 until n) {
            val x = i / (n - 1f)
            out[i] = when {
                x <= p[0].x -> p[0].y
                x >= p[k - 1].x -> p[k - 1].y
                else -> {
                    while (seg < k - 2 && x > p[seg + 1].x) seg++
                    val h = dx[seg]
                    val t = (x - p[seg].x) / h
                    val t2 = t * t; val t3 = t2 * t
                    (2 * t3 - 3 * t2 + 1) * p[seg].y + (t3 - 2 * t2 + t) * h * m[seg] +
                        (-2 * t3 + 3 * t2) * p[seg + 1].y + (t3 - t2) * h * m[seg + 1]
                }
            }.coerceIn(0f, 1f)
        }
        return out
    }

    fun isIdentity(points: List<CurvePoint>) = points.all { abs(it.x - it.y) < 0.002f }
}
