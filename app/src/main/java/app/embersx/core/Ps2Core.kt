package app.embersx.core

import android.util.Log
import android.view.Surface

/** Estados da VM, na mesma ordem de VMState (core/pcsx2/VMManager.h). */
enum class VmState { SHUTDOWN, INITIALIZING, RUNNING, PAUSED, RESETTING, STOPPING, UNKNOWN }

/**
 * Core do PCSX2 (libcore.so, branch pcsx2).
 * Natives em app/src/main/cpp/pcsx2-host/AndroidJni.cpp. As funções que retornam String?
 * devolvem null em caso de sucesso e a mensagem de erro caso contrário. As que mexem na VM
 * esperam a thread da CPU emulada: chamar fora da thread de UI.
 */
object Ps2Core {
    private const val TAG = "PS2Core"

    /** null se a libcore.so não existe no APK (ex.: build sem scripts/android/build-core.sh). */
    val loadError: Throwable? = runCatching { System.loadLibrary("core") }.exceptionOrNull()

    val available get() = loadError == null

    fun version(): String = if (available) nativeVersion() else "indisponível"

    /**
     * Idempotente; seguro chamar de várias threads. [scratchDir] precisa ficar no armazenamento
     * interno (ex.: context.cacheDir): o externo não aceita links simbólicos, usados no boot de discos.
     */
    @Synchronized
    fun initialize(dataDir: String, resourcesDir: String, scratchDir: String): String? {
        loadError?.let { return "libcore.so não carregou: ${it.message}" }
        Log.i(TAG, "Inicializando core ${nativeVersion()}")
        return nativeInitialize(dataDir, resourcesDir, scratchDir)
    }

    fun loadBios(path: String): String? = guard { nativeLoadBios(path) }

    /** Sobe só o BIOS, sem disco (navegador do console). */
    fun bootBios(): String? = guard { nativeBootGame(-1, "") }

    /** Assume a posse do fd (ParcelFileDescriptor.detachFd()); o nome decide o formato pela extensão. */
    fun bootGame(fd: Int, fileName: String): String? = guard { nativeBootGame(fd, fileName) }

    /** Grava configurações do PCSX2 (seção, chave, valor) e as reaplica, mesmo com a VM rodando. */
    fun applySettings(vararg entries: Triple<String, String, String>): String? = guard {
        nativeApplySettings(entries.flatMap { listOf(it.first, it.second, it.third) }.toTypedArray())
    }

    /** Usa os memory cards do app (mesmos arquivos do gerenciador de memory cards). */
    fun setMemoryCards(slot1: java.io.File, slot2: java.io.File): String? = applySettings(
        Triple("Folders", "MemoryCards", slot1.parentFile!!.path),
        Triple("MemoryCards", "Slot1_Enable", "true"),
        Triple("MemoryCards", "Slot1_Filename", slot1.name),
        Triple("MemoryCards", "Slot2_Enable", "true"),
        Triple("MemoryCards", "Slot2_Filename", slot2.name),
    )

    /** Overlay do PCSX2: FPS, velocidade, resolução e uso de cada thread (EE/GS/VU) e da GPU. */
    fun setPerformanceOverlay(enabled: Boolean): String? = applySettings(
        Triple("EmuCore/GS", "OsdShowFPS", enabled.toString()),
        Triple("EmuCore/GS", "OsdShowSpeed", enabled.toString()),
        Triple("EmuCore/GS", "OsdShowResolution", enabled.toString()),
        Triple("EmuCore/GS", "OsdShowCPU", enabled.toString()),
        Triple("EmuCore/GS", "OsdShowGPU", enabled.toString()),
    )

    /** Renderizador do GS: hardware (Vulkan) ou software (CPU). Valores de GSRendererType. */
    fun setHardwareRenderer(hardware: Boolean): String? =
        applySettings(Triple("EmuCore/GS", "Renderer", if (hardware) "14" else "13"))

    /** Modos dos VUs (microVU portado do ARMSX2). Os intermediários servem para isolar problemas. */
    enum class VuMode(val label: String, val vu0: Boolean, val vu1: Boolean, val mtvu: Boolean) {
        INTERP("Interpretados", false, false, false),
        JIT_VU1("JIT só no VU1", false, true, false),
        JIT("JIT VU0+VU1", true, true, false),
        JIT_MTVU("JIT + MTVU", true, true, true),
    }

    /** Recompiladores dos VUs e a thread do VU1 (MTVU). Vale no próximo boot. */
    fun setVuMode(mode: VuMode): String? = applySettings(
        Triple("EmuCore/CPU/Recompiler", "EnableVU0", mode.vu0.toString()),
        Triple("EmuCore/CPU/Recompiler", "EnableVU1", mode.vu1.toString()),
        Triple("EmuCore/Speedhacks", "vuThread", mode.mtvu.toString()),
    )

    /** Reinicia o jogo em execução (reset do console). */
    fun reset(): String? = guard { nativeReset() }

    /** Save state do PCSX2 (.p2s) no arquivo indicado. Síncrono: chamar fora da thread de UI. */
    fun saveState(path: String): String? = guard { nativeSaveState(path) }

    fun loadState(path: String): String? = guard { nativeLoadState(path) }

    /** Miniatura do save state: [largura, altura, 0, 0, ARGB...] ou null. */
    fun readStateScreenshot(path: String): IntArray? = if (available) nativeReadStateScreenshot(path) else null

    /** [fps, velocidade %, largura interna, altura interna, ms/quadro]; zeros sem VM. */
    fun stats(): FloatArray = if (available) nativeGetStats() else FloatArray(5)

    /**
     * Opções da tela de jogo do app (qualidade, formato de tela, filtro, velocidade, áudio) nas
     * chaves do PCSX2. Vale com a VM rodando. Os formatos que o PCSX2 não tem (16:10, 3:2, 21:9)
     * usam "Stretch" e a tela limita a superfície ao formato (veja [surfaceAspect]).
     */
    fun applyEmuSettings(s: app.embersx.data.EmuSettings): String? {
        val low = s.resolution.group == app.embersx.data.QualityGroup.LOW
        val aspect = when (s.aspect) {
            app.embersx.data.AspectRatioMode.AUTO -> "Auto 4:3/3:2"
            app.embersx.data.AspectRatioMode.R4_3 -> "4:3"
            app.embersx.data.AspectRatioMode.R16_9 -> "16:9"
            else -> "Stretch"
        }
        val speed = if (s.speed.percent == 0) 10f else s.speed.percent / 100f
        return applySettings(
            // Abaixo de 1× o PCSX2 não desenha: "Baixa" fica na nativa com efeitos mais leves.
            Triple("EmuCore/GS", "upscale_multiplier", (if (low) 1f else s.resolution.scale).toString()),
            Triple("EmuCore/GS", "accurate_blending_unit", if (low) "0" else "1"),
            Triple("EmuCore/GS", "hw_mipmap", (s.resolution != app.embersx.data.ResolutionScale.X0_5).toString()),
            Triple("EmuCore/GS", "AspectRatio", aspect),
            Triple("EmuCore/GS", "linear_present_mode", if (s.linearFilter) "1" else "0"),
            Triple("EmuCore/GS", "IntegerScaling", s.integerScaling.toString()),
            Triple("EmuCore/GS", "SkipDuplicateFrames", (s.frameskip > 0).toString()),
            Triple("EmuCore", "EnableWideScreenPatches", s.widescreenPatches.toString()),
            Triple("Framerate", "NominalScalar", speed.toString()),
            Triple("SPU2/Output", "StandardVolume", s.volume.coerceIn(0, 200).toString()),
            Triple("SPU2/Output", "OutputMuted", (!s.audioEnabled).toString()),
        )
    }

    /** Proporção que a tela impõe à superfície (largura/altura), ou null quando o PCSX2 cuida. */
    fun surfaceAspect(s: app.embersx.data.EmuSettings): Float? = when (s.aspect) {
        app.embersx.data.AspectRatioMode.R16_10 -> 16f / 10f
        app.embersx.data.AspectRatioMode.R3_2 -> 3f / 2f
        app.embersx.data.AspectRatioMode.R21_9 -> 21f / 9f
        else -> null
    }

    /** Diagnóstico do JIT do EE: grupos forçados ao interpretador ("" = nenhum). Vale no próximo boot. */
    fun setRecFallback(groups: String): String? = guard { nativeSetRecFallback(groups) }

    /** CRC do ELF em execução: 0 até o BIOS carregar o jogo. */
    fun gameCrc(): Int = if (available) nativeGetGameCrc() else 0

    fun pause(): String? = guard { nativeSetPaused(true) }
    fun resume(): String? = guard { nativeSetPaused(false) }

    /** Pede a parada; com a VM rodando ela termina logo depois (veja [state]). */
    fun stop(): String? = guard { nativeStop() }

    fun state(): VmState = if (available) VmState.entries.getOrElse(nativeGetState()) { VmState.UNKNOWN } else VmState.UNKNOWN

    fun setSurface(surface: Surface?) {
        if (available) nativeSetSurface(surface)
    }

    /** Bits de botão iguais a app.embersx.emu.PadButtons; eixos em -1..1. */
    fun sendInput(port: Int, buttons: Int, lx: Float = 0f, ly: Float = 0f, rx: Float = 0f, ry: Float = 0f) {
        if (available) nativeSendInput(port, buttons, lx, ly, rx, ry)
    }

    private inline fun guard(block: () -> String?): String? =
        if (!available) "libcore.so não carregou: ${loadError?.message}" else block()

    @JvmStatic private external fun nativeVersion(): String
    @JvmStatic private external fun nativeInitialize(dataDir: String, resourcesDir: String, scratchDir: String): String?
    @JvmStatic private external fun nativeLoadBios(path: String): String?
    @JvmStatic private external fun nativeBootGame(fd: Int, name: String): String?
    @JvmStatic private external fun nativeSetPaused(paused: Boolean): String?
    @JvmStatic private external fun nativeApplySettings(entries: Array<String>): String?
    @JvmStatic private external fun nativeSetRecFallback(groups: String): String?
    @JvmStatic private external fun nativeGetGameCrc(): Int
    @JvmStatic private external fun nativeStop(): String?
    @JvmStatic private external fun nativeReset(): String?
    @JvmStatic private external fun nativeSaveState(path: String): String?
    @JvmStatic private external fun nativeLoadState(path: String): String?
    @JvmStatic private external fun nativeReadStateScreenshot(path: String): IntArray?
    @JvmStatic private external fun nativeGetStats(): FloatArray
    @JvmStatic private external fun nativeGetState(): Int
    @JvmStatic private external fun nativeSetSurface(surface: Surface?)
    @JvmStatic private external fun nativeSendInput(port: Int, buttons: Int, lx: Float, ly: Float, rx: Float, ry: Float)
}
