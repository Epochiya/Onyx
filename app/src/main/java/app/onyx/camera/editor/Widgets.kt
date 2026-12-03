package app.onyx.camera.editor

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.onyx.camera.ui.theme.LocalOnyx
import app.onyx.camera.ui.theme.Motion
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Editing slider. Relative drag (fine control anywhere on the row), a haptic detent at the
 * default value, double-tap to reset. [display] scales the shown number (e.g. ×100).
 */
@Composable
fun AdjustSlider(
    label: String,
    value: Float,
    onChange: (Float) -> Unit,
    onCommit: () -> Unit,
    min: Float = -1f,
    max: Float = 1f,
    default: Float = 0f,
    display: (Float) -> String = { v -> (v * 100).roundToInt().let { if (it > 0) "+$it" else "$it" } },
    track: Brush? = null,
    detent: Float = 0.025f,
) {
    val c = LocalOnyx.current
    val view = LocalView.current
    val change by rememberUpdatedState(onChange)
    val commit by rememberUpdatedState(onCommit)
    val current by rememberUpdatedState(value)
    var dragging by remember { mutableStateOf(false) }
    val thumbScale by animateFloatAsState(if (dragging) 1.25f else 1f, Motion.bouncy(), label = "thumb")
    val changed = abs(value - default) > 0.001f
    val valueColor by animateColorAsState(if (changed) c.accent else c.textFaint, Motion.snappy(), label = "val")

    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(value, min..max)
                setProgress { v -> change(v.coerceIn(min, max)); commit(); true }
            },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = c.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(display(value), color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(30.dp)
                .pointerInput(min, max, default) {
                    detectTapGestures(onDoubleTap = {
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        change(default); commit()
                    })
                }
                .pointerInput(min, max, default) {
                    var raw = 0f
                    detectDragGestures(
                        onDragStart = { dragging = true; raw = current },
                        onDragEnd = { dragging = false; commit() },
                        onDragCancel = { dragging = false; commit() },
                    ) { change, drag ->
                        change.consume()
                        val before = raw
                        raw = (raw + drag.x / size.width * (max - min)).coerceIn(min, max)
                        // Detent: sticks at the default value for a short stretch.
                        val snap = (max - min) * detent
                        val shown = if (abs(raw - default) < snap) default else raw
                        if ((before - default) * (raw - default) <= 0f && before != raw) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        if (shown != current) change(shown)
                    }
                },
        ) {
            val h = 4.dp.toPx()
            val y = size.height / 2
            val pos = (value - min) / (max - min) * size.width
            val origin = (default - min) / (max - min) * size.width
            if (track != null) {
                drawRoundRect(track, Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h))
            } else {
                drawRoundRect(c.line, Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h))
                drawRoundRect(
                    c.accent, Offset(minOf(origin, pos), y - h / 2), Size(abs(pos - origin), h), CornerRadius(h),
                )
            }
            drawLine(c.textFaint, Offset(origin, y - 7.dp.toPx()), Offset(origin, y + 7.dp.toPx()), 1.5f)
            val r = 9.dp.toPx() * thumbScale
            drawCircle(c.surface, r, Offset(pos, y))
            drawCircle(c.accent, r, Offset(pos, y), style = Stroke(2.dp.toPx()))
        }
    }
}

fun stopsLabel(v: Float) = String.format(Locale.US, if (v >= 0) "+%.2f" else "%.2f", v)

/**
 * Tone curve. Drag a point to move it, touch empty space to add one,
 * drag an inner point off the top or bottom to remove it.
 */
@Composable
fun CurveEditor(
    points: List<CurvePoint>,
    color: Color,
    onChange: (List<CurvePoint>) -> Unit,
    onCommit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalOnyx.current
    val view = LocalView.current
    val density = LocalDensity.current
    val pts by rememberUpdatedState(points)
    val change by rememberUpdatedState(onChange)
    val commit by rememberUpdatedState(onCommit)
    var active by remember { mutableIntStateOf(-1) }

    Canvas(
        modifier
            .fillMaxWidth()
            .aspectRatio(1.6f)
            .semantics { contentDescription = "Tone curve with ${points.size} points" }
            .pointerInput(Unit) {
                val grab = with(density) { 28.dp.toPx() }
                val removeBand = with(density) { 36.dp.toPx() }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    fun toPx(p: CurvePoint) = Offset(p.x * w, (1f - p.y) * h)
                    var list = pts.sortedBy { it.x }.toMutableList()
                    var idx = list.indices.minByOrNull { (toPx(list[it]) - down.position).getDistance() } ?: -1
                    if (idx < 0 || (toPx(list[idx]) - down.position).getDistance() > grab) {
                        // New point on the current curve at this x.
                        val x = (down.position.x / w).coerceIn(0.01f, 0.99f)
                        val y = CurveMath.sample(list, 256)[(x * 255).roundToInt()]
                        list.add(CurvePoint(x, y)); list.sortBy { it.x }
                        idx = list.indexOfFirst { it.x == x }
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        change(list.toList())
                    }
                    active = idx
                    var removed = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val pc = event.changes.firstOrNull() ?: break
                        if (!pc.pressed) break
                        if (pc.positionChange() == Offset.Zero) continue
                        pc.consume()
                        val p = pc.position
                        val endpoint = idx == 0 || idx == list.size - 1
                        val outside = p.y < -removeBand || p.y > h + removeBand
                        if (!endpoint && outside) {
                            if (!removed) view.performHapticFeedback(HapticFeedbackConstants.REJECT)
                            removed = true
                            change(list.filterIndexed { i, _ -> i != idx })
                            continue
                        }
                        removed = false
                        val lo = if (idx == 0) 0f else list[idx - 1].x + 0.02f
                        val hi = if (idx == list.size - 1) 1f else list[idx + 1].x - 0.02f
                        val x = when (idx) {
                            0 -> 0f.coerceAtLeast(minOf(p.x / w, 0.3f)).let { if (list.size > 1) it.coerceAtMost(list[1].x - 0.02f) else it }
                            list.size - 1 -> (p.x / w).coerceIn(maxOf(0.7f, list[idx - 1].x + 0.02f), 1f)
                            else -> (p.x / w).coerceIn(lo, hi)
                        }
                        val y = (1f - p.y / h).coerceIn(0f, 1f)
                        list[idx] = CurvePoint(x, y)
                        change(list.toList())
                    }
                    if (removed) list = list.filterIndexed { i, _ -> i != idx }.toMutableList()
                    active = -1
                    commit()
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val r = 14.dp.toPx()
        drawRoundRect(c.bg, cornerRadius = CornerRadius(r))
        val grid = c.line.copy(alpha = 0.6f)
        for (k in 1..3) {
            drawLine(grid, Offset(w * k / 4, 0f), Offset(w * k / 4, h), 1f)
            drawLine(grid, Offset(0f, h * k / 4), Offset(w, h * k / 4), 1f)
        }
        drawLine(c.textFaint.copy(alpha = 0.4f), Offset(0f, h), Offset(w, 0f), 1.5f)
        val samples = CurveMath.sample(points, 128)
        val path = Path().apply {
            samples.forEachIndexed { i, v ->
                val x = i / 127f * w
                val y = (1f - v) * h
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
        drawPath(path, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        points.sortedBy { it.x }.forEachIndexed { i, p ->
            val o = Offset(p.x * w, (1f - p.y) * h)
            val big = i == active
            drawCircle(c.bg, if (big) 9.dp.toPx() else 7.dp.toPx(), o)
            drawCircle(color, if (big) 9.dp.toPx() else 7.dp.toPx(), o, style = Stroke(2.dp.toPx()))
        }
    }
}

/** Colour grading wheel: angle is hue, distance from centre is strength. Double-tap resets. */
@Composable
fun GradeWheel(
    label: String,
    wheel: Wheel,
    onChange: (Wheel) -> Unit,
    onCommit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalOnyx.current
    val view = LocalView.current
    val current by rememberUpdatedState(wheel)
    val change by rememberUpdatedState(onChange)
    val commit by rememberUpdatedState(onCommit)
    var dragging by remember { mutableStateOf(false) }
    val puck by animateFloatAsState(if (dragging) 1.3f else 1f, Motion.bouncy(), label = "puck")

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .semantics { contentDescription = "$label colour wheel, strength ${(wheel.sat * 100).roundToInt()}" }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        change(current.copy(hue = 0f, sat = 0f)); commit()
                    })
                }
                .pointerInput(Unit) {
                    fun apply(p: Offset) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val dx = p.x - cx
                        val dy = p.y - cy
                        val radius = minOf(cx, cy)
                        val sat = (hypot(dx, dy) / radius).coerceIn(0f, 1f)
                        var hue = Math.toDegrees(atan2(-dy, dx).toDouble()).toFloat()
                        if (hue < 0) hue += 360f
                        change(current.copy(hue = hue, sat = sat))
                    }
                    detectDragGestures(
                        onDragStart = { dragging = true; apply(it) },
                        onDragEnd = { dragging = false; commit() },
                        onDragCancel = { dragging = false; commit() },
                    ) { pc, _ -> pc.consume(); apply(pc.position) }
                },
        ) {
            Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
                val radius = size.minDimension / 2f
                val center = Offset(size.width / 2, size.height / 2)
                // Clockwise sweep from 3 o'clock, so hue runs anticlockwise like the maths.
                drawCircle(
                    Brush.sweepGradient(
                        listOf(
                            Color(0xFFE46A6A), Color(0xFFD46AD4), Color(0xFF7A7AE4), Color(0xFF6AC8E4),
                            Color(0xFF7AD07A), Color(0xFFE4C86A), Color(0xFFE46A6A),
                        ),
                        center,
                    ),
                    radius, center,
                )
                drawCircle(
                    Brush.radialGradient(listOf(c.surface, c.surface.copy(alpha = 0f)), center, radius * 0.9f),
                    radius, center,
                )
                val rad = Math.toRadians(wheel.hue.toDouble())
                val p = Offset(
                    center.x + (cos(rad) * wheel.sat * radius).toFloat(),
                    center.y - (sin(rad) * wheel.sat * radius).toFloat(),
                )
                drawCircle(Color.White, 8.dp.toPx() * puck, p)
                drawCircle(Color(0xFF141A1D), 8.dp.toPx() * puck, p, style = Stroke(2.dp.toPx()))
            }
        }
        Text(label, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
    }
}
