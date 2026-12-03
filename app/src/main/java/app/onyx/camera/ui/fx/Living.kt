package app.onyx.camera.ui.fx

import android.content.Context
import android.graphics.RuntimeShader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.onyx.camera.ui.theme.LocalOnyx
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The app's ambient life: a slowly breathing aurora with film grain behind everything,
 * glows that pulse, and controls that drift with the phone's tilt. Interface only —
 * the viewfinder image and your photos are never touched.
 */

/** True when the user turned animations off in Android's settings; ambient motion then stops. */
fun animationsOff(c: Context) =
    Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** Seconds that keep counting, for ambient motion. Stands still when animations are off. */
@Composable
fun ambientTime(): Float {
    val off = animationsOff(LocalContext.current)
    val t = rememberInfiniteTransition(label = "ambient")
    val time by t.animateFloat(0f, 3600f, infiniteRepeatable(tween(3_600_000, easing = LinearEasing)), label = "t")
    return if (off) 0f else time
}

/** A breath: 0 → 1 → 0 over [periodMs]. */
@Composable
fun breath(periodMs: Int = 4200): Float {
    val off = animationsOff(LocalContext.current)
    val t = rememberInfiniteTransition(label = "breath")
    val v by t.animateFloat(0f, 1f, infiniteRepeatable(tween(periodMs / 2), RepeatMode.Reverse), label = "b")
    return if (off) 0.5f else v
}

@RequiresApi(33)
private object Aurora {
    // Three soft light blobs drift on slow, unrelated orbits; the whole field breathes;
    // fine grain flickers on top like film.
    const val SRC = """
uniform float2 size;
uniform float time;
layout(color) uniform half4 bg;
layout(color) uniform half4 accent;
uniform float strength;
uniform float grain;

float hash(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

half4 main(float2 pos) {
    float2 uv = pos / size.y;
    float ar = size.x / size.y;
    float t = time;
    float2 c1 = float2(ar * (0.25 + 0.18 * sin(t * 0.13)), 0.30 + 0.16 * cos(t * 0.11));
    float2 c2 = float2(ar * (0.80 + 0.15 * cos(t * 0.09 + 1.3)), 0.72 + 0.14 * sin(t * 0.12 + 0.7));
    float2 c3 = float2(ar * (0.45 + 0.25 * sin(t * 0.07 + 2.1)), 1.05 + 0.18 * cos(t * 0.10));
    float g = 0.60 * exp(-7.0 * dot(uv - c1, uv - c1))
            + 0.45 * exp(-6.0 * dot(uv - c2, uv - c2))
            + 0.35 * exp(-8.0 * dot(uv - c3, uv - c3));
    float breathe = 0.82 + 0.18 * sin(t * 0.75);
    half3 col = mix(bg.rgb, accent.rgb, half(clamp(g * strength * breathe, 0.0, 1.0)));
    float n = hash(floor(pos) + fract(t * 7.0) * 97.0) - 0.5;
    col += half(n * grain);
    return half4(col, 1.0);
}
"""
}

/**
 * Background that's alive: aurora glow in the accent colour, a slow breath and moving grain.
 * Android 13+ draws it as a GPU shader; older versions get drifting gradients.
 */
@Composable
fun LivingBackground(modifier: Modifier = Modifier, strength: Float = 0.22f) {
    val c = LocalOnyx.current
    val time = ambientTime()
    if (Build.VERSION.SDK_INT >= 33) {
        val shader = remember { RuntimeShader(Aurora.SRC) }
        Canvas(modifier.fillMaxSize()) {
            shader.setFloatUniform("size", size.width, size.height)
            shader.setFloatUniform("time", time)
            shader.setColorUniform("bg", c.bg.toArgb())
            shader.setColorUniform("accent", c.accent.toArgb())
            shader.setFloatUniform("strength", if (c.isDark) strength else strength * 0.6f)
            shader.setFloatUniform("grain", if (c.isDark) 0.035f else 0.02f)
            drawRect(ShaderBrush(shader))
        }
    } else {
        Canvas(modifier.fillMaxSize()) {
            drawRect(c.bg)
            val p = Offset(size.width * (0.3f + 0.2f * sin(time * 0.13f)), size.height * (0.3f + 0.1f * cos(time * 0.11f)))
            drawCircle(Brush.radialGradient(listOf(c.accent.copy(alpha = strength * 0.7f), Color.Transparent), p, size.minDimension * 0.8f), size.maxDimension, p)
        }
    }
}

/** A soft light behind an element that breathes in and out. */
fun Modifier.breathingGlow(color: Color, radius: Dp = 48.dp, on: Boolean = true): Modifier = composed {
    if (!on) return@composed this
    val b = breath(3600)
    val r = with(LocalDensity.current) { radius.toPx() }
    drawBehind {
        drawCircle(
            Brush.radialGradient(listOf(color.copy(alpha = 0.16f + 0.16f * b), Color.Transparent), center, r * (0.9f + 0.2f * b)),
            r * (0.9f + 0.2f * b),
        )
    }
}

// ---------------- tilt parallax ----------------

/** Phone tilt, -1..1 on each axis, smoothed, drifting back to centre so it reacts to motion. */
@Stable
class Tilt {
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)
}

val LocalTilt = staticCompositionLocalOf { Tilt() }

/** Feeds [Tilt] from the game rotation sensor. Start in onResume, stop in onPause. */
class TiltSensor(context: Context, val tilt: Tilt) : SensorEventListener {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val off = animationsOff(context)
    private val rot = FloatArray(9)
    private val ori = FloatArray(3)
    private var basePitch = Float.NaN
    private var baseRoll = Float.NaN

    fun start() {
        if (off) return
        sm?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        sm?.unregisterListener(this)
        basePitch = Float.NaN
    }

    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rot, e.values)
        SensorManager.getOrientation(rot, ori)
        val pitch = ori[1]
        val roll = ori[2]
        if (basePitch.isNaN()) { basePitch = pitch; baseRoll = roll }
        // The resting angle follows slowly, so only movement shows.
        basePitch += (pitch - basePitch) * 0.02f
        baseRoll += (roll - baseRoll) * 0.02f
        val range = (14f / 180f * PI).toFloat()
        val tx = ((roll - baseRoll) / range).coerceIn(-1f, 1f)
        val ty = ((pitch - basePitch) / range).coerceIn(-1f, 1f)
        tilt.x += (tx - tilt.x) * 0.18f
        tilt.y += (ty - tilt.y) * 0.18f
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

/** Shifts with the phone's tilt; [depth] is how far, so nearer layers move more. */
fun Modifier.parallax(depth: Dp = 6.dp): Modifier = composed {
    val tilt = LocalTilt.current
    val px = with(LocalDensity.current) { depth.toPx() }
    graphicsLayer {
        translationX = tilt.x * px
        translationY = tilt.y * px
    }
}

/** Convenience: fill the parent with [LivingBackground] under [content]. */
@Composable
fun Living(modifier: Modifier = Modifier, strength: Float = 0.22f, content: @Composable () -> Unit) {
    Box(modifier) {
        LivingBackground(Modifier.fillMaxSize(), strength)
        content()
    }
}
