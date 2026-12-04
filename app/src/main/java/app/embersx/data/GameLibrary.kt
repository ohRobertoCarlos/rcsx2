package app.embersx.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import app.embersx.NativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class GameEntry(
    val uri: String,
    val fileName: String,
    val title: String,
    val serial: String,
    val format: String,
    val videoMode: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val error: String,
) {
    val playable get() = error.isEmpty() && serial.isNotEmpty()

    fun toJson() = JSONObject().apply {
        put("uri", uri); put("fileName", fileName); put("title", title); put("serial", serial)
        put("format", format); put("videoMode", videoMode); put("size", sizeBytes)
        put("modified", lastModified); put("error", error)
    }

    companion object {
        fun fromJson(o: JSONObject) = GameEntry(
            o.getString("uri"), o.optString("fileName"), o.optString("title"), o.optString("serial"),
            o.optString("format"), o.optString("videoMode"), o.optLong("size"), o.optLong("modified"),
            o.optString("error"),
        )
    }
}

/** Biblioteca: pastas escolhidas via Storage Access Framework, sem permissão ampla de armazenamento. */
class GameLibrary(private val context: Context, paths: AppPaths, private val prefs: AppPrefs) {
    private val cacheFile = File(paths.cache, "library.json")
    private val _games = MutableStateFlow(loadCache())
    val games: StateFlow<List<GameEntry>> = _games.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    val folders: Set<String> get() = prefs.libraryFolders

    fun addFolder(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        prefs.libraryFolders = prefs.libraryFolders + uri.toString()
    }

    fun removeFolder(uri: String) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        prefs.libraryFolders = prefs.libraryFolders - uri
    }

    suspend fun rescan() = withContext(Dispatchers.IO) {
        _scanning.value = true
        try {
            val previous = _games.value.associateBy { it.uri }
            val found = mutableListOf<GameEntry>()
            for (folder in prefs.libraryFolders) {
                val root = DocumentFile.fromTreeUri(context, Uri.parse(folder)) ?: continue
                walk(root, depth = 0) { file ->
                    val uri = file.uri.toString()
                    val size = file.length()
                    val modified = file.lastModified()
                    val cached = previous[uri]
                    found += if (cached != null && cached.sizeBytes == size && cached.lastModified == modified) cached
                    else probe(file, size, modified)
                }
            }
            val sorted = found.distinctBy { it.uri }.sortedBy { it.title.lowercase() }
            _games.value = sorted
            saveCache(sorted)
        } finally {
            _scanning.value = false
        }
    }

    private fun walk(dir: DocumentFile, depth: Int, onGame: (DocumentFile) -> Unit) {
        if (depth > 4) return
        for (f in dir.listFiles()) {
            if (f.isDirectory) walk(f, depth + 1, onGame)
            else if ((f.name ?: "").substringAfterLast('.', "").lowercase() in EXTENSIONS) onGame(f)
        }
    }

    private fun probe(file: DocumentFile, size: Long, modified: Long): GameEntry {
        val name = file.name ?: "?"
        val json = runCatching {
            val fd = context.contentResolver.openFileDescriptor(file.uri, "r")?.detachFd()
                ?: return@runCatching JSONObject().put("error", "Sem acesso ao arquivo.")
            JSONObject(NativeBridge.probeDisc(fd, name))
        }.getOrElse { JSONObject().put("error", it.message ?: "Erro ao ler o disco.") }
        return GameEntry(
            uri = file.uri.toString(),
            fileName = name,
            title = cleanTitle(name),
            serial = json.optString("serial"),
            format = json.optString("format", name.substringAfterLast('.').uppercase()),
            videoMode = json.optString("videoMode"),
            sizeBytes = size,
            lastModified = modified,
            error = json.optString("error"),
        )
    }

    private fun loadCache(): List<GameEntry> = runCatching {
        val arr = JSONArray(cacheFile.readText())
        List(arr.length()) { GameEntry.fromJson(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun saveCache(list: List<GameEntry>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        cacheFile.writeText(arr.toString())
    }

    companion object {
        val EXTENSIONS = setOf("iso", "bin", "cso", "chd")

        fun cleanTitle(fileName: String): String =
            fileName.substringBeforeLast('.').replace('_', ' ').replace(Regex("\\s+"), " ").trim()
    }
}
