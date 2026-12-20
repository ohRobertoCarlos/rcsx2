package app.embersx.emu

import android.view.Surface
import app.embersx.EmberApp
import app.embersx.NativeBridge
import app.embersx.core.Ps2Core
import app.embersx.data.EmuSettings
import java.io.File

/**
 * Núcleo que a tela de jogo (EmulationActivity) dirige. Funções que retornam String? devolvem
 * null em caso de sucesso e a mensagem de erro caso contrário; as que esperam o núcleo devem ser
 * chamadas fora da thread de UI (start, stop, saveState, loadState).
 */
interface EmuBackend {
    val id: String

    /** Nome mostrado no menu de pausa. */
    val displayName: String

    /** Extensão dos save states deste núcleo (os formatos não são compatíveis entre si). */
    val stateExtension: String

    /** Assume a posse do fd. */
    fun start(biosPath: String, fd: Int, fileName: String, memcard1: String, memcard2: String, settings: EmuSettings): String?
    fun stop()
    fun setPaused(paused: Boolean)
    fun setSurface(surface: Surface?)
    fun applySettings(settings: EmuSettings)
    fun setPad(buttons: Int, lx: Float, ly: Float, rx: Float, ry: Float)
    fun saveState(path: String): String?
    fun loadState(path: String): String?

    /** Reinicia o jogo; null = ok. */
    fun reset(): String? = "Este núcleo não reinicia o jogo."

    /** [w, h, tsLo, tsHi, ARGB...] ou null (ts 0 = usar a data do arquivo). */
    fun readThumbnail(path: String): IntArray?

    /** [fps, velocidade %, largura interna, altura interna, ms/quadro] */
    fun stats(): FloatArray

    /** Proporção (largura/altura) que a tela deve impor à superfície; null = tela cheia. */
    fun surfaceAspect(settings: EmuSettings): Float? = null

    companion object {
        const val PCSX2 = "pcsx2"
        const val DEMO = "demo"

        fun forId(id: String?): EmuBackend = if (id == DEMO) DemoBackend else Pcsx2Backend
    }
}

/** Núcleo de demonstração (padrão de teste em app/src/main/cpp/core). */
object DemoBackend : EmuBackend {
    override val id = EmuBackend.DEMO
    override val displayName get() = NativeBridge.getCoreName()
    override val stateExtension = "embst"

    override fun start(biosPath: String, fd: Int, fileName: String, memcard1: String, memcard2: String, settings: EmuSettings): String? {
        NativeBridge.apply(settings)
        return NativeBridge.startEmulation(biosPath, fd, fileName, memcard1, memcard2)
    }

    override fun stop() = NativeBridge.stopEmulation()
    override fun setPaused(paused: Boolean) = NativeBridge.setPaused(paused)
    override fun setSurface(surface: Surface?) = NativeBridge.setSurface(surface)
    override fun applySettings(settings: EmuSettings) = NativeBridge.apply(settings)
    override fun setPad(buttons: Int, lx: Float, ly: Float, rx: Float, ry: Float) =
        NativeBridge.setPadState(0, buttons, lx, ly, rx, ry)
    override fun saveState(path: String) = NativeBridge.saveState(path)
    override fun loadState(path: String) = NativeBridge.loadState(path)
    override fun readThumbnail(path: String) = NativeBridge.readStateThumbnail(path)
    override fun stats() = NativeBridge.getStats()
}

/** Núcleo PCSX2 (libcore.so), com as opções do app aplicadas por Ps2Core.applyEmuSettings. */
object Pcsx2Backend : EmuBackend {
    override val id = EmuBackend.PCSX2
    override val displayName get() = "PCSX2 ${Ps2Core.version()}"
    override val stateExtension = "p2s"

    override fun start(biosPath: String, fd: Int, fileName: String, memcard1: String, memcard2: String, settings: EmuSettings): String? {
        val app = EmberApp.instance
        val err = app.awaitCore()
            ?: Ps2Core.loadBios(biosPath)
            ?: Ps2Core.setMemoryCards(File(memcard1), File(memcard2))
            ?: Ps2Core.setPerformanceOverlay(false) // a tela tem o próprio overlay
            ?: Ps2Core.setHardwareRenderer(app.prefs.coreHardwareRenderer)
            ?: Ps2Core.setVuMode(runCatching { Ps2Core.VuMode.valueOf(app.prefs.coreVuMode) }.getOrDefault(Ps2Core.VuMode.JIT_MTVU))
            ?: Ps2Core.setRecFallback(app.prefs.coreRecFallback)
            ?: Ps2Core.applyEmuSettings(settings)
        if (err != null) {
            runCatching { android.os.ParcelFileDescriptor.adoptFd(fd).close() }
            return err
        }
        return Ps2Core.bootGame(fd, fileName)
    }

    override fun stop() {
        Ps2Core.stop()
        // A parada termina na thread da CPU; espera para o próximo jogo não pegar a VM ainda viva.
        val end = System.currentTimeMillis() + 10_000
        while (Ps2Core.state() != app.embersx.core.VmState.SHUTDOWN && System.currentTimeMillis() < end) Thread.sleep(20)
    }

    /** Pausa/retoma e opções esperam a thread da CPU: saem da UI, em ordem. */
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "ps2core-ui") }

    override fun setPaused(paused: Boolean) {
        worker.execute { if (paused) Ps2Core.pause() else Ps2Core.resume() }
    }

    override fun setSurface(surface: Surface?) = Ps2Core.setSurface(surface)

    override fun applySettings(settings: EmuSettings) {
        worker.execute { Ps2Core.applyEmuSettings(settings) }
    }

    override fun setPad(buttons: Int, lx: Float, ly: Float, rx: Float, ry: Float) =
        Ps2Core.sendInput(0, buttons, lx, ly, rx, ry)

    override fun reset() = Ps2Core.reset()
    override fun saveState(path: String) = Ps2Core.saveState(path)
    override fun loadState(path: String) = Ps2Core.loadState(path)
    override fun readThumbnail(path: String) = Ps2Core.readStateScreenshot(path)
    override fun stats() = Ps2Core.stats()
    override fun surfaceAspect(settings: EmuSettings) = Ps2Core.surfaceAspect(settings)
}
