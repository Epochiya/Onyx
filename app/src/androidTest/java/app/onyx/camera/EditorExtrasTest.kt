package app.onyx.camera

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import app.onyx.camera.editor.Aspect
import app.onyx.camera.editor.Crop
import app.onyx.camera.editor.CubeLut
import app.onyx.camera.editor.EditParams
import app.onyx.camera.editor.Geometry
import app.onyx.camera.editor.GpuCube
import app.onyx.camera.editor.Renderer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class EditorExtrasTest {

    private fun card(w: Int = 120, h: Int = 80): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) {
            b.setPixel(x, y, Color.HSVToColor(floatArrayOf(x * 360f / w, 0.7f, 0.2f + 0.8f * y / h)))
        }
        return b
    }

    private fun diff(a: Bitmap, b: Bitmap): Double {
        var s = 0L
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getPixel(x, y); val q = b.getPixel(x, y)
            s += abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))
        }
        return s.toDouble() / (a.width * a.height * 3)
    }

    private fun identityCube(n: Int): CubeLut {
        val text = buildString {
            appendLine("LUT_3D_SIZE $n")
            for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) appendLine("${r / (n - 1f)} ${g / (n - 1f)} ${b / (n - 1f)}")
        }
        return CubeLut.parse("identity", text)
    }

    @Test
    fun cropHasTheRightSize() {
        val out = Geometry.apply(card(), Crop(0.25f, 0.5f, 0.75f, 1f))
        assertEquals(60, out.width)
        assertEquals(40, out.height)
    }

    @Test
    fun quarterTurnSwapsSides() {
        val out = Geometry.apply(card(), Crop(turns = 1))
        assertEquals(80, out.width)
        assertEquals(120, out.height)
    }

    @Test
    fun straightenKeepsSizeAndFillsCorners() {
        val out = Geometry.apply(card(), Crop(angle = 8f))
        assertEquals(120, out.width)
        assertEquals(Color.alpha(out.getPixel(0, 0)), 255)
        assertEquals(Color.alpha(out.getPixel(119, 79)), 255)
    }

    @Test
    fun identityLutChangesNothing() {
        val src = card()
        val cube = GpuCube.from(identityCube(17))
        val out = Renderer.renderFull(src, EditParams(lut = "identity", lutAmount = 1f), cube)
        assertTrue("identity LUT moved pixels by ${diff(src, out)}", diff(src, out) < 3.0)
    }

    @Test
    fun invertingLutInverts() {
        val n = 9
        val text = buildString {
            appendLine("LUT_3D_SIZE $n")
            for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
                appendLine("${1 - r / (n - 1f)} ${1 - g / (n - 1f)} ${1 - b / (n - 1f)}")
            }
        }
        val cube = GpuCube.from(CubeLut.parse("inv", text))
        val src = card()
        val out = Renderer.renderFull(src, EditParams(lut = "inv"), cube)
        val p = src.getPixel(60, 60); val q = out.getPixel(60, 60)
        assertTrue(abs(255 - Color.red(p) - Color.red(q)) < 12)
    }

    /** A card with fine and coarse detail for the clarity / texture sliders to act on. */
    private fun detailCard(w: Int = 120, h: Int = 80): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) {
            val fine = if ((x / 2 + y / 2) % 2 == 0) 40 else -40
            val coarse = if ((x / 12 + y / 12) % 2 == 0) 50 else -50
            val v = (128 + fine + coarse).coerceIn(0, 255)
            b.setPixel(x, y, Color.rgb(v, (v * 0.9).toInt(), (v * 0.8).toInt()))
        }
        return b
    }

    @Test
    fun detailSlidersRender() {
        val src = detailCard()
        listOf(EditParams(clarity = 0.8f), EditParams(texture = -0.6f), EditParams(dehaze = 0.7f), EditParams(dehaze = -0.5f))
            .forEach { p -> assertTrue("$p had no effect", diff(src, Renderer.renderFull(src, p)) > 0.5) }
    }

    @Test
    fun recipeWithCropAndLutSurvivesSaving() {
        val p = EditParams(
            clarity = 0.3f, texture = -0.2f, dehaze = 0.1f, lut = "Kodak 2383", lutAmount = 0.6f,
            crop = Crop(0.1f, 0.2f, 0.9f, 0.8f, turns = 3, flip = true, angle = -2.5f, aspect = Aspect.R4_5),
        )
        assertEquals(p, EditParams.fromJson(JSONObject(p.toJson().toString())))
    }
}
