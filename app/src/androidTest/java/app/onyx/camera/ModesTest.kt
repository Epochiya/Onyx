package app.onyx.camera

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.onyx.camera.data.AppSettings
import app.onyx.camera.data.Base
import app.onyx.camera.data.BuiltInModes
import app.onyx.camera.data.Level
import app.onyx.camera.data.PhotoFormat
import app.onyx.camera.data.ShootMode
import app.onyx.camera.data.StripItem
import app.onyx.camera.editor.EditParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Modes are stored as JSON (org.json), so these run on the device. */
@RunWith(AndroidJUnit4::class)
class ModesTest {

    private val custom = ShootMode(
        id = "custom_1", name = "Cine 24", builtIn = false, base = Base.MANUAL,
        format = PhotoFormat.RAW, look = EditParams(mono = true, grain = 0.3f), lookName = "Mono",
        noise = Level.OFF, sharpen = Level.LOW,
        strip = listOf(StripItem.SHUTTER, StripItem.ISO, StripItem.ADVANCED), lens = "back_3",
    )

    @Test
    fun customModeSurvivesSaving() {
        val back = ShootMode.listFromJson(ShootMode.listToJson(listOf(custom)))
        assertEquals(listOf(custom), back)
    }

    @Test
    fun badDataGivesNoModes() {
        assertTrue(ShootMode.listFromJson("not json").isEmpty())
        assertTrue(ShootMode.listFromJson(null).isEmpty())
    }

    @Test
    fun carouselHasBuiltInsThenYours() {
        val s = AppSettings(customModes = listOf(custom))
        assertEquals(BuiltInModes.all.map { it.id } + "custom_1", s.modes.map { it.id })
    }

    @Test
    fun stripLayoutAppliesToBuiltIns() {
        val s = AppSettings(stripLayouts = mapOf("pro" to listOf(StripItem.ISO, StripItem.ADVANCED)))
        assertEquals(listOf(StripItem.ISO, StripItem.ADVANCED), s.mode("pro").strip)
    }

    @Test
    fun photoIsPurePointAndShoot() {
        assertTrue(BuiltInModes.PHOTO.strip.isEmpty())
        assertEquals(Base.AUTO, BuiltInModes.PHOTO.base)
        assertEquals(BuiltInModes.PHOTO, AppSettings().mode("missing"))
    }
}
