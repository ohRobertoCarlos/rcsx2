package app.embersx.telemetry

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import app.embersx.AppInfo
import app.embersx.BuildConfig
import app.embersx.data.PrivacyStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Dados de uso, desempenho e erros, só com o consentimento do usuário (PrivacyStore.shareUsageData).
 *
 * Os eventos vão para uma fila em arquivos (filesDir/telemetry/queue) e são enviados em lotes, por HTTPS,
 * para BuildConfig.TELEMETRY_URL (vazio = nada sai do aparelho). O lote leva os dados do aparelho uma
 * vez e os eventos; o servidor de coleta não faz parte deste repositório.
 *
 * Quando: erros e crashes saem na hora, em segundo plano (crashes do processo, no início seguinte).
 * Sessões de jogo esperam o envio diário: no máximo uma vez a cada 24 h, ao abrir o app ou ao fechar
 * um jogo. Falhou (sem rede, servidor fora)? Fica na fila para a próxima oportunidade.
 */
object Telemetry {
    private const val TAG = "PS2Core"
    private const val SCHEMA = 1
    private const val MAX_QUEUE = 500
    private const val MAX_AGE_MS = 30L * 24 * 3600 * 1000
    private const val BATCH = 20
    private const val DAILY_MS = 24L * 3600 * 1000
    private val URGENT = setOf("error", "crash")

    private lateinit var appContext: Context
    private lateinit var privacy: PrivacyStore
    private lateinit var queueDir: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sendLock = Mutex()

    val enabled: Boolean get() = BuildConfig.TELEMETRY_ENABLED && ::privacy.isInitialized && privacy.shareUsageData

    fun init(context: Context, privacyStore: PrivacyStore) {
        appContext = context.applicationContext
        privacy = privacyStore
        queueDir = File(appContext.filesDir, "telemetry/queue").apply { mkdirs() }
        if (!BuildConfig.TELEMETRY_ENABLED) {
            clearQueue() // telemetria desligada no build (app.telemetry): nem fila, nem crashes, nem envio
            return
        }
        installCrashHandler()
        scope.launch {
            checkPreviousExits()
            flush(urgentOnly = !dailyDue())
        }
    }

    // ---------------------------------------------------------------- eventos

    /** Sessão de jogo terminada: tempo, desempenho e configurações. */
    fun recordSession(payload: JSONObject) = record("session", payload)

    /** Erro que o usuário viu (ex.: o jogo não abriu). */
    fun recordError(kind: String, message: String, game: GameRef? = null, extra: JSONObject? = null) =
        record("error", JSONObject().apply {
            put("kind", kind)
            put("message", sanitize(message).take(2000))
            game?.let { put("game", it.toJson()) }
            extra?.let { put("extra", it) }
        })

    /** Jogo em execução, para atribuir um crash do processo (nativo) ao jogo certo no próximo início. */
    fun setRunningGame(game: GameRef?) {
        if (!BuildConfig.TELEMETRY_ENABLED) return
        val sp = appContext.getSharedPreferences("privacy", Context.MODE_PRIVATE)
        sp.edit().putString("running_game", game?.toJson()?.toString()).apply()
    }

    private fun runningGame(): JSONObject? = runCatching {
        appContext.getSharedPreferences("privacy", Context.MODE_PRIVATE).getString("running_game", null)?.let(::JSONObject)
    }.getOrNull()

    private fun record(type: String, payload: JSONObject) {
        if (!enabled) return
        val event = JSONObject().apply {
            put("type", type)
            put("ts", System.currentTimeMillis())
            put("app_version", AppInfo.version)
            put("payload", payload)
        }
        runCatching {
            // O tipo vai no nome do arquivo para o envio separar os urgentes sem ler cada um.
            File(queueDir, "${System.currentTimeMillis()}-$type-${UUID.randomUUID().toString().take(8)}.json").writeText(event.toString())
        }
        // Erro/crash: envia já os urgentes. Sessão: só entra no envio diário, se já deu o prazo.
        scope.launch { flush(urgentOnly = !dailyDue()) }
    }

    // ---------------------------------------------------------------- erros e crashes

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                // Síncrono: o processo morre logo depois. Envia no próximo início.
                record("crash", JSONObject().apply {
                    put("kind", "exception")
                    put("thread", thread.name)
                    put("exception", e.javaClass.name)
                    put("stack", sanitize(Log.getStackTraceString(e)).take(8000))
                    runningGame()?.let { put("game", it) }
                })
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /**
     * Crashes do código nativo (núcleo do PCSX2), travamentos (ANR) e mortes por falta de memória não
     * passam pelo Kotlin: o Android registra a saída do processo, lida aqui no início seguinte.
     */
    private fun checkPreviousExits() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val sp = appContext.getSharedPreferences("privacy", Context.MODE_PRIVATE)
        val since = sp.getLong("last_exit_check", System.currentTimeMillis())
        val game = runningGame()
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val exits = runCatching { am.getHistoricalProcessExitReasons(appContext.packageName, 0, 10) }.getOrDefault(emptyList())
        for (e in exits.filter { it.timestamp > since }) {
            val kind = when (e.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "native_crash"
                ApplicationExitInfo.REASON_ANR -> "anr"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive_resources"
                else -> continue // REASON_CRASH já veio pelo handler do Kotlin, com a pilha
            }
            record("crash", JSONObject().apply {
                put("kind", kind)
                put("description", sanitize(e.description.orEmpty()).take(500))
                put("at", e.timestamp)
                put("importance", e.importance)
                put("pss_kb", e.pss)
                put("rss_kb", e.rss)
                game?.let { put("game", it) }
            })
        }
        sp.edit().putLong("last_exit_check", System.currentTimeMillis()).putString("running_game", null).apply()
    }

    /** Remove caminhos de arquivo e URIs (podem conter nomes de pastas e de jogos do usuário). */
    fun sanitize(text: String): String = text
        .replace(Regex("""content://\S+"""), "<caminho>")
        .replace(Regex("""(/storage|/sdcard|/data|/mnt)/\S+"""), "<caminho>")

    // ---------------------------------------------------------------- fila e envio

    private fun queuedFiles(): List<File> {
        val now = System.currentTimeMillis()
        val files = queueDir.listFiles { f -> f.extension == "json" }?.sortedBy { it.name }.orEmpty()
        files.filter { now - it.lastModified() > MAX_AGE_MS }.forEach { it.delete() }
        val alive = files.filter { it.exists() }
        alive.dropLast(MAX_QUEUE).forEach { it.delete() } // fila cheia: descarta os mais antigos
        return alive.takeLast(MAX_QUEUE)
    }

    /** Nome do arquivo: <ms>-<tipo>-<aleatório>.json */
    private fun isUrgent(f: File) = f.name.split('-').getOrNull(1) in URGENT

    fun clearQueue() {
        if (::queueDir.isInitialized) queueDir.listFiles()?.forEach { it.delete() }
    }

    private fun prefs() = appContext.getSharedPreferences("privacy", Context.MODE_PRIVATE)

    /** Passou o prazo do envio diário (ou nunca houve um). */
    private fun dailyDue(): Boolean = System.currentTimeMillis() - prefs().getLong("last_daily_send", 0L) >= DAILY_MS

    private fun batch(files: List<File>): JSONObject = JSONObject().apply {
        put("schema", SCHEMA)
        put("install_id", privacy.installId)
        put("device", DeviceInfo.collect(appContext))
        put("events", JSONArray(files.mapNotNull { runCatching { JSONObject(it.readText()) }.getOrNull() }))
    }

    /**
     * Envia a fila em lotes de até BATCH eventos. Só HTTPS; uma falha interrompe e o resto fica para depois.
     * urgentOnly = só erros e crashes; senão, tudo, e marca o envio diário como feito.
     */
    suspend fun flush(urgentOnly: Boolean) = sendLock.withLock {
        if (!enabled) return@withLock
        val url = BuildConfig.TELEMETRY_URL
        if (!url.startsWith("https://")) return@withLock
        while (true) {
            val files = queuedFiles().let { if (urgentOnly) it.filter(::isUrgent) else it }.take(BATCH)
            if (files.isEmpty()) {
                if (!urgentOnly) prefs().edit().putLong("last_daily_send", System.currentTimeMillis()).apply()
                break
            }
            if (!post(url, batch(files).toString())) break
            files.forEach { it.delete() }
        }
    }

    private fun post(url: String, body: String): Boolean = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (BuildConfig.TELEMETRY_KEY.isNotEmpty()) conn.setRequestProperty("X-RCSX2-Key", BuildConfig.TELEMETRY_KEY)
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) Log.w(TAG, "Telemetria: o servidor respondeu $code")
            code in 200..299
        } finally {
            conn.disconnect()
        }
    }.getOrElse {
        Log.w(TAG, "Telemetria: envio falhou (${it.javaClass.simpleName}); fica para depois")
        false
    }
}

/** Identificação de um jogo: serial do disco (ex.: SLUS-21358) e CRC do executável (versão). */
data class GameRef(val serial: String, val crc: String = "") {
    fun toJson() = JSONObject().apply {
        put("serial", serial)
        if (crc.isNotEmpty()) put("crc", crc)
    }
}
