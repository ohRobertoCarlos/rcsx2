package app.embersx.update

import app.embersx.AppInfo
import app.embersx.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Versão nova publicada no GitHub Releases. */
data class UpdateInfo(val version: String, val notes: String, val pageUrl: String)

sealed interface UpdateResult {
    data object UpToDate : UpdateResult
    data class Available(val info: UpdateInfo) : UpdateResult
    data object Failed : UpdateResult
}

/**
 * Procura versão nova na última release do repositório (app.sourceUrl, se for do GitHub).
 *
 * Só avisa: o botão "Baixar" abre a página do release no navegador e a pessoa instala o APK por conta
 * própria. O app não baixa nem instala nada (sem a permissão REQUEST_INSTALL_PACKAGES, de propósito).
 * A consulta é anônima: não manda identificador nem dados do aparelho, só o pedido HTTPS ao GitHub.
 */
object UpdateChecker {
    const val INTERVAL_MS = 24L * 3600 * 1000

    /** owner/repo, de https://github.com/owner/repo. */
    private val repo: String?
        get() = Regex("""^https://github\.com/([A-Za-z0-9-]+/[A-Za-z0-9._-]+?)(?:\.git)?/?$""")
            .find(AppInfo.sourceUrl)?.groupValues?.get(1)

    /** Só no release (o debug é outro app, sem releases) e com o repositório configurado. */
    val supported: Boolean get() = !BuildConfig.DEBUG && repo != null

    /** Bloqueante: chame fora da thread de UI. */
    fun check(): UpdateResult {
        val repo = repo ?: return UpdateResult.Failed
        return runCatching {
            val conn = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "${AppInfo.name}-update-check")
                when (conn.responseCode) {
                    404 -> UpdateResult.UpToDate // nenhuma release publicada ainda
                    200 -> parse(repo, JSONObject(conn.inputStream.bufferedReader().use { it.readText() }))
                    else -> UpdateResult.Failed
                }
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(UpdateResult.Failed)
    }

    private fun parse(repo: String, release: JSONObject): UpdateResult {
        val tag = release.optString("tag_name")
        // Só tags de versão (v1.2.3): o endereço aberto é montado aqui, nunca copiado da resposta.
        if (!Regex("""^v?\d+(\.\d+){0,3}$""").matches(tag)) return UpdateResult.Failed
        val version = tag.removePrefix("v")
        if (compare(version, AppInfo.version) <= 0) return UpdateResult.UpToDate
        return UpdateResult.Available(
            UpdateInfo(version, cleanNotes(release.optString("body")), "https://github.com/$repo/releases/tag/$tag"),
        )
    }

    /** Compara versões numéricas (0.1 == 0.1.0); o que não é número no fim (ex.: -beta) é ignorado. */
    fun compare(a: String, b: String): Int {
        fun parts(v: String) = v.split('.').map { p -> p.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
            if (d != 0) return d
        }
        return 0
    }

    /**
     * Markdown do GitHub → o Markdown simples que o app mostra (## título, - item, parágrafo por linha).
     * Junta as linhas quebradas no meio da frase e tira ênfase, código, citações e links (fica o texto).
     */
    fun cleanNotes(body: String): String {
        val out = mutableListOf<String>()
        var paragraph = ""
        fun flush() { if (paragraph.isNotEmpty()) out += paragraph; paragraph = "" }
        for (raw in body.replace("\r", "").lines()) {
            val line = raw.trim().removePrefix(">").trim()
            when {
                line.isEmpty() || line.startsWith("|") || line.matches(Regex("""[-=*_]{3,}""")) -> flush()
                line.startsWith("#") -> { flush(); out += "## " + line.trimStart('#').trim() }
                line.startsWith("- ") || line.startsWith("* ") || line.matches(Regex("""\d+\. .*""")) -> {
                    flush(); out += "- " + line.substringAfter(' ')
                }
                out.lastOrNull()?.startsWith("- ") == true && paragraph.isEmpty() && raw.startsWith("  ") ->
                    out[out.lastIndex] = out.last() + " " + line // continuação do item
                else -> paragraph = if (paragraph.isEmpty()) line else "$paragraph $line"
            }
        }
        flush()
        return out.joinToString("\n")
            .replace(Regex("""\*\*|__|`"""), "")
            .replace(Regex("""\[([^\]]+)]\([^)]+\)"""), "$1") // [texto](link) → texto
            .take(4000)
    }
}
