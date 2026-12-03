package app.onyx.camera.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraCharacteristics.LENS_FACING
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * One selectable "lens" in the UI. It can be:
 * - a camera the phone lists directly,
 * - a physical lens hidden inside a logical camera ([physicalId] set), streamed directly, or
 * - the main camera at a zoom ratio, when nothing better is exposed.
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
    val physicalId: String? = null,
) {
    val title get() = when {
        front -> "Front"
        multiplier < 0.9f -> "Ultrawide"
        abs(multiplier - 1f) < 0.1f -> "Main"
        else -> "$label× Tele"
    }
}

object LensCatalog {

    private data class Cam(val id: String, val chars: CameraCharacteristics, val equiv: Float, val physicalOf: String? = null)

    fun discover(manager: CameraManager, profile: PhoneProfile): List<Lens> {
        val listed = manager.cameraIdList.mapNotNull { id ->
            val c = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: return@mapNotNull null
            Cam(id, c, equivalentFocal(c))
        }
        val back = listed.filter { it.chars.get(LENS_FACING) == CameraMetadata.LENS_FACING_BACK }
        val front = listed.firstOrNull { it.chars.get(LENS_FACING) == CameraMetadata.LENS_FACING_FRONT }

        // Physical lenses hidden inside a logical back camera (Samsung does this).
        val hidden = if (!profile.usePhysicalLenses) emptyList() else back
            .filter { isLogical(it.chars) }
            .flatMap { logical ->
                logical.chars.physicalCameraIds.mapNotNull { pid ->
                    val pc = runCatching { manager.getCameraCharacteristics(pid) }.getOrNull() ?: return@mapNotNull null
                    if (pc.get(LENS_FACING) != CameraMetadata.LENS_FACING_BACK) return@mapNotNull null
                    Cam(logical.id, pc, equivalentFocal(pc), physicalOf = pid)
                }
            }

        val result = mutableListOf<Lens>()
        if (back.isNotEmpty()) {
            val main = back.minBy { abs(it.equiv - 25f) }
            val seen = mutableSetOf<Int>()
            // Listed cameras first, then hidden physical lenses for anything still missing.
            for (cam in back.sortedBy { it.equiv } + hidden.sortedBy { it.equiv }) {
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
                    physicalId = cam.physicalOf,
                )
            }
            // Fill the phone's remaining zoom steps with the main camera's zoom ratio.
            val range = main.chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            if (range != null) {
                for (target in profile.zoomStops) {
                    if (abs(target - 1f) < 0.05f) continue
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
                        supportsRaw = supportsRaw(main.chars) && !profile.rawOnlyOnPhysicalLenses,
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

    private fun isLogical(c: CameraCharacteristics) =
        c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA) == true

    fun label(m: Float): String = when {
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
