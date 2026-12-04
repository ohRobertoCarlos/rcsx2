package app.embersx

import android.view.Surface

/**
 * API fina para o core nativo (app/src/main/cpp/jni/jni_bridge.cpp).
 * Funções que retornam String? devolvem null em caso de sucesso e a mensagem de erro caso contrário.
 */
object NativeBridge {
    init {
        System.loadLibrary("embersx")
    }

    /** JSON: {valid, error, version, region, type, date} */
    external fun validateBios(path: String): String

    /** Assume a posse do fd. JSON: {ok, error, serial, elf, version, videoMode, format, isPs1} */
    external fun probeDisc(fd: Int, name: String): String

    /** Assume a posse do fd. Memory cards inexistentes são criados em branco (8 MB). */
    external fun startEmulation(biosPath: String, fd: Int, name: String, memcard1: String, memcard2: String): String?
    external fun stopEmulation()
    external fun getCoreName(): String
    external fun setPaused(paused: Boolean)
    external fun setSurface(surface: Surface?)

    external fun applySettings(
        scale: Float,
        aspect: Int,
        linearFilter: Boolean,
        integerScaling: Boolean,
        frameskip: Int,
        speedPercent: Int,
        audioEnabled: Boolean,
        volume: Int,
    )

    external fun setPadState(port: Int, buttons: Int, lx: Float, ly: Float, rx: Float, ry: Float)

    external fun saveState(path: String): String?
    external fun loadState(path: String): String?

    /** [w, h, tsLo, tsHi, ARGB...] ou null. */
    external fun readStateThumbnail(path: String): IntArray?

    /** [fps, velocidade %, largura interna, altura interna, ms/quadro] */
    external fun getStats(): FloatArray

    external fun createMemoryCard(path: String, sizeMb: Int): String?
    external fun isValidMemoryCardSize(size: Long): Boolean

    /** JSON: {ok, formatted, error, sizeMb, freeBytes, saves:[{dir,title,size,modified}]} */
    external fun listMemoryCard(path: String): String

    fun apply(s: app.embersx.data.EmuSettings) = applySettings(
        s.resolution.scale, s.aspect.code, s.linearFilter, s.integerScaling,
        s.frameskip, s.speed.percent, s.audioEnabled, s.volume,
    )
}
