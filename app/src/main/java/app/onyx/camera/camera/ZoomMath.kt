package app.onyx.camera.camera

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * A lens that can carry the picture at some zoom: its optical [multiplier] (relative to the
 * main lens) and how far it can be cropped digitally ([digitalMin]..[digitalMax]).
 */
data class ZoomBase(val index: Int, val multiplier: Float, val digitalMin: Float, val digitalMax: Float)

/** Which lens to use and how much digital zoom to add on it. */
data class ZoomPick(val index: Int, val digital: Float)

/** Pure zoom maths, shared by the zoom control and the camera. */
object ZoomMath {

    private const val EPS = 1e-3f

    /**
     * Picks the lens for zoom [z]: the longest lens that doesn't need to zoom *out* digitally
     * (best optics), else any lens that can reach [z] by cropping, else the nearest one.
     */
    fun pick(z: Float, bases: List<ZoomBase>): ZoomPick {
        require(bases.isNotEmpty()) { "no lenses" }
        fun canReach(b: ZoomBase) = (z / b.multiplier).let { it >= b.digitalMin - EPS && it <= b.digitalMax + EPS }
        val optical = bases.filter { it.multiplier <= z + EPS && canReach(it) }.maxByOrNull { it.multiplier }
        val any = optical ?: bases.filter { canReach(it) }.minByOrNull { abs(it.multiplier - z) }
        // Out of every lens's reach: the lens whose reach comes closest to [z].
        val b = any ?: bases.minBy { reachGap(z, it) }
        return ZoomPick(b.index, (z / b.multiplier).coerceIn(b.digitalMin, b.digitalMax))
    }

    /** How far (in log terms) [z] lies outside what lens [b] can reach. 0 if it can. */
    private fun reachGap(z: Float, b: ZoomBase): Float {
        val lo = b.multiplier * b.digitalMin
        val hi = b.multiplier * b.digitalMax
        return when {
            z < lo -> ln(lo / z)
            z > hi -> ln(z / hi)
            else -> 0f
        }
    }

    /** Position 0..1 on a log-scaled dial, so each doubling takes the same distance. */
    fun position(z: Float, min: Float, max: Float): Float =
        if (max <= min) 0f else (ln(z.coerceIn(min, max) / min) / ln(max / min)).coerceIn(0f, 1f)

    /** Zoom at a dial position 0..1. */
    fun zoomAt(pos: Float, min: Float, max: Float): Float = min * (max / min).pow(pos.coerceIn(0f, 1f))

    /** Snaps to a lens stop when within [tolerance] (fraction of a doubling) of it. */
    fun snap(z: Float, stops: List<Float>, tolerance: Float = 0.06f): Float =
        stops.firstOrNull { abs(ln(z / it) / ln(2f)) < tolerance } ?: z

    /** The stop index whose band [z] is in (for highlighting the lens buttons). */
    fun activeStop(z: Float, stops: List<Float>): Int {
        if (stops.isEmpty()) return -1
        return stops.indices.lastOrNull { stops[it] <= z + EPS } ?: 0
    }

    /** "0.6", "1", "2.4", "10" — one decimal below 10, whole numbers above. */
    fun label(z: Float): String = when {
        z < 0.995f -> String.format(java.util.Locale.US, "%.1f", z).removePrefix("0")
        z >= 9.95f -> z.roundToInt().toString()
        abs(z - z.roundToInt()) < 0.05f -> z.roundToInt().toString()
        else -> String.format(java.util.Locale.US, "%.1f", z)
    }
}
