package app.onyx.camera.editor

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.cos
import kotlin.math.sin

/** A zoomed preview: the drawn area starts at ([x], [y]) in photo units, magnified by [zoom]. */
data class ZoomView(val x: Float, val y: Float, val zoom: Float)

/** An imported LUT ready for the GPU. */
class GpuCube(val name: String, val size: Int, val bitmap: Bitmap) {
    companion object {
        fun from(lut: CubeLut) = GpuCube(lut.name, lut.size, lut.toBitmap())
    }
}

/**
 * The whole edit runs as one GPU shader (AGSL, Android 13+), so every slider moves live.
 * Order: linearise → exposure & white balance → tone → HSL → saturation → grading → curves → effects.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
object Renderer {

    private const val SHADER = """
uniform shader image;
uniform shader curves;
uniform float2 size;   // the whole photo, in the same units as origin
uniform float2 layer;  // the drawn area, in layer pixels
uniform float2 origin; // where the drawn area starts within the photo
uniform float zoom;    // layer pixels per photo unit
uniform float exposure;
uniform float contrast;
uniform float highlights;
uniform float shadows;
uniform float whites;
uniform float blacks;
uniform float3 wb;
uniform float vibrance;
uniform float saturation;
uniform float4 hueA; uniform float4 hueB;
uniform float4 satA; uniform float4 satB;
uniform float4 lumA; uniform float4 lumB;
uniform float3 gShadow; uniform float3 gMid; uniform float3 gHigh;
uniform float3 gLum;
uniform float gBlend;
uniform float gBalance;
uniform float curvesOn;
uniform float vignette;
uniform float grain;
uniform float mono;
uniform float clarity;
uniform float texture;
uniform float dehaze;
uniform shader cube;
uniform float cubeN;
uniform float cubeAmt;

float luma(float3 c) { return dot(c, float3(0.2126, 0.7152, 0.0722)); }

// Soft blur of the original's luminance: two rings of 12 taps at radius r and r/2.
float ringBlur(float2 pos, float r) {
    float s = 0.0;
    for (int i = 0; i < 12; i++) {
        float a = float(i) * 0.5235988;
        float2 o = float2(cos(a), sin(a)) * r;
        s += luma(float3(image.eval(clamp(pos + o, float2(0.5), layer - 0.5)).rgb));
        s += luma(float3(image.eval(clamp(pos + o * 0.5, float2(0.5), layer - 0.5)).rgb));
    }
    return s / 24.0;
}

// Trilinear lookup in the 3D LUT strip (blue slices side by side).
float3 cubeSample(float3 c) {
    float n = cubeN;
    float bz = c.b * (n - 1.0);
    float b0 = floor(bz);
    float b1 = min(b0 + 1.0, n - 1.0);
    float x = c.r * (n - 1.0) + 0.5;
    float y = c.g * (n - 1.0) + 0.5;
    float3 s0 = float3(cube.eval(float2(x + b0 * n, y)).rgb);
    float3 s1 = float3(cube.eval(float2(x + b1 * n, y)).rgb);
    return mix(s0, s1, bz - b0);
}

float3 rgb2hsv(float3 c) {
    float4 K = float4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    float4 p = mix(float4(c.bg, K.wz), float4(c.gb, K.xy), step(c.b, c.g));
    float4 q = mix(float4(p.xyw, c.r), float4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    float e = 1.0e-10;
    return float3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
}

float3 hsv2rgb(float3 c) {
    float4 K = float4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
    float3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
    return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
}

// Triangular weight of hue h (0..1) for a band centred at c.
float band(float h, float c, float w) {
    float d = abs(h - c);
    d = min(d, 1.0 - d);
    return clamp(1.0 - d / w, 0.0, 1.0);
}

float hash(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float curve(float v, float row) {
    return curves.eval(float2(clamp(v, 0.0, 1.0) * 255.0 + 0.5, row + 0.5)).r;
}

half4 main(float2 pos) {
    half4 src = image.eval(pos);
    float3 c = clamp(float3(src.rgb), 0.0, 1.0);

    // Exposure and white balance in linear light.
    float3 lin = pow(c, float3(2.2));
    lin *= exp2(exposure) * wb;
    c = pow(max(lin, 0.0), float3(1.0 / 2.2));

    // Tone: highlights / shadows recovery with soft luminance masks.
    float l = luma(c);
    float sh = 1.0 - smoothstep(0.0, 0.55, l);
    float hi = smoothstep(0.45, 1.0, l);
    c += c * shadows * 0.9 * sh * (1.0 - l);
    c += highlights * 0.45 * hi * (highlights < 0.0 ? c : (1.0 - c));

    // Whites / blacks move the end points.
    float bp = -blacks * 0.12;
    float wp = 1.0 - whites * 0.15;
    c = (c - bp) / max(wp - bp, 0.05);

    // Contrast: an S around mid grey.
    float k = 1.0 + contrast * 0.8;
    c = clamp(0.5 + (clamp(c, 0.0, 1.5) - 0.5) * k, 0.0, 1.0);

    // Detail: local contrast from the original's luminance at two scales.
    float edge = max(size.x, size.y) * zoom;
    if (clarity != 0.0 || dehaze != 0.0) {
        float lo = luma(float3(src.rgb));
        float wide = ringBlur(pos, edge * 0.018);
        if (clarity != 0.0) {
            float mid = 1.0 - pow(abs(luma(c) - 0.5) * 2.0, 2.0);
            c += (lo - wide) * clarity * 1.4 * mid;
        }
        if (dehaze > 0.0) {
            // Lift away the haze veil, strongest where the area is bright and flat.
            float veil = wide * dehaze * 0.45;
            c = (c - veil) / max(1.0 - veil, 0.25);
            float l2 = luma(c);
            c = mix(float3(l2), c, 1.0 + dehaze * 0.35);
        } else if (dehaze < 0.0) {
            c = mix(c, float3(0.82), -dehaze * 0.45 * (0.4 + wide));
        }
        c = clamp(c, 0.0, 1.0);
    }
    if (texture != 0.0) {
        float lo = luma(float3(src.rgb));
        float fine = ringBlur(pos, edge * 0.0025);
        c = clamp(c + (lo - fine) * texture * 1.8, 0.0, 1.0);
    }

    // HSL mixer.
    float3 hsv = rgb2hsv(c);
    float h = hsv.x;
    float w = 0.09;
    float4 bA = float4(band(h, 0.0, w), band(h, 0.083, w), band(h, 0.161, w), band(h, 0.333, 0.12));
    float4 bB = float4(band(h, 0.5, 0.12), band(h, 0.625, 0.1), band(h, 0.764, 0.1), band(h, 0.889, 0.1));
    float norm = max(dot(bA, float4(1.0)) + dot(bB, float4(1.0)), 1.0);
    float dh = (dot(bA, hueA) + dot(bB, hueB)) / norm;
    float ds = (dot(bA, satA) + dot(bB, satB)) / norm;
    float dl = (dot(bA, lumA) + dot(bB, lumB)) / norm;
    hsv.x = fract(hsv.x + dh * 0.08 + 1.0);
    hsv.y = clamp(hsv.y * (1.0 + ds), 0.0, 1.0);
    float3 mixed = hsv2rgb(hsv);
    mixed *= 1.0 + dl * 0.5 * hsv.y;
    c = clamp(mixed, 0.0, 1.0);

    // Saturation and vibrance (vibrance protects already-saturated colour).
    l = luma(c);
    float s = rgb2hsv(c).y;
    float amt = 1.0 + saturation + vibrance * (1.0 - s);
    c = clamp(mix(float3(l), c, amt), 0.0, 1.0);

    // Colour grading wheels.
    l = clamp(luma(c) + gBalance * 0.25, 0.0, 1.0);
    float width = 0.25 + gBlend * 0.5;
    float ms = 1.0 - smoothstep(0.0, width + 0.1, l);
    float mh = smoothstep(1.0 - width - 0.1, 1.0, l);
    float mm = clamp(1.0 - ms - mh, 0.0, 1.0);
    c += gShadow * ms + gMid * mm + gHigh * mh;
    c *= 1.0 + gLum.x * ms * 0.5 + gLum.y * mm * 0.5 + gLum.z * mh * 0.5;
    c = clamp(c, 0.0, 1.0);

    // Imported LUT, blended by strength.
    if (cubeAmt > 0.0) c = mix(c, clamp(cubeSample(c), 0.0, 1.0), cubeAmt);

    if (mono > 0.5) c = float3(luma(c));

    // Curves: master, then per channel.
    if (curvesOn > 0.5) {
        c = float3(curve(c.r, 0.0), curve(c.g, 0.0), curve(c.b, 0.0));
        c = float3(curve(c.r, 1.0), curve(c.g, 2.0), curve(c.b, 3.0));
    }

    // Vignette (negative darkens, positive lightens).
    float2 ip = origin + pos / zoom;
    float2 uv = ip / size;
    float2 d = (uv - 0.5) * float2(size.x / max(size.x, size.y), size.y / max(size.x, size.y)) * 2.0;
    float v = smoothstep(0.35, 1.25, length(d));
    c = vignette < 0.0 ? c * (1.0 + vignette * v) : mix(c, float3(1.0), vignette * v * 0.6);

    // Film grain, sized relative to the image so it looks the same in preview and export.
    if (grain > 0.0) {
        float2 g = floor(ip / max(size.x, size.y) * 1400.0);
        float n = hash(g) - 0.5;
        c += n * grain * 0.18 * (1.0 - abs(luma(c) - 0.5));
    }

    return half4(half3(clamp(c, 0.0, 1.0)), src.a);
}
"""

    private val identityLut: Bitmap by lazy { buildLut(EditParams()) }

    /** 256×4 lookup table: row 0 master curve, rows 1–3 red, green, blue. */
    fun buildLut(p: EditParams): Bitmap {
        val bmp = Bitmap.createBitmap(256, 4, Bitmap.Config.ARGB_8888)
        CurveChannel.entries.forEachIndexed { row, ch ->
            val samples = CurveMath.sample(p.curve(ch))
            for (x in 0 until 256) {
                val v = (samples[x] * 255f + 0.5f).toInt().coerceIn(0, 255)
                bmp.setPixel(x, row, Color.argb(255, v, v, v))
            }
        }
        return bmp
    }

    fun hasCurves(p: EditParams) = CurveChannel.entries.any { !CurveMath.isIdentity(p.curve(it)) }

    private val emptyCube: Bitmap by lazy { Bitmap.createBitmap(4, 2, Bitmap.Config.ARGB_8888) }

    /**
     * [width]×[height] is the whole photo. When the preview is zoomed, [view] says which part
     * is drawn, so vignette, grain and detail stay anchored to the photo, not the screen.
     */
    fun shader(
        p: EditParams, width: Float, height: Float, lut: Bitmap?, cube: GpuCube? = null, view: ZoomView? = null,
    ): RuntimeShader {
        val s = RuntimeShader(SHADER)
        val v = view ?: ZoomView(0f, 0f, 1f)
        s.setFloatUniform("size", width, height)
        s.setFloatUniform("layer", width, height)
        s.setFloatUniform("origin", v.x, v.y)
        s.setFloatUniform("zoom", v.zoom)
        s.setFloatUniform("exposure", p.exposure)
        s.setFloatUniform("contrast", p.contrast)
        s.setFloatUniform("highlights", p.highlights)
        s.setFloatUniform("shadows", p.shadows)
        s.setFloatUniform("whites", p.whites)
        s.setFloatUniform("blacks", p.blacks)
        // Temperature warms (red up, blue down); tint shifts green ↔ magenta.
        s.setFloatUniform("wb", 1f + p.temp * 0.35f, 1f - p.tint * 0.2f, 1f - p.temp * 0.35f)
        s.setFloatUniform("vibrance", p.vibrance)
        s.setFloatUniform("saturation", p.saturation)
        s.setFloatUniform("hueA", p.hslHue[0], p.hslHue[1], p.hslHue[2], p.hslHue[3])
        s.setFloatUniform("hueB", p.hslHue[4], p.hslHue[5], p.hslHue[6], p.hslHue[7])
        s.setFloatUniform("satA", p.hslSat[0], p.hslSat[1], p.hslSat[2], p.hslSat[3])
        s.setFloatUniform("satB", p.hslSat[4], p.hslSat[5], p.hslSat[6], p.hslSat[7])
        s.setFloatUniform("lumA", p.hslLum[0], p.hslLum[1], p.hslLum[2], p.hslLum[3])
        s.setFloatUniform("lumB", p.hslLum[4], p.hslLum[5], p.hslLum[6], p.hslLum[7])
        wheelUniform(s, "gShadow", p.shadowWheel)
        wheelUniform(s, "gMid", p.midWheel)
        wheelUniform(s, "gHigh", p.highWheel)
        s.setFloatUniform("gLum", p.shadowWheel.lum, p.midWheel.lum, p.highWheel.lum)
        s.setFloatUniform("gBlend", p.gradeBlend)
        s.setFloatUniform("gBalance", p.gradeBalance)
        val curvesOn = hasCurves(p)
        s.setFloatUniform("curvesOn", if (curvesOn) 1f else 0f)
        s.setFloatUniform("vignette", p.vignette)
        s.setFloatUniform("grain", p.grain)
        s.setFloatUniform("mono", if (p.mono) 1f else 0f)
        val table = if (curvesOn) (lut ?: buildLut(p)) else identityLut
        s.setInputShader("curves", BitmapShader(table, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
        s.setFloatUniform("clarity", p.clarity)
        s.setFloatUniform("texture", p.texture)
        s.setFloatUniform("dehaze", p.dehaze)
        val useCube = cube != null && p.lut == cube.name && p.lutAmount > 0f
        s.setFloatUniform("cubeN", (if (useCube) cube!!.size else 2).toFloat())
        s.setFloatUniform("cubeAmt", if (useCube) p.lutAmount else 0f)
        val cubeShader = BitmapShader(if (useCube) cube!!.bitmap else emptyCube, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        cubeShader.filterMode = BitmapShader.FILTER_MODE_LINEAR
        s.setInputShader("cube", cubeShader)
        return s
    }

    fun effect(
        p: EditParams, width: Float, height: Float, lut: Bitmap?, cube: GpuCube? = null, view: ZoomView? = null,
    ): RenderEffect = RenderEffect.createRuntimeShaderEffect(shader(p, width, height, lut, cube, view), "image")

    private fun wheelUniform(s: RuntimeShader, name: String, w: Wheel) {
        val rad = Math.toRadians(w.hue.toDouble())
        // A hue direction in RGB, centred on grey, scaled by strength.
        val r = cos(rad).toFloat()
        val g = cos(rad - 2.0944).toFloat()
        val b = cos(rad + 2.0944).toFloat()
        val k = w.sat * 0.12f
        s.setFloatUniform(name, r * k, g * k, b * k)
    }

    /** Renders the edit at the bitmap's full resolution on the GPU and returns a software bitmap. */
    fun renderFull(source: Bitmap, p: EditParams, cube: GpuCube? = null): Bitmap {
        val w = source.width
        val h = source.height
        val reader = ImageReader.newInstance(
            w, h, PixelFormat.RGBA_8888, 1,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT,
        )
        val node = RenderNode("onyx-export").apply {
            setPosition(0, 0, w, h)
            if (!p.isShaderIdentity) setRenderEffect(effect(p, w.toFloat(), h.toFloat(), null, cube))
            val canvas = beginRecording()
            canvas.drawBitmap(source, 0f, 0f, null)
            endRecording()
        }
        val renderer = HardwareRenderer().apply {
            setSurface(reader.surface)
            setContentRoot(node)
        }
        try {
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            val image = reader.acquireNextImage() ?: error("GPU render returned nothing")
            image.use { img ->
                val buffer = img.hardwareBuffer ?: error("No hardware buffer")
                buffer.use { hb ->
                    val wrapped = Bitmap.wrapHardwareBuffer(hb, ColorSpace.get(ColorSpace.Named.SRGB))
                        ?: error("Couldn't read GPU result")
                    return wrapped.copy(Bitmap.Config.ARGB_8888, false)
                }
            }
        } finally {
            renderer.destroy()
            node.discardDisplayList()
            reader.close()
        }
    }
}
