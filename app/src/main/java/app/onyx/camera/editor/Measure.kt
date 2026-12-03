package app.onyx.camera.editor

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.pow

/** The Bitmap compress format for an export format. */
val ExportFormat.compress: Bitmap.CompressFormat
    get() = when (this) {
        ExportFormat.JPEG -> Bitmap.CompressFormat.JPEG
        ExportFormat.PNG -> Bitmap.CompressFormat.PNG
        ExportFormat.WEBP -> Bitmap.CompressFormat.WEBP_LOSSLESS
    }

/** 64-bin RGB and luminance histogram, heights scaled to the tallest bin; plus clipped fractions. */
fun histogramOf(b: Bitmap): Histogram {
    val n = 64
    val r = FloatArray(n); val g = FloatArray(n); val bl = FloatArray(n); val l = FloatArray(n)
    val px = IntArray(b.width * b.height)
    b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
    var hi = 0; var lo = 0
    for (p in px) {
        val cr = Color.red(p); val cg = Color.green(p); val cb = Color.blue(p)
        r[cr * n / 256]++; g[cg * n / 256]++; bl[cb * n / 256]++
        val y = (0.2126f * cr + 0.7152f * cg + 0.0722f * cb).toInt().coerceIn(0, 255)
        l[y * n / 256]++
        if (cr >= 254 || cg >= 254 || cb >= 254) hi++
        if (cr <= 1 && cg <= 1 && cb <= 1) lo++
    }
    // Scale to the tallest bin, ignoring the end bins so a few clipped pixels don't flatten the rest.
    val peak = (1 until n - 1).maxOf { i -> maxOf(r[i], g[i], bl[i], l[i]) }.coerceAtLeast(1f)
    for (arr in listOf(r, g, bl, l)) for (i in arr.indices) arr[i] = (arr[i] / peak).coerceAtMost(1f)
    val total = px.size.coerceAtLeast(1).toFloat()
    return Histogram(r, g, bl, l, hi / total, lo / total)
}

/**
 * White balance that makes the patch around ([x], [y]) (0..1) neutral, as (temperature, tint)
 * in the editor's -1..1 units. Null if the patch is too dark or blown to judge.
 */
fun neutralFrom(b: Bitmap, x: Float, y: Float): Pair<Float, Float>? {
    val cx = (x * b.width).toInt().coerceIn(0, b.width - 1)
    val cy = (y * b.height).toInt().coerceIn(0, b.height - 1)
    var sr = 0.0; var sg = 0.0; var sb = 0.0; var count = 0
    for (dy in -2..2) for (dx in -2..2) {
        val px = b.getPixel((cx + dx).coerceIn(0, b.width - 1), (cy + dy).coerceIn(0, b.height - 1))
        // Into linear light, where white balance works.
        sr += (Color.red(px) / 255.0).pow(2.2); sg += (Color.green(px) / 255.0).pow(2.2); sb += (Color.blue(px) / 255.0).pow(2.2)
        count++
    }
    val r = (sr / count).toFloat(); val g = (sg / count).toFloat(); val bb = (sb / count).toFloat()
    if (g < 0.004f || maxOf(r, g, bb) > 0.97f) return null
    return neutralWb(r, g, bb)
}

/**
 * Solves the editor's white-balance model, gains (1 + 0.35t, 1 − 0.3k, 1 − 0.35t), so that
 * linear (r, g, b) becomes grey. Pure maths, unit-tested.
 */
fun neutralWb(r: Float, g: Float, b: Float): Pair<Float, Float> {
    val t = ((b - r) / (0.35f * (r + b))).coerceIn(-1f, 1f)
    val target = (1f + 0.35f * t) * r
    val k = ((1f - target / g) / 0.3f).coerceIn(-1f, 1f)
    return t to k
}
