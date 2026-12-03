package app.onyx.camera.data

import app.onyx.camera.editor.EditParams
import org.json.JSONArray
import org.json.JSONObject

/** How a mode exposes. */
enum class Base(val label: String) {
    AUTO("Auto"), // point and shoot: the camera decides everything
    MANUAL("Manual"), // ISO, shutter, WB and focus dials
    NIGHT("Night"), // automatic, but allowed long exposures for low light
    VIDEO("Video"), // automatic video
    CINE("Cine"), // manual video: shutter angle, fixed frame rate, rack focus
    ;

    val isVideo get() = this == VIDEO || this == CINE
}

enum class VideoRes(val label: String, val width: Int, val height: Int) {
    UHD("4K", 3840, 2160), FHD("1080p", 1920, 1080),
}

/** How a video mode records. */
data class VideoSpec(
    val res: VideoRes = VideoRes.UHD,
    val fps: Int = 30,
    val hevc: Boolean = true,
    /** Onyx Log: a flat curve for grading; the viewfinder shows it back in normal contrast. */
    val log: Boolean = false,
    /** Lock the shutter to half the frame time (the film look); ISO follows the light. */
    val shutter180: Boolean = false,
    val guides239: Boolean = false,
    /** Save gyro data beside each clip for stabilising in Gyroflow. */
    val gyro: Boolean = true,
) {
    /** Bits per second: generous, as this is the camera's master file. */
    val bitrate get() = when (res) {
        VideoRes.UHD -> if (hevc) 80_000_000 else 100_000_000
        VideoRes.FHD -> if (hevc) 25_000_000 else 35_000_000
    } * (if (fps > 30) 2 else 1)

    val summary get() = "${res.label} · $fps fps · ${if (hevc) "HEVC" else "H.264"}" + (if (log) " · Log" else "") + (if (shutter180) " · 180°" else "")

    fun toJson(): JSONObject = JSONObject().apply {
        put("res", res.name); put("fps", fps); put("hevc", hevc); put("log", log)
        put("s180", shutter180); put("g239", guides239); put("gyro", gyro)
    }

    companion object {
        fun fromJson(o: JSONObject) = VideoSpec(
            res = VideoRes.entries.firstOrNull { it.name == o.optString("res") } ?: VideoRes.UHD,
            fps = o.optInt("fps", 30),
            hevc = o.optBoolean("hevc", true),
            log = o.optBoolean("log", false),
            shutter180 = o.optBoolean("s180", false),
            guides239 = o.optBoolean("g239", false),
            gyro = o.optBoolean("gyro", true),
        )
    }
}

/** Controls that can sit on the strip above the mode row. */
enum class StripItem(val label: String, val manualOnly: Boolean) {
    NR("Noise reduction", false),
    SHARP("Sharpening", false),
    EV("Exposure", false),
    ISO("ISO", true),
    SHUTTER("Shutter", true),
    WB("White balance", true),
    FOCUS("Focus", true),
    ADVANCED("Advanced", true),
    // Cine: mark focus A and B, then pull between them.
    RACK("Rack focus", true),
}

/**
 * A mode is a bundle: how it exposes, what it saves, the look it shoots with, its processing,
 * which controls show and which lens it opens on. Built-in and custom modes are the same thing.
 */
data class ShootMode(
    val id: String,
    val name: String,
    val builtIn: Boolean,
    val base: Base,
    /** null: use the format chosen in Settings. */
    val format: PhotoFormat? = null,
    /** A look shown live while shooting and saved with the photo as an undoable edit. */
    val look: EditParams? = null,
    val lookName: String? = null,
    /** null: use each lens's own processing from Settings. */
    val noise: Level? = null,
    val sharpen: Level? = null,
    val strip: List<StripItem> = emptyList(),
    /** Lens key to open on, or null to stay on the current lens. */
    val lens: String? = null,
    /** Set for video modes. */
    val video: VideoSpec? = null,
) {
    /** Manual dials apply in Manual and Cine. */
    val manual get() = base == Base.MANUAL || base == Base.CINE
    val isVideo get() = base.isVideo
    /** The recording settings, with defaults for a video mode that has none saved. */
    val videoSpec get() = video ?: VideoSpec()
    val label get() = name.uppercase()

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("base", base.name)
        format?.let { put("format", it.name) }
        look?.let { put("look", it.toJson()) }
        lookName?.let { put("lookName", it) }
        noise?.let { put("noise", it.name) }
        sharpen?.let { put("sharpen", it.name) }
        put("strip", JSONArray(strip.map { it.name }))
        lens?.let { put("lens", it) }
        video?.let { put("video", it.toJson()) }
    }

    companion object {
        fun fromJson(o: JSONObject) = ShootMode(
            id = o.getString("id"),
            name = o.optString("name", "Mode"),
            builtIn = false,
            base = Base.entries.firstOrNull { it.name == o.optString("base") } ?: Base.AUTO,
            format = PhotoFormat.entries.firstOrNull { it.name == o.optString("format") },
            look = o.optJSONObject("look")?.let { EditParams.fromJson(it) },
            lookName = o.optString("lookName").ifEmpty { null },
            noise = Level.entries.firstOrNull { it.name == o.optString("noise") },
            sharpen = Level.entries.firstOrNull { it.name == o.optString("sharpen") },
            strip = o.optJSONArray("strip")?.let { a -> List(a.length()) { a.getString(it) } }
                ?.mapNotNull { n -> StripItem.entries.firstOrNull { it.name == n } }.orEmpty(),
            lens = o.optString("lens").ifEmpty { null },
            video = o.optJSONObject("video")?.let { VideoSpec.fromJson(it) },
        )

        fun listToJson(list: List<ShootMode>) = JSONArray(list.map { it.toJson() }).toString()

        fun listFromJson(s: String?): List<ShootMode> = runCatching {
            if (s.isNullOrBlank()) return emptyList()
            val a = JSONArray(s)
            List(a.length()) { fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }
}

object BuiltInModes {
    val PHOTO = ShootMode("photo", "Photo", true, Base.AUTO)
    val PRO = ShootMode(
        "pro", "Pro", true, Base.MANUAL,
        strip = listOf(StripItem.NR, StripItem.SHARP, StripItem.EV, StripItem.ADVANCED),
    )
    val NIGHT = ShootMode("night", "Night", true, Base.NIGHT, strip = listOf(StripItem.EV))
    val NIGHT_RAW = ShootMode(
        "night_raw", "Night RAW", true, Base.NIGHT, format = PhotoFormat.RAW_JPEG,
        strip = listOf(StripItem.EV, StripItem.NR),
    )
    val STREET_BW = ShootMode(
        "street_bw", "Street B&W", true, Base.AUTO,
        look = EditParams(mono = true, contrast = 0.25f, blacks = -0.15f, grain = 0.25f),
        lookName = "Street mono",
        strip = listOf(StripItem.EV),
    )

    val VIDEO = ShootMode("video", "Video", true, Base.VIDEO, video = VideoSpec(), strip = listOf(StripItem.EV))
    val CINE = ShootMode(
        "cine", "Cine", true, Base.CINE,
        video = VideoSpec(fps = 24, shutter180 = true, guides239 = true),
        strip = listOf(StripItem.RACK, StripItem.WB, StripItem.FOCUS, StripItem.ADVANCED),
    )
    val CINE_LOG = ShootMode(
        "cine_log", "Cine Log", true, Base.CINE,
        video = VideoSpec(fps = 24, log = true, shutter180 = true, guides239 = true),
        strip = listOf(StripItem.RACK, StripItem.WB, StripItem.FOCUS, StripItem.ADVANCED),
    )

    /** Order in the carousel. Photo sits in the middle by default. */
    val all = listOf(NIGHT, NIGHT_RAW, PHOTO, PRO, VIDEO, CINE, CINE_LOG, STREET_BW)
}
