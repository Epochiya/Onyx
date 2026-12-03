package app.onyx.camera.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.onyx.camera.camera.CameraEngine
import app.onyx.camera.camera.ControlKind
import app.onyx.camera.camera.ControlRanges
import app.onyx.camera.camera.Lens
import app.onyx.camera.camera.ManualControls
import app.onyx.camera.camera.PhoneProfile
import app.onyx.camera.camera.Saver
import app.onyx.camera.camera.ZoomBase
import app.onyx.camera.camera.ZoomMath
import app.onyx.camera.camera.ZoomPick
import app.onyx.camera.camera.Clip
import app.onyx.camera.camera.ClipStore
import app.onyx.camera.camera.GyroLogger
import app.onyx.camera.camera.HeatWatch
import app.onyx.camera.data.AppSettings
import app.onyx.camera.data.Base
import app.onyx.camera.data.BuiltInModes
import app.onyx.camera.data.Processing
import app.onyx.camera.data.SettingsRepository
import app.onyx.camera.data.ShootMode
import app.onyx.camera.data.StripItem
import app.onyx.camera.editor.GpuCube
import app.onyx.camera.editor.Library
import app.onyx.camera.ui.components.FocusMark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

enum class Screen { CAMERA, SETTINGS, EDITOR, MODE_BUILDER }

data class UiState(
    val lenses: List<Lens> = emptyList(),
    val backIndex: Int = 0,
    val front: Boolean = false,
    val mode: ShootMode = BuiltInModes.PHOTO,
    val controls: ManualControls = ManualControls(),
    val active: ControlKind = ControlKind.ISO,
    val sheetOpen: Boolean = false,
    val ranges: ControlRanges? = null,
    val rawActive: Boolean = false,
    val busy: Boolean = false,
    val captureCount: Int = 0,
    val thumb: Bitmap? = null,
    val lastUri: Uri? = null,
    val focus: FocusMark? = null,
    val message: String? = null,
    val screen: Screen = Screen.CAMERA,
    /** The mode open in the builder (a new one has a fresh id). */
    val editingMode: ShootMode? = null,
    /** Layout edit mode for the control strip. */
    val editingStrip: Boolean = false,
    /** LUT for the current mode's look, ready for the live viewfinder. */
    val lookCube: GpuCube? = null,
    // ---- video ----
    val recording: Boolean = false,
    val recStartMs: Long = 0L,
    val clipName: String? = null,
    /** Audio level 0..1, smoothed, for the meters. */
    val level: Float = 0f,
    val heatMinutes: Int? = null,
    val ndWarning: Boolean = false,
    /** The camera accepted Onyx Log: the viewfinder converts it back for monitoring. */
    val logActive: Boolean = false,
    val rackA: Float? = null,
    val rackB: Float? = null,
    val pulling: Boolean = false,
    // ---- zoom ----
    /** Zoom relative to the main lens (0.6, 1, 2.4, 10…): the one source of truth; the lens follows it. */
    val zoom: Float = 1f,
    val zoomBases: List<ZoomBase> = emptyList(),
    /** Lens buttons, as zoom values. */
    val zoomStops: List<Float> = emptyList(),
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    /** A camera is starting up (lens change, flip, photo↔video): the viewfinder blurs to hide the swap. */
    val switching: Boolean = false,
) {
    val backLenses get() = lenses.filter { !it.front }
    val lens: Lens? get() = if (front) lenses.firstOrNull { it.front } else backLenses.getOrNull(backIndex)
    val hasFront get() = lenses.any { it.front }
    val manual get() = mode.manual
}

class CameraViewModel(app: Application) : AndroidViewModel(app) {

    private val engine = CameraEngine(app)
    private val saver = Saver(app)
    private val repo = SettingsRepository(app)

    val settings: StateFlow<AppSettings?> = repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()
    val readout = engine.readout

    private var texture: SurfaceTexture? = null
    private var resumed = false
    private var startedKey: String? = null
    private val camLock = Mutex()
    private var initialised = false

    /** Device rotation in degrees, fed by the activity's orientation listener. */
    @Volatile var deviceOrientation = 0

    /** The phone profile in use: the one picked at first launch, else detected, else generic. */
    fun profileOf(s: AppSettings) =
        PhoneProfile.entries.firstOrNull { it.name == s.phone } ?: PhoneProfile.detect() ?: PhoneProfile.OTHER

    private suspend fun loadLenses(s: AppSettings) {
        engine.profile = profileOf(s)
        val lenses = withContext(Dispatchers.Default) { engine.lenses }
        val back = lenses.filter { !it.front }
        val last = if (s.resume) s.lastLens else null
        val front = last == "front" && lenses.any { it.front }
        val idx = back.indexOfFirst { it.key == last }.takeIf { it >= 0 }
            ?: back.indexOfFirst { kotlin.math.abs(it.multiplier - 1f) < 0.1f }.coerceAtLeast(0)
        val mode = if (s.resume) s.mode(s.lastMode) else BuiltInModes.PHOTO
        // Zoom: lenses that can carry the picture (real lenses, not "main at 10x" stand-ins), and their reach.
        val bases = back.mapIndexedNotNull { i, l ->
            if (!l.physical) return@mapIndexedNotNull null
            val r = withContext(Dispatchers.Default) { engine.zoomRange(l) }
            ZoomBase(i, l.multiplier, r.start, r.endInclusive)
        }
        val stops = back.map { it.multiplier }
        val minZ = (bases.map { it.multiplier * it.digitalMin } + stops).minOrNull() ?: 1f
        val maxZ = ((bases.map { it.multiplier * it.digitalMax } + stops).maxOrNull() ?: 1f).coerceAtMost(100f)
        val startZoom = back.getOrNull(idx)?.multiplier ?: 1f
        val pick = if (bases.isNotEmpty()) ZoomMath.pick(startZoom, bases) else ZoomPick(idx, 1f)
        _ui.update {
            it.copy(
                lenses = lenses, backIndex = pick.index, front = front, mode = mode,
                zoom = startZoom, zoomBases = bases, zoomStops = stops, minZoom = minZ, maxZoom = maxZ,
            )
        }
        loadLookCube(mode)
        startedKey = null
    }

    /** Called when the launch sequence (or Settings) picks a phone. */
    fun setPhone(p: PhoneProfile, finishOnboarding: Boolean) {
        viewModelScope.launch {
            repo.update { it.copy(phone = p.name, onboarded = it.onboarded || finishOnboarding) }
            val s = settings.filterNotNull().first { it.phone == p.name }
            camLock.withLock { engine.stop() }
            loadLenses(s)
            sync()
        }
    }

    private var switchTimeout: kotlinx.coroutines.Job? = null

    /** Blur the viewfinder until the new camera's first frame arrives (or 2 s, as a safety net). */
    private fun beginSwitch() {
        _ui.update { it.copy(switching = true) }
        switchTimeout?.cancel()
        switchTimeout = viewModelScope.launch { kotlinx.coroutines.delay(2000); _ui.update { it.copy(switching = false) } }
    }

    init {
        viewModelScope.launch {
            // A frame from the new camera: give it a moment to settle (exposure, focus), then unblur.
            launch {
                engine.firstFrame.collect { t ->
                    if (t == 0L) return@collect
                    kotlinx.coroutines.delay(90)
                    switchTimeout?.cancel()
                    _ui.update { it.copy(switching = false) }
                }
            }
            val s = settings.filterNotNull().first()
            loadLenses(s)
            initialised = true
            sync()
            val latest = withContext(Dispatchers.IO) { saver.latest() }
            if (latest != null && _ui.value.lastUri == null) _ui.update { it.copy(lastUri = latest.first, thumb = latest.second) }
        }
        viewModelScope.launch {
            settings.filterNotNull().collect { s ->
                if (!initialised) return@collect
                // A mode edited in the builder or a strip rearranged: pick up the new version.
                val fresh = s.mode(_ui.value.mode.id)
                if (fresh != _ui.value.mode) {
                    _ui.update { it.copy(mode = fresh) }
                    loadLookCube(fresh)
                }
                sync()
            }
        }
    }

    // ---------- lifecycle ----------

    fun onTexture(st: SurfaceTexture?) {
        texture = st
        sync()
    }

    fun onResume() { resumed = true; sync() }
    fun onPause() {
        resumed = false
        // Finish a clip properly before the camera closes.
        if (_ui.value.recording) viewModelScope.launch { stopRecording(); sync() } else sync()
    }

    override fun onCleared() = engine.release()

    // ---------- camera control ----------

    private fun sync() {
        viewModelScope.launch {
            camLock.withLock {
                val s = settings.value ?: return@withLock
                val state = _ui.value
                val lens = state.lens ?: return@withLock
                val tex = texture
                // The camera rests while the editor or the mode builder is open.
                if (!resumed || tex == null || state.screen == Screen.EDITOR || state.screen == Screen.MODE_BUILDER) {
                    if (startedKey != null) { engine.stop(); startedKey = null }
                    return@withLock
                }
                val mode = state.mode
                val format = mode.format ?: s.format
                val video = if (mode.isVideo) mode.videoSpec else null
                val key = "${lens.key}|${lens.cameraId}|$format|$video"
                // A mode can override each lens's noise reduction and sharpening.
                val proc = s.processingFor(lens.key).let { p ->
                    p.copy(noise = mode.noise ?: p.noise, sharpen = mode.sharpen ?: p.sharpen)
                }
                val manual = mode.manual
                val night = mode.base == Base.NIGHT
                // Only what the mode offers applies: manual values in manual modes, EV where it's on the strip.
                val ctl = when {
                    manual -> state.controls
                    StripItem.EV in mode.strip -> ManualControls(evIndex = state.controls.evIndex)
                    else -> ManualControls()
                }
                try {
                    if (key != startedKey) {
                        if (startedKey != null) beginSwitch()
                        engine.start(lens, tex, format, proc, ctl, manual, night, video)
                        startedKey = key
                        _ui.update { it.copy(ranges = engine.ranges(), rawActive = engine.rawActive, logActive = video != null && engine.logActive) }
                    } else {
                        engine.update(proc, ctl, manual, night)
                    }
                    engine.setDigitalZoom(digitalFor(_ui.value))
                } catch (e: Exception) {
                    startedKey = null
                    _ui.update { it.copy(message = "Camera: ${e.message ?: e.javaClass.simpleName}") }
                }
            }
        }
    }

    /** Tapping a lens button glides the zoom to that lens. */
    fun selectLens(i: Int) {
        val st = _ui.value
        val target = st.backLenses.getOrNull(i)?.multiplier ?: return
        if (st.front) _ui.update { it.copy(front = false) }
        animateZoomTo(target)
    }

    private var zoomJob: kotlinx.coroutines.Job? = null

    /** Glides to [target] in log steps (each doubling takes the same time), switching lenses on the way. */
    fun animateZoomTo(target: Float, ms: Long = 260) {
        zoomJob?.cancel()
        val from = _ui.value.zoom
        zoomJob = viewModelScope.launch {
            val start = System.nanoTime()
            while (true) {
                val t = ((System.nanoTime() - start) / 1e6f / ms).coerceIn(0f, 1f)
                val e = androidx.compose.animation.core.FastOutSlowInEasing.transform(t)
                setZoom(from * kotlin.math.exp(kotlin.math.ln(target / from) * e))
                if (t >= 1f) break
                kotlinx.coroutines.delay(16)
            }
        }
    }

    /** Pinch: multiply the zoom. */
    fun pinchZoom(factor: Float) { zoomJob?.cancel(); setZoom(_ui.value.zoom * factor) }

    /**
     * Sets the zoom. The best lens for it is chosen and the rest is digital. While recording the
     * lens can't change (that would cut the clip), so zoom stays within the current one.
     */
    fun setZoom(z: Float) {
        val st = _ui.value
        if (st.front || st.zoomBases.isEmpty()) return
        val bases = if (st.recording) st.zoomBases.filter { it.index == st.backIndex } else st.zoomBases
        if (bases.isEmpty()) return
        val p = ZoomMath.pick(z.coerceIn(st.minZoom, st.maxZoom), bases)
        val base = bases.first { it.index == p.index }
        val zoom = base.multiplier * p.digital
        val lensChanged = p.index != st.backIndex
        _ui.update {
            it.copy(
                zoom = zoom, backIndex = p.index,
                focus = if (lensChanged) null else it.focus,
                controls = if (lensChanged) it.controls.copy(focusDiopters = null) else it.controls,
            )
        }
        if (lensChanged) { rememberLens(); sync() }
        else viewModelScope.launch { camLock.withLock { engine.setDigitalZoom(p.digital) } }
    }

    /** Digital zoom the current lens needs for the current zoom value. */
    private fun digitalFor(st: UiState): Float {
        if (st.front) return 1f
        val base = st.zoomBases.firstOrNull { it.index == st.backIndex } ?: return 1f
        return (st.zoom / base.multiplier).coerceIn(base.digitalMin, base.digitalMax)
    }

    fun flip() {
        if (!_ui.value.hasFront || busyRecording()) return
        _ui.update { it.copy(front = !it.front, focus = null, controls = it.controls.copy(focusDiopters = null)) }
        rememberLens()
        sync()
    }

    private fun rememberLens() {
        val key = _ui.value.lens?.key ?: return
        viewModelScope.launch { repo.update { it.copy(lastLens = key) } }
    }

    // ---------- modes ----------

    fun setMode(m: ShootMode) {
        if (m.id == _ui.value.mode.id || busyRecording()) return
        // A mode can open on its own lens.
        val lensZoom = m.lens?.let { k -> _ui.value.backLenses.firstOrNull { it.key == k }?.multiplier }
        _ui.update { st ->
            st.copy(mode = m, sheetOpen = false, editingStrip = false, front = if (lensZoom != null) false else st.front)
        }
        loadLookCube(m)
        viewModelScope.launch { repo.update { it.copy(lastMode = m.id) } }
        sync()
        lensZoom?.let { animateZoomTo(it) }
    }

    private fun loadLookCube(m: ShootMode) {
        val name = m.look?.lut
        if (name == null) { _ui.update { it.copy(lookCube = null) }; return }
        if (_ui.value.lookCube?.name == name) return
        viewModelScope.launch {
            val cube = withContext(Dispatchers.IO) { Library.loadCube(getApplication(), name) }
            _ui.update { it.copy(lookCube = cube) }
        }
    }

    /** New mode, starting from the current one. */
    fun newMode() {
        val cur = _ui.value.mode
        val draft = cur.copy(id = "custom_" + UUID.randomUUID().toString().take(8), name = "My mode", builtIn = false)
        _ui.update { it.copy(editingMode = draft, screen = Screen.MODE_BUILDER) }
        sync()
    }

    fun editMode(m: ShootMode) {
        if (m.builtIn) return
        _ui.update { it.copy(editingMode = m, screen = Screen.MODE_BUILDER) }
        sync()
    }

    fun saveMode(m: ShootMode) {
        viewModelScope.launch {
            repo.update { s -> s.copy(customModes = s.customModes.filter { it.id != m.id } + m, lastMode = m.id) }
            val s = settings.filterNotNull().first { st -> st.customModes.any { it == m } }
            _ui.update { it.copy(editingMode = null, screen = Screen.CAMERA, message = "Saved \"${m.name}\"") }
            setMode(s.mode(m.id))
            sync()
        }
    }

    fun deleteMode(id: String) {
        viewModelScope.launch {
            repo.update { s -> s.copy(customModes = s.customModes.filter { it.id != id }, lastMode = BuiltInModes.PHOTO.id) }
            _ui.update { it.copy(editingMode = null, screen = Screen.CAMERA) }
            if (_ui.value.mode.id == id) setMode(BuiltInModes.PHOTO)
            sync()
        }
    }

    fun closeBuilder() {
        _ui.update { it.copy(editingMode = null, screen = Screen.CAMERA) }
        sync()
    }

    // ---------- control strip layout ----------

    fun editStrip(on: Boolean) = _ui.update { it.copy(editingStrip = on, sheetOpen = false) }

    /** Saves the strip for the current mode: in the mode itself if it's yours, as a layout if built in. */
    fun setStrip(items: List<StripItem>) {
        val m = _ui.value.mode
        _ui.update { it.copy(mode = m.copy(strip = items)) }
        viewModelScope.launch {
            repo.update { s ->
                if (m.builtIn) s.copy(stripLayouts = s.stripLayouts + (m.id to items))
                else s.copy(customModes = s.customModes.map { if (it.id == m.id) it.copy(strip = items) else it })
            }
        }
    }

    fun resetStrip() {
        val m = _ui.value.mode
        if (!m.builtIn) return
        viewModelScope.launch { repo.update { s -> s.copy(stripLayouts = s.stripLayouts - m.id) } }
    }

    // ---------- manual controls ----------

    /** The Advanced sheet exists only in manual modes. */
    fun toggleSheet() = _ui.update { if (it.manual) it.copy(sheetOpen = !it.sheetOpen) else it }

    /** Opens a dial. Manual dials need a manual mode; EV works wherever it's on the strip. */
    fun openControl(kind: ControlKind) {
        val st = _ui.value
        if (!st.manual && kind != ControlKind.EV) return
        _ui.update { it.copy(active = kind, sheetOpen = true) }
    }

    fun setControl(kind: ControlKind, index: Int) {
        val r = _ui.value.ranges ?: return
        _ui.update { it.copy(controls = r.apply(kind, it.controls, index), focus = if (kind == ControlKind.FOCUS) null else it.focus) }
        sync()
    }

    fun resetControl(kind: ControlKind) {
        _ui.update { it.copy(controls = it.controls.reset(kind)) }
        sync()
    }

    fun resetAll() {
        _ui.update { it.copy(controls = ManualControls(), focus = null) }
        viewModelScope.launch { engine.focusAt(null) }
        sync()
    }

    fun tapFocus(x: Float, y: Float) {
        _ui.update { it.copy(focus = FocusMark(x, y, System.nanoTime()), controls = it.controls.copy(focusDiopters = null)) }
        viewModelScope.launch { camLock.withLock { engine.focusAt(x to y) } }
    }

    fun clearFocus() {
        _ui.update { it.copy(focus = null) }
        viewModelScope.launch { camLock.withLock { engine.focusAt(null) } }
    }

    fun updateProcessing(lensKey: String, f: (Processing) -> Processing) {
        viewModelScope.launch {
            repo.update { s -> s.copy(processing = s.processing + (lensKey to f(s.processingFor(lensKey)))) }
        }
    }

    /** NR / sharpening buttons: change the mode's own level if it has one, else the lens's. */
    fun cycleNoise() {
        val m = _ui.value.mode
        if (m.noise != null && !m.builtIn) {
            viewModelScope.launch { repo.update { s -> s.copy(customModes = s.customModes.map { if (it.id == m.id) it.copy(noise = m.noise.next()) else it }) } }
        } else _ui.value.lens?.let { l -> updateProcessing(l.key) { it.copy(noise = it.noise.next()) } }
    }

    fun cycleSharpen() {
        val m = _ui.value.mode
        if (m.sharpen != null && !m.builtIn) {
            viewModelScope.launch { repo.update { s -> s.copy(customModes = s.customModes.map { if (it.id == m.id) it.copy(sharpen = m.sharpen.next()) else it }) } }
        } else _ui.value.lens?.let { l -> updateProcessing(l.key) { it.copy(sharpen = it.sharpen.next()) } }
    }

    fun updateSettings(f: (AppSettings) -> AppSettings) {
        viewModelScope.launch { repo.update(f) }
    }

    fun shutter() {
        if (_ui.value.mode.isVideo) { toggleRecording(); return }
        if (_ui.value.busy || startedKey == null) return
        val look = _ui.value.mode.look
        _ui.update { it.copy(busy = true, captureCount = it.captureCount + 1) }
        viewModelScope.launch {
            try {
                val bundle = camLock.withLock { engine.capture(deviceOrientation) }
                val shot = try {
                    withContext(Dispatchers.IO) { saver.save(bundle) }
                } finally {
                    bundle.close()
                }
                // Recipe at capture: the file stays untouched; the look rides along as an undoable edit.
                if (look != null) withContext(Dispatchers.IO) {
                    listOfNotNull(shot.jpeg, shot.dng).forEach { Library.writeRecipe(getApplication(), it, look) }
                }
                _ui.update { it.copy(thumb = shot.thumbnail ?: it.thumb, lastUri = shot.primary ?: it.lastUri) }
            } catch (e: Exception) {
                _ui.update { it.copy(message = "Couldn't save: ${e.message ?: e.javaClass.simpleName}") }
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    // ---------------- video ----------------

    /** Set by the activity once the microphone permission is known. */
    @Volatile var micGranted = false

    private val gyro = GyroLogger(app)
    private val heat = HeatWatch(app)
    private var clip: Clip? = null
    private var meterJob: kotlinx.coroutines.Job? = null

    /** Lens and mode can't change mid-clip. */
    private fun busyRecording(): Boolean {
        if (_ui.value.recording) toast("Stop recording first")
        return _ui.value.recording
    }

    fun toggleRecording() {
        if (_ui.value.busy || startedKey == null) return
        viewModelScope.launch { if (_ui.value.recording) stopRecording() else startRecording() }
    }

    private suspend fun startRecording() {
        val spec = _ui.value.mode.videoSpec
        _ui.update { it.copy(busy = true) }
        try {
            val counter = (settings.value?.clipCounter ?: 0) + 1
            val name = ClipStore.name(counter)
            val c = withContext(Dispatchers.IO) { ClipStore.create(getApplication(), name) }
            clip = c
            camLock.withLock { engine.startRecording(c.pfd.fileDescriptor, deviceOrientation, audio = micGranted) }
            repo.update { it.copy(clipCounter = counter) }
            if (spec.gyro && gyro.available) gyro.start()
            heat.reset()
            _ui.update { it.copy(recording = true, recStartMs = System.currentTimeMillis(), clipName = name, captureCount = it.captureCount + 1) }
            meterJob = viewModelScope.launch {
                var tick = 0
                while (true) {
                    // Meters ease toward the loudest recent level; heat is sampled every few seconds.
                    val a = engine.amplitude() / 32767f
                    _ui.update { it.copy(level = maxOf(a, it.level * 0.82f), ndWarning = engine.ndWarning.value) }
                    if (tick++ % 100 == 0) heat.minutesLeft()?.let { m -> _ui.update { it.copy(heatMinutes = m) } }
                    kotlinx.coroutines.delay(50)
                }
            }
        } catch (e: Exception) {
            clip?.let { c -> withContext(Dispatchers.IO) { ClipStore.finish(getApplication(), c, keep = false) } }
            clip = null
            _ui.update { it.copy(message = "Couldn't record: ${e.message ?: e.javaClass.simpleName}") }
        } finally {
            _ui.update { it.copy(busy = false) }
        }
    }

    private suspend fun stopRecording() {
        val c = clip ?: return
        clip = null
        meterJob?.cancel()
        val ok = camLock.withLock { engine.stopRecording() }
        val gyroSaved = if (_ui.value.mode.videoSpec.gyro) withContext(Dispatchers.IO) { gyro.stop(c.name) } else false
        withContext(Dispatchers.IO) { ClipStore.finish(getApplication(), c, keep = ok) }
        val thumb = if (ok) withContext(Dispatchers.IO) { ClipStore.thumbnail(getApplication(), c.uri) } else null
        _ui.update {
            it.copy(
                recording = false, level = 0f, heatMinutes = null,
                thumb = thumb ?: it.thumb, lastUri = if (ok) c.uri else it.lastUri,
                message = when {
                    !ok -> "Clip too short, not saved"
                    gyroSaved -> "Saved ${c.name} · gyro data in Download/Onyx"
                    else -> "Saved ${c.name}"
                },
            )
        }
    }

    // ---- rack focus: set two focus points, then glide between them ----

    private fun currentFocus() = _ui.value.controls.focusDiopters ?: readout.value.focusDiopters ?: 0f

    fun setRackA() = _ui.update { it.copy(rackA = currentFocus()) }
    fun setRackB() = _ui.update { it.copy(rackB = currentFocus()) }

    /** Pulls focus from A to B (or back) over [seconds], easing in and out like a follow-focus. */
    fun pullFocus(seconds: Float = 2f) {
        val st = _ui.value
        val a = st.rackA ?: return
        val b = st.rackB ?: return
        if (st.pulling) return
        val here = currentFocus()
        // Go to whichever point we're further from.
        val (from, to) = if (kotlin.math.abs(here - a) <= kotlin.math.abs(here - b)) a to b else b to a
        _ui.update { it.copy(pulling = true, focus = null) }
        viewModelScope.launch {
            val start = System.nanoTime()
            val dur = (seconds * 1e9).toLong()
            while (true) {
                val t = ((System.nanoTime() - start).toFloat() / dur).coerceIn(0f, 1f)
                val e = androidx.compose.animation.core.FastOutSlowInEasing.transform(t)
                _ui.update { it.copy(controls = it.controls.copy(focusDiopters = from + (to - from) * e)) }
                sync()
                if (t >= 1f) break
                kotlinx.coroutines.delay(33)
            }
            _ui.update { it.copy(pulling = false) }
        }
    }

    fun show(screen: Screen) {
        _ui.update { it.copy(screen = screen) }
        sync()
    }

    fun toast(text: String) = _ui.update { it.copy(message = text) }
    fun dismissMessage() = _ui.update { it.copy(message = null) }
}
