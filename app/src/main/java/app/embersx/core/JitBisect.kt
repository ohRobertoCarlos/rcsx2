package app.embersx.core

import android.content.Context
import android.net.Uri
import android.util.Log
import app.embersx.EmberApp
import java.io.File

/**
 * Bisseção do JIT do EE no aparelho (M1): dá boot no primeiro jogo da biblioteca várias vezes, cada
 * vez com um conjunto de grupos de instruções forçados ao interpretador, e mede se o BIOS chega a
 * carregar o ELF do jogo (CRC != 0) em até [TIMEOUT_MS]. O grupo cuja interpretação conserta o boot
 * aponta o emissor com defeito. Logcat: "JIT bisect".
 */
object JitBisect {
    private const val TAG = "PS2Core"
    private const val TIMEOUT_MS = 12_000L
    private val GROUPS = listOf("arith", "shift", "move", "multdiv", "branch", "cop0", "loadstore", "mmi", "fpu", "cop2")

    fun run(context: Context, onLine: (String) -> Unit): Boolean {
        val app = EmberApp.instance
        fun log(line: String) { Log.i(TAG, "JIT bisect: $line"); onLine(line) }

        val dataDir = File(app.paths.root, "pcsx2")
        Ps2Core.initialize(dataDir.path, File(dataDir, "resources").path, context.cacheDir.path)?.let { log("init: $it"); return false }
        val bios = app.bios.currentPath ?: run { log("configure um BIOS"); return false }
        Ps2Core.loadBios(bios)?.let { log("BIOS: $it"); return false }
        val game = app.library.games.value.firstOrNull { it.playable && !it.fileName.endsWith(".chd", true) }
            ?: run { log("adicione um jogo à biblioteca"); return false }
        log("jogo: ${game.title} (${game.serial})")

        fun boots(fallback: String): Boolean? {
            Ps2Core.setRecFallback(fallback)?.let { log("filtro '$fallback': $it"); return null }
            val fd = runCatching { context.contentResolver.openFileDescriptor(Uri.parse(game.uri), "r")?.detachFd() }.getOrNull()
                ?: run { log("não abriu o jogo"); return null }
            Ps2Core.bootGame(fd, game.fileName)?.let { log("boot: $it"); return null }
            val end = System.currentTimeMillis() + TIMEOUT_MS
            var ok = false
            while (System.currentTimeMillis() < end) {
                if (Ps2Core.gameCrc() != 0) { ok = true; break }
                Thread.sleep(100)
            }
            Ps2Core.stop()
            val stopEnd = System.currentTimeMillis() + 5000
            while (Ps2Core.state() != VmState.SHUTDOWN && System.currentTimeMillis() < stopEnd) Thread.sleep(50)
            return ok
        }

        val all = GROUPS.joinToString(",")
        val baseline = boots(all) ?: return false
        log("tudo no interpretador: ${if (baseline) "CARREGA" else "NÃO carrega"}")
        val native = boots("") ?: return false
        log("JIT completo: ${if (native) "CARREGA" else "NÃO carrega"}")
        if (!baseline) { log("falha mesmo sem instruções nativas: problema na infraestrutura do JIT"); return true }
        if (native) { log("o JIT completo carrega o jogo: nada a bisseccionar"); Ps2Core.setRecFallback(""); return true }

        val culprits = mutableListOf<String>()
        for (g in GROUPS) {
            // Só o grupo g no interpretador: se passar a carregar, g é culpado.
            val ok = boots(g) ?: return false
            log("só '$g' no interpretador: ${if (ok) "CARREGA  <- culpado" else "não carrega"}")
            if (ok) culprits += g
        }
        if (culprits.isEmpty()) {
            // Nenhum grupo sozinho conserta: mais de um culpado. Testa "todos menos g".
            for (g in GROUPS) {
                val ok = boots((GROUPS - g).joinToString(",")) ?: return false
                log("todos menos '$g' no interpretador: ${if (ok) "carrega" else "NÃO carrega  <- '$g' nativo quebra"}")
                if (!ok) culprits += g
            }
        }
        log("resultado: ${if (culprits.isEmpty()) "inconclusivo" else "grupos com defeito: ${culprits.joinToString()}"}")
        Ps2Core.setRecFallback("")
        return true
    }
}
