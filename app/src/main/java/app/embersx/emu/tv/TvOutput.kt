package app.embersx.emu.tv

import app.embersx.data.ResolutionScale
import kotlin.math.abs
import kotlin.math.ceil

/** Resolução de saída na TV (modo do display escolhido para a Presentation). */
enum class TvOutputRes(val label: String, val maxHeight: Int) {
    AUTO("Automática (até 1080p)", 1080),
    P720("720p", 720),
    P1080("1080p", 1080),
    P2160("4K", 2160),
}

/** Resolução interna do jogo enquanto ele está na TV. */
enum class TvQuality(val label: String, val detail: String) {
    SAME("Igual ao celular", "Usa a qualidade escolhida em Vídeo"),
    PERFORMANCE("Desempenho", "1× nativa: mais leve, imagem ampliada pela TV"),
    QUALITY("Qualidade", "Resolução interna pela da TV (pesado em celulares fracos)"),
}

/** O que o celular mostra enquanto o jogo está na TV. */
enum class TvControlLayout(val label: String) {
    AUTO("Automático"),
    TOUCH("Controles na tela"),
    PANEL("Painel"),
}

/** Um modo do display da TV (Display.Mode, sem depender do Android nos testes). */
data class TvMode(val id: Int, val width: Int, val height: Int, val refresh: Float)

object TvMath {
    /**
     * Modo da TV: o maior até o limite de [pref], preferindo taxa próxima de 60 Hz (os jogos de
     * PS2 rodam a 50/60 Hz; 24/30 Hz travaria, 120 Hz só gasta). null = deixa o padrão do display.
     */
    fun pickMode(modes: List<TvMode>, pref: TvOutputRes): TvMode? {
        if (modes.isEmpty()) return null
        val fit = modes.filter { it.height <= pref.maxHeight }.ifEmpty { listOf(modes.minBy { it.height }) }
        // Taxa: perto de 60 Hz se houver; senão a menor acima de 59; senão a maior que existir.
        val near60 = fit.filter { it.refresh in 59f..61f }
        val above = fit.filter { it.refresh > 61f }
        val pool = when {
            near60.isNotEmpty() -> near60
            above.isNotEmpty() -> above.minOf { it.refresh }.let { r -> above.filter { abs(it.refresh - r) < 0.5f } }
            else -> fit.maxOf { it.refresh }.let { r -> fit.filter { abs(it.refresh - r) < 0.5f } }
        }
        return pool.maxWith(compareBy<TvMode> { it.height }.thenBy { it.width })
    }

    /** Escala interna para a TV: 720p → 2×, 1080p → 3×, 4K → 5× (448 linhas nativas). */
    fun scaleFor(tvHeight: Int, quality: TvQuality, phone: ResolutionScale): ResolutionScale = when (quality) {
        TvQuality.SAME -> phone
        TvQuality.PERFORMANCE -> ResolutionScale.X1
        TvQuality.QUALITY -> {
            val want = ceil(tvHeight / 448f - 0.25f).toInt().coerceIn(1, 5)
            ResolutionScale.entries.first { it.scale == want.toFloat() }
        }
    }

    /** Painel ou controles na tela: no automático, painel só com um controle físico em uso. */
    fun usePanel(layout: TvControlLayout, gamepad: Boolean) = when (layout) {
        TvControlLayout.AUTO -> gamepad
        TvControlLayout.TOUCH -> false
        TvControlLayout.PANEL -> true
    }
}
