package app.onyx.camera.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.onyx.camera.camera.Saver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

enum class Tool(val label: String) {
    PRESETS("Presets"), LIGHT("Light"), COLOR("Color"), DETAIL("Detail"), OPTICS("Optics"), CURVES("Curves"),
    HSL("HSL"), GRADING("Grading"), EFFECTS("Effects"), CROP("Crop"),
}

data class EditorState(
    val uri: Uri? = null,
    val preview: Bitmap? = null,
    val params: EditParams = EditParams(),
    val tool: Tool = Tool.LIGHT,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val loading: Boolean = false,
    val exporting: Boolean = false,
    val message: String? = null,
    val userPresets: List<Preset> = emptyList(),
    val luts: List<String> = emptyList(),
    val cube: GpuCube? = null,
    val supported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
    // ---- professional view tools ----
    /** RGB + luminance histogram of the edited result (64 bins each, 0..1 heights). */
    val histogram: Histogram? = null,
    val showHistogram: Boolean = true,
    /** Blown highlights red, crushed shadows blue. */
    val clipWarn: Boolean = false,
    /** Split before/after with a draggable divider. */
    val split: Boolean = false,
    /** White-balance eyedropper armed: the next tap on the photo picks a neutral. */
    val picking: Boolean = false,
    /** Settings copied from a photo, ready to paste onto another. */
    val copied: EditParams? = null,
    val exportOptions: ExportOptions = ExportOptions(),
    val showExport: Boolean = false,
)

class Histogram(val r: FloatArray, val g: FloatArray, val b: FloatArray, val l: FloatArray, val clipHigh: Float, val clipLow: Float)

enum class ExportFormat(val label: String, val ext: String, val mime: String) {
    JPEG("JPEG", "jpg", "image/jpeg"), PNG("PNG", "png", "image/png"), WEBP("WebP lossless", "webp", "image/webp"),
}

/** Export: format, JPEG quality, and long-edge size (0 = full resolution). */
data class ExportOptions(val format: ExportFormat = ExportFormat.JPEG, val quality: Int = 95, val maxEdge: Int = 0)

class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val saver = Saver(app)
    private val lutDir = Library.lutDir(app)
    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()

    private val history = ArrayList<EditParams>()
    private var cursor = -1
    private var persistJob: Job? = null
    private var cubeJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val presets = loadPresets()
            val luts = listLuts()
            _state.update { it.copy(userPresets = presets, luts = luts) }
        }
    }

    // ---------- photo ----------

    fun open(uri: Uri) {
        if (_state.value.uri == uri && _state.value.preview != null) return
        _state.update { it.copy(uri = uri, preview = null, loading = true, message = null) }
        viewModelScope.launch {
            val recipe = withContext(Dispatchers.IO) { loadRecipe(uri) } ?: EditParams()
            history.clear(); history += recipe; cursor = 0
            val bmp = withContext(Dispatchers.IO) { runCatching { decode(uri, 2048) }.getOrNull() }
            _state.update {
                it.copy(
                    preview = bmp, params = recipe, loading = false, canUndo = false, canRedo = false,
                    message = if (bmp == null) "Couldn't open this photo" else null,
                )
            }
            ensureCube(recipe)
            histSource = null
            refreshHistogram()
        }
    }

    fun setTool(t: Tool) = _state.update { it.copy(tool = t) }

    // ---------- edits & history ----------

    /** Live change while a control is moving; not an undo step yet. */
    fun preview(p: EditParams) {
        _state.update { it.copy(params = p) }
        refreshHistogram()
        ensureCube(p)
    }

    /** A finished change: becomes an undo step and is saved. */
    fun commit(p: EditParams = _state.value.params) {
        if (cursor >= 0 && history[cursor] == p) { _state.update { it.copy(params = p) }; return }
        while (history.size > cursor + 1) history.removeAt(history.size - 1)
        history += p
        if (history.size > 100) history.removeAt(0)
        cursor = history.size - 1
        publish()
    }

    fun undo() { if (cursor > 0) { cursor--; publish() } }
    fun redo() { if (cursor < history.size - 1) { cursor++; publish() } }
    fun resetAll() = commit(EditParams())

    /** Presets change the look and keep your crop. */
    fun applyPreset(p: Preset) = commit(p.params.look.copy(crop = _state.value.params.crop))

    private fun publish() {
        val p = history[cursor]
        _state.update { it.copy(params = p, canUndo = cursor > 0, canRedo = cursor < history.size - 1) }
        refreshHistogram()
        persist(p)
        ensureCube(p)
    }

    private fun persist(p: EditParams) {
        val uri = _state.value.uri ?: return
        persistJob?.cancel()
        persistJob = viewModelScope.launch(Dispatchers.IO) {
            delay(400)
            Library.writeRecipe(getApplication(), uri, p)
        }
    }

    // ---------- your presets ----------

    fun savePreset(name: String) {
        val clean = name.trim().take(40)
        if (clean.isEmpty()) return
        val look = _state.value.params.look
        val list = _state.value.userPresets.filter { it.name != clean } + Preset(clean, look)
        _state.update { it.copy(userPresets = list, message = "Saved preset \"$clean\"") }
        viewModelScope.launch(Dispatchers.IO) { writePresets(list) }
    }

    fun deletePreset(name: String) {
        val list = _state.value.userPresets.filter { it.name != name }
        _state.update { it.copy(userPresets = list) }
        viewModelScope.launch(Dispatchers.IO) { writePresets(list) }
    }

    private fun loadPresets() = Library.readPresets(getApplication())

    private fun writePresets(list: List<Preset>) = Library.writePresets(getApplication(), list)

    // ---------- LUTs ----------

    fun importLut(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = getApplication<Application>().contentResolver
                    val display = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: "LUT"
                    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Couldn't read the file")
                    require(bytes.size < 12_000_000) { "File is too large for a LUT" }
                    val text = bytes.toString(Charsets.UTF_8)
                    val name = display.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _.-]"), "").trim().take(40).ifEmpty { "LUT" }
                    val lut = CubeLut.parse(name, text)
                    File(lutDir, "$name.cube").writeText(text)
                    lut
                }
            }
            result.fold(
                onSuccess = { lut ->
                    _state.update { it.copy(luts = listLuts(), cube = GpuCube.from(lut), message = "Imported ${lut.name}") }
                    commit(_state.value.params.copy(lut = lut.name, lutAmount = 1f))
                },
                onFailure = { e -> _state.update { it.copy(message = "Couldn't import: ${e.message ?: e.javaClass.simpleName}") } },
            )
        }
    }

    fun deleteLut(name: String) {
        File(lutDir, "$name.cube").delete()
        _state.update { it.copy(luts = listLuts(), cube = if (it.cube?.name == name) null else it.cube) }
        if (_state.value.params.lut == name) commit(_state.value.params.copy(lut = null))
    }

    private fun listLuts() = Library.listLuts(getApplication())

    /** Loads the LUT an edit uses, once, in the background. */
    private fun ensureCube(p: EditParams) {
        val name = p.lut ?: return
        if (_state.value.cube?.name == name || cubeJob?.isActive == true) return
        cubeJob = viewModelScope.launch {
            val cube = withContext(Dispatchers.IO) { loadCube(name) }
            if (cube != null) _state.update { it.copy(cube = cube) }
            else _state.update { it.copy(message = "LUT \"$name\" is missing") }
        }
    }

    private fun loadCube(name: String): GpuCube? = Library.loadCube(getApplication(), name)

    // ---------- export ----------

    fun export() {
        val s = _state.value
        val uri = s.uri ?: return
        if (s.exporting || !s.supported) return
        _state.update { it.copy(exporting = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    val full = decode(uri, Int.MAX_VALUE)
                    val shaped = Geometry.apply(full, s.params.crop)
                    if (shaped !== full) full.recycle()
                    val cube = s.params.lut?.let { name -> s.cube?.takeIf { it.name == name } ?: loadCube(name) }
                    val out = Renderer.renderFull(shaped, s.params, cube)
                    shaped.recycle()
                    // Size and format from the export options.
                    val o = s.exportOptions
                    val sized = if (o.maxEdge > 0 && maxOf(out.width, out.height) > o.maxEdge) {
                        val k = o.maxEdge.toFloat() / maxOf(out.width, out.height)
                        Bitmap.createScaledBitmap(out, (out.width * k).toInt(), (out.height * k).toInt(), true).also { out.recycle() }
                    } else out
                    saver.saveEdited(sized, o.format.ext, o.format.mime, o.format.compress, o.quality).also { sized.recycle() }
                }
            }
            _state.update {
                it.copy(
                    exporting = false,
                    message = result.fold({ "Saved a copy to DCIM/Onyx" }, { e -> "Export failed: ${e.message ?: e.javaClass.simpleName}" }),
                )
            }
        }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    // ---------- professional view tools ----------

    fun toggleHistogram() = _state.update { it.copy(showHistogram = !it.showHistogram) }
    fun toggleClipWarn() = _state.update { it.copy(clipWarn = !it.clipWarn) }
    fun toggleSplit() = _state.update { it.copy(split = !it.split) }
    fun armPicker(on: Boolean = !_state.value.picking) = _state.update { it.copy(picking = on) }
    fun showExport(on: Boolean) = _state.update { it.copy(showExport = on) }
    fun setExportOptions(o: ExportOptions) = _state.update { it.copy(exportOptions = o) }

    /** Copies the look (not the crop) to paste onto other photos. */
    fun copySettings() = _state.update { it.copy(copied = it.params.look, message = "Settings copied") }

    /** Pastes the copied look, keeping this photo's crop. */
    fun pasteSettings() {
        val c = _state.value.copied ?: return
        commit(c.copy(crop = _state.value.params.crop))
        _state.update { it.copy(message = "Settings pasted") }
    }

    /**
     * Eyedropper: sets temperature and tint so the tapped spot (x, y in 0..1 of the shaped photo)
     * comes out neutral grey. Averages a small patch to ignore noise.
     */
    fun pickNeutral(x: Float, y: Float) {
        val s = _state.value
        val prev = s.preview ?: return
        viewModelScope.launch {
            val wb = withContext(Dispatchers.Default) {
                val shaped = Geometry.apply(prev, s.params.crop)
                neutralFrom(shaped, x, y).also { if (shaped !== prev) shaped.recycle() }
            }
            _state.update { it.copy(picking = false) }
            if (wb == null) { _state.update { it.copy(message = "Pick a lighter spot") }; return@launch }
            commit(_state.value.params.copy(temp = wb.first, tint = wb.second))
        }
    }

    private var histJob: Job? = null
    private var histSource: Bitmap? = null

    /** Re-measures the histogram shortly after edits settle, from a small render of the result. */
    private fun refreshHistogram() {
        val s = _state.value
        val prev = s.preview ?: return
        if (!s.supported) return
        histJob?.cancel()
        histJob = viewModelScope.launch {
            delay(140)
            val h = withContext(Dispatchers.Default) {
                runCatching {
                    val small = histSource?.takeIf { it.width <= 360 } ?: run {
                        val k = 320f / maxOf(prev.width, prev.height)
                        Bitmap.createScaledBitmap(prev, (prev.width * k).toInt().coerceAtLeast(1), (prev.height * k).toInt().coerceAtLeast(1), true)
                    }.also { histSource = it }
                    val shaped = Geometry.apply(small, s.params.crop)
                    val cube = s.params.lut?.let { n -> s.cube?.takeIf { it.name == n } }
                    val out = if (s.params.isShaderIdentity) shaped else Renderer.renderFull(shaped, s.params, cube)
                    histogramOf(out)
                }.getOrNull()
            }
            if (h != null) _state.update { it.copy(histogram = h) }
        }
    }

    // ---------- files ----------

    private fun decode(uri: Uri, maxEdge: Int): Bitmap {
        val source = ImageDecoder.createSource(getApplication<Application>().contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val edge = maxOf(w, h)
            if (edge > maxEdge) {
                val k = maxEdge.toFloat() / edge
                d.setTargetSize((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1))
            }
        }
    }

    private fun loadRecipe(uri: Uri): EditParams? = Library.readRecipe(getApplication(), uri)
}
