package app.embersx.data

import android.content.Context
import android.net.Uri
import app.embersx.NativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

data class McSaveInfo(val directory: String, val title: String, val sizeBytes: Long, val modified: String)

data class MemoryCardInfo(
    val name: String,
    val file: File,
    val sizeMb: Int,
    val formatted: Boolean,
    val freeBytes: Long,
    val saves: List<McSaveInfo>,
    val error: String,
)

/**
 * Memory cards virtuais (.ps2): é aqui que o progresso fica salvo "como num PS2" — o jogo
 * grava pelo próprio menu dele. Slot 1 e 2 apontam para arquivos em memcards/.
 */
class MemoryCardManager(private val context: Context, private val paths: AppPaths, private val prefs: AppPrefs) {

    fun fileFor(name: String) = File(paths.memcards, name)

    var slot1: String
        get() = prefs.memcardSlot1
        set(v) { prefs.memcardSlot1 = v }
    var slot2: String
        get() = prefs.memcardSlot2
        set(v) { prefs.memcardSlot2 = v }

    /** Caminhos dos cartões para uma sessão de jogo. Com "cartão por jogo", o slot 1 é exclusivo do jogo. */
    fun pathsForGame(serial: String, settings: EmuSettings): Pair<String, String> {
        val first = if (settings.perGameMemoryCard && serial.isNotEmpty()) "${AppPaths.sanitize(serial)}.ps2" else slot1
        return fileFor(first).path to fileFor(slot2).path
    }

    suspend fun list(): List<MemoryCardInfo> = withContext(Dispatchers.IO) {
        paths.memcards.listFiles { f -> f.isFile && f.name.endsWith(".ps2", ignoreCase = true) }
            .orEmpty()
            .sortedBy { it.name.lowercase() }
            .map { describe(it) }
    }

    private fun describe(f: File): MemoryCardInfo {
        val o = runCatching { JSONObject(NativeBridge.listMemoryCard(f.path)) }.getOrElse { JSONObject() }
        val arr = o.optJSONArray("saves")
        val saves = List(arr?.length() ?: 0) { i ->
            val s = arr!!.getJSONObject(i)
            McSaveInfo(s.optString("dir"), s.optString("title"), s.optLong("size"), s.optString("modified"))
        }
        return MemoryCardInfo(
            f.name, f, o.optInt("sizeMb", 8), o.optBoolean("formatted"), o.optLong("freeBytes"),
            saves, o.optString("error"),
        )
    }

    /** Cria um cartão em branco; o BIOS/jogo oferece formatá-lo no primeiro uso, como no console. */
    suspend fun create(rawName: String, sizeMb: Int = 8): String? = withContext(Dispatchers.IO) {
        val name = normalizeName(rawName)
        val f = fileFor(name)
        if (f.exists()) return@withContext "Já existe um cartão chamado $name."
        NativeBridge.createMemoryCard(f.path, sizeMb)
    }

    /** Apaga todo o conteúdo (equivale a um cartão novo). */
    suspend fun wipe(name: String): String? = withContext(Dispatchers.IO) {
        val f = fileFor(name)
        val size = (f.length() / (1024L * 1024L * 528L / 512L)).toInt().coerceIn(8, 64)
        f.delete()
        NativeBridge.createMemoryCard(f.path, size)
    }

    suspend fun delete(name: String) = withContext(Dispatchers.IO) { fileFor(name).delete() }

    suspend fun import(uri: Uri, rawName: String): String? = withContext(Dispatchers.IO) {
        val size = context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
        if (!NativeBridge.isValidMemoryCardSize(size)) {
            return@withContext "Arquivo não é um memory card .ps2 (8/16/32/64 MB com ECC)."
        }
        val target = fileFor(normalizeName(rawName))
        val tmp = File(target.path + ".tmp")
        context.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            ?: return@withContext "Não foi possível ler o arquivo."
        if (!tmp.renameTo(target)) return@withContext "Falha ao salvar o cartão."
        null
    }

    suspend fun export(name: String, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri, "w")?.use { out ->
                fileFor(name).inputStream().use { it.copyTo(out) }
            } ?: error("Destino inválido")
            null
        }.getOrElse { "Falha ao exportar: ${it.message}" }
    }

    companion object {
        fun normalizeName(raw: String): String {
            val base = AppPaths.sanitize(raw.trim().removeSuffix(".ps2").ifEmpty { "Cartao" })
            return "$base.ps2"
        }
    }
}
