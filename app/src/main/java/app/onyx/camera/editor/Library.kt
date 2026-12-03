package app.onyx.camera.editor

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Files shared by the camera and the editor: saved edit recipes (one per photo),
 * your presets, and imported LUTs.
 */
object Library {

    private fun editsDir(c: Context) = File(c.filesDir, "edits").apply { mkdirs() }
    fun lutDir(c: Context) = File(c.filesDir, "luts").apply { mkdirs() }
    private fun presetsFile(c: Context) = File(c.filesDir, "presets.json")

    // ---- edit recipes ----

    fun recipeFile(c: Context, uri: Uri): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(uri.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(editsDir(c), "$hash.json")
    }

    fun readRecipe(c: Context, uri: Uri): EditParams? = runCatching {
        val f = recipeFile(c, uri)
        if (f.exists()) EditParams.fromJson(JSONObject(f.readText())) else null
    }.getOrNull()

    fun writeRecipe(c: Context, uri: Uri, p: EditParams) {
        runCatching { recipeFile(c, uri).writeText(p.toJson().toString()) }
    }

    // ---- presets ----

    fun readPresets(c: Context): List<Preset> = runCatching {
        val f = presetsFile(c)
        if (!f.exists()) return emptyList()
        val a = JSONArray(f.readText())
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            Preset(o.getString("name"), EditParams.fromJson(o.getJSONObject("params")))
        }
    }.getOrDefault(emptyList())

    fun writePresets(c: Context, list: List<Preset>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("name", it.name).put("params", it.params.toJson())) }
        runCatching { presetsFile(c).writeText(a.toString()) }
    }

    // ---- LUTs ----

    fun listLuts(c: Context) = lutDir(c).listFiles { f -> f.extension.equals("cube", true) }
        ?.map { it.nameWithoutExtension }?.sorted().orEmpty()

    fun loadCube(c: Context, name: String): GpuCube? = runCatching {
        GpuCube.from(CubeLut.parse(name, File(lutDir(c), "$name.cube").readText()))
    }.getOrNull()
}
