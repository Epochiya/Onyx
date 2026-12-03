package app.onyx.camera.camera

import android.os.Build

/**
 * Per-phone tuning, from what owners and developers report about third-party camera
 * apps on each model. Anything not listed here uses the generic behaviour.
 */
enum class PhoneProfile(
    val label: String,
    val modelPrefixes: List<String>,
    /** Zoom steps to offer, in multiples of the main lens. */
    val zoomStops: List<Float>,
    /** Look for the real lenses hidden behind Samsung's logical camera and stream from them. */
    val usePhysicalLenses: Boolean,
    /**
     * Samsung's driver rejects "manual shutter, auto ISO" (and the reverse), so Onyx computes the
     * missing value itself to keep the same brightness.
     */
    val solveExposurePairs: Boolean,
    /** Zoom-ratio lenses on the logical camera hand back a cropped main-lens RAW; don't call that RAW. */
    val rawOnlyOnPhysicalLenses: Boolean,
    /** Plain-language facts shown in Settings. */
    val notes: List<String>,
) {
    GALAXY_S23(
        label = "Galaxy S23",
        modelPrefixes = listOf("SM-S911"),
        zoomStops = listOf(0.6f, 1f, 3f, 10f),
        usePhysicalLenses = true,
        solveExposurePairs = true,
        rawOnlyOnPhysicalLenses = true,
        notes = listOf(
            "RAW (DNG) is 12 MP from the main lens; Samsung doesn't give other apps the full 50 MP.",
            "3× is the real telephoto lens. 10× is a digital crop.",
            "Manual shutter with auto ISO is fixed up by Onyx, because Samsung's driver doesn't allow it.",
        ),
    ),
    GALAXY_S24_ULTRA(
        label = "Galaxy S24 Ultra",
        modelPrefixes = listOf("SM-S928"),
        zoomStops = listOf(0.6f, 1f, 3f, 5f, 10f),
        usePhysicalLenses = true,
        solveExposurePairs = true,
        rawOnlyOnPhysicalLenses = true,
        notes = listOf(
            "RAW (DNG) is 12 MP; the 200 MP mode is only available in Samsung's own camera.",
            "3× and 5× are real telephoto lenses. 10× is a crop of the 5× lens.",
            "If RAW fails on the main lens, install the latest Samsung update: an early bug blocked it.",
            "Manual shutter with auto ISO is fixed up by Onyx, because Samsung's driver doesn't allow it.",
        ),
    ),
    OTHER(
        label = "None of these",
        modelPrefixes = emptyList(),
        zoomStops = listOf(0.6f, 1f, 3f, 10f),
        usePhysicalLenses = false,
        solveExposurePairs = true,
        rawOnlyOnPhysicalLenses = false,
        notes = listOf(
            "No phone-specific fixes yet: Onyx uses the generic setup that works on any Android phone.",
            "It uses whatever lenses and controls your phone shares with other apps.",
        ),
    );

    /** How sentences name it: "Galaxy S23", or "your phone" for the generic setup. */
    val spoken get() = if (this == OTHER) "your phone" else label

    companion object {
        /** The model this phone reports itself as, if Onyx knows it. */
        fun detect(model: String = Build.MODEL ?: ""): PhoneProfile? =
            entries.firstOrNull { p -> p.modelPrefixes.any { model.uppercase().startsWith(it) } }
    }
}
