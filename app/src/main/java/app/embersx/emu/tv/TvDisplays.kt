package app.embersx.emu.tv

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * TVs ligadas como segunda tela (cabo USB-C → HDMI ou Miracast): o Android as expõe como displays
 * da categoria PRESENTATION. Conexões e desconexões vão para o logcat (tag PS2Core).
 */
class TvDisplays(context: Context) : DisplayManager.DisplayListener {
    private val dm = context.getSystemService(DisplayManager::class.java)
    private val _displays = MutableStateFlow<List<Display>>(emptyList())
    val displays: StateFlow<List<Display>> = _displays.asStateFlow()

    fun start() {
        dm.registerDisplayListener(this, Handler(Looper.getMainLooper()))
        refresh()
        _displays.value.forEach { Log.i(TAG, "TV disponível: ${describe(it)}") }
    }

    fun stop() = dm.unregisterDisplayListener(this)

    override fun onDisplayAdded(displayId: Int) {
        refresh()
        Log.i(TAG, "Display conectado: ${dm.getDisplay(displayId)?.let(::describe) ?: "#$displayId"}")
    }

    override fun onDisplayRemoved(displayId: Int) {
        refresh()
        Log.i(TAG, "Display desconectado: #$displayId")
    }

    override fun onDisplayChanged(displayId: Int) {
        if (displayId != Display.DEFAULT_DISPLAY) refresh()
    }

    private fun refresh() {
        _displays.value = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .filter { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }
    }

    companion object {
        private const val TAG = "PS2Core"

        fun modesOf(d: Display) = d.supportedModes.map { TvMode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }

        fun describe(d: Display): String {
            val m = d.mode
            return "${d.name} (#${d.displayId}) ${m.physicalWidth}×${m.physicalHeight} @ ${"%.0f".format(m.refreshRate)} Hz, " +
                "${d.supportedModes.size} modos"
        }
    }
}

/**
 * O aparelho consegue mandar o jogo para uma TV como segunda tela? Sem fio (Miracast) só quando o
 * sistema traz o suporte: nos Samsung, o Smart View (alguns modelos saem sem ele); nos outros, a
 * opção config_enableWifiDisplay do Android. Cabo USB-C → HDMI não dá para saber antes: a TV ligada
 * aparece em TvDisplays e o recurso aparece junto.
 */
object TvSupport {
    private const val SAMSUNG_SMART_VIEW = "com.samsung.android.smartmirroring"

    fun wireless(context: Context): Boolean {
        val result = if (android.os.Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            runCatching { context.packageManager.getPackageInfo(SAMSUNG_SMART_VIEW, 0) }.isSuccess
        } else {
            val res = android.content.res.Resources.getSystem()
            val id = res.getIdentifier("config_enableWifiDisplay", "bool", "android")
            id != 0 && runCatching { res.getBoolean(id) }.getOrDefault(false)
        }
        Log.i("PS2Core", "Transmissão sem fio (Miracast): ${if (result) "disponível" else "indisponível"} neste aparelho")
        return result
    }
}
