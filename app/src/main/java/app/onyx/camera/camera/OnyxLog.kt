package app.onyx.camera.camera

import android.hardware.camera2.params.TonemapCurve
import app.onyx.camera.editor.CurvePoint
import kotlin.math.log10
import kotlin.math.pow

/**
 * Onyx Log: a flat logarithmic curve for video, so highlights and shadows survive for grading.
 * The camera writes it in place of its normal tone curve; the viewfinder shows it converted
 * back to normal contrast so you can still judge the shot.
 */
object OnyxLog {
    private const val A = 60f
    private val norm = log10(1f + A)

    /** Linear light (0..1) → log code value (0..1). */
    fun encode(x: Float) = log10(1f + A * x.coerceIn(0f, 1f)) / norm

    /** Log code value → linear light. */
    fun decode(y: Float) = ((10f.pow(y.coerceIn(0f, 1f) * norm)) - 1f) / A

    private fun srgb(x: Float) = if (x <= 0.0031308f) 12.92f * x else 1.055f * x.pow(1f / 2.4f) - 0.055f

    /** The curve the camera records with, in Camera2's (in, out) pair format, same for R, G and B. */
    fun tonemapCurve(maxPoints: Int): TonemapCurve {
        val n = maxPoints.coerceIn(2, 64)
        val pts = FloatArray(n * 2)
        for (i in 0 until n) {
            val x = i / (n - 1f)
            pts[i * 2] = x
            pts[i * 2 + 1] = encode(x)
        }
        return TonemapCurve(pts, pts.copyOf(), pts.copyOf())
    }

    /** Viewfinder monitoring: log code values back to normal (sRGB) contrast, as an editor curve. */
    fun monitorCurve(): List<CurvePoint> = (0..12).map { i ->
        val y = i / 12f
        CurvePoint(y, srgb(decode(y)).coerceIn(0f, 1f))
    }
}
