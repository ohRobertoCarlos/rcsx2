package app.embersx.core

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import java.io.File

/**
 * Extrai os recursos do PCSX2 (assets "pcsx2-resources/": shaders, fontes, GameDB...) para a
 * pasta de recursos do core. Refaz a cópia quando o APK muda (versão do core ou atualização).
 */
object Pcsx2Resources {
    private const val ASSET_ROOT = "pcsx2-resources"
    private const val MARKER = ".extracted"

    /** Retorna null em caso de sucesso, ou a mensagem de erro. */
    fun ensureExtracted(context: Context, dest: File): String? = runCatching {
        val stamp = "${Ps2Core.version()}|${context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime}"
        val marker = File(dest, MARKER)
        if (marker.isFile && marker.readText() == stamp) return null

        val assets = context.assets
        if (assets.list(ASSET_ROOT).isNullOrEmpty()) return "recursos do PCSX2 ausentes no APK"
        val start = System.currentTimeMillis()
        dest.deleteRecursively()
        val count = copyDir(assets, ASSET_ROOT, dest)
        marker.writeText(stamp)
        Log.i("PS2Core", "Recursos do PCSX2 extraídos: $count arquivos em ${System.currentTimeMillis() - start} ms")
        null
    }.getOrElse { "falha ao extrair recursos do PCSX2: ${it.message}" }

    private fun copyDir(assets: AssetManager, path: String, dest: File): Int {
        val children = assets.list(path).orEmpty()
        if (children.isEmpty()) {
            // Arquivo (AssetManager não distingue pasta vazia de arquivo; o PCSX2 não tem pastas vazias).
            dest.parentFile?.mkdirs()
            assets.open(path).use { input -> dest.outputStream().use { input.copyTo(it) } }
            return 1
        }
        dest.mkdirs()
        return children.sumOf { copyDir(assets, "$path/$it", File(dest, it)) }
    }
}
