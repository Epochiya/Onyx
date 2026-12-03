package app.onyx.camera.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.params.RggbChannelVector
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

enum class ControlKind(val label: String) { ISO("ISO"), SHUTTER("SHUTTER"), WB("WB"), FOCUS("FOCUS"), EV("EV") }

/** Manual values. null means automatic. */
data class ManualControls(
    val iso: Int? = null,
    val exposureNs: Long? = null,
    val kelvin: Int? = null,
    val focusDiopters: Float? = null,
    val evIndex: Int? = null,
) {
    fun isAuto(kind: ControlKind) = when (kind) {
        ControlKind.ISO -> iso == null
        ControlKind.SHUTTER -> exposureNs == null
        ControlKind.WB -> kelvin == null
        ControlKind.FOCUS -> focusDiopters == null
        ControlKind.EV -> evIndex == null
    }

    fun reset(kind: ControlKind) = when (kind) {
        ControlKind.ISO -> copy(iso = null)
        ControlKind.SHUTTER -> copy(exposureNs = null)
        ControlKind.WB -> copy(kelvin = null)
        ControlKind.FOCUS -> copy(focusDiopters = null)
        ControlKind.EV -> copy(evIndex = null)
    }
}

/** The discrete stops each dial offers for the current lens. */
class ControlRanges(c: CameraCharacteristics) {

    val isoStops: List<Int>
    val shutterStops: List<Long>
    val kelvinStops: List<Int> = (2000..10000 step 100).toList()
    val focusStops: List<Float>
    val evStops: List<Int>
    val evStep: Float
    val manualSensor: Boolean
    val manualFocus: Boolean

    init {
        val iso = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        isoStops = STANDARD_ISO.filter { iso == null || (it >= iso.lower && it <= iso.upper) }
            .ifEmpty { listOf(100) }

        val exp = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        shutterStops = STANDARD_SHUTTER_NS.filter { exp == null || (it >= exp.lower && it <= exp.upper) }
            .ifEmpty { listOf(8_333_333L) }

        val minFocus = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        manualFocus = minFocus > 0f
        focusStops = if (manualFocus) (0..60).map { minFocus * it / 60f } else listOf(0f)

        val comp = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        evStep = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: (1f / 3f)
        evStops = if (comp != null) (comp.lower..comp.upper).toList() else listOf(0)

        manualSensor = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true
    }

    fun count(kind: ControlKind) = when (kind) {
        ControlKind.ISO -> isoStops.size
        ControlKind.SHUTTER -> shutterStops.size
        ControlKind.WB -> kelvinStops.size
        ControlKind.FOCUS -> focusStops.size
        ControlKind.EV -> evStops.size
    }

    fun label(kind: ControlKind, i: Int): String = when (kind) {
        ControlKind.ISO -> isoStops[i].toString()
        ControlKind.SHUTTER -> formatShutter(shutterStops[i])
        ControlKind.WB -> "${kelvinStops[i]}K"
        ControlKind.FOCUS -> formatFocus(focusStops[i])
        ControlKind.EV -> formatEv(evStops[i] * evStep)
    }

    /** Index of the current value, or the nearest stop to the live auto value. */
    fun indexOf(kind: ControlKind, m: ManualControls, live: Readout): Int = when (kind) {
        ControlKind.ISO -> nearest(isoStops.map { it.toDouble() }, (m.iso ?: live.iso ?: 100).toDouble())
        ControlKind.SHUTTER -> nearest(
            shutterStops.map { ln(it.toDouble()) },
            ln((m.exposureNs ?: live.exposureNs ?: 8_333_333L).toDouble()),
        )
        ControlKind.WB -> nearest(kelvinStops.map { it.toDouble() }, (m.kelvin ?: 5200).toDouble())
        ControlKind.FOCUS -> nearest(focusStops.map { it.toDouble() }, (m.focusDiopters ?: live.focusDiopters ?: 0f).toDouble())
        ControlKind.EV -> m.evIndex ?: evStops.indexOf(0).coerceAtLeast(0)
    }

    fun apply(kind: ControlKind, m: ManualControls, i: Int): ManualControls = when (kind) {
        ControlKind.ISO -> m.copy(iso = isoStops[i])
        ControlKind.SHUTTER -> m.copy(exposureNs = shutterStops[i])
        ControlKind.WB -> m.copy(kelvin = kelvinStops[i])
        ControlKind.FOCUS -> m.copy(focusDiopters = focusStops[i])
        ControlKind.EV -> m.copy(evIndex = i)
    }

    fun evSteps(m: ManualControls): Int = m.evIndex?.let { evStops.getOrNull(it) } ?: 0

    private fun nearest(list: List<Double>, v: Double) =
        list.indices.minByOrNull { kotlin.math.abs(list[it] - v) } ?: 0

    companion object {
        val STANDARD_ISO = listOf(
            25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000,
            1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800,
        )
        val STANDARD_SHUTTER_NS: List<Long> = listOf(
            8000, 6400, 5000, 4000, 3200, 2500, 2000, 1600, 1250, 1000, 800, 640, 500, 400, 320,
            250, 200, 160, 125, 100, 80, 60, 50, 40, 30, 25, 20, 15, 13, 10, 8, 6, 5, 4, 3,
        ).map { 1_000_000_000L / it } + listOf(0.4, 0.5, 0.6, 0.8, 1.0, 1.3, 1.6, 2.0, 2.5, 3.2, 4.0, 5.0, 6.0, 8.0, 10.0, 15.0, 20.0, 30.0)
            .map { (it * 1_000_000_000L).toLong() }

        fun formatShutter(ns: Long): String {
            val s = ns / 1e9
            return if (s >= 0.4) {
                if (s == s.roundToInt().toDouble()) "${s.roundToInt()}s" else String.format(Locale.US, "%.1fs", s)
            } else "1/${(1 / s).roundToInt()}"
        }

        fun formatFocus(d: Float): String = when {
            d <= 0.001f -> "∞"
            1f / d >= 10f -> "${(1f / d).roundToInt()}m"
            1f / d >= 1f -> String.format(Locale.US, "%.1fm", 1f / d)
            else -> "${(100f / d).roundToInt()}cm"
        }

        fun formatEv(ev: Float): String = when {
            kotlin.math.abs(ev) < 0.01f -> "0.0"
            ev > 0 -> String.format(Locale.US, "+%.1f", ev)
            else -> String.format(Locale.US, "%.1f", ev)
        }

        /**
         * White balance gains for a light source of [kelvin], so that light renders neutral.
         * Blackbody colour approximation (Tanner Helland), normalised so the smallest gain is 1.
         */
        fun kelvinGains(kelvin: Int): RggbChannelVector {
            val t = kelvin / 100.0
            val r = if (t <= 66) 255.0 else (329.698727446 * (t - 60).pow(-0.1332047592)).coerceIn(0.0, 255.0)
            val g = if (t <= 66) (99.4708025861 * ln(t) - 161.1195681661).coerceIn(1.0, 255.0)
            else (288.1221695283 * (t - 60).pow(-0.0755148492)).coerceIn(1.0, 255.0)
            val b = when {
                t >= 66 -> 255.0
                t <= 19 -> 1.0
                else -> (138.5177312231 * ln(t - 10) - 305.0447927307).coerceIn(1.0, 255.0)
            }
            var gr = (g / r).toFloat()
            var gb = (g / b).toFloat()
            var gg = 1f
            val min = minOf(gr, gb, gg)
            gr /= min; gb /= min; gg /= min
            return RggbChannelVector(gr, gg, gg, gb)
        }
    }
}

/** Live values reported by the camera, for the on-screen readout. */
data class Readout(
    val iso: Int? = null,
    val exposureNs: Long? = null,
    val focusDiopters: Float? = null,
    val afLocked: Boolean = false,
)
