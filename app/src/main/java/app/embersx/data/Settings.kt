package app.embersx.data

import org.json.JSONObject

/** Faixa de qualidade mostrada na UI. */
enum class QualityGroup(val label: String, val description: String) {
    LOW("Baixa", "Resolução nativa com efeitos simplificados — mais leve, ideal para aparelhos fracos ou economizar bateria"),
    NATIVE("Nativa", "Resolução original do PS2"),
    HIGH("Alta", "Upscaling — imagem mais nítida, exige GPU mais forte"),
}

/** Escala da resolução interna sobre a nativa do PS2 (640×448 NTSC). Abaixo de 1× o núcleo PCSX2
 *  não reduz a resolução: os níveis "Baixa" simplificam os efeitos (Ps2Core.applyEmuSettings). */
enum class ResolutionScale(val scale: Float, val label: String, val detail: String, val group: QualityGroup) {
    X0_5(0.5f, "Mínima", "640×448, sem mipmaps e blending mínimo", QualityGroup.LOW),
    X0_75(0.75f, "Leve", "640×448, blending mínimo", QualityGroup.LOW),
    X1(1f, "1× Nativa", "640×448", QualityGroup.NATIVE),
    X2(2f, "2×", "1280×896 (~720p)", QualityGroup.HIGH),
    X3(3f, "3×", "1920×1344 (~1080p)", QualityGroup.HIGH),
    X4(4f, "4×", "2560×1792 (~1440p)", QualityGroup.HIGH),
    X5(5f, "5×", "3200×2240 (~4K)", QualityGroup.HIGH),
}

/** Códigos iguais a ember::AspectMode (display.h). */
enum class AspectRatioMode(val code: Int, val label: String, val detail: String) {
    AUTO(0, "Automático", "Usa o formato que o jogo pede (4:3 ou 16:9)"),
    R4_3(1, "4:3", "Formato original da maioria dos jogos de PS2"),
    R16_9(2, "16:9", "Widescreen — ideal com jogos/patches widescreen"),
    R16_10(3, "16:10", "Tablets"),
    R3_2(4, "3:2", "Meio-termo, pouca distorção"),
    R21_9(5, "21:9", "Ultrawide (requer patch widescreen)"),
    STRETCH(6, "Esticar", "Preenche a tela inteira (distorce a imagem)");

}

enum class SpeedLimit(val percent: Int, val label: String) {
    SLOW_50(50, "50% (câmera lenta)"),
    NORMAL(100, "100% (normal)"),
    FAST_200(200, "200%"),
    FAST_300(300, "300%"),
    UNLIMITED(0, "Ilimitado (turbo)"),
}

/** Predefinições rápidas: ajustam qualidade + desempenho de uma vez. */
enum class QualityPreset(val label: String, val description: String) {
    PERFORMANCE("Desempenho", "Leve, pula quadros repetidos"),
    NATIVE("Nativo", "1×, fiel ao console"),
    QUALITY("Qualidade", "2× (~720p)"),
    MAXIMUM("Máxima", "3× (~1080p), aparelhos topo de linha"),
}

data class EmuSettings(
    // Vídeo
    val resolution: ResolutionScale = ResolutionScale.X1,
    val aspect: AspectRatioMode = AspectRatioMode.AUTO,
    val linearFilter: Boolean = true,
    val integerScaling: Boolean = false,
    val widescreenPatches: Boolean = false,
    val frameskip: Int = 0,
    val showPerformanceOverlay: Boolean = false,
    // Emulação
    val speed: SpeedLimit = SpeedLimit.NORMAL,
    // Áudio
    val audioEnabled: Boolean = true,
    val volume: Int = 100,
    // Controles
    val touchControls: Boolean = true,
    val touchOpacity: Float = 0.55f,
    val touchScale: Float = 1f,
    val vibration: Boolean = true,
    // Saves
    val perGameMemoryCard: Boolean = false,
    val autoSaveStateOnExit: Boolean = true,
) {
    fun withPreset(p: QualityPreset): EmuSettings = when (p) {
        QualityPreset.PERFORMANCE -> copy(resolution = ResolutionScale.X0_75, frameskip = 1)
        QualityPreset.NATIVE -> copy(resolution = ResolutionScale.X1, frameskip = 0)
        QualityPreset.QUALITY -> copy(resolution = ResolutionScale.X2, frameskip = 0)
        QualityPreset.MAXIMUM -> copy(resolution = ResolutionScale.X3, frameskip = 0)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("resolution", resolution.name)
        put("aspect", aspect.name)
        put("linearFilter", linearFilter)
        put("integerScaling", integerScaling)
        put("widescreenPatches", widescreenPatches)
        put("frameskip", frameskip)
        put("showPerformanceOverlay", showPerformanceOverlay)
        put("speed", speed.name)
        put("audioEnabled", audioEnabled)
        put("volume", volume)
        put("touchControls", touchControls)
        put("touchOpacity", touchOpacity.toDouble())
        put("touchScale", touchScale.toDouble())
        put("vibration", vibration)
        put("perGameMemoryCard", perGameMemoryCard)
        put("autoSaveStateOnExit", autoSaveStateOnExit)
    }

    companion object {
        private inline fun <reified E : Enum<E>> JSONObject.enumOr(key: String, def: E): E =
            optString(key).let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: def

        fun fromJson(o: JSONObject): EmuSettings {
            val d = EmuSettings()
            return EmuSettings(
                resolution = o.enumOr("resolution", d.resolution),
                aspect = o.enumOr("aspect", d.aspect),
                linearFilter = o.optBoolean("linearFilter", d.linearFilter),
                integerScaling = o.optBoolean("integerScaling", d.integerScaling),
                widescreenPatches = o.optBoolean("widescreenPatches", d.widescreenPatches),
                frameskip = o.optInt("frameskip", d.frameskip).coerceIn(0, 4),
                showPerformanceOverlay = o.optBoolean("showPerformanceOverlay", d.showPerformanceOverlay),
                speed = o.enumOr("speed", d.speed),
                audioEnabled = o.optBoolean("audioEnabled", d.audioEnabled),
                volume = o.optInt("volume", d.volume).coerceIn(0, 100),
                touchControls = o.optBoolean("touchControls", d.touchControls),
                touchOpacity = o.optDouble("touchOpacity", d.touchOpacity.toDouble()).toFloat().coerceIn(0.1f, 1f),
                touchScale = o.optDouble("touchScale", d.touchScale.toDouble()).toFloat().coerceIn(0.6f, 1.6f),
                vibration = o.optBoolean("vibration", d.vibration),
                perGameMemoryCard = o.optBoolean("perGameMemoryCard", d.perGameMemoryCard),
                autoSaveStateOnExit = o.optBoolean("autoSaveStateOnExit", d.autoSaveStateOnExit),
            )
        }
    }
}
