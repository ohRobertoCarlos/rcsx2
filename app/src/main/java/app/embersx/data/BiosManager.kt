package app.embersx.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.embersx.NativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

data class BiosCheck(
    val valid: Boolean,
    val error: String,
    val version: String,
    val region: String,
    val type: String,
    val date: String,
) {
    val description get() = "BIOS $version · $region · $type ($date)"
}

/** O usuário fornece o BIOS do próprio console; o app nunca distribui nem indica fontes. */
class BiosManager(private val context: Context, private val paths: AppPaths, private val prefs: AppPrefs) {

    val currentPath: String? get() = prefs.biosPath
    val currentDescription: String? get() = prefs.biosDescription

    fun check(path: String): BiosCheck {
        val o = JSONObject(NativeBridge.validateBios(path))
        return BiosCheck(
            o.optBoolean("valid"), o.optString("error"), o.optString("version"),
            o.optString("region"), o.optString("type"), o.optString("date"),
        )
    }

    /** Copia o arquivo escolhido para bios/, valida e o torna o BIOS ativo. */
    suspend fun import(uri: Uri): BiosCheck = withContext(Dispatchers.IO) {
        val name = displayName(uri)?.let(AppPaths::sanitize) ?: "bios.bin"
        val target = File(paths.bios, name)
        val size = context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
        if (size > 32L * 1024 * 1024) {
            return@withContext BiosCheck(false, "Arquivo grande demais para ser um BIOS.", "", "", "", "")
        }
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { input.copyTo(it) }
        } ?: return@withContext BiosCheck(false, "Não foi possível ler o arquivo.", "", "", "", "")

        val result = check(target.path)
        if (result.valid) {
            prefs.biosPath = target.path
            prefs.biosDescription = result.description
        } else {
            target.delete()
        }
        result
    }

    private fun displayName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
}
