package app.embersx.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/**
 * Pasta de dados do app (spec §12). Fica em Android/data/app.embersx/files quando disponível,
 * o que permite ao usuário copiar saves/memory cards por um gerenciador de arquivos ou USB.
 */
class AppPaths(context: Context) {
    val root: File = context.getExternalFilesDir(null) ?: context.filesDir
    val bios = dir("bios")
    val memcards = dir("memcards")
    val states = dir("sstates")
    val cache = dir("cache")
    val covers = dir("covers")
    val gameSettings = dir("gamesettings")

    private fun dir(name: String) = File(root, name).apply { mkdirs() }

    fun statesFor(serial: String) = File(states, sanitize(serial)).apply { mkdirs() }

    companion object {
        fun sanitize(name: String) = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "desconhecido" }
    }
}

/** Configurações globais + configurações próprias por jogo (gamesettings/<serial>.json). */
class SettingsStore(private val paths: AppPaths) {
    private val globalFile = File(paths.root, "settings.json")
    private val _global = MutableStateFlow(readFile(globalFile) ?: EmuSettings())
    val global: StateFlow<EmuSettings> = _global.asStateFlow()

    fun updateGlobal(transform: (EmuSettings) -> EmuSettings) {
        val next = transform(_global.value)
        _global.value = next
        writeFile(globalFile, next)
    }

    private fun gameFile(serial: String) = File(paths.gameSettings, AppPaths.sanitize(serial) + ".json")

    fun hasGameOverride(serial: String) = gameFile(serial).exists()

    /** Configuração efetiva para um jogo: a própria, se existir, senão a global. */
    fun effectiveFor(serial: String): EmuSettings = readFile(gameFile(serial)) ?: _global.value

    fun saveGameOverride(serial: String, settings: EmuSettings) = writeFile(gameFile(serial), settings)

    fun clearGameOverride(serial: String) {
        gameFile(serial).delete()
    }

    private fun readFile(f: File): EmuSettings? = runCatching {
        if (f.exists()) EmuSettings.fromJson(JSONObject(f.readText())) else null
    }.getOrNull()

    private fun writeFile(f: File, s: EmuSettings) {
        val tmp = File(f.path + ".tmp")
        tmp.writeText(s.toJson().toString(2))
        tmp.renameTo(f)
    }
}

/** Pequenos estados do app (BIOS escolhido, pastas da biblioteca, cartões nos slots). */
class AppPrefs(context: Context) {
    private val sp = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)

    var biosPath: String?
        get() = sp.getString("bios_path", null)?.takeIf { File(it).exists() }
        set(v) = sp.edit().putString("bios_path", v).apply()

    var biosDescription: String?
        get() = sp.getString("bios_desc", null)
        set(v) = sp.edit().putString("bios_desc", v).apply()

    var libraryFolders: Set<String>
        get() = sp.getStringSet("library_folders", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("library_folders", v).apply()

    var memcardSlot1: String
        get() = sp.getString("mc_slot1", "Mcd001.ps2")!!
        set(v) = sp.edit().putString("mc_slot1", v).apply()

    /** Núcleo PCSX2: renderizador por hardware (Vulkan) em vez do software. */
    var coreHardwareRenderer: Boolean
        get() = sp.getBoolean("core_hw_renderer", true)
        set(v) = sp.edit().putBoolean("core_hw_renderer", v).apply()

    /**
     * Diagnóstico (só no build de debug): grupos de instruções do EE forçados ao interpretador no boot
     * de cada jogo (sintaxe do EERecFallback: "fpu", "fpu:mul:madd", "cop2,mmi"...). Vazio = JIT completo.
     */
    var coreRecFallback: String
        get() = if (app.embersx.BuildConfig.DEBUG) sp.getString("core_rec_fallback", "")!! else ""
        set(v) = sp.edit().putString("core_rec_fallback", v.trim()).apply()

    /** Núcleo PCSX2: modo dos VUs (Ps2Core.VuMode.name). Padrão: JIT nos dois VUs + MTVU. */
    var coreVuMode: String
        get() = sp.getString("core_vu_mode", "JIT_MTVU")!!
        set(v) = sp.edit().putString("core_vu_mode", v).apply()

    /** Última vez (ms) que cada jogo (uri) foi aberto: "Continuar jogando" na biblioteca. */
    val lastPlayed: Map<String, Long>
        get() = runCatching {
            val o = JSONObject(sp.getString("last_played", "{}")!!)
            o.keys().asSequence().associateWith { o.getLong(it) }
        }.getOrDefault(emptyMap())

    /** Procurar versão nova no GitHub uma vez por dia (Configurações → Sobre). */
    var updateCheckEnabled: Boolean
        get() = sp.getBoolean("update_check", true)
        set(v) = sp.edit().putBoolean("update_check", v).apply()

    /** Última verificação que conseguiu resposta (ms). */
    var lastUpdateCheck: Long
        get() = sp.getLong("update_last_check", 0L)
        set(v) = sp.edit().putLong("update_last_check", v).apply()

    fun markPlayed(uri: String) {
        val o = JSONObject(lastPlayed.toMutableMap().apply { put(uri, System.currentTimeMillis()) } as Map<*, *>)
        sp.edit().putString("last_played", o.toString()).apply()
    }

    /** Mapeamento do controle físico (keyCode → bit de PadButtons), JSON; vazio = padrão. */
    var padMapping: String?
        get() = sp.getString("pad_mapping", null)
        set(v) = sp.edit().putString("pad_mapping", v).apply()

    /** Posições/tamanhos dos controles na tela (TouchCustom em JSON); vazio = padrão. */
    var touchLayout: String?
        get() = sp.getString("touch_layout", null)
        set(v) = sp.edit().putString("touch_layout", v).apply()

    var memcardSlot2: String
        get() = sp.getString("mc_slot2", "Mcd002.ps2")!!
        set(v) = sp.edit().putString("mc_slot2", v).apply()

    // ---------------------------------------------------------------- interface (modo console)

    /** Modo da interface: automático (pergunta ao conectar um controle), sempre toque ou sempre console. */
    var uiModePref: app.embersx.input.UiModePref
        get() = enumPref("ui_mode", app.embersx.input.UiModePref.AUTO)
        set(v) = sp.edit().putString("ui_mode", v.name).apply()

    /** Perguntar se quer o modo console quando um controle conecta (modo automático). */
    var askConsoleOnConnect: Boolean
        get() = sp.getBoolean("ui_ask_on_connect", true)
        set(v) = sp.edit().putBoolean("ui_ask_on_connect", v).apply()

    /** Controles (InputDevice.descriptor) para os quais o usuário pediu para não perguntar de novo. */
    var ignoredControllers: Set<String>
        get() = sp.getStringSet("ui_ignored_controllers", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("ui_ignored_controllers", v).apply()

    var buttonLabelStyle: app.embersx.input.ButtonLabelStyle
        get() = enumPref("ui_button_labels", app.embersx.input.ButtonLabelStyle.AUTO)
        set(v) = sp.edit().putString("ui_button_labels", v.name).apply()

    /** Inverte confirmar (sul) e voltar (leste) nos menus. */
    var swapConfirmBack: Boolean
        get() = sp.getBoolean("ui_swap_confirm", false)
        set(v) = sp.edit().putBoolean("ui_swap_confirm", v).apply()

    /** Combinação segurada que abre o menu de pausa (além do botão Home). */
    var menuCombo: app.embersx.input.MenuCombo
        get() = enumPref("ui_menu_combo", app.embersx.input.MenuCombo.SELECT_START)
        set(v) = sp.edit().putString("ui_menu_combo", v.name).apply()

    /** Select + R1 salva e Select + L1 carrega o slot 1, sem abrir o menu. */
    var quickSaveCombos: Boolean
        get() = sp.getBoolean("ui_quick_save", false)
        set(v) = sp.edit().putBoolean("ui_quick_save", v).apply()

    // ---- Jogar na TV (segunda tela por cabo/Miracast)
    var tvOutputRes: app.embersx.emu.tv.TvOutputRes
        get() = enumPref("tv_output_res", app.embersx.emu.tv.TvOutputRes.AUTO)
        set(v) = sp.edit().putString("tv_output_res", v.name).apply()

    var tvQuality: app.embersx.emu.tv.TvQuality
        get() = enumPref("tv_quality", app.embersx.emu.tv.TvQuality.SAME)
        set(v) = sp.edit().putString("tv_quality", v.name).apply()

    var tvControlLayout: app.embersx.emu.tv.TvControlLayout
        get() = enumPref("tv_controls", app.embersx.emu.tv.TvControlLayout.AUTO)
        set(v) = sp.edit().putString("tv_controls", v.name).apply()

    /** Escurecer a tela do celular enquanto o jogo está na TV (volta ao tocar). */
    var tvDimPhone: Boolean
        get() = sp.getBoolean("tv_dim", true)
        set(v) = sp.edit().putBoolean("tv_dim", v).apply()

    /** Com uma TV conectada (segunda tela), o jogo já abre nela. */
    var tvAutoStart: Boolean
        get() = sp.getBoolean("tv_auto_start", true)
        set(v) = sp.edit().putBoolean("tv_auto_start", v).apply()

    private inline fun <reified E : Enum<E>> enumPref(key: String, default: E): E =
        sp.getString(key, null)?.let { runCatching { enumValueOf<E>(it) }.getOrNull() } ?: default
}
