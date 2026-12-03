package app.onyx.camera.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.onyx.camera.ui.theme.LocalOnyx
import app.onyx.camera.ui.theme.Motion
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Clickable that squashes slightly on press with a spring, and ticks the haptics. */
@Composable
fun Modifier.springClick(
    label: String? = null,
    haptic: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, Motion.bouncy(), label = "press")
    val view = LocalView.current
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(source, indication = null, role = Role.Button) {
            if (haptic) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
        .let { if (label != null) it.semantics { contentDescription = label } else it }
}

@Composable
fun IconChip(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    val c = LocalOnyx.current
    val bg by animateColorAsState(if (active) c.accent else c.surface, Motion.snappy(), label = "chipBg")
    val fg by animateColorAsState(if (active) c.onAccent else c.text, Motion.snappy(), label = "chipFg")
    Box(
        Modifier
            .size(44.dp)
            .springClick(label, onClick = onClick)
            .clip(RoundedCornerShape(14.dp))
            .background(bg),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp)) }
}

@Composable
fun Badge(text: String, highlight: Boolean = false, warn: Boolean = false) {
    val c = LocalOnyx.current
    val bg = when {
        warn -> Color(0x33F0B45A)
        highlight -> c.accentSoft
        else -> c.surface
    }
    val fg = when {
        warn -> if (c.isDark) Color(0xFFF0B45A) else Color(0xFF8A5200)
        highlight -> c.accent
        else -> c.textDim
    }
    Text(
        text,
        color = fg,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.5.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** Pill with a label and optional small caption; tap to act, long-press handled by caller. */
@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val c = LocalOnyx.current
    val bg by animateColorAsState(if (filled) c.accent else c.surface, Motion.snappy(), label = "pillBg")
    val fg by animateColorAsState(if (filled) c.onAccent else c.text, Motion.snappy(), label = "pillFg")
    Row(
        modifier
            .height(40.dp)
            .springClick(onClick = onClick)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(15.dp))
        Text(text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}

/**
 * Segmented control whose highlight slides between options on a spring.
 */
@Composable
fun Segmented(
    options: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    height: Dp = 38.dp,
    onSelect: (Int) -> Unit,
) {
    val c = LocalOnyx.current
    val view = LocalView.current
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(14.dp))
            .background(if (c.isDark) c.bg else c.surface2)
            .padding(4.dp),
    ) {
        val w = maxWidth / options.size
        val x by animateDpAsState(w * selected, Motion.snappy(), label = "seg")
        Box(
            Modifier
                .offset(x = x)
                .width(w)
                .fillMaxHeight()
                .clip(RoundedCornerShape(10.dp))
                .background(if (c.isDark) c.text else c.surface),
        )
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, label ->
                val fg by animateColorAsState(
                    if (i == selected) (if (c.isDark) c.bg else c.text) else c.textDim,
                    Motion.snappy(), label = "segFg",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(remember { MutableInteractionSource() }, null, role = Role.Tab) {
                            if (i != selected) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSelect(i)
                        },
                    contentAlignment = Alignment.Center,
                ) { Text(label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
            }
        }
    }
}

/**
 * A physical-feeling ruler dial: drag or fling, it snaps to stops on a spring and
 * gives a haptic tick for every stop it passes.
 */
@Composable
fun Dial(
    count: Int,
    index: Int,
    label: (Int) -> String,
    modifier: Modifier = Modifier,
    onIndex: (Int) -> Unit,
) {
    val c = LocalOnyx.current
    val view = LocalView.current
    val density = LocalDensity.current
    val step = with(density) { 16.dp.toPx() }
    val max = ((count - 1).coerceAtLeast(0)) * step
    val pos = remember { Animatable(index * step) }
    var dragging by remember { mutableStateOf(false) }
    var shown by remember { mutableIntStateOf(index) }
    val scope = rememberCoroutineScope()
    val emit by rememberUpdatedState(onIndex)

    fun report() {
        val i = (pos.value / step).roundToInt().coerceIn(0, count - 1)
        if (i != shown) {
            shown = i
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            emit(i)
        }
    }

    LaunchedEffect(index, count) {
        if (!dragging && index != shown) {
            shown = index
            pos.animateTo(index * step, Motion.snappy())
        }
    }

    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            label(shown.coerceIn(0, (count - 1).coerceAtLeast(0))),
            color = c.text,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { dx ->
                        scope.launch {
                            pos.snapTo((pos.value - dx).coerceIn(0f, max))
                            report()
                        }
                    },
                    onDragStarted = { dragging = true },
                    onDragStopped = { velocity ->
                        val decay = exponentialDecay<Float>(frictionMultiplier = 1.6f)
                        val projected = decay.calculateTargetValue(pos.value, -velocity).coerceIn(0f, max)
                        val target = (projected / step).roundToInt() * step
                        pos.animateTo(target, Motion.gentle()) { report() }
                        dragging = false
                    },
                ),
        ) {
            val mid = size.width / 2f
            val first = ((pos.value - mid) / step).toInt().coerceAtLeast(0)
            val last = ((pos.value + mid) / step).toInt().coerceAtMost(count - 1)
            for (i in first..last) {
                val x = mid + i * step - pos.value
                val dist = kotlin.math.abs(x - mid) / mid
                val major = i % 5 == 0
                val h = if (major) size.height * 0.55f else size.height * 0.32f
                drawLine(
                    color = c.textFaint.copy(alpha = (1f - dist * 0.85f).coerceIn(0.1f, 1f)),
                    start = Offset(x, size.height / 2 - h / 2),
                    end = Offset(x, size.height / 2 + h / 2),
                    strokeWidth = if (major) 2.5f else 1.5f,
                    cap = StrokeCap.Round,
                )
            }
            drawLine(
                c.accent, Offset(mid, 4f), Offset(mid, size.height - 4f),
                strokeWidth = 5f, cap = StrokeCap.Round,
            )
        }
    }
}
