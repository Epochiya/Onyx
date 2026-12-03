package app.onyx.camera

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import app.onyx.camera.editor.BUILT_IN_PRESETS
import app.onyx.camera.editor.CurveChannel
import app.onyx.camera.editor.CurvePoint
import app.onyx.camera.editor.EditParams
import app.onyx.camera.editor.Renderer
import app.onyx.camera.editor.Wheel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Runs on a real (virtual) device: AGSL shaders only compile on Android itself. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class EditorRenderTest {

    private val everything = EditParams(
        exposure = 0.7f, contrast = 0.3f, highlights = -0.4f, shadows = 0.5f, whites = 0.2f, blacks = -0.2f,
        temp = 0.3f, tint = -0.1f, vibrance = 0.4f, saturation = -0.2f,
        hslHue = List(8) { 0.3f }, hslSat = List(8) { -0.2f }, hslLum = List(8) { 0.1f },
        curves = mapOf(
            CurveChannel.RGB to listOf(CurvePoint(0f, 0.05f), CurvePoint(0.5f, 0.6f), CurvePoint(1f, 0.95f)),
            CurveChannel.BLUE to listOf(CurvePoint(0f, 0.1f), CurvePoint(1f, 0.9f)),
        ),
        shadowWheel = Wheel(210f, 0.5f, 0.1f), midWheel = Wheel(30f, 0.3f), highWheel = Wheel(50f, 0.4f, -0.1f),
        gradeBlend = 0.7f, gradeBalance = 0.2f, vignette = -0.4f, grain = 0.3f,
    )

    /** A colourful test card: hue across, brightness down. */
    private fun testCard(w: Int = 96, h: Int = 64): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) {
            b.setPixel(x, y, Color.HSVToColor(floatArrayOf(x * 360f / w, 0.8f, 0.15f + 0.85f * y / h)))
        }
        return b
    }

    private fun diff(a: Bitmap, b: Bitmap): Double {
        var sum = 0L
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getPixel(x, y); val q = b.getPixel(x, y)
            sum += abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))
        }
        return sum.toDouble() / (a.width * a.height * 3)
    }

    @Test
    fun shaderCompiles() {
        Renderer.shader(everything, 100f, 100f, null)
    }

    @Test
    fun originalIsUnchanged() {
        val src = testCard()
        val out = Renderer.renderFull(src, EditParams())
        assertEquals(src.width, out.width)
        assertEquals(src.height, out.height)
        assertTrue("identity changed pixels by ${diff(src, out)}", diff(src, out) < 2.0)
    }

    @Test
    fun everyAdjustmentChangesTheImage() {
        val src = testCard()
        val out = Renderer.renderFull(src, everything)
        assertEquals(src.width, out.width)
        assertTrue("edit had no visible effect", diff(src, out) > 5.0)
    }

    @Test
    fun exposureBrightens() {
        val src = testCard()
        val out = Renderer.renderFull(src, EditParams(exposure = 1f))
        val p = src.getPixel(48, 20); val q = out.getPixel(48, 20)
        assertTrue(Color.luminance(q) > Color.luminance(p))
    }

    @Test
    fun monoRemovesColour() {
        val out = Renderer.renderFull(testCard(), EditParams(mono = true))
        val p = out.getPixel(30, 40)
        assertTrue(abs(Color.red(p) - Color.green(p)) <= 2 && abs(Color.green(p) - Color.blue(p)) <= 2)
    }

    @Test
    fun everyPresetRenders() {
        val src = testCard()
        BUILT_IN_PRESETS.forEach { Renderer.renderFull(src, it.params) }
    }

    @Test
    fun recipeSurvivesSaving() {
        val back = EditParams.fromJson(JSONObject(everything.toJson().toString()))
        assertEquals(everything, back)
    }
}
