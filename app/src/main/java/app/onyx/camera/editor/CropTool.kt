package app.onyx.camera.editor

import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.onyx.camera.ui.components.Pill
import app.onyx.camera.ui.components.springClick
import app.onyx.camera.ui.theme.LocalOnyx
import app.onyx.camera.ui.theme.Motion
import java.util.Locale
import kotlin.math.abs

/**
 * The whole (rotated, straightened) frame with a draggable crop box on top.
 * Drag a corner to resize, drag inside to move. Straightening is drawn live on the GPU.
 */
@Composable
fun CropView(base: Bitmap, crop: Crop, onChange: (Crop) -> Unit, onCommit: () -> Unit) {
    val c = LocalOnyx.current
    val view = LocalView.current
    val density = LocalDensity.current
    // Orientation and perspective are baked in; straightening stays live on the GPU below.
    val turned = remember(base, crop.turns, crop.flip) { Geometry.oriented(base, crop.turns, crop.flip) }
    val oriented = remember(turned, crop.perspV, crop.perspH) { Geometry.perspective(turned, crop.perspV, crop.perspH) }
    val image = remember(oriented) { oriented.asImageBitmap() }
    val frameAspect = oriented.width.toFloat() / oriented.height
    val cur by rememberUpdatedState(crop)
    val change by rememberUpdatedState(onChange)
    val commit by rememberUpdatedState(onCommit)
    var active by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val boxRatio = constraints.maxWidth.toFloat() / constraints.maxHeight.coerceAtLeast(1)
        val (w, h) = if (frameAspect > boxRatio) maxWidth to maxWidth / frameAspect else maxHeight * frameAspect to maxHeight
        val zoom = Geometry.straightenZoom(oriented.width.toFloat(), oriented.height.toFloat(), crop.angle)
        Box(Modifier.size(w, h)) {
            Image(
                image, "Photo being cropped",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .graphicsLayer { rotationZ = crop.angle; scaleX = zoom; scaleY = zoom },
            )
            Canvas(
                Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "Crop frame. Drag corners to resize, drag inside to move." }
                    .pointerInput(frameAspect) {
                        val grab = with(density) { 36.dp.toPx() }
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val W = size.width.toFloat()
                            val H = size.height.toFloat()
                            val start = cur
                            val corners = listOf(
                                Offset(start.left * W, start.top * H), Offset(start.right * W, start.top * H),
                                Offset(start.left * W, start.bottom * H), Offset(start.right * W, start.bottom * H),
                            )
                            val corner = corners.indices.minBy { (corners[it] - down.position).getDistance() }
                                .takeIf { (corners[it] - down.position).getDistance() < grab }
                            val inside = down.position.x / W in start.left..start.right && down.position.y / H in start.top..start.bottom
                            if (corner == null && !inside) return@awaitEachGesture
                            active = true
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            val ratio = start.aspect.ratio?.let { if (it < 0f) frameAspect else it }
                            while (true) {
                                val ev = awaitPointerEvent()
                                val pc = ev.changes.firstOrNull() ?: break
                                if (!pc.pressed) break
                                if (pc.positionChange() == Offset.Zero) continue
                                pc.consume()
                                val px = (pc.position.x / W).coerceIn(0f, 1f)
                                val py = (pc.position.y / H).coerceIn(0f, 1f)
                                val next = if (corner == null) {
                                    // Move the whole box.
                                    val dx = (pc.position.x - down.position.x) / W
                                    val dy = (pc.position.y - down.position.y) / H
                                    val nx = (start.left + dx).coerceIn(0f, 1f - start.width)
                                    val ny = (start.top + dy).coerceIn(0f, 1f - start.height)
                                    start.copy(left = nx, top = ny, right = nx + start.width, bottom = ny + start.height)
                                } else {
                                    resize(start, corner, px, py, ratio, frameAspect)
                                }
                                change(next)
                            }
                            active = false
                            commit()
                        }
                    },
            ) {
                val r = Rect(crop.left * size.width, crop.top * size.height, crop.right * size.width, crop.bottom * size.height)
                // Dim everything outside the crop.
                clipRect(r.left, r.top, r.right, r.bottom, clipOp = ClipOp.Difference) {
                    drawRect(Color.Black.copy(alpha = 0.55f))
                }
                drawRect(Color.White, r.topLeft, r.size, style = Stroke(1.5.dp.toPx()))
                val gridAlpha = if (active) 0.55f else 0.3f
                for (k in 1..2) {
                    val x = r.left + r.width * k / 3
                    val y = r.top + r.height * k / 3
                    drawLine(Color.White.copy(alpha = gridAlpha), Offset(x, r.top), Offset(x, r.bottom), 1f)
                    drawLine(Color.White.copy(alpha = gridAlpha), Offset(r.left, y), Offset(r.right, y), 1f)
                }
                val len = 22.dp.toPx()
                val t = 4.dp.toPx()
                listOf(
                    r.topLeft to Offset(1f, 1f), Offset(r.right, r.top) to Offset(-1f, 1f),
                    Offset(r.left, r.bottom) to Offset(1f, -1f), r.bottomRight to Offset(-1f, -1f),
                ).forEach { (p, d) ->
                    drawLine(c.accent, p, Offset(p.x + d.x * len, p.y), t)
                    drawLine(c.accent, p, Offset(p.x, p.y + d.y * len), t)
                }
            }
        }
    }
}

/** Resizes from one corner with the opposite corner held still, keeping the ratio if locked. */
private fun resize(s: Crop, corner: Int, px: Float, py: Float, ratio: Float?, frameAspect: Float): Crop {
    val ax = if (corner == 0 || corner == 2) s.right else s.left
    val ay = if (corner == 0 || corner == 1) s.bottom else s.top
    val sx = if (corner == 0 || corner == 2) -1f else 1f
    val sy = if (corner == 0 || corner == 1) -1f else 1f
    val min = 0.08f
    var w = (abs(px - ax)).coerceAtLeast(min)
    var h = (abs(py - ay)).coerceAtLeast(min)
    val maxW = if (sx > 0) 1f - ax else ax
    val maxH = if (sy > 0) 1f - ay else ay
    if (ratio != null) {
        // Normalised height for a given width at this pixel ratio.
        val k = frameAspect / ratio
        h = w * k
        if (h > maxH) { h = maxH; w = h / k }
        if (w > maxW) { w = maxW; h = w * k }
    } else {
        w = w.coerceAtMost(maxW); h = h.coerceAtMost(maxH)
    }
    val l = if (sx > 0) ax else ax - w
    val t = if (sy > 0) ay else ay - h
    return s.copy(left = l, top = t, right = l + w, bottom = t + h)
}

@Composable
fun CropPanel(p: EditParams, preview: Bitmap?, vm: EditorViewModel) {
    val c = LocalOnyx.current
    val crop = p.crop
    fun frameAspect(turns: Int) = preview?.let { Geometry.orientedAspect(it.width, it.height, turns) } ?: 1f

    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Crop & rotate", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(
            "Reset", color = c.textDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .springClick { vm.commit(p.copy(crop = Crop())) }
                .background(c.surface2, RoundedCornerShape(999.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Aspect.entries.forEach { a ->
            val on = a == crop.aspect
            val bg by animateColorAsState(if (on) c.accent else c.surface2, Motion.snappy(), label = "aspectBg")
            val fg by animateColorAsState(if (on) c.onAccent else c.text, Motion.snappy(), label = "aspectFg")
            Text(
                a.label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .springClick(a.label) {
                        val ratio = a.ratio?.let { if (it < 0f) frameAspect(crop.turns) else it }
                        val next = if (ratio == null) crop.copy(aspect = a) else {
                            val r = Geometry.fitAspect(frameAspect(crop.turns), ratio)
                            crop.copy(left = r[0], top = r[1], right = r[2], bottom = r[3], aspect = a)
                        }
                        vm.commit(p.copy(crop = next))
                    }
                    .background(bg, RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("Rotate", icon = Icons.Outlined.RotateRight) {
            val turns = (crop.turns + 1) % 4
            val ratio = crop.aspect.ratio?.let { if (it < 0f) frameAspect(turns) else it }
            val r = ratio?.let { Geometry.fitAspect(frameAspect(turns), it) } ?: floatArrayOf(0f, 0f, 1f, 1f)
            vm.commit(p.copy(crop = crop.copy(turns = turns, left = r[0], top = r[1], right = r[2], bottom = r[3])))
        }
        Pill("Flip", icon = Icons.Outlined.Flip) {
            vm.commit(p.copy(crop = crop.copy(flip = !crop.flip, left = 1f - crop.right, right = 1f - crop.left)))
        }
    }
    Spacer(Modifier.height(6.dp))
    AdjustSlider(
        "Straighten", crop.angle, { vm.preview(p.copy(crop = crop.copy(angle = it))) }, { vm.commit() },
        min = -45f, max = 45f, display = { String.format(Locale.US, "%.1f°", it) }, detent = 0.003f,
    )
    // Keystone: square up buildings that lean in (vertical) or walls shot at an angle (horizontal).
    AdjustSlider("Vertical perspective", crop.perspV, { vm.preview(p.copy(crop = crop.copy(perspV = it))) }, { vm.commit() })
    AdjustSlider("Horizontal perspective", crop.perspH, { vm.preview(p.copy(crop = crop.copy(perspH = it))) }, { vm.commit() })
}
