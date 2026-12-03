package app.onyx.camera.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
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
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

enum class Tool(val label: String) {
    PRESETS("Presets"), LIGHT("Light"), COLOR("Color"), CURVES("Curves"),
    HSL("HSL"), GRADING("Grading"), EFFECTS("Effects"),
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
    val supported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
)

class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val saver = Saver(app)
    private val dir = File(app.filesDir, "edits").apply { mkdirs() }
    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()

    private val history = ArrayList<EditParams>()
    private var cursor = -1
    private var persistJob: Job? = null

    fun open(uri: Uri) {
        if (_state.value.uri == uri && _state.value.preview != null) return
        _state.update { EditorState(uri = uri, loading = true, tool = it.tool) }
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
        }
    }

    fun setTool(t: Tool) = _state.update { it.copy(tool = t) }

    /** Live change while a control is moving; not an undo step yet. */
    fun preview(p: EditParams) = _state.update { it.copy(params = p) }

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
    fun applyPreset(p: Preset) = commit(p.params)

    private fun publish() {
        val p = history[cursor]
        _state.update { it.copy(params = p, canUndo = cursor > 0, canRedo = cursor < history.size - 1) }
        persist(p)
    }

    private fun persist(p: EditParams) {
        val uri = _state.value.uri ?: return
        persistJob?.cancel()
        persistJob = viewModelScope.launch(Dispatchers.IO) {
            delay(400)
            runCatching { recipeFile(uri).writeText(p.toJson().toString()) }
        }
    }

    fun export() {
        val s = _state.value
        val uri = s.uri ?: return
        if (s.exporting || !s.supported) return
        _state.update { it.copy(exporting = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    val full = decode(uri, Int.MAX_VALUE)
                    val out = Renderer.renderFull(full, s.params)
                    full.recycle()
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
        return File(dir, "$hash.json")
    }

    private fun loadRecipe(uri: Uri): EditParams? = runCatching {
        val f = recipeFile(uri)
        if (f.exists()) EditParams.fromJson(JSONObject(f.readText())) else null
    }.getOrNull()
}
