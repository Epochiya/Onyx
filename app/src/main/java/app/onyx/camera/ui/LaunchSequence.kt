package app.onyx.camera.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.onyx.camera.camera.PhoneProfile
import app.onyx.camera.ui.theme.LocalOnyx
import app.onyx.camera.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

private enum class Stage { HELLO, DETECT, CHOOSE, TUNING, WAITING, OPEN }

/**
 * First launch. It "breathes": the glow drifts and pulses, specks of light float up and the
 * lens swells a little every few seconds — nothing ever fully stops.
 *
 * Hello → detect the phone → choose it → tuning → (camera permission) → the iris opens
 * straight into the live viewfinder underneath.
 */
@Composable
fun LaunchSequence(
    cameraReady: Boolean,
    onChosen: (PhoneProfile) -> Unit,
    onAskPermission: () -> Unit,
    onSkip: () -> Unit,
    onFinished: (PhoneProfile) -> Unit,
) {
    val c = LocalOnyx.current
    val view = LocalView.current
    val detected = remember { PhoneProfile.detect() }
    val model = remember { (Build.MODEL ?: "ANDROID").uppercase() }
    var stage by remember { mutableStateOf(Stage.HELLO) }
    var choice by remember { mutableStateOf(detected ?: PhoneProfile.OTHER) }

    // Shared lens animation state.
    val lensOpen = remember { Animatable(0f) } // iris 0 closed .. 1 open
    val lensLift = remember { Animatable(0f) } // 0 centre .. 1 raised
    val tuning = remember { Animatable(0f) } // ring progress
    val reveal = remember { Animatable(0f) } // final iris reveal into the camera
    val scope = rememberCoroutineScope()

    // Script.
    LaunchedEffect(Unit) {
        lensOpen.animateTo(0.55f, Motion.bouncy())
        delay(1500)
        stage = Stage.DETECT
        lensLift.animateTo(1f, Motion.gentle())
        delay(2300)
        stage = Stage.CHOOSE
    }
    LaunchedEffect(stage) {
        if (stage == Stage.TUNING) {
            tuning.animateTo(1f, tween(2600, easing = FastOutSlowInEasing))
            delay(250)
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            stage = Stage.WAITING
            onAskPermission()
        }
    }
    LaunchedEffect(stage, cameraReady) {
        if (stage == Stage.WAITING && cameraReady) {
            stage = Stage.OPEN
            // Run the finale in the screen's own scope: changing `stage` restarts this effect,
            // which used to cancel the reveal before it could hand over to the camera.
            scope.launch {
                launch { lensOpen.animateTo(1f, tween(500)) }
                launch { lensLift.animateTo(0f, tween(450, easing = FastOutSlowInEasing)) }
                reveal.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
                onFinished(choice)
            }
        }
    }

    // Ambient breathing.
    val breath = rememberInfiniteTransition(label = "breath")
    val pulse by breath.animateFloat(0f, 1f, infiniteRepeatable(tween(5200, easing = LinearEasing), RepeatMode.Reverse), label = "pulse")
    val drift by breath.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "drift")
    val swell by breath.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(4200, easing = LinearEasing)), label = "swell")
    // Seconds since the intro began, for the specks and rings. A standard infinite animation,
    // so the system (and tests) can pause it like any other.
    val time by breath.animateFloat(0f, 3600f, infiniteRepeatable(tween(3_600_000, easing = LinearEasing)), label = "time")
    val specks = remember { List(34) { Speck(Random(it * 7919)) } }

    Box(
        Modifier
            .fillMaxSize()
            // Offscreen so the final reveal can cut a real hole to the camera underneath.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .semantics { contentDescription = "Welcome to Onyx" },
    ) {
        // Background, glow and specks.
        Canvas(Modifier.fillMaxSize()) {
            drawRect(c.bg)
            val gx = size.width * (0.5f + 0.18f * cos(drift))
            val gy = size.height * (0.42f + 0.10f * sin(drift * 1.3f))
            drawCircle(
                Brush.radialGradient(
                    listOf(c.accent.copy(alpha = 0.16f + 0.10f * pulse), Color.Transparent),
                    Offset(gx, gy), size.minDimension * (0.75f + 0.1f * pulse),
                ),
                radius = size.maxDimension, center = Offset(gx, gy),
            )
            specks.forEach { s ->
                val y = ((s.y - time * s.speed) % 1f + 1f) % 1f
                val x = s.x + 0.015f * sin(time * s.wobble + s.phase)
                val a = s.alpha * (0.5f + 0.5f * sin(time * 1.7f + s.phase))
                drawCircle(c.accent.copy(alpha = a), s.radius.dp.toPx(), Offset(x * size.width, y * size.height))
            }
        }

        // The lens.
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val lift = lensLift.value
            Lens(
                open = lensOpen.value + 0.035f * sin(swell),
                progress = if (stage == Stage.TUNING || stage == Stage.WAITING) tuning.value else -1f,
                rings = stage == Stage.DETECT,
                time = time,
                modifier = Modifier
                    .offset(y = (-170 * lift).dp)
                    .size((168 - 36 * lift).dp)
                    .graphicsLayer {
                        val s = 1f + 0.03f * sin(swell)
                        scaleX = s; scaleY = s
                    },
            )
        }

        // Words and controls for each stage.
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Choose and tuning sit at the bottom, under the raised lens; the rest are centred.
            val bottomAnchored = stage == Stage.CHOOSE || stage == Stage.TUNING || stage == Stage.WAITING
            Spacer(Modifier.weight(1f))
            when (stage) {
                Stage.HELLO -> {
                    Spacer(Modifier.height(250.dp))
                    Hello()
                }
                Stage.DETECT -> {
                    Spacer(Modifier.height(60.dp))
                    Text("Getting to know your phone", color = c.textDim, fontSize = 15.sp)
                    Spacer(Modifier.height(14.dp))
                    Scramble(model)
                    Spacer(Modifier.height(16.dp))
                    FoundTag(detected)
                }
                Stage.CHOOSE -> {
                    Text("Which phone is this?", color = c.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text("Onyx tunes itself to each phone's camera.", color = c.textFaint, fontSize = 14.sp)
                    Spacer(Modifier.height(18.dp))
                    // Phones with their own fixes, then a plain "none of these" for everything else.
                    Text(
                        "SUPPORTED FIXES", color = c.textFaint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 8.dp),
                    )
                    val tuned = PhoneProfile.entries.filter { it != PhoneProfile.OTHER }
                    tuned.forEachIndexed { i, p ->
                        PhoneCard(p, selected = p == choice, detected = p == detected, index = i) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            choice = p
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    PhoneCard(PhoneProfile.OTHER, selected = choice == PhoneProfile.OTHER, detected = false, index = tuned.size) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        choice = PhoneProfile.OTHER
                    }
                    Spacer(Modifier.height(8.dp))
                    RippleButton("Continue") {
                        onChosen(choice)
                        stage = Stage.TUNING
                        scope.launch { tuning.snapTo(0f) }
                    }
                }
                Stage.TUNING, Stage.WAITING -> {
                    Text("Tuning for ${choice.spoken}", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(18.dp))
                    checklist(choice).forEachIndexed { i, item ->
                        CheckItem(item, done = tuning.value >= (i + 1) / 4.2f, index = i)
                    }
                    if (stage == Stage.WAITING && !cameraReady) {
                        Spacer(Modifier.height(18.dp))
                        Text("Allow the camera to open the lens.", color = c.textFaint, fontSize = 13.sp)
                        Spacer(Modifier.height(10.dp))
                        RippleButton("Allow camera", onAskPermission)
                        Text(
                            "Not now", color = c.textFaint, fontSize = 13.sp,
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onSkip)
                                .padding(12.dp),
                        )
                    }
                }
                Stage.OPEN -> {}
            }
            if (bottomAnchored) Spacer(Modifier.height(28.dp)) else Spacer(Modifier.weight(1f))
        }

        // Final reveal: cut an expanding circle through everything to the live camera below.
        if (stage == Stage.OPEN) {
            Canvas(Modifier.fillMaxSize()) {
                val r = hypot(size.width, size.height) * reveal.value
                drawCircle(Color.Black, r, center, blendMode = BlendMode.Clear)
            }
        }
    }
}

private class Speck(r: Random) {
    val x = r.nextFloat()
    val y = r.nextFloat()
    val speed = 0.012f + r.nextFloat() * 0.03f
    val radius = 0.8f + r.nextFloat() * 1.8f
    val alpha = 0.15f + r.nextFloat() * 0.4f
    val wobble = 0.3f + r.nextFloat()
    val phase = r.nextFloat() * 6.28f
}

private fun checklist(p: PhoneProfile) = when (p) {
    PhoneProfile.GALAXY_S23 -> listOf("Mapping 0.6×, 1× and 3× lenses", "Turning off Samsung processing", "Fixing manual shutter on Samsung", "Setting RAW to the main lens")
    PhoneProfile.GALAXY_S24_ULTRA -> listOf("Mapping 0.6×, 1×, 3× and 5× lenses", "Turning off Samsung processing", "Fixing manual shutter on Samsung", "Setting RAW per lens")
    PhoneProfile.OTHER -> listOf("Finding your lenses", "Turning off phone processing", "Checking manual controls", "Checking RAW support")
}

/** Camera iris: [open] 0 closed .. 1 wide; optional progress ring and detection rings. */
@Composable
private fun Lens(open: Float, progress: Float, rings: Boolean, time: Float, modifier: Modifier) {
    val c = LocalOnyx.current
    Canvas(modifier) {
        val r = size.minDimension / 2f
        // Detection rings ripple outwards.
        if (rings) for (k in 0..2) {
            val t = ((time * 0.6f + k / 3f) % 1f)
            drawCircle(c.accent.copy(alpha = (1f - t) * 0.45f), r * (1f + t * 1.6f), style = Stroke(1.5.dp.toPx()))
        }
        drawCircle(Color(0xFF0B0F12), r)
        drawCircle(c.line, r, style = Stroke(2.dp.toPx()))
        drawIris(r * 0.86f, open.coerceIn(0f, 1.05f), c.surface2, c.bg)
        // Glass glint.
        drawCircle(
            Brush.radialGradient(listOf(Color.White.copy(alpha = 0.10f), Color.Transparent), Offset(center.x - r * 0.3f, center.y - r * 0.35f), r * 0.6f),
            r * 0.86f,
        )
        if (progress >= 0f) {
            drawArc(c.line, -90f, 360f, false, Offset(center.x - r * 1.12f, center.y - r * 1.12f), Size(r * 2.24f, r * 2.24f), style = Stroke(3.dp.toPx()))
            drawArc(
                c.accent, -90f, 360f * progress, false,
                Offset(center.x - r * 1.12f, center.y - r * 1.12f), Size(r * 2.24f, r * 2.24f),
                style = Stroke(3.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

/** Seven blades rotating about the rim; the gap between them is the opening. */
private fun DrawScope.drawIris(radius: Float, open: Float, blade: Color, edge: Color) {
    val n = 7
    val hole = radius * (0.12f + 0.78f * open)
    for (i in 0 until n) {
        rotate(360f / n * i + open * 40f) {
            val p = Path().apply {
                moveTo(center.x + hole, center.y)
                lineTo(center.x + radius * 1.02f, center.y - radius * 0.55f)
                lineTo(center.x + radius * 1.02f, center.y + radius * 0.75f)
                lineTo(center.x + hole * cos(2 * PI.toFloat() / n), center.y + hole * sin(2 * PI.toFloat() / n))
                close()
            }
            drawPath(p, blade)
            drawPath(p, edge, style = Stroke(1.dp.toPx()))
        }
    }
    drawCircle(Color.Black, hole * 0.98f, center)
}

/** "Hello." letter by letter, each starting blurred and sharpening. */
@Composable
private fun Hello() {
    val c = LocalOnyx.current
    Row {
        "Hello.".forEachIndexed { i, ch ->
            val a = remember { Animatable(0f) }
            LaunchedEffect(Unit) { delay(350L + i * 110L); a.animateTo(1f, tween(520)) }
            Text(
                ch.toString(), color = c.text, fontSize = 44.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 18f }
                    .blur(((1f - a.value) * 10f).dp),
            )
        }
    }
}

/** The model number scrambles, then settles one character at a time. */
@Composable
private fun Scramble(target: String) {
    val c = LocalOnyx.current
    var shown by remember { mutableStateOf("") }
    LaunchedEffect(target) {
        val pool = "ABCDEFGHJKLMNPRSTUVWXYZ0123456789-"
        val r = Random(42)
        var settled = 0
        var frame = 0
        while (settled <= target.length) {
            shown = target.take(settled) + (settled until target.length).joinToString("") { pool[r.nextInt(pool.length)].toString() }
            delay(45)
            if (++frame % 3 == 0) settled++
        }
        shown = target
    }
    Text(shown, color = c.accent, fontSize = 26.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)
}

@Composable
private fun FoundTag(detected: PhoneProfile?) {
    val c = LocalOnyx.current
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(1250); show = true }
    AnimatedVisibility(show, enter = scaleIn(Motion.bouncy(), initialScale = 0.5f) + fadeIn()) {
        Row(
            Modifier.clip(RoundedCornerShape(999.dp)).background(c.accentSoft).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Outlined.Check, null, tint = c.accent, modifier = Modifier.size(16.dp))
            Text(detected?.let { "${it.label} found" } ?: "Phone found", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun PhoneCard(p: PhoneProfile, selected: Boolean, detected: Boolean, index: Int, onClick: () -> Unit) {
    val c = LocalOnyx.current
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(120L * index); enter.animateTo(1f, Motion.bouncy()) }
    // The chosen card's outline glows and pulses slowly.
    val glow = rememberInfiniteTransition(label = "glow")
    val g by glow.animateFloat(0.45f, 1f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "g")
    val border by animateColorAsState(if (selected) c.accent else c.line, Motion.snappy(), label = "cardBorder")
    val bg by animateColorAsState(if (selected) c.accentSoft else c.surface, Motion.snappy(), label = "cardBg")
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = enter.value; translationY = (1f - enter.value) * 80f }
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .border(if (selected) 2.dp else 1.dp, border.copy(alpha = if (selected) g else 1f), RoundedCornerShape(18.dp))
            .clickable(remember { MutableInteractionSource() }, null, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.PhoneAndroid, null, tint = if (selected) c.accent else c.textDim, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(p.label, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                when (p) {
                    PhoneProfile.GALAXY_S23 -> "0.6× · 1× · 3× lenses"
                    PhoneProfile.GALAXY_S24_ULTRA -> "0.6× · 1× · 3× · 5× lenses"
                    PhoneProfile.OTHER -> "Generic setup · works on any Android phone"
                },
                color = c.textFaint, fontSize = 12.sp,
            )
        }
        if (detected) {
            Text(
                "This phone", color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(c.accentSoft).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun CheckItem(text: String, done: Boolean, index: Int) {
    val c = LocalOnyx.current
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(140L * index); enter.animateTo(1f, Motion.snappy()) }
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(800, easing = LinearEasing)), label = "a")
    val tick by animateFloatAsState(if (done) 1f else 0f, Motion.bouncy(), label = "tick")
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp)
            .graphicsLayer { alpha = enter.value; translationX = (1f - enter.value) * -40f },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (!done) Canvas(Modifier.size(18.dp)) {
                drawArc(c.accent, angle, 260f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
            Box(
                Modifier.size(22.dp).graphicsLayer { scaleX = tick; scaleY = tick; alpha = tick }
                    .clip(CircleShape).background(c.accent),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Check, null, tint = c.onAccent, modifier = Modifier.size(14.dp)) }
        }
        Spacer(Modifier.width(12.dp))
        Text(text, color = if (done) c.text else c.textDim, fontSize = 14.sp)
    }
}

/** Primary button that sends a ripple ring out from where it was tapped. */
@Composable
private fun RippleButton(text: String, onClick: () -> Unit) {
    val c = LocalOnyx.current
    val view = LocalView.current
    val ripple = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var taps by remember { mutableIntStateOf(0) }
    val press by animateFloatAsState(if (ripple.isRunning) 0.96f else 1f, Motion.bouncy(), label = "press")
    Box(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .graphicsLayer { scaleX = press; scaleY = press }
            .clip(RoundedCornerShape(999.dp))
            .background(c.accent)
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) {
                taps++
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                scope.launch {
                    ripple.snapTo(0f)
                    ripple.animateTo(1f, tween(520))
                }
                scope.launch { delay(220); onClick() }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (ripple.value in 0.001f..0.999f) {
                drawCircle(Color.White.copy(alpha = 0.35f * (1f - ripple.value)), size.width * 0.6f * ripple.value)
            }
        }
        Text(text, color = c.onAccent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}
