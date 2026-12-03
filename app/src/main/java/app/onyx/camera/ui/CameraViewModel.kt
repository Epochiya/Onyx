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
import app.onyx.camera.camera.Saver
import app.onyx.camera.data.AppSettings
import app.onyx.camera.data.CaptureMode
import app.onyx.camera.data.Processing
import app.onyx.camera.data.SettingsRepository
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

enum class Screen { CAMERA, SETTINGS, EDITOR }

data class UiState(
    val lenses: List<Lens> = emptyList(),
    val backIndex: Int = 0,
    val front: Boolean = false,
    val mode: CaptureMode = CaptureMode.PHOTO,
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
) {
    val backLenses get() = lenses.filter { !it.front }
    val lens: Lens? get() = if (front) lenses.firstOrNull { it.front } else backLenses.getOrNull(backIndex)
    val hasFront get() = lenses.any { it.front }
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

    init {
        viewModelScope.launch {
            val s = settings.filterNotNull().first()
            val lenses = withContext(Dispatchers.Default) { engine.lenses }
            val back = lenses.filter { !it.front }
            val last = if (s.resume) s.lastLens else null
            val front = last == "front" && lenses.any { it.front }
            val idx = back.indexOfFirst { it.key == last }.takeIf { it >= 0 }
                ?: back.indexOfFirst { kotlin.math.abs(it.multiplier - 1f) < 0.1f }.coerceAtLeast(0)
            val mode = if (s.resume) s.lastMode else CaptureMode.PHOTO
            _ui.update {
                it.copy(lenses = lenses, backIndex = idx, front = front, mode = mode, sheetOpen = mode == CaptureMode.PRO)
            }
            initialised = true
            sync()
            val latest = withContext(Dispatchers.IO) { saver.latest() }
            if (latest != null && _ui.value.lastUri == null) _ui.update { it.copy(lastUri = latest.first, thumb = latest.second) }
        }
        viewModelScope.launch {
            settings.filterNotNull().collect { if (initialised) sync() }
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
                // The camera rests while the editor is open.
                if (!resumed || tex == null || state.screen == Screen.EDITOR) {
                    if (startedKey != null) { engine.stop(); startedKey = null }
                    return@withLock
                }
                val key = "${lens.key}|${lens.cameraId}|${s.format}"
                val proc = s.processingFor(lens.key)
                val manual = state.mode == CaptureMode.PRO
                try {
                    if (key != startedKey) {
                        engine.start(lens, tex, s.format, proc, state.controls, manual)
                        startedKey = key
                        _ui.update { it.copy(ranges = engine.ranges(), rawActive = engine.rawActive) }
                    } else {
                        engine.update(proc, state.controls, manual)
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

    fun setMode(i: Int) {
        val m = CaptureMode.entries[i]
        if (m == _ui.value.mode) return
        _ui.update { it.copy(mode = m, sheetOpen = m == CaptureMode.PRO) }
        viewModelScope.launch { repo.update { it.copy(lastMode = m) } }
        sync()
    }

    fun toggleSheet() = _ui.update { it.copy(sheetOpen = !it.sheetOpen) }

    fun openControl(kind: ControlKind) {
        _ui.update {
            // Manual dials only bite in PRO, so picking one switches to it (EV works anywhere).
            val mode = if (kind != ControlKind.EV) CaptureMode.PRO else it.mode
            it.copy(active = kind, sheetOpen = true, mode = mode)
        }
        if (kind != ControlKind.EV) viewModelScope.launch { repo.update { it.copy(lastMode = CaptureMode.PRO) } }
        sync()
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

    fun cycleNoise() { _ui.value.lens?.let { l -> updateProcessing(l.key) { it.copy(noise = it.noise.next()) } } }
    fun cycleSharpen() { _ui.value.lens?.let { l -> updateProcessing(l.key) { it.copy(sharpen = it.sharpen.next()) } } }

    fun updateSettings(f: (AppSettings) -> AppSettings) {
        viewModelScope.launch { repo.update(f) }
    }

    fun shutter() {
        if (_ui.value.busy || startedKey == null) return
        _ui.update { it.copy(busy = true, captureCount = it.captureCount + 1) }
        viewModelScope.launch {
            try {
                val bundle = camLock.withLock { engine.capture(deviceOrientation) }
                val shot = try {
                    withContext(Dispatchers.IO) { saver.save(bundle) }
                } finally {
                    bundle.close()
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
