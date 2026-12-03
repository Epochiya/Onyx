package app.onyx.camera.ui.components

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.view.HapticFeedbackConstants
import android.view.TextureView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.platform.testTag
import app.onyx.camera.ui.fx.backdropSource
import app.onyx.camera.ui.fx.glass
import app.onyx.camera.ui.fx.breathingGlow
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.onyx.camera.ui.theme.LocalOnyx
import app.onyx.camera.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

data class FocusMark(val x: Float, val y: Float, val id: Long)

@Composable
fun Viewfinder(
    modifier: Modifier,
    grid: Boolean,
    focus: FocusMark?,
    captureKey: Int,
    switchKey: Any?,
    zoomHint: Float = 1f,
    look: app.onyx.camera.editor.EditParams? = null,
    lookCube: app.onyx.camera.editor.GpuCube? = null,
    backdrop: app.onyx.camera.ui.fx.Backdrop? = null,
    /** A camera is starting up: blur over the swap until its first frame. */
    switching: Boolean = false,
    onTexture: (SurfaceTexture?) -> Unit,
    onTap: (Float, Float) -> Unit,
    onLongPress: () -> Unit,
    onPinch: (Float) -> Unit = {},
    overlay: @Composable BoxScope.() -> Unit,
) {
    val c = LocalOnyx.current
    val textureCb by rememberUpdatedState(onTexture)
    val pinchCb by rememberUpdatedState(onPinch)
    val curtain = remember { Animatable(1f) }
    val shutterDim = remember { Animatable(0f) }
    val gridAlpha by animateFloatAsState(if (grid) 1f else 0f, tween(250), label = "grid")

    var vfSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val lookLut = remember(look?.curveKey) {
        if (look != null && android.os.Build.VERSION.SDK_INT >= 33 && app.onyx.camera.editor.Renderer.hasCurves(look)) app.onyx.camera.editor.Renderer.buildLut(look) else null
    }
    val lookEffect = remember(look, vfSize, lookLut, lookCube) {
        if (look == null || look.isShaderIdentity || vfSize == androidx.compose.ui.unit.IntSize.Zero || android.os.Build.VERSION.SDK_INT < 33) null
        else app.onyx.camera.editor.Renderer.effect(look, vfSize.width.toFloat(), vfSize.height.toFloat(), lookLut, lookCube).asComposeRenderEffect()
    }

    // The picture itself moves: it "zooms" toward a longer lens or back out to a wider one,
    // and gives a small squeeze when the shutter fires.
    val scale = remember { Animatable(1f) }
    var lastZoom by remember { mutableFloatStateOf(zoomHint) }

    // Lens switch: a quick dip so the cut between cameras reads as one motion.
    LaunchedEffect(switchKey) {
        val from = if (zoomHint > lastZoom) 0.9f else if (zoomHint < lastZoom) 1.12f else 1f
        lastZoom = zoomHint
        curtain.snapTo(0.25f) // just a hint of dimming; the blur does the hiding
        scale.snapTo(from)
        delay(120)
        launch { scale.animateTo(1f, Motion.gentle()) }
        curtain.animateTo(0f, tween(420))
    }
    // Shutter: a short blink, like a real shutter closing, and a springy squeeze.
    LaunchedEffect(captureKey) {
        if (captureKey == 0) return@LaunchedEffect
        launch { scale.animateTo(0.965f, tween(70)); scale.animateTo(1f, Motion.bouncy()) }
        shutterDim.snapTo(0.9f)
        shutterDim.animateTo(0f, tween(260))
    }

    Box(
        modifier
            .clip(RoundedCornerShape(0.dp))
            .background(c.viewfinder)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value },
    ) {
        // Lens switches blur in fast, hold while the new camera starts, then sharpen with a slight
        // settle, so the swap (and its first soft frames) reads as refocusing rather than a cut.
        val switchBlur = remember { Animatable(0f) }
        LaunchedEffect(switching) {
            if (switching) switchBlur.animateTo(1f, tween(140))
            else switchBlur.animateTo(0f, tween(380, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val b = switchBlur.value
                    val r = b * 30.dp.toPx()
                    renderEffect = if (r > 0.5f && android.os.Build.VERSION.SDK_INT >= 31) androidx.compose.ui.graphics.BlurEffect(r, r, androidx.compose.ui.graphics.TileMode.Clamp) else null
                    val s = 1f + 0.035f * b
                    scaleX = s; scaleY = s
                    alpha = 1f - 0.15f * b
                },
        ) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = textureCb(st)
                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            textureCb(null); return true
                        }
                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    }
                }
            },
            modifier = Modifier
                .fillMaxSize()
                // Glass panels frost over the live picture (with its look applied).
                .then(if (backdrop != null) Modifier.backdropSource(backdrop) else Modifier)
                .onSizeChanged { vfSize = it }
                // A mode's look runs live on the preview; the saved file stays untouched.
                .graphicsLayer { renderEffect = lookEffect },
        )
        }
        // Gestures + overlays
        Box(
            Modifier
                .fillMaxSize()
                .pointerTaps(onTap, onLongPress)
                // Two fingers: pinch to zoom (one finger stays free for tap to focus).
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoomChange, _ -> if (zoomChange != 1f) pinchCb(zoomChange) }
                }
                .drawBehind {
                    if (gridAlpha > 0f) {
                        val col = Color.White.copy(alpha = 0.22f * gridAlpha)
                        for (k in 1..2) {
                            val x = size.width * k / 3f
                            val y = size.height * k / 3f
                            drawLine(col, Offset(x, 0f), Offset(x, size.height), 1.5f)
                            drawLine(col, Offset(0f, y), Offset(size.width, y), 1.5f)
                        }
                    }
                },
        )
        focus?.let { FocusRing(it) }
        overlay()
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = maxOf(curtain.value, shutterDim.value) }
                .background(Color.Black),
        )
    }
}

@Composable
private fun Modifier.pointerTaps(onTap: (Float, Float) -> Unit, onLong: () -> Unit): Modifier {
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLong)
    return this.pointerInput(Unit) {
        detectTapGestures(
            onTap = { tap(it.x / size.width, it.y / size.height) },
            onLongPress = { long() },
        )
    }
}

@Composable
private fun BoxScope.FocusRing(mark: FocusMark) {
    val c = LocalOnyx.current
    val scale = remember(mark.id) { Animatable(1.6f) }
    val alpha = remember(mark.id) { Animatable(0f) }
    LaunchedEffect(mark.id) {
        launch { alpha.animateTo(1f, tween(90)) }
        scale.animateTo(1f, Motion.bouncy())
        delay(1400)
        alpha.animateTo(0.45f, tween(500))
    }
    Canvas(Modifier.fillMaxSize()) {
        val r = 34.dp.toPx() * scale.value
        val center = Offset(mark.x * size.width, mark.y * size.height)
        drawRoundRect(
            color = c.accent.copy(alpha = alpha.value),
            topLeft = Offset(center.x - r, center.y - r),
            size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()),
            style = Stroke(width = 1.5.dp.toPx()),
        )
    }
}

/** .6 / 1× / 3 / 10 pills; the highlight glides to the chosen lens. */
@Composable
fun LensPills(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    if (labels.isEmpty()) return
    val view = LocalView.current
    val size = 40.dp
    val gap = 4.dp
    val x by animateDpAsState((size + gap) * selected, Motion.snappy(), label = "lens")
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .glass(RoundedCornerShape(999.dp), Color(0x8C000000))
            .padding(4.dp),
    ) {
        Box(
            Modifier
                .offset(x = x)
                .size(size)
                .clip(CircleShape)
                .background(Color(0xFFE8EEF0)),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            labels.forEachIndexed { i, l ->
                val on = i == selected
                val fg by animateColorAsState(if (on) Color(0xFF07090B) else Color(0xFFDDE5E8), Motion.snappy(), label = "lensFg")
                val s by animateFloatAsState(if (on) 1f else 0.92f, Motion.bouncy(), label = "lensScale")
                Box(
                    Modifier
                        .size(size)
                        .graphicsLayer { scaleX = s; scaleY = s }
                        .clip(CircleShape)
                        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) {
                            if (!on) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSelect(i)
                        }
                        .semantics { contentDescription = "Lens $l" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (on) "$l×" else l, color = fg, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold)
                }
            }
        }
    }
}

/** Mode carousel: tap a mode or swipe sideways anywhere on it. */
@Composable
/** Mode carousel: tap or swipe to change mode, long-press for options. The last item may be "+ MODE". */
fun ModeRow(modes: List<String>, selected: Int, onSelect: (Int) -> Unit, onLongPress: (Int) -> Unit = {}, swipeMax: Int = -1) {
    val itemW = 100
    // Swiping moves between modes, never onto a trailing "+ MODE" or "More".
    val lastSwipe = when {
        swipeMax >= 0 -> swipeMax
        modes.lastOrNull()?.startsWith("+") == true -> modes.size - 2
        else -> modes.size - 1
    }
    val c = LocalOnyx.current
    val view = LocalView.current
    var drag by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val shift by animateDpAsState((-(selected - (modes.size - 1) / 2f) * itemW).dp, Motion.snappy(), label = "modes")
    Box(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .draggable(
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { drag += it },
                onDragStopped = {
                    if (abs(drag) > 40f) {
                        val next = (selected + if (drag < 0) 1 else -1).coerceIn(0, lastSwipe.coerceAtLeast(0))
                        if (next != selected) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSelect(next)
                        }
                    }
                    drag = 0f
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        // The row may be far wider than the screen: let it be, centred, then slide it so the
        // chosen mode sits in the middle. (Squeezing it to the screen pushed modes off the edge.)
        Row(
            Modifier.wrapContentWidth(unbounded = true).offset(x = shift).testTag("mode_row"),
            horizontalArrangement = Arrangement.Center,
        ) {
            modes.forEachIndexed { i, m ->
                val on = i == selected
                val fg by animateColorAsState(if (on) c.accent else c.textFaint, Motion.snappy(), label = "modeFg")
                val s by animateFloatAsState(if (on) 1.08f else 1f, Motion.bouncy(), label = "modeScale")
                Box(
                    Modifier
                        .size(width = itemW.dp, height = 40.dp)
                        .testTag("mode_$i")
                        .graphicsLayer { scaleX = s; scaleY = s }
                        .semantics { contentDescription = m.lowercase() + " mode" }
                        .pointerInput(i, on) {
                            detectTapGestures(
                                onTap = {
                                    if (!on) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onSelect(i)
                                },
                                onLongPress = {
                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    onLongPress(i)
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(m, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
/** Shutter. In video modes it's a red record button that morphs into a stop square. */
fun ShutterButton(busy: Boolean, accentRing: Boolean, onClick: () -> Unit, video: Boolean = false, recording: Boolean = false) {
    val c = LocalOnyx.current
    val view = LocalView.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val inner by animateFloatAsState(
        when { recording -> 0.5f; busy -> 0.62f; pressed -> 0.8f; else -> 1f }, Motion.bouncy(), label = "shutter",
    )
    // 1 = circle, 0 = rounded square.
    val round by animateFloatAsState(if (recording) 0f else 1f, Motion.bouncy(), label = "round")
    val fill by animateColorAsState(if (video) Color(0xFFE5484D) else c.text, Motion.snappy(), label = "fill")
    val ringColor by animateColorAsState(if (accentRing) c.accent else c.text, Motion.snappy(), label = "ring")
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    Box(
        Modifier
            .size(80.dp)
            // A soft light that breathes around the shutter while it waits.
            .breathingGlow(if (recording) Color(0xFFE5484D) else c.accent, 62.dp, on = !busy || recording)
            .clickable(source, null, role = Role.Button) {
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                onClick()
            }
            .semantics { contentDescription = if (!video) "Take photo" else if (recording) "Stop recording" else "Start recording" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 4.dp.toPx()
            drawCircle(ringColor, radius = size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
            if (busy && !recording) drawArc(
                c.accent, startAngle = angle, sweepAngle = 80f, useCenter = false,
                topLeft = Offset(stroke / 2, stroke / 2),
                size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                style = Stroke(stroke),
            )
            val r = (size.minDimension / 2 - 9.dp.toPx()) * inner
            val corner = 6.dp.toPx() + (r - 6.dp.toPx()) * round
            drawRoundRect(
                fill, topLeft = Offset(center.x - r, center.y - r), size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner),
            )
        }
    }
}

@Composable
fun Thumbnail(bitmap: Bitmap?, onClick: () -> Unit) {
    val c = LocalOnyx.current
    Box(
        Modifier
            .size(54.dp)
            .springClick("Open last photo", onClick = onClick)
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface2)
            .border(2.dp, c.line, RoundedCornerShape(14.dp)),
    ) {
        AnimatedContent(
            targetState = bitmap,
            transitionSpec = { (scaleIn(Motion.bouncy(), initialScale = 0.4f) + fadeIn(tween(120))) togetherWith fadeOut(tween(200)) },
            label = "thumb",
        ) { bmp ->
            if (bmp != null) Image(bmp.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Box(Modifier.fillMaxSize())
        }
    }
}
