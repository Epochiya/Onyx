package app.onyx.camera.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.onyx.camera.camera.ZoomMath
import app.onyx.camera.ui.fx.glass
import app.onyx.camera.ui.theme.LocalOnyx
import app.onyx.camera.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln

/**
 * Zoom: lens buttons at rest; drag sideways to open a ruler for smooth zoom.
 *
 * - Tap a lens: [onSelectStop] (the camera glides there).
 * - Drag: [onZoom] continuously. The ruler is log-scaled so every doubling is the same distance.
 *   Light ticks as it moves, a firmer one at each lens; flicks carry on and settle; it snaps
 *   onto a lens when released close to it, and folds back after a moment untouched.
 */
@Composable
fun ZoomControl(
    zoom: Float,
    stops: List<Float>,
    min: Float,
    max: Float,
    onZoom: (Float) -> Unit,
    onSelectStop: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (stops.isEmpty() || max <= min) return
    val c = LocalOnyx.current
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(zoom)
    val zoomTo by rememberUpdatedState(onZoom)

    var expanded by remember { mutableStateOf(false) }
    var lastTouch by remember { mutableIntStateOf(0) }
    // Ruler length per full zoom range, in px: long enough for fine control.
    val rulerPx = with(density) { 900.dp.toPx() }
    // Haptic bookkeeping: tenths of a doubling, and which lens band we're in.
    var lastTenth by remember { mutableIntStateOf(0) }
    var lastStop by remember { mutableIntStateOf(-1) }
    val fling = remember { Animatable(0f) }
    val velocity = remember { androidx.compose.ui.input.pointer.util.VelocityTracker() }
    var pos by remember { mutableFloatStateOf(ZoomMath.position(zoom, min, max)) }

    fun drive(p: Float) {
        pos = p.coerceIn(0f, 1f)
        val z = ZoomMath.zoomAt(pos, min, max)
        val tenth = floor(ln(z) / ln(2f) * 10f).toInt()
        val stop = ZoomMath.activeStop(z, stops)
        when {
            stop != lastStop -> view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            tenth != lastTenth -> view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        lastTenth = tenth; lastStop = stop
        zoomTo(z)
    }

    // Fold back after a moment untouched.
    LaunchedEffect(expanded, lastTouch) {
        if (expanded) { delay(1600); expanded = false }
    }

    Box(
        modifier
            .testTag("zoom")
            .semantics {
                contentDescription = "Zoom ${ZoomMath.label(zoom)}×"
                progressBarRangeInfo = ProgressBarRangeInfo(zoom, min..max)
                setProgress { v -> zoomTo(v.coerceIn(min, max)); true }
            }
            .pointerInput(min, max, stops) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        scope.launch { fling.stop() }
                        velocity.resetTracking()
                        pos = ZoomMath.position(current, min, max)
                        lastStop = ZoomMath.activeStop(current, stops)
                        lastTenth = floor(ln(current) / ln(2f) * 10f).toInt()
                        expanded = true
                        lastTouch++
                    },
                    onDragEnd = {
                        lastTouch++
                        val vx = velocity.calculateVelocity().x
                        scope.launch {
                            // A flick carries on and slows down, like a real lens ring.
                            if (abs(vx) / density.density > 120f) { // dp/s, the same on every screen
                                fling.snapTo(pos)
                                val decay = exponentialDecay<Float>(frictionMultiplier = 2.2f)
                                fling.animateDecay(-vx / rulerPx, decay) {
                                    lastTouch++
                                    drive(value)

                                }
                            }
                            // Settle: snap onto a lens if we stopped close to one.
                            val z = ZoomMath.zoomAt(pos, min, max)
                            val snapped = ZoomMath.snap(z, stops)
                            if (snapped != z) {
                                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                zoomTo(snapped)
                                pos = ZoomMath.position(snapped, min, max)
                            }
                        }
                    },
                    onDragCancel = { lastTouch++ },
                ) { change, dx ->
                    change.consume()
                    velocity.addPosition(change.uptimeMillis, change.position)
                    lastTouch++
                    // Dragging right pulls the ruler right, revealing wider (lower) zoom, like a real ring.
                    drive(pos - dx / rulerPx)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = expanded,
            transitionSpec = {
                (fadeIn(tween(160)) + scaleIn(Motion.snappy(), initialScale = 0.92f)) togetherWith
                    (fadeOut(tween(120)) + scaleOut(Motion.snappy(), targetScale = 0.92f))
            },
            label = "zoomMode",
        ) { open ->
            if (open) Ruler(zoom, stops, min, max) else LensButtons(zoom, stops, onSelectStop)
        }
    }
}

/** The lens buttons; the lit one shows the exact zoom. 44dp touch targets. */
@Composable
private fun LensButtons(zoom: Float, stops: List<Float>, onSelect: (Int) -> Unit) {
    val view = LocalView.current
    val active = ZoomMath.activeStop(zoom, stops)
    val size = 44.dp
    val gap = 2.dp
    val x by animateDpAsState((size + gap) * active, Motion.snappy(), label = "lensPill")
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .glass(RoundedCornerShape(999.dp), Color(0x8C000000))
            .padding(4.dp),
    ) {
        Box(Modifier.offset(x = x).size(size).clip(CircleShape).background(Color(0xFFF4F6F7)))
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            stops.forEachIndexed { i, s ->
                val on = i == active
                val fg by animateColorAsState(if (on) Color(0xFF000000) else Color(0xFFE6E8EA), Motion.snappy(), label = "lensFg")
                val scale by animateFloatAsState(if (on) 1f else 0.9f, Motion.bouncy(), label = "lensScale")
                val text = if (on) ZoomMath.label(zoom) + "×" else ZoomMath.label(s)
                Box(
                    Modifier
                        .size(size)
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                        .clip(CircleShape)
                        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSelect(i)
                        }
                        .semantics { contentDescription = "Lens ${ZoomMath.label(s)}×" }
                        .testTag("lens_$i"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text, color = fg, fontSize = if (text.length > 3) 11.sp else 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/** The open ruler: ticks every tenth of a doubling, lens labels, the current zoom large on top. */
@Composable
private fun Ruler(zoom: Float, stops: List<Float>, min: Float, max: Float) {
    val c = LocalOnyx.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .glass(RoundedCornerShape(22.dp), Color(0x99000000))
            .padding(vertical = 8.dp)
            .testTag("zoom_ruler"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(ZoomMath.label(zoom) + "×", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Canvas(Modifier.fillMaxWidth().height(40.dp)) {
            val w = size.width
            val mid = w / 2f
            val full = 900.dp.toPx() // px per whole range, same as the drag
            val here = ZoomMath.position(zoom, min, max) * full
            fun xOf(z: Float) = mid + ZoomMath.position(z, min, max) * full - here
            // Ticks every tenth of a doubling.
            val l0 = floor(ln(min) / ln(2f) * 10f).toInt()
            val l1 = floor(ln(max) / ln(2f) * 10f).toInt() + 1
            for (k in l0..l1) {
                val z = Math.pow(2.0, k / 10.0).toFloat()
                if (z < min - 1e-3f || z > max + 1e-3f) continue
                val x = xOf(z)
                if (x < -4 || x > w + 4) continue
                val fade = 1f - (abs(x - mid) / mid).coerceIn(0f, 1f) * 0.8f
                val major = k % 10 == 0
                val h = if (major) size.height * 0.42f else size.height * 0.24f
                drawLine(Color.White.copy(alpha = 0.55f * fade), Offset(x, size.height - h), Offset(x, size.height), if (major) 2.5f else 1.3f, StrokeCap.Round)
            }
            // Lens marks: bright dots on the ruler.
            stops.forEach { s ->
                val x = xOf(s)
                if (x in -8f..w + 8f) drawCircle(Color.White, 3.dp.toPx(), Offset(x, size.height * 0.30f))
            }
            // Fixed centre needle.
            drawLine(Color.White, Offset(mid, 2f), Offset(mid, size.height), 4f, StrokeCap.Round)
        }
        // Lens labels under their marks, sliding with the ruler.
        Box(Modifier.fillMaxWidth().height(16.dp)) {
            val dens = LocalDensity.current
            stops.forEach { s ->
                val offsetPx = (ZoomMath.position(s, min, max) - ZoomMath.position(zoom, min, max)) * with(dens) { 900.dp.toPx() }
                Text(
                    ZoomMath.label(s), color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.Center).graphicsLayer { translationX = offsetPx },
                )
            }
        }
    }
}
