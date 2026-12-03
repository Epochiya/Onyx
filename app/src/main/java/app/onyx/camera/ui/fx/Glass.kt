package app.onyx.camera.ui.fx

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Frosted glass: the viewfinder is recorded into a layer once, and panels floating over it
 * draw a blurred, tinted slice of that live layer behind themselves. The layer references
 * the camera's own surface, so the frost moves with the picture.
 */
@Stable
class Backdrop(val layer: GraphicsLayer, val blurred: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
    var recorded by mutableStateOf(false)
}

val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
fun rememberBackdrop(blur: Dp = 28.dp): Backdrop {
    val a = rememberGraphicsLayer()
    val b = rememberGraphicsLayer()
    return remember(a, b) { Backdrop(a, b) }
}

/** Marks what panels may frost over (the viewfinder). */
fun Modifier.backdropSource(b: Backdrop): Modifier = this
    .onGloballyPositioned { b.origin = it.positionInWindow() }
    .drawWithContent {
        b.layer.record { this@drawWithContent.drawContent() }
        drawLayer(b.layer)
        b.recorded = true
    }

/**
 * Draws frosted glass in [shape] behind the content: blurred backdrop + [tint] + a hairline edge.
 * Without a backdrop (or before Android 12) it falls back to the solid [tint].
 */
fun Modifier.glass(shape: Shape, tint: Color, blur: Dp = 26.dp, edge: Color = Color.White.copy(alpha = 0.10f)): Modifier = composed {
    val b = LocalBackdrop.current
    var here by remember { mutableStateOf(Offset.Zero) }
    this
        .onGloballyPositioned { here = it.positionInWindow() }
        .drawWithContent {
            val outline = shape.createOutline(size, layoutDirection, this)
            if (b != null && b.recorded && Build.VERSION.SDK_INT >= 31) {
                val r = blur.toPx()
                b.blurred.renderEffect = BlurEffect(r, r, TileMode.Clamp)
                b.blurred.record(b.layer.size) { drawLayer(b.layer) }
                val path = when (outline) {
                    is androidx.compose.ui.graphics.Outline.Rectangle -> Path().apply { addRect(outline.rect) }
                    is androidx.compose.ui.graphics.Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
                    is androidx.compose.ui.graphics.Outline.Generic -> outline.path
                }
                clipPath(path) {
                    translate(b.origin.x - here.x, b.origin.y - here.y) { drawLayer(b.blurred) }
                }
                drawOutline(outline, tint.copy(alpha = tint.alpha * 0.55f))
            } else {
                drawOutline(outline, tint)
            }
            drawOutline(outline, edge, style = Stroke(1.dp.toPx()))
            drawContent()
        }
}
