package app.onyx.camera.camera

import android.content.ContentValues
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.provider.MediaStore
import java.util.Locale

/** One clip being written to Movies/Onyx. */
class Clip(val name: String, val uri: Uri, val pfd: ParcelFileDescriptor)

object ClipStore {
    private const val FOLDER = "Movies/Onyx"

    /** Clip names like a cinema camera: A001_C001, counting up. */
    fun name(counter: Int) = String.format(Locale.US, "A001_C%03d", counter)

    fun create(c: Context, name: String): Clip {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, FOLDER)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = c.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("Couldn't create the clip")
        val pfd = c.contentResolver.openFileDescriptor(uri, "rw") ?: error("Couldn't open the clip")
        return Clip(name, uri, pfd)
    }

    /** Publishes a finished clip, or deletes it if recording failed. */
    fun finish(c: Context, clip: Clip, keep: Boolean) {
        runCatching { clip.pfd.close() }
        if (keep) {
            c.contentResolver.update(clip.uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } else {
            c.contentResolver.delete(clip.uri, null, null)
        }
    }

    fun thumbnail(c: Context, uri: Uri) = runCatching { c.contentResolver.loadThumbnail(uri, android.util.Size(240, 240), null) }.getOrNull()
}

/**
 * Records gyro and accelerometer samples during a clip and saves them as a Gyroflow
 * ".gcsv" file in Download/Onyx, so the clip can be stabilised afterwards instead of
 * the camera cropping it live.
 */
class GyroLogger(private val context: Context) : SensorEventListener {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val rows = StringBuilder()
    private var t0 = -1L
    private var accel = floatArrayOf(0f, 0f, 9.81f)
    @Volatile private var running = false

    val available get() = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null

    fun start() {
        rows.clear(); t0 = -1L; running = true
        sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST) }
        sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST) }
    }

    /** Stops and writes "<clip>.gcsv". Returns false if nothing was recorded or it couldn't be saved. */
    fun stop(clipName: String): Boolean {
        running = false
        sm?.unregisterListener(this)
        if (rows.isEmpty()) return false
        val header = buildString {
            appendLine("GYROFLOW IMU LOG")
            appendLine("version,1.3")
            appendLine("id,onyx_camera")
            appendLine("orientation,YxZ")
            appendLine("note,Onyx phone gyro. Pick the orientation in Gyroflow if the motion looks rotated.")
            appendLine("vendor,onyx")
            appendLine("videofilename,$clipName.mp4")
            appendLine("tscale,0.000000001")
            appendLine("gscale,1.0")
            appendLine("ascale,0.10197162") // m/s² → g
            appendLine("t,gx,gy,gz,ax,ay,az")
        }
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "$clipName.gcsv")
                put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/Onyx")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(header.toByteArray())
                synchronized(rows) { out.write(rows.toString().toByteArray()) }
            }
            true
        }.getOrDefault(false)
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (!running) return
        when (e.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> accel = e.values.copyOf()
            Sensor.TYPE_GYROSCOPE -> {
                if (t0 < 0) t0 = e.timestamp
                synchronized(rows) {
                    rows.append(e.timestamp - t0).append(',')
                        .append(e.values[0]).append(',').append(e.values[1]).append(',').append(e.values[2]).append(',')
                        .append(accel[0]).append(',').append(accel[1]).append(',').append(accel[2]).append('\n')
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

/**
 * Estimates minutes of recording left before the phone gets hot enough to throttle,
 * from Android's thermal headroom (1.0 = throttling) and how fast it's climbing.
 */
class HeatWatch(context: Context) {
    private val pm = context.getSystemService(PowerManager::class.java)
    private var lastHeadroom = Float.NaN
    private var lastTime = 0L

    /** Minutes left, or null when cool / unknown. Call every few seconds while recording. */
    fun minutesLeft(): Int? {
        val h = runCatching { pm?.getThermalHeadroom(10) }.getOrNull() ?: return null
        if (h.isNaN()) return null
        val now = System.currentTimeMillis()
        val prev = lastHeadroom
        val prevT = lastTime
        lastHeadroom = h; lastTime = now
        if (prev.isNaN() || now - prevT < 1000) return null
        val perMinute = (h - prev) / ((now - prevT) / 60_000f)
        if (perMinute <= 0.0005f) return null
        return ((1f - h) / perMinute).toInt().coerceIn(0, 240)
    }

    fun reset() { lastHeadroom = Float.NaN }
}
