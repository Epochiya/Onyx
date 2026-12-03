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
    PRESETS("Presets"), LIGHT("Light"), COLOR("Color"), DETAIL("Detail"), CURVES("Curves"),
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
)

class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val saver = Saver(app)
    private val editsDir = File(app.filesDir, "edits").apply { mkdirs() }
    private val lutDir = File(app.filesDir, "luts").apply { mkdirs() }
    private val presetsFile = File(app.filesDir, "presets.json")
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
        }
    }

    fun setTool(t: Tool) = _state.update { it.copy(tool = t) }

    // ---------- edits & history ----------

    /** Live change while a control is moving; not an undo step yet. */
    fun preview(p: EditParams) {
        _state.update { it.copy(params = p) }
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
        persist(p)
        ensureCube(p)
    }

    private fun persist(p: EditParams) {
        val uri = _state.value.uri ?: return
        persistJob?.cancel()
        persistJob = viewModelScope.launch(Dispatchers.IO) {
            delay(400)
            runCatching { recipeFile(uri).writeText(p.toJson().toString()) }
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

    private fun loadPresets(): List<Preset> = runCatching {
        if (!presetsFile.exists()) return emptyList()
        val a = JSONArray(presetsFile.readText())
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            Preset(o.getString("name"), EditParams.fromJson(o.getJSONObject("params")))
        }
    }.getOrDefault(emptyList())

    private fun writePresets(list: List<Preset>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("name", it.name).put("params", it.params.toJson())) }
        runCatching { presetsFile.writeText(a.toString()) }
    }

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

    private fun listLuts() = lutDir.listFiles { f -> f.extension.equals("cube", true) }
        ?.map { it.nameWithoutExtension }?.sorted().orEmpty()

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

    private fun loadCube(name: String): GpuCube? = runCatching {
        GpuCube.from(CubeLut.parse(name, File(lutDir, "$name.cube").readText()))
    }.getOrNull()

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
                    saver.saveEdited(out).also { out.recycle() }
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

    private fun recipeFile(uri: Uri): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(uri.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(editsDir, "$hash.json")
    }

    private fun loadRecipe(uri: Uri): EditParams? = runCatching {
        val f = recipeFile(uri)
        if (f.exists()) EditParams.fromJson(JSONObject(f.readText())) else null
    }.getOrNull()
}
