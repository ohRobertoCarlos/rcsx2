package app.embersx.data

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * Nome do jogo pelo serial, a partir do GameDB do PCSX2 (GameIndex.yaml, que já vai no APK em
 * "pcsx2-resources/"). Usado só quando o nome do arquivo é o próprio serial (ex.: SLPM_663.74.iso):
 * um nome que o usuário deu ao arquivo ("Bomba Patch...") tem prioridade.
 */
class GameNames(private val context: Context, cacheDir: File) {
    private val cacheFile = File(cacheDir, "game-names.json")

    /** serial → nome; "" = não está no GameDB. Lê o GameDB só para seriais ainda não vistos. */
    @Synchronized
    fun lookup(serials: Set<String>): Map<String, String> {
        val stamp = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        val cache = runCatching { JSONObject(cacheFile.readText()) }.getOrNull()
            ?.takeIf { it.optString(STAMP) == stamp } ?: JSONObject().put(STAMP, stamp)
        val missing = serials.filter { it.isNotEmpty() && !cache.has(it) }.toSet()
        if (missing.isNotEmpty()) {
            val found = runCatching {
                context.assets.open(ASSET).bufferedReader().useLines { parseGameIndex(it, missing) }
            }.onFailure { Log.w("PS2Core", "GameDB indisponível para nomes: ${it.message}") }.getOrNull()
            if (found != null) {
                missing.forEach { cache.put(it, found[it] ?: "") }
                runCatching { cacheFile.writeText(cache.toString()) }
            }
        }
        return serials.associateWith { cache.optString(it) }.filterValues { it.isNotEmpty() }
    }

    companion object {
        private const val ASSET = "pcsx2-resources/GameIndex.yaml"
        private const val STAMP = "_stamp"
        private val KEY = Regex("^([A-Z]{4}-\\d{5}):\\s*$")
        private val NAME = Regex("^\\s+(name|name-en):\\s*\"?(.*?)\"?\\s*$")

        /** Lê só as entradas pedidas; prefere `name-en` (os japoneses têm `name` em kana/kanji). */
        fun parseGameIndex(lines: Sequence<String>, wanted: Set<String>): Map<String, String> {
            val out = HashMap<String, String>()
            var current: String? = null
            var name: String? = null
            var nameEn: String? = null
            fun flush() {
                val c = current ?: return
                (nameEn ?: name)?.takeIf { it.isNotBlank() }?.let { out[c] = it }
            }
            for (line in lines) {
                if (line.isEmpty() || line[0] == '#') continue
                if (!line[0].isWhitespace()) {
                    flush()
                    current = KEY.find(line)?.groupValues?.get(1)?.takeIf { it in wanted }
                    name = null; nameEn = null
                    if (current == null && out.size == wanted.size) break
                    continue
                }
                if (current == null) continue
                val m = NAME.find(line) ?: continue
                if (m.groupValues[1] == "name-en") nameEn = m.groupValues[2] else name = m.groupValues[2]
            }
            flush()
            return out
        }

        private fun norm(s: String) = s.uppercase().filter { it.isLetterOrDigit() }

        /** O título veio de um arquivo chamado pelo serial (SLPM_663.74, SLUS-21358...)? */
        fun titleIsSerial(title: String, serial: String): Boolean {
            val t = norm(title)
            return t == norm(serial) || Regex("^[A-Z]{4}\\d{5}$").matches(t)
        }
    }
}
