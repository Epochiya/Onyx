package app.onyx.camera.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaRecorder
import app.onyx.camera.data.VideoSpec
import java.io.File
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import app.onyx.camera.data.Level
import app.onyx.camera.data.PhotoFormat
import app.onyx.camera.data.Processing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/** What one shutter press produced, still in memory. The caller saves and then closes it. */
class CaptureBundle(
    val characteristics: CameraCharacteristics,
    val result: CaptureResult,
    val jpeg: ByteArray?,
    val raw: Image?,
    val orientation: Int,
) {
    fun close() = raw?.close()
}

/**
 * Camera2 wrapper. Everything Samsung (or any vendor) could add on top of the sensor is
 * requested OFF unless the per-lens [Processing] profile turns it on.
 * All camera calls run on one background thread.
 */
class CameraEngine(context: Context) {

    private val appContext = context.applicationContext

    private val manager = context.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("onyx-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val dispatcher = handler.asCoroutineDispatcher()
    private val executor = Executor { handler.post(it) }

    /** Per-phone tuning; set before [lenses] is first read. */
    @Volatile var profile: PhoneProfile = PhoneProfile.OTHER

    private var lensCache: Pair<PhoneProfile, List<Lens>>? = null
    val lenses: List<Lens>
        get() = lensCache?.takeIf { it.first == profile }?.second
            ?: LensCatalog.discover(manager, profile).also { lensCache = profile to it }

    /** Camera characteristics used for stream sizes, ranges and DNGs (the physical lens if streaming one). */
    private var streamChars: CameraCharacteristics? = null
    /** Physical lens being streamed, or null. */
    private var physicalId: String? = null
    /** Zoom ratio actually applied (falls back to the lens multiplier if a physical stream is refused). */
    private var zoom = 1f

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var lens: Lens? = null
    private var chars: CameraCharacteristics? = null
    private var preview: Surface? = null
    private var jpegReader: ImageReader? = null
    private var rawReader: ImageReader? = null

    private var format = PhotoFormat.RAW_JPEG
    private var processing = Processing()
    private var controls = ManualControls()
    private var manual = false
    /** Night modes let auto exposure use long shutter speeds. */
    private var night = false
    private var ranges: ControlRanges? = null
    private var focusPoint: Pair<Float, Float>? = null

    private var lastIso: Int = 100
    private var lastExposure: Long = 8_333_333L
    private var lastTransform: ColorSpaceTransform? = null
    private var frame = 0

    private val _readout = MutableStateFlow(Readout())
    val readout: StateFlow<Readout> = _readout

    /** True when the current lens will actually deliver DNG files. */
    var rawActive = false
        private set

    fun characteristics(l: Lens): CameraCharacteristics = manager.getCameraCharacteristics(l.cameraId)

    suspend fun start(
        lens: Lens,
        texture: SurfaceTexture,
        format: PhotoFormat,
        processing: Processing,
        controls: ManualControls,
        manual: Boolean,
        night: Boolean = false,
        video: VideoSpec? = null,
    ) = withContext(dispatcher) {
        closeInternal()
        this@CameraEngine.night = night
        this@CameraEngine.videoSpec = video
        this@CameraEngine.lens = lens
        this@CameraEngine.format = format
        this@CameraEngine.processing = processing
        this@CameraEngine.controls = controls
        this@CameraEngine.manual = manual
        focusPoint = null
        awaitingFirstFrame = true

        val logical = manager.getCameraCharacteristics(lens.cameraId)
        chars = logical
        val dev = openDevice(lens.cameraId)
        device = dev

        // Try streaming straight from a hidden physical lens; if the phone refuses,
        // fall back to the main camera at the same zoom ratio.
        val pid = lens.physicalId
        val opened = pid != null && runCatching { configure(dev, texture, lens, format, pid) }.isSuccess
        if (!opened) {
            if (pid != null) closeStreams()
            configure(dev, texture, lens, format, null)
        }
        repeat()
    }

    /** Sets up readers and the session, streaming from [pid] when given. Throws if refused. */
    private suspend fun configure(dev: CameraDevice, texture: SurfaceTexture, lens: Lens, format: PhotoFormat, pid: String?) {
        val c = if (pid != null) manager.getCameraCharacteristics(pid) else chars!!
        streamChars = c
        physicalId = pid
        val zr = chars?.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        val wanted = if (pid != null) 1f else if (lens.physicalId != null) lens.multiplier else lens.zoomRatio
        zoom = zr?.let { wanted.coerceIn(it.lower, it.upper) } ?: 1f
        ranges = ControlRanges(c)
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: error("No stream map")

        videoSpec?.let { vs -> configureVideo(dev, texture, map, vs, pid); return }

        val jpegSize = pick43(map.getOutputSizes(ImageFormat.JPEG).toList(), Int.MAX_VALUE)
        val rawAllowed = lens.supportsRaw && format.wantsRaw && (pid != null || lens.physicalId == null)
        val rawSizes = if (rawAllowed) map.getOutputSizes(ImageFormat.RAW_SENSOR)?.toList() else null
        val rawSize = rawSizes?.maxByOrNull { it.width.toLong() * it.height }
        val previewSize = pick43(map.getOutputSizes(SurfaceTexture::class.java).toList(), 1440)

        texture.setDefaultBufferSize(previewSize.width, previewSize.height)
        val previewSurface = Surface(texture)
        preview = previewSurface

        // JPEG is always configured: it is the fallback when a lens has no RAW.
        jpegReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)
        rawReader = rawSize?.let { ImageReader.newInstance(it.width, it.height, ImageFormat.RAW_SENSOR, 2) }
        rawActive = rawReader != null

        val outputs = listOfNotNull(previewSurface, jpegReader?.surface, rawReader?.surface)
        session = createSession(dev, outputs, pid)
    }

    private fun closeStreams() {
        runCatching { session?.close() }
        runCatching { jpegReader?.close() }
        runCatching { rawReader?.close() }
        runCatching { preview?.release() }
        session = null; jpegReader = null; rawReader = null; preview = null
        rawActive = false
    }

    /** Smooth digital zoom on top of the current lens (1 = none). */
    @Volatile private var digital = 1f

    /** Changes digital zoom without restarting the camera. */
    suspend fun setDigitalZoom(d: Float) = withContext(dispatcher) {
        if (d == digital) return@withContext
        digital = d
        repeat()
    }

    /** How far a lens can be cropped digitally. A physical-lens stream can't be. */
    fun zoomRange(l: Lens): ClosedFloatingPointRange<Float> {
        if (l.physicalId != null) return 1f..1f
        val r = runCatching { manager.getCameraCharacteristics(l.cameraId).get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) }.getOrNull()
        return if (r != null) r.lower..r.upper else 1f..1f
    }

    /** Which lens is really streaming, for the UI: true when a hidden physical lens is in use. */
    val streamingPhysical get() = physicalId != null

    // ---------------- video ----------------

    private var videoSpec: VideoSpec? = null
    private var recSurface: Surface? = null
    private var recorder: MediaRecorder? = null
    private var videoSize: Size? = null

    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording

    /** Too bright to keep the 180° shutter even at the lowest ISO: an ND filter is needed. */
    private val _ndWarning = MutableStateFlow(false)
    val ndWarning: StateFlow<Boolean> = _ndWarning

    /** True when the camera accepted Onyx Log in place of its own tone curve. */
    var logActive = false
        private set

    val recordingSize: Size? get() = videoSize

    /** Preview plus a persistent recorder surface, so recording starts without rebuilding the session. */
    private suspend fun configureVideo(dev: CameraDevice, texture: SurfaceTexture, map: android.hardware.camera2.params.StreamConfigurationMap, vs: VideoSpec, pid: String?) {
        val sizes = map.getOutputSizes(MediaRecorder::class.java)?.toList().orEmpty()
        val wide = sizes.filter { abs(it.width.toFloat() / it.height - 16f / 9f) < 0.02f && it.width <= vs.res.width }
        val size = (wide.ifEmpty { sizes }).maxByOrNull { it.width.toLong() * it.height } ?: error("No video sizes")
        videoSize = size

        val previewSizes = map.getOutputSizes(SurfaceTexture::class.java).toList()
        val p = previewSizes.filter { abs(it.width.toFloat() / it.height - 16f / 9f) < 0.02f && it.width <= 1920 }
            .maxByOrNull { it.width.toLong() * it.height } ?: pick43(previewSizes, 1920)
        texture.setDefaultBufferSize(p.width, p.height)
        val previewSurface = Surface(texture)
        preview = previewSurface

        val rs = MediaCodec.createPersistentInputSurface()
        // A persistent surface only becomes valid once a recorder has been prepared with it.
        val probe = File(appContext.cacheDir, "onyx_probe.mp4")
        newRecorder(vs, size, audio = false, orientation = 0, surface = rs) { setOutputFile(probe.absolutePath) }.release()
        probe.delete()
        recSurface = rs
        rawActive = false
        session = createSession(dev, listOf(previewSurface, rs), pid)
    }

    private fun newRecorder(
        vs: VideoSpec, size: Size, audio: Boolean, orientation: Int, surface: Surface,
        output: MediaRecorder.() -> Unit,
    ): MediaRecorder {
        @Suppress("DEPRECATION")
        val r = if (android.os.Build.VERSION.SDK_INT >= 31) MediaRecorder(appContext) else MediaRecorder()
        r.apply {
            if (audio) setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            output()
            setVideoEncodingBitRate(vs.bitrate)
            setVideoFrameRate(vs.fps)
            setVideoSize(size.width, size.height)
            setVideoEncoder(if (vs.hevc) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
            if (audio) {
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(48_000)
                setAudioEncodingBitRate(256_000)
                setAudioChannels(2)
            }
            setOrientationHint(orientation)
            setInputSurface(surface)
            prepare()
        }
        return r
    }

    /** Frame rate, Onyx Log and the frame time for video requests. */
    private fun applyVideo(b: CaptureRequest.Builder, c: CameraCharacteristics, vs: VideoSpec) {
        val ranges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        // Prefer a fixed range (24-24) so the frame rate never wanders; else the tightest that reaches it.
        val fixed = ranges.firstOrNull { it.lower == vs.fps && it.upper == vs.fps }
            ?: ranges.filter { it.upper == vs.fps }.maxByOrNull { it.lower }
        fixed?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }

        val modes = c.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES)?.toList().orEmpty()
        logActive = vs.log && CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE in modes
        if (logActive) {
            b.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
            b.set(CaptureRequest.TONEMAP_CURVE, OnyxLog.tonemapCurve(c.get(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS) ?: 32))
        }
    }

    /** Starts recording into [fd]. [audio] needs the microphone permission. */
    suspend fun startRecording(fd: java.io.FileDescriptor, deviceOrientation: Int, audio: Boolean) = withContext(dispatcher) {
        val vs = videoSpec ?: error("Not in a video mode")
        val size = videoSize ?: error("Camera not ready")
        val rs = recSurface ?: error("Camera not ready")
        val c = chars ?: error("Camera not ready")
        val r = newRecorder(vs, size, audio, jpegOrientation(streamChars ?: c, deviceOrientation), rs) { setOutputFile(fd) }
        recorder = r
        repeat()
        r.start()
        _recording.value = true
    }

    /** Stops recording. Returns false if the clip was too short to keep. */
    suspend fun stopRecording(): Boolean = withContext(dispatcher) {
        val r = recorder ?: return@withContext false
        recorder = null
        _recording.value = false
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        repeat()
        ok
    }

    /** Loudest input since the last call (0..32767), for the audio meters. */
    fun amplitude(): Int = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)

    suspend fun stop() = withContext(dispatcher) { closeInternal() }

    suspend fun update(processing: Processing, controls: ManualControls, manual: Boolean, night: Boolean = false) = withContext(dispatcher) {
        this@CameraEngine.night = night
        this@CameraEngine.processing = processing
        this@CameraEngine.controls = controls
        this@CameraEngine.manual = manual
        if (controls.focusDiopters != null) focusPoint = null
        repeat()
    }

    /** Tap-to-focus at a normalised point in the portrait viewfinder; null returns to continuous AF. */
    suspend fun focusAt(point: Pair<Float, Float>?) = withContext(dispatcher) {
        val s = session ?: return@withContext
        val dev = device ?: return@withContext
        focusPoint = point
        if (point == null) {
            repeat(); return@withContext
        }
        runCatching {
            s.stopRepeating()
            val cancel = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(preview!!)
                applyCommon(this, still = false, orientation = 0)
                set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)
            }
            s.capture(cancel.build(), null, handler)
            val trigger = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(preview!!)
                applyCommon(this, still = false, orientation = 0)
                set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
            }
            s.capture(trigger.build(), null, handler)
            repeat()
        }
    }

    suspend fun capture(deviceOrientation: Int): CaptureBundle = withContext(dispatcher) {
        val s = session ?: error("Camera not ready")
        val dev = device ?: error("Camera not ready")
        val c = chars ?: error("Camera not ready")
        val orientation = jpegOrientation(c, deviceOrientation)

        val wantJpeg = format.wantsJpeg || !rawActive
        val wantRaw = rawActive && format.wantsRaw

        val jpegDone = CompletableDeferred<ByteArray?>()
        val rawDone = CompletableDeferred<Image?>()
        val resultDone = CompletableDeferred<TotalCaptureResult>()

        if (wantJpeg) jpegReader!!.setOnImageAvailableListener({ r ->
            val img = r.acquireNextImage()
            val buf = img.planes[0].buffer
            val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
            img.close()
            jpegDone.complete(bytes)
        }, handler) else jpegDone.complete(null)

        if (wantRaw) rawReader!!.setOnImageAvailableListener({ r ->
            rawDone.complete(r.acquireNextImage())
        }, handler) else rawDone.complete(null)

        val req = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
            addTarget(preview!!)
            if (wantJpeg) addTarget(jpegReader!!.surface)
            if (wantRaw) addTarget(rawReader!!.surface)
            applyCommon(this, still = true, orientation = orientation)
        }
        s.capture(req.build(), object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                resultDone.complete(result)
            }

            override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                resultDone.completeExceptionally(IllegalStateException("Capture failed (${failure.reason})"))
            }
        }, handler)

        // Long manual exposures can take up to 30s.
        val timeout = 10_000L + (if (manual) controls.exposureNs ?: 0L else 0L) / 1_000_000L
        withTimeout(timeout) {
            val total = resultDone.await()
            // A DNG from a physical lens needs that lens's own metadata.
            val pid = physicalId
            @Suppress("DEPRECATION")
            val result: CaptureResult = pid?.let { total.physicalCameraResults[it] } ?: total
            CaptureBundle(streamChars ?: c, result, jpegDone.await(), rawDone.await(), orientation)
        }
    }

    fun ranges(): ControlRanges? = ranges

    fun release() {
        handler.post { closeInternal(); thread.quitSafely() }
    }

    // ---- internals (camera thread only) ----

    private fun repeat() {
        val s = session ?: return
        val dev = device ?: return
        val p = preview ?: return
        runCatching {
            val template = if (videoSpec != null) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW
            val b = dev.createCaptureRequest(template).apply {
                addTarget(p)
                // Frames go to the recorder only while recording.
                if (recorder != null) recSurface?.let { addTarget(it) }
                applyCommon(this, still = false, orientation = 0)
            }
            s.setRepeatingRequest(b.build(), previewCallback, handler)
        }
    }

    /** Set when a camera starts; cleared by its first finished preview frame. */
    @Volatile private var awaitingFirstFrame = false

    private val _firstFrame = MutableStateFlow(0L)
    /** Changes each time a newly started camera delivers its first frame (for hiding the switch). */
    val firstFrame: StateFlow<Long> = _firstFrame

    private val previewCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            if (awaitingFirstFrame) {
                awaitingFirstFrame = false
                _firstFrame.value = System.nanoTime()
            }
            result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { if (!manualExposure()) lastIso = it }
            result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { if (!manualExposure()) lastExposure = it }
            if (result.get(CaptureResult.CONTROL_AWB_MODE) == CameraMetadata.CONTROL_AWB_MODE_AUTO) {
                result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)?.let { lastTransform = it }
            }
            if (frame++ % 6 == 0) {
                val af = result.get(CaptureResult.CONTROL_AF_STATE)
                _readout.value = Readout(
                    iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
                    exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                    focusDiopters = result.get(CaptureResult.LENS_FOCUS_DISTANCE),
                    afLocked = af == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED,
                )
            }
        }
    }

    /** Cine's 180° shutter: half the frame time, e.g. 1/48 s at 24 fps. */
    private fun lockedShutter(): Long? = videoSpec?.takeIf { it.shutter180 && manual }?.let { 1_000_000_000L / (2L * it.fps) }

    private fun manualExposure() = manual && (controls.iso != null || controls.exposureNs != null || lockedShutter() != null)

    /**
     * When only one of shutter or ISO is manual, pick the other so the picture keeps the
     * brightness the camera last metered. Samsung's driver can't do "shutter priority" itself.
     */
    private fun solveExposure(c: CameraCharacteristics): Pair<Int, Long> {
        val isoRange = (streamChars ?: c).get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val expRange = (streamChars ?: c).get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val metered = lastIso.toDouble() * lastExposure
        val iso = controls.iso
        val exp = controls.exposureNs ?: lockedShutter()
        return when {
            iso != null && exp != null -> iso to exp
            exp != null && profile.solveExposurePairs -> {
                val want = (metered / exp).toInt()
                // With the shutter locked, light beyond the lowest ISO means the clip will clip: warn.
                _ndWarning.value = lockedShutter() != null && isoRange != null && want < isoRange.lower * 0.75f
                (isoRange?.let { want.coerceIn(it.lower, it.upper) } ?: want) to exp
            }
            iso != null && profile.solveExposurePairs -> {
                val want = (metered / iso).toLong()
                iso to (expRange?.let { want.coerceIn(it.lower, it.upper) } ?: want)
            }
            else -> (iso ?: lastIso) to (exp ?: lastExposure)
        }
    }

    private fun applyCommon(b: CaptureRequest.Builder, still: Boolean, orientation: Int) {
        val c = chars ?: return
        val l = lens ?: return

        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        b.set(CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_DISABLED)
        b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        // Lens zoom ratio times the smooth digital zoom from the zoom control, within what the camera allows.
        val wanted = if (physicalId != null) 1f else zoom * digital
        val zr = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { wanted.coerceIn(it.lower, it.upper) } ?: 1f
        if (zr != 1f) b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zr)
        videoSpec?.let { vs -> applyVideo(b, c, vs) }

        // --- processing: off unless enabled for this lens ---
        b.set(CaptureRequest.NOISE_REDUCTION_MODE, pick(c, CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES, nrModes(processing.noise)))
        b.set(CaptureRequest.EDGE_MODE, pick(c, CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES, edgeModes(processing.sharpen)))
        b.set(
            CaptureRequest.HOT_PIXEL_MODE,
            pick(
                c, CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES,
                if (processing.hotPixel) listOf(CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY, CameraMetadata.HOT_PIXEL_MODE_FAST)
                else listOf(CameraMetadata.HOT_PIXEL_MODE_OFF, CameraMetadata.HOT_PIXEL_MODE_FAST),
            ),
        )
        b.set(
            CaptureRequest.DISTORTION_CORRECTION_MODE,
            pick(
                c, CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES,
                if (processing.distortion) listOf(CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY, CameraMetadata.DISTORTION_CORRECTION_MODE_FAST)
                else listOf(CameraMetadata.DISTORTION_CORRECTION_MODE_OFF),
            ),
        )
        b.set(
            CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
            pick(
                c, CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES,
                if (processing.aberration) listOf(CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY, CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST)
                else listOf(CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF, CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST),
            ),
        )

        // --- exposure ---
        val r = ranges
        if (manualExposure()) {
            val (iso, exp) = solveExposure(c)
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            b.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
            val frame = videoSpec?.let { 1_000_000_000L / it.fps }
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, frame?.let { maxOf(it, exp) } ?: if (still) exp else maxOf(exp, 33_333_333L))
        } else {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, r?.evSteps(controls) ?: 0)
            if (night) {
                // The slowest frame-rate range lets auto exposure pick long shutters instead of high ISO.
                c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                    ?.minWithOrNull(compareBy({ it.lower }, { it.upper }))
                    ?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            }
        }

        // --- white balance ---
        val kelvin = if (manual) controls.kelvin else null
        val transform = lastTransform
        if (kelvin != null && transform != null) {
            b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
            b.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            b.set(CaptureRequest.COLOR_CORRECTION_GAINS, ControlRanges.kelvinGains(kelvin))
            b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, transform)
        } else {
            b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
        }

        // --- focus ---
        val focus = if (manual) controls.focusDiopters else null
        val fp = focusPoint
        when {
            focus != null && r?.manualFocus == true -> {
                b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, focus)
            }
            fp != null -> {
                val region = meteringRegion(c, l, fp)
                b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
                if ((c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
                if ((c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region))
            }
            else -> {
                val modes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.toList().orEmpty()
                b.set(
                    CaptureRequest.CONTROL_AF_MODE,
                    if (CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE in modes) CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                    else CameraMetadata.CONTROL_AF_MODE_OFF,
                )
            }
        }

        if (still) {
            b.set(CaptureRequest.JPEG_QUALITY, 100.toByte())
            b.set(CaptureRequest.JPEG_ORIENTATION, orientation)
            if (rawActive && format.wantsRaw) {
                b.set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON)
            }
        }
    }

    private fun nrModes(l: Level) = when (l) {
        Level.OFF -> listOf(CameraMetadata.NOISE_REDUCTION_MODE_OFF, CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL, CameraMetadata.NOISE_REDUCTION_MODE_FAST)
        Level.LOW -> listOf(CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL, CameraMetadata.NOISE_REDUCTION_MODE_FAST)
        Level.MED -> listOf(CameraMetadata.NOISE_REDUCTION_MODE_FAST, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)
        Level.HIGH -> listOf(CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY, CameraMetadata.NOISE_REDUCTION_MODE_FAST)
    }

    private fun edgeModes(l: Level) = when (l) {
        Level.OFF -> listOf(CameraMetadata.EDGE_MODE_OFF, CameraMetadata.EDGE_MODE_FAST)
        Level.LOW, Level.MED -> listOf(CameraMetadata.EDGE_MODE_FAST, CameraMetadata.EDGE_MODE_HIGH_QUALITY)
        Level.HIGH -> listOf(CameraMetadata.EDGE_MODE_HIGH_QUALITY, CameraMetadata.EDGE_MODE_FAST)
    }

    /** First preferred mode the camera supports, else whatever it lists first. */
    private fun pick(c: CameraCharacteristics, key: CameraCharacteristics.Key<IntArray>, preferred: List<Int>): Int {
        val available = c.get(key)?.toList().orEmpty()
        return preferred.firstOrNull { it in available } ?: available.firstOrNull() ?: preferred.first()
    }

    private fun meteringRegion(c: CameraCharacteristics, l: Lens, p: Pair<Float, Float>): MeteringRectangle {
        val active = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect(0, 0, 4000, 3000)
        val (u, v) = p
        // Portrait view -> landscape sensor. Front preview is mirrored.
        val sx = if (l.front) 1f - v else v
        val sy = 1f - u
        val half = (minOf(active.width(), active.height()) * 0.06f).toInt()
        val cx = (active.left + sx * active.width()).toInt()
        val cy = (active.top + sy * active.height()).toInt()
        val rect = Rect(
            (cx - half).coerceAtLeast(active.left), (cy - half).coerceAtLeast(active.top),
            (cx + half).coerceAtMost(active.right - 1), (cy + half).coerceAtMost(active.bottom - 1),
        )
        return MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX - 1)
    }

    private fun jpegOrientation(c: CameraCharacteristics, deviceDeg: Int): Int {
        val sensor = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val front = c.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT
        val d = (deviceDeg + 45) / 90 * 90 % 360
        return if (front) (sensor - d + 360) % 360 else (sensor + d) % 360
    }

    private fun pick43(sizes: List<Size>, maxWidth: Int): Size {
        val four3 = sizes.filter { abs(it.width.toFloat() / it.height - 4f / 3f) < 0.02f && it.width <= maxWidth }
        return (four3.ifEmpty { sizes.filter { it.width <= maxWidth }.ifEmpty { sizes } })
            .maxBy { it.width.toLong() * it.height }
    }

    @SuppressLint("MissingPermission")
    private suspend fun openDevice(id: String): CameraDevice = suspendCancellableCoroutine { cont ->
        try {
            manager.openCamera(id, executor, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (cont.isActive) cont.resume(camera) else camera.close()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (device == camera) device = null
                    if (cont.isActive) cont.resumeWithException(IllegalStateException("Camera disconnected"))
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (device == camera) device = null
                    if (cont.isActive) cont.resumeWithException(IllegalStateException("Camera error $error"))
                }
            })
        } catch (e: CameraAccessException) {
            cont.resumeWithException(e)
        }
    }

    private suspend fun createSession(dev: CameraDevice, outputs: List<Surface>, physical: String? = null): CameraCaptureSession =
        suspendCancellableCoroutine { cont ->
            val config = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs.map { s -> OutputConfiguration(s).apply { if (physical != null) setPhysicalCameraId(physical) } },
                executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (cont.isActive) cont.resume(session)
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (cont.isActive) cont.resumeWithException(IllegalStateException("Could not configure camera"))
                    }
                },
            )
            // Ask first, so a phone that won't stream this lens fails fast instead of erroring later.
            if (physical != null && runCatching { dev.isSessionConfigurationSupported(config) }.getOrDefault(true) == false) {
                cont.resumeWithException(IllegalStateException("Physical lens $physical not streamable"))
                return@suspendCancellableCoroutine
            }
            dev.createCaptureSession(config)
        }

    private fun closeInternal() {
        recorder?.let { r -> runCatching { r.stop() }; r.release() }
        recorder = null; _recording.value = false
        runCatching { recSurface?.release() }
        recSurface = null
        runCatching { session?.close() }
        runCatching { device?.close() }
        runCatching { jpegReader?.close() }
        runCatching { rawReader?.close() }
        runCatching { preview?.release() }
        session = null; device = null; jpegReader = null; rawReader = null; preview = null
        rawActive = false
        physicalId = null; streamChars = null; zoom = 1f
    }
}
