package app.onyx.camera.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Rotate, flip, straighten and crop. Pure pixel geometry, applied before the colour shader. */
object Geometry {

    /** Quarter turns and mirror. */
    fun oriented(src: Bitmap, turns: Int, flip: Boolean): Bitmap {
        val t = ((turns % 4) + 4) % 4
        if (t == 0 && !flip) return src
        val m = Matrix()
        if (flip) m.postScale(-1f, 1f)
        m.postRotate(90f * t)
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    /**
     * How much a W×H frame must be enlarged when rotated by [angleDeg] so that no
     * empty corners show.
     */
    fun straightenZoom(w: Float, h: Float, angleDeg: Float): Float {
        val a = Math.toRadians(abs(angleDeg).toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        return max(c + s * h / w, c + s * w / h)
    }

    /** Rotates by a small angle about the centre, zoomed so the frame stays full. */
    fun straightened(src: Bitmap, angleDeg: Float): Bitmap {
        if (angleDeg == 0f) return src
        val w = src.width
        val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // A pixel of extra zoom so smoothed edges never leave a see-through corner.
        val z = straightenZoom(w.toFloat(), h.toFloat(), angleDeg) * (1f + 2f / minOf(w, h))
        Canvas(out).apply {
            translate(w / 2f, h / 2f)
            rotate(angleDeg)
            scale(z, z)
            translate(-w / 2f, -h / 2f)
            drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
        return out
    }

    /** The full geometry: orient, straighten, crop. */
    fun apply(src: Bitmap, crop: Crop): Bitmap {
        if (crop.isIdentity) return src
        val o = oriented(src, crop.turns, crop.flip)
        val s = straightened(o, crop.angle)
        if (o !== src && s !== o) o.recycle()
        val l = (crop.left.coerceIn(0f, 1f) * s.width).roundToInt()
        val t = (crop.top.coerceIn(0f, 1f) * s.height).roundToInt()
        val r = (crop.right.coerceIn(0f, 1f) * s.width).roundToInt().coerceAtLeast(l + 1)
        val b = (crop.bottom.coerceIn(0f, 1f) * s.height).roundToInt().coerceAtLeast(t + 1)
        if (l == 0 && t == 0 && r == s.width && b == s.height) return s
        val out = Bitmap.createBitmap(s, l, t, (r - l).coerceAtMost(s.width - l), (b - t).coerceAtMost(s.height - t))
        if (s !== src && out !== s) s.recycle()
        return out
    }

    /** Width/height of the frame after quarter turns. */
    fun orientedAspect(w: Int, h: Int, turns: Int): Float =
        if (((turns % 4) + 4) % 2 == 1) h.toFloat() / w else w.toFloat() / h

    /**
     * The largest centred crop with the given pixel ratio inside a frame whose own
     * pixel ratio is [frameAspect]. Returns left, top, right, bottom in 0..1.
     */
    fun fitAspect(frameAspect: Float, ratio: Float): FloatArray =
        if (ratio < frameAspect) {
            val w = ratio / frameAspect
            floatArrayOf(0.5f - w / 2, 0f, 0.5f + w / 2, 1f)
        } else {
            val h = frameAspect / ratio
            floatArrayOf(0f, 0.5f - h / 2, 1f, 0.5f + h / 2)
        }
}
