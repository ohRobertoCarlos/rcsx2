package app.embersx.telemetry

import org.json.JSONObject

/**
 * Mede uma sessão de jogo: tempo jogado (sem contar pausas) e desempenho, a partir das amostras de
 * EmuBackend.stats() ([fps, velocidade %, largura, altura, ms/quadro]).
 */
class SessionTracker(private val game: GameRef, private val core: String, private val settings: JSONObject) {
    private val startedAt = System.currentTimeMillis()
    private var bootMs = -1L
    private var playMs = 0L
    private var lastSampleAt = 0L
    private var samples = 0
    private var sumFps = 0.0
    private var sumSpeed = 0.0
    private var sumFrameMs = 0.0
    private var minSpeed = Double.MAX_VALUE
    private var slowSamples = 0
    private var resolution = ""
    private var crc = game.crc
    private var ended = false

    fun booted() {
        bootMs = System.currentTimeMillis() - startedAt
    }

    val hasCrc: Boolean get() = crc.isNotEmpty()

    /** CRC do executável, conhecido só depois que o BIOS carrega o jogo. */
    fun setCrc(value: String) {
        if (value.isNotEmpty()) crc = value
    }

    /** Chamado a cada ~2 s com o jogo rodando (sem menu nem app em segundo plano). */
    fun sample(stats: FloatArray) {
        val now = System.currentTimeMillis()
        if (lastSampleAt != 0L) playMs += (now - lastSampleAt).coerceAtMost(5_000)
        lastSampleAt = now
        if (stats.size < 5 || stats[1] <= 0f) return
        samples++
        sumFps += stats[0]
        sumSpeed += stats[1]
        sumFrameMs += stats[4]
        minSpeed = minOf(minSpeed, stats[1].toDouble())
        if (stats[1] < 95f) slowSamples++
        if (stats[2] > 0) resolution = "${stats[2].toInt()}x${stats[3].toInt()}"
    }

    /** O jogo parou de ser amostrado (pausa, menu, segundo plano): o tempo parado não conta. */
    fun paused() {
        lastSampleAt = 0L
    }

    fun gameRef() = GameRef(game.serial, crc)

    /** Fecha a sessão e grava o evento (uma vez só). */
    fun end(reason: String) {
        if (ended) return
        ended = true
        Telemetry.recordSession(JSONObject().apply {
            put("game", gameRef().toJson())
            put("core", core)
            put("end_reason", reason)
            put("boot_ms", bootMs)
            put("play_s", playMs / 1000)
            put("samples", samples)
            if (samples > 0) {
                put("avg_fps", Math.round(sumFps / samples * 10) / 10.0)
                put("avg_speed", Math.round(sumSpeed / samples * 10) / 10.0)
                put("min_speed", Math.round(minSpeed * 10) / 10.0)
                put("avg_frame_ms", Math.round(sumFrameMs / samples * 100) / 100.0)
                put("slow_pct", Math.round(slowSamples * 1000.0 / samples) / 10.0) // % das amostras abaixo de 95%
            }
            put("internal_resolution", resolution)
            put("settings", settings)
        })
    }
}
