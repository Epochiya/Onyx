package app.onyx.camera.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraCharacteristics.LENS_FACING
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * One selectable "lens" in the UI. Usually a physical camera; on phones that only
 * expose a logical camera it can be the same camera at a different zoom ratio.
 */
data class Lens(
    val key: String,
    val cameraId: String,
    val front: Boolean,
    val multiplier: Float,
    val zoomRatio: Float,
    val label: String,
    val supportsRaw: Boolean,
    val physical: Boolean,
) {
    val title get() = when {
        front -> "Front"
        multiplier < 0.9f -> "Ultrawide"
        abs(multiplier - 1f) < 0.1f -> "Main"
        else -> "$label× Tele"
    }
}

object LensCatalog {

    fun discover(manager: CameraManager): List<Lens> {
        data class Cam(val id: String, val chars: CameraCharacteristics, val equiv: Float)

        val cams = manager.cameraIdList.mapNotNull { id ->
            val c = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: return@mapNotNull null
            Cam(id, c, equivalentFocal(c))
        }
        val back = cams.filter { it.chars.get(LENS_FACING) == CameraMetadata.LENS_FACING_BACK }
        val front = cams.firstOrNull { it.chars.get(LENS_FACING) == CameraMetadata.LENS_FACING_FRONT }

        val result = mutableListOf<Lens>()
        if (back.isNotEmpty()) {
            // The main lens is the one closest to a ~24-26mm equivalent.
            val main = back.minBy { abs(it.equiv - 25f) }
            val seen = mutableSetOf<Int>()
            for (cam in back.sortedBy { it.equiv }) {
                val m = cam.equiv / main.equiv
                val bucket = (m * 10).roundToInt()
                if (!seen.add(bucket)) continue
                result += Lens(
                    key = "back_${label(m)}",
                    cameraId = cam.id,
                    front = false,
                    multiplier = m,
                    zoomRatio = 1f,
                    label = label(m),
                    supportsRaw = supportsRaw(cam.chars),
                    physical = true,
                )
            }
            // Fill gaps with the main camera's zoom ratio (Samsung often hides
            // physical lenses behind one logical camera).
            val range = main.chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            if (range != null) {
                for (target in listOf(0.6f, 3f, 10f)) {
                    val z = if (target < 1f) range.lower else target
                    if (z < range.lower || z > range.upper) continue
                    if (target < 1f && range.lower > 0.95f) continue
                    if (result.any { abs(it.multiplier - z) / z < 0.15f }) continue
                    result += Lens(
                        key = "back_${label(z)}",
                        cameraId = main.id,
                        front = false,
                        multiplier = z,
                        zoomRatio = z,
                        label = label(z),
                        supportsRaw = supportsRaw(main.chars),
                        physical = false,
                    )
                }
            }
        }
        result.sortBy { it.multiplier }
        front?.let {
            result += Lens("front", it.id, true, 1f, 1f, "Front", supportsRaw(it.chars), true)
        }
        return result
    }

    private fun label(m: Float): String = when {
        abs(m - 1f) < 0.1f -> "1"
        m < 1f -> String.format(java.util.Locale.US, "%.1f", m).removePrefix("0")
        abs(m - m.roundToInt()) < 0.15f -> m.roundToInt().toString()
        else -> String.format(java.util.Locale.US, "%.1f", m)
    }

    private fun equivalentFocal(c: CameraCharacteristics): Float {
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return 25f
        val size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return 25f
        val diag = sqrt(size.width * size.width + size.height * size.height)
        return if (diag > 0f) focal * 43.27f / diag else 25f
    }

    private fun supportsRaw(c: CameraCharacteristics) =
        c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW) == true
}
