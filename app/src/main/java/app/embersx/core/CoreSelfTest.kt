package app.embersx.core

import android.content.Context
import android.net.Uri
import android.util.Log
import app.embersx.EmberApp
import app.embersx.emu.PadButtons
import java.io.File

/**
 * Autoteste da ponte JNI (critério de aceite do M0.3: chamar cada função pelo Kotlin sem crash).
 * Roda numa thread de fundo; cada passo vai para o logcat (tag PS2Core) e para a lista retornada.
 */
object CoreSelfTest {
    private const val TAG = "PS2Core"

    fun run(context: Context, onStep: (String) -> Unit): Boolean {
        val app = EmberApp.instance
        var ok = true
        fun step(name: String, result: String?) {
            val line = if (result == null) "OK  $name" else "ERRO  $name: $result"
            if (result != null) ok = false
            Log.i(TAG, "M0.3 $line")
            onStep(line)
        }
        fun waitFor(target: VmState, timeoutMs: Long = 5000): String? {
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) {
                if (Ps2Core.state() == target) return null
                Thread.sleep(50)
            }
            return "estado ${Ps2Core.state()}, esperado $target"
        }

        val dataDir = File(app.paths.root, "pcsx2")
        step("init", Ps2Core.initialize(dataDir.path, File(dataDir, "resources").path, context.cacheDir.path))
        if (!ok) return false

        val bios = app.bios.currentPath
        // Atenção: na API do Ps2Core, null = sucesso. Não usar "?:" para tratar "sem BIOS".
        step("loadBios", if (bios == null) "nenhum BIOS configurado no app" else Ps2Core.loadBios(bios))
        if (!ok) return false

        step("bootGame (só BIOS)", Ps2Core.bootBios() ?: waitFor(VmState.RUNNING))
        if (!ok) return false
        Thread.sleep(2000)

        Ps2Core.sendInput(0, PadButtons.CROSS, lx = -1f)
        Thread.sleep(300)
        Ps2Core.sendInput(0, 0)
        step("sendInput", null)

        step("pause", Ps2Core.pause() ?: waitFor(VmState.PAUSED))
        step("resume", Ps2Core.resume() ?: waitFor(VmState.RUNNING))
        Ps2Core.setSurface(null)
        step("setSurface(null)", null)
        step("stop", Ps2Core.stop() ?: waitFor(VmState.SHUTDOWN))

        // Disco via SAF (link simbólico para /proc/self/fd): primeiro jogo jogável da biblioteca.
        val game = app.library.games.value.firstOrNull { it.playable && !it.fileName.endsWith(".chd", true) }
        if (game == null) {
            onStep("—  bootGame (disco): pulado, nenhum jogo na biblioteca")
        } else {
            val fd = runCatching {
                context.contentResolver.openFileDescriptor(Uri.parse(game.uri), "r")?.detachFd()
            }.getOrNull()
            step(
                "bootGame (${game.serial})",
                if (fd == null) "não foi possível abrir ${game.fileName}"
                else Ps2Core.bootGame(fd, game.fileName) ?: waitFor(VmState.RUNNING),
            )
            Thread.sleep(2000)
            step("stop (disco)", Ps2Core.stop() ?: waitFor(VmState.SHUTDOWN))
        }

        Log.i(TAG, "M0.3 autoteste: ${if (ok) "PASSOU" else "FALHOU"}")
        return ok
    }
}
