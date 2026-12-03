package app.onyx.camera.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.camera2.DngCreator
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedShot(val jpeg: Uri?, val dng: Uri?, val thumbnail: Bitmap?) {
    /** The file to open for viewing: the JPEG if there is one. */
    val primary get() = jpeg ?: dng
}

/**
 * Writes captures to DCIM/Onyx. Nothing adds a location: the camera never gets one,
 * so neither the JPEG nor the DNG can contain GPS data.
 */
class Saver(private val context: Context) {

    private val folder = "DCIM/Onyx"

    fun save(bundle: CaptureBundle): SavedShot {
        val base = "ONYX_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val jpegUri = bundle.jpeg?.let { bytes -> write("$base.jpg", "image/jpeg") { it.write(bytes) } }
        val dngUri = bundle.raw?.let { image ->
            write("$base.dng", "image/x-adobe-dng") { out ->
                DngCreator(bundle.characteristics, bundle.result).use { dng ->
                    dng.setOrientation(exifOrientation(bundle.orientation))
                    dng.writeImage(out, image)
                }
            }
        }
        val thumb = bundle.jpeg?.let { decodeThumb(it, bundle.orientation) }
            ?: dngUri?.let { loadThumb(it) }
        return SavedShot(jpegUri, dngUri, thumb)
    }

    /** Saves an edited copy next to the originals; the original file is never touched. */
    fun saveEdited(
        bitmap: Bitmap, ext: String = "jpg", mime: String = "image/jpeg",
        format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG, quality: Int = 95,
    ): Uri {
        val name = "ONYX_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date()) + "_edit.$ext"
        return write(name, mime) { bitmap.compress(format, quality, it) }
            ?: error("Couldn't create the file")
    }

    /** The newest Onyx photo, for the gallery button on launch. */
    fun latest(): Pair<Uri, Bitmap?>? {
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.MIME_TYPE)
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        return runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection, arrayOf("$folder%"),
                "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media.MIME_TYPE} DESC",
            )?.use { c ->
                if (!c.moveToFirst()) return@use null
                val id = c.getLong(0)
                val uri = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
                uri to loadThumb(uri)
            }
        }.getOrNull()
    }

    private fun write(name: String, mime: String, body: (OutputStream) -> Unit): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, folder)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use(body)
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun decodeThumb(bytes: ByteArray, rotation: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 240) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        if (rotation == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
    }.getOrNull()

    private fun loadThumb(uri: Uri): Bitmap? =
        runCatching { context.contentResolver.loadThumbnail(uri, Size(240, 240), null) }.getOrNull()

    private fun exifOrientation(deg: Int) = when (deg) {
        90 -> ExifInterface.ORIENTATION_ROTATE_90
        180 -> ExifInterface.ORIENTATION_ROTATE_180
        270 -> ExifInterface.ORIENTATION_ROTATE_270
        else -> ExifInterface.ORIENTATION_NORMAL
    }
}
