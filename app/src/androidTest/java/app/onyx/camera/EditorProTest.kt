package app.onyx.camera

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import app.onyx.camera.editor.Crop
import app.onyx.camera.editor.EditParams
import app.onyx.camera.editor.Geometry
import app.onyx.camera.editor.ProParams
import app.onyx.camera.editor.Renderer
import app.onyx.camera.editor.histogramOf
import app.onyx.camera.editor.neutralFrom
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** The professional editor tools, rendered on the device's GPU. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class EditorProTest {

    /** Texture, edges, colour and a bright patch: something for every tool to act on. */
    private fun card(w: Int = 160, h: Int = 120): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) {
            val fine = if ((x / 2 + y / 2) % 2 == 0) 30 else -30
            val coarse = if ((x / 16 + y / 16) % 2 == 0) 40 else -40
            val bright = if (x in 100..140 && y in 20..50) 110 else 0
            val v = (110 + fine + coarse + bright).coerceIn(0, 255)
            b.setPixel(x, y, Color.rgb(v, (v * 0.8f + x * 0.3f).toInt().coerceIn(0, 255), (v * 0.6f + y * 0.5f).toInt().coerceIn(0, 255)))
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

    @Test
    fun everyProToolChangesTheImage() {
        val src = card()
        val cases = mapOf(
            "sharpen" to ProParams(sharpen = 0.8f),
            "sharpen with masking" to ProParams(sharpen = 0.8f, sharpenMask = 0.6f),
            "luminance NR" to ProParams(nrLuma = 1f),
            "colour NR" to ProParams(nrColor = 1f),
            "distortion" to ProParams(distortion = 0.8f),
            "chromatic aberration" to ProParams(chroma = 1f),
            "lens vignetting" to ProParams(lensVignette = 1f),
            "bloom" to ProParams(bloom = 1f),
            "fade" to ProParams(fade = 1f),
            "parametric curve" to ProParams(pShadows = 1f, pHighlights = -1f),
            "calibration" to ProParams(calRedHue = 1f, calBlueSat = 1f),
        )
        cases.forEach { (name, pro) ->
            val d = diff(src, Renderer.renderFull(src, EditParams(pro = pro)))
            assertTrue("$name had no visible effect ($d)", d > 0.4)
        }
    }

    @Test
    fun vignetteShapeAndGrainControlsMatter() {
        val src = card()
        val a = Renderer.renderFull(src, EditParams(vignette = -0.8f))
        val b = Renderer.renderFull(src, EditParams(vignette = -0.8f, pro = ProParams(vigMid = 0.1f, vigFeather = 0.1f)))
        assertTrue("vignette midpoint/feather did nothing", diff(a, b) > 0.4)
        val g1 = Renderer.renderFull(src, EditParams(grain = 0.8f, pro = ProParams(grainSize = 0f)))
        val g2 = Renderer.renderFull(src, EditParams(grain = 0.8f, pro = ProParams(grainSize = 1f)))
        assertTrue("grain size did nothing", diff(g1, g2) > 0.4)
    }

    @Test
    fun clippingWarningPaintsBlownWhitesRed() {
        val white = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val p = Renderer.shader(EditParams(), 40f, 40f, null, clipWarn = true)
        assertNotNull(p)
        // Render through a node with the warning on.
        val out = renderWithClipWarn(white)
        val px = out.getPixel(20, 20)
        assertTrue("expected red, got #${Integer.toHexString(px)}", Color.red(px) > 200 && Color.green(px) < 80)
    }

    private fun renderWithClipWarn(src: Bitmap): Bitmap {
        // Same pipeline as export, but with the clipping overlay switched on.
        val reader = android.media.ImageReader.newInstance(src.width, src.height, android.graphics.PixelFormat.RGBA_8888, 1,
            android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or android.hardware.HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
        val node = android.graphics.RenderNode("t").apply {
            setPosition(0, 0, src.width, src.height)
            setRenderEffect(Renderer.effect(EditParams(), src.width.toFloat(), src.height.toFloat(), null, clipWarn = true))
            beginRecording().drawBitmap(src, 0f, 0f, null); endRecording()
        }
        val r = android.graphics.HardwareRenderer().apply { setSurface(reader.surface); setContentRoot(node) }
        r.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        val img = reader.acquireNextImage()
        val bmp = Bitmap.wrapHardwareBuffer(img.hardwareBuffer!!, android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))!!.copy(Bitmap.Config.ARGB_8888, false)
        img.close(); r.destroy(); reader.close()
        return bmp
    }

    @Test
    fun perspectiveKeepsTheFrameFull() {
        val src = card()
        for (crop in listOf(Crop(perspV = 0.8f), Crop(perspV = -0.8f), Crop(perspH = 0.7f), Crop(perspV = 0.5f, perspH = -0.5f))) {
            val out = Geometry.apply(src, crop)
            assertEquals(src.width, out.width)
            assertEquals(src.height, out.height)
            for ((x, y) in listOf(0 to 0, out.width - 1 to 0, 0 to out.height - 1, out.width - 1 to out.height - 1)) {
                assertTrue("$crop left an empty corner at $x,$y", Color.alpha(out.getPixel(x, y)) > 200)
            }
            assertTrue("$crop changed nothing", diff(src, out) > 1.0)
        }
    }

    @Test
    fun histogramFindsTheTones() {
        val grey = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(128, 128, 128)) }
        val h = histogramOf(grey)
        assertEquals(32, h.l.indexOfFirst { it > 0.5f })
        assertEquals(0f, h.clipHigh, 0f)
        val white = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        assertEquals(1f, histogramOf(white).clipHigh, 1e-6f)
    }

    @Test
    fun eyedropperNeutralisesATintedPatch() {
        val warm = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(170, 140, 105)) }
        val (t, k) = neutralFrom(warm, 0.5f, 0.5f)!!
        assertTrue("warm patch should cool the image", t < 0f)
        val out = Renderer.renderFull(warm, EditParams(temp = t, tint = k))
        val px = out.getPixel(10, 10)
        assertTrue("not neutral: #${Integer.toHexString(px)}", abs(Color.red(px) - Color.blue(px)) <= 6 && abs(Color.red(px) - Color.green(px)) <= 6)
    }

    @Test
    fun proSettingsAndPerspectiveSurviveSaving() {
        val p = EditParams(
            pro = ProParams(sharpen = 0.4f, sharpenRadius = 1.6f, nrLuma = 0.3f, distortion = -0.2f, bloom = 0.5f, pDarks = 0.3f, calGreenHue = -0.4f, vigRound = 0.6f),
            crop = Crop(perspV = 0.3f, perspH = -0.1f),
        )
        assertEquals(p, EditParams.fromJson(JSONObject(p.toJson().toString())))
        // Old saved edits without the new fields still load as untouched.
        val old = JSONObject("""{"v":1,"exposure":0.5}""")
        assertEquals(ProParams(), EditParams.fromJson(old).pro)
    }
}
