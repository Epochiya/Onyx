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
        _ui.update { it.copy(lenses = lenses, backIndex = idx, front = front, mode = mode) }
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

    init {
        viewModelScope.launch {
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
    fun onPause() { resumed = false; sync() }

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
                val key = "${lens.key}|${lens.cameraId}|$format"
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
                        engine.start(lens, tex, format, proc, ctl, manual, night)
                        startedKey = key
                        _ui.update { it.copy(ranges = engine.ranges(), rawActive = engine.rawActive) }
                    } else {
                        engine.update(proc, ctl, manual, night)
                    }
                } catch (e: Exception) {
                    startedKey = null
                    _ui.update { it.copy(message = "Camera: ${e.message ?: e.javaClass.simpleName}") }
                }
            }
        }
    }

    fun selectLens(i: Int) {
        val st = _ui.value
        if (!st.front && i == st.backIndex) return
        _ui.update { it.copy(backIndex = i, front = false, focus = null, controls = it.controls.copy(focusDiopters = null)) }
        rememberLens()
        sync()
    }

    fun flip() {
        if (!_ui.value.hasFront) return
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
        if (m.id == _ui.value.mode.id) return
        _ui.update { st ->
            // A mode can open on its own lens.
            val idx = m.lens?.let { k -> st.backLenses.indexOfFirst { it.key == k } }?.takeIf { it >= 0 }
            st.copy(
                mode = m,
                sheetOpen = false,
                editingStrip = false,
                backIndex = idx ?: st.backIndex,
                front = if (idx != null) false else st.front,
            )
        }
        loadLookCube(m)
        viewModelScope.launch { repo.update { it.copy(lastMode = m.id) } }
        sync()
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

    fun show(screen: Screen) {
        _ui.update { it.copy(screen = screen) }
        sync()
    }

    fun toast(text: String) = _ui.update { it.copy(message = text) }
    fun dismissMessage() = _ui.update { it.copy(message = null) }
}
