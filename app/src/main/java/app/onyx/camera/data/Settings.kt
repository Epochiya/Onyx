package app.onyx.camera.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class PhotoFormat(val label: String, val hint: String) {
    RAW_JPEG("RAW (DNG) + JPEG", "Sensor data plus a clean preview"),
    RAW("RAW (DNG) only", "Straight sensor data"),
    JPEG("JPEG", "Smallest files");

    val wantsRaw get() = this != JPEG
    val wantsJpeg get() = this != RAW
    val badge get() = when (this) { RAW_JPEG -> "RAW + JPEG"; RAW -> "RAW"; JPEG -> "JPEG" }
}

/** Strength levels for the quick NR / sharpening buttons. Off always means hardware fully off. */
enum class Level(val label: String) {
    OFF("Off"), LOW("Low"), MED("Med"), HIGH("High");

    fun next() = entries[(ordinal + 1) % entries.size]
}

enum class ThemeMode(val label: String) { DARK("Dark"), LIGHT("Light"), SYSTEM("System") }

enum class Accent(val label: String, val dark: Long, val light: Long) {
    // The default: white light on black.
    WHITE("White", 0xFFF4F6F7, 0xFF141A1D),
    CYAN("Cyan", 0xFF5EC8D8, 0xFF0B7285),
    VIOLET("Violet", 0xFF9C8CF0, 0xFF5B4BC4),
    AMBER("Amber", 0xFFF0B45A, 0xFF9A5B00),
    ROSE("Rose", 0xFFF07A8C, 0xFFB02A44),
}

/**
 * Optional processing for one lens. Everything defaults to off except
 * lens distortion correction, matching the concept.
 */
data class Processing(
    val noise: Level = Level.OFF,
    val sharpen: Level = Level.OFF,
    val hotPixel: Boolean = false,
    val distortion: Boolean = true,
    val aberration: Boolean = false,
) {
    val isPure get() = noise == Level.OFF && sharpen == Level.OFF && !hotPixel
}

data class AppSettings(
    val format: PhotoFormat = PhotoFormat.RAW_JPEG,
    val theme: ThemeMode = ThemeMode.DARK,
    val accent: Accent = Accent.WHITE,
    val grid: Boolean = true,
    val volumeShutter: Boolean = true,
    val resume: Boolean = true,
    val lastLens: String? = null,
    /** Id of the mode used last (old saves held "PHOTO"/"PRO"). */
    val lastMode: String = BuiltInModes.PHOTO.id,
    val processing: Map<String, Processing> = emptyMap(),
    /** Chosen in the launch sequence; null until then. */
    val phone: String? = null,
    val onboarded: Boolean = false,
    val customModes: List<ShootMode> = emptyList(),
    /** Your strip layout for built-in modes, by mode id. */
    val stripLayouts: Map<String, List<StripItem>> = emptyMap(),
    /** Last clip number used, for A001_C001-style names. */
    val clipCounter: Int = 0,
) {
    fun processingFor(lensKey: String) = processing[lensKey] ?: Processing()

    /** Every mode in carousel order, with your strip layouts applied. */
    val modes: List<ShootMode>
        get() = (BuiltInModes.all + customModes).map { m -> stripLayouts[m.id]?.let { m.copy(strip = it) } ?: m }

    fun mode(id: String) = modes.firstOrNull { it.id == id } ?: BuiltInModes.PHOTO
}

private val Context.store by preferencesDataStore("onyx_settings")

class SettingsRepository(private val context: Context) {

    private object K {
        val format = stringPreferencesKey("format")
        val theme = stringPreferencesKey("theme")
        val accent = stringPreferencesKey("accent")
        val grid = booleanPreferencesKey("grid")
        val volume = booleanPreferencesKey("volume_shutter")
        val resume = booleanPreferencesKey("resume")
        val lastLens = stringPreferencesKey("last_lens")
        val lastMode = stringPreferencesKey("last_mode")
        val processing = stringPreferencesKey("processing")
        val phone = stringPreferencesKey("phone")
        val onboarded = booleanPreferencesKey("onboarded")
        val customModes = stringPreferencesKey("custom_modes")
        val stripLayouts = stringPreferencesKey("strip_layouts")
        val clipCounter = androidx.datastore.preferences.core.intPreferencesKey("clip_counter")
        val lookV2 = booleanPreferencesKey("look_v2")
    }

    val settings: Flow<AppSettings> = context.store.data.map { it.toSettings() }

    private fun Preferences.toSettings() = AppSettings(
        format = enum(K.format, PhotoFormat.RAW_JPEG),
        theme = enum(K.theme, ThemeMode.DARK),
        // Installs from before the black-and-white look switch to it once.
        accent = if (this[K.lookV2] != true) Accent.WHITE else enum(K.accent, Accent.WHITE),
        grid = this[K.grid] ?: true,
        volumeShutter = this[K.volume] ?: true,
        resume = this[K.resume] ?: true,
        lastLens = this[K.lastLens],
        lastMode = when (val m = this[K.lastMode]) { null, "PHOTO" -> "photo"; "PRO" -> "pro"; else -> m },
        processing = decodeProcessing(this[K.processing]),
        phone = this[K.phone],
        onboarded = this[K.onboarded] ?: false,
        customModes = ShootMode.listFromJson(this[K.customModes]),
        stripLayouts = decodeLayouts(this[K.stripLayouts]),
        clipCounter = this[K.clipCounter] ?: 0,
    )

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.store.edit { p ->
            val n = transform(p.toSettings())
            p[K.format] = n.format.name
            p[K.theme] = n.theme.name
            p[K.accent] = n.accent.name
            p[K.grid] = n.grid
            p[K.volume] = n.volumeShutter
            p[K.resume] = n.resume
            n.lastLens?.let { p[K.lastLens] = it } ?: p.remove(K.lastLens)
            p[K.lastMode] = n.lastMode
            p[K.processing] = encodeProcessing(n.processing)
            n.phone?.let { p[K.phone] = it } ?: p.remove(K.phone)
            p[K.onboarded] = n.onboarded
            p[K.customModes] = ShootMode.listToJson(n.customModes)
            p[K.stripLayouts] = n.stripLayouts.entries.joinToString(";") { (k, v) -> k + "=" + v.joinToString(",") { it.name } }
            p[K.clipCounter] = n.clipCounter
            p[K.lookV2] = true
        }
    }

    private inline fun <reified E : Enum<E>> Preferences.enum(key: Preferences.Key<String>, def: E): E =
        this[key]?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: def

    private fun decodeLayouts(s: String?): Map<String, List<StripItem>> =
        s.orEmpty().split(";").filter { "=" in it }.associate { row ->
            val (k, v) = row.split("=", limit = 2)
            k to v.split(",").mapNotNull { n -> StripItem.entries.firstOrNull { it.name == n } }
        }

    // Compact text format: lens|noise|sharpen|hot|dist|ab;lens|...
    private fun encodeProcessing(m: Map<String, Processing>) = m.entries.joinToString(";") { (k, v) ->
        listOf(k, v.noise.name, v.sharpen.name, v.hotPixel, v.distortion, v.aberration).joinToString("|")
    }

    private fun decodeProcessing(s: String?): Map<String, Processing> {
        if (s.isNullOrBlank()) return emptyMap()
        return s.split(";").mapNotNull { row ->
            val f = row.split("|")
            if (f.size != 6) return@mapNotNull null
            runCatching {
                f[0] to Processing(
                    Level.valueOf(f[1]), Level.valueOf(f[2]),
                    f[3].toBoolean(), f[4].toBoolean(), f[5].toBoolean(),
                )
            }.getOrNull()
        }.toMap()
    }
}
