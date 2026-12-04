package app.embersx.data

import android.graphics.Bitmap
import app.embersx.emu.DemoBackend
import app.embersx.emu.EmuBackend
import app.embersx.emu.Pcsx2Backend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class SlotInfo(
    val slot: Int,
    val file: File,
    val exists: Boolean,
    val timestampSeconds: Long,
    val thumbnail: Bitmap?,
) {
    val label get() = if (slot == SaveStateManager.AUTO_SLOT) "Automático" else "Slot $slot"
}

/**
 * Save states: 10 slots por jogo + slot automático (gravado ao sair), separados por núcleo: cada
 * núcleo tem o próprio formato (extensão), e um não lê o do outro.
 */
class SaveStateManager(private val paths: AppPaths) {

    fun slotFile(serial: String, slot: Int, core: EmuBackend) =
        File(paths.statesFor(serial), "slot$slot.${core.stateExtension}")

    fun hasAutoState(serial: String, core: EmuBackend) = slotFile(serial, AUTO_SLOT, core).exists()

    suspend fun slots(serial: String, core: EmuBackend): List<SlotInfo> = withContext(Dispatchers.IO) {
        (AUTO_SLOT..MAX_SLOT).map { info(serial, it, core) }
    }

    fun info(serial: String, slot: Int, core: EmuBackend): SlotInfo {
        val f = slotFile(serial, slot, core)
        if (!f.exists()) return SlotInfo(slot, f, false, 0, null)
        val data = runCatching { core.readThumbnail(f.path) }.getOrNull()
        var ts = f.lastModified() / 1000
        var bmp: Bitmap? = null
        if (data != null && data.size >= 4) {
            val w = data[0]
            val h = data[1]
            val stamp = (data[2].toLong() and 0xFFFFFFFFL) or (data[3].toLong() shl 32)
            if (stamp != 0L) ts = stamp
            if (w > 0 && h > 0 && data.size >= 4 + w * h) {
                bmp = Bitmap.createBitmap(data, 4, w, w, h, Bitmap.Config.ARGB_8888)
            }
        }
        return SlotInfo(slot, f, true, ts, bmp)
    }

    /** Apaga o slot em todos os núcleos. */
    fun delete(serial: String, slot: Int) =
        listOf(DemoBackend, Pcsx2Backend).forEach { slotFile(serial, slot, it).delete() }

    companion object {
        const val AUTO_SLOT = 0
        const val MAX_SLOT = 10
    }
}
