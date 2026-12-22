package app.embersx

import android.app.Application
import app.embersx.core.Ps2Core
import app.embersx.data.AppPaths
import app.embersx.data.AppPrefs
import app.embersx.data.BiosManager
import app.embersx.data.GameLibrary
import app.embersx.data.MemoryCardManager
import app.embersx.data.SaveStateManager
import app.embersx.data.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import kotlin.concurrent.thread

/** Contêiner simples de dependências (sem framework de DI, para manter o app leve). */
class EmberApp : Application() {
    lateinit var paths: AppPaths private set
    lateinit var prefs: AppPrefs private set
    lateinit var privacy: app.embersx.data.PrivacyStore private set
    lateinit var settings: SettingsStore private set
    lateinit var bios: BiosManager private set
    lateinit var library: GameLibrary private set
    lateinit var memoryCards: MemoryCardManager private set
    lateinit var saveStates: SaveStateManager private set
    lateinit var controllers: app.embersx.input.ControllerMonitor private set
    lateinit var uiMode: app.embersx.input.UiModeController private set

    /** TVs conectadas como segunda tela (cabo/Miracast): ícone da biblioteca e tela de jogo. */
    val tvDisplays by lazy { app.embersx.emu.tv.TvDisplays(this).also { it.start() } }

    /** O aparelho transmite sem fio (Miracast)? Sem isso, "Jogar na TV" só aparece com uma TV no cabo. */
    val tvWireless by lazy { app.embersx.emu.tv.TvSupport.wireless(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        paths = AppPaths(this)
        prefs = AppPrefs(this)
        privacy = app.embersx.data.PrivacyStore(this)
        app.embersx.telemetry.Telemetry.init(this, privacy)
        app.embersx.emu.GamepadMapper.load(prefs.padMapping)
        settings = SettingsStore(paths)
        bios = BiosManager(this, paths, prefs)
        library = GameLibrary(this, paths, prefs)
        memoryCards = MemoryCardManager(this, paths, prefs)
        saveStates = SaveStateManager(paths)
        controllers = app.embersx.input.ControllerMonitor(this)
        uiMode = app.embersx.input.UiModeController(prefs, controllers)
        initializeCore()
    }

    private val _coreStatus = MutableStateFlow("Núcleo PCSX2: inicializando…")
    /** Estado do core do PCSX2 (M0.2), mostrado nas configurações. */
    val coreStatus: StateFlow<String> = _coreStatus

    private fun initializeCore() {
        if (!Ps2Core.available) {
            _coreStatus.value = "Núcleo PCSX2: libcore.so ausente (${Ps2Core.loadError?.message})"
            return
        }
        thread(name = "ps2core-init") { coreInit.run() }
    }

    /** Inicialização do núcleo PCSX2 (extrai os recursos e sobe a thread da CPU), uma vez só. */
    private val coreInit = java.util.concurrent.FutureTask<String?> {
        if (!Ps2Core.available) return@FutureTask "libcore.so ausente (${Ps2Core.loadError?.message})"
        val dataDir = File(paths.root, "pcsx2")
        val resources = File(dataDir, "resources")
        val err = app.embersx.core.Pcsx2Resources.ensureExtracted(this, resources)
            ?: Ps2Core.initialize(dataDir.path, resources.path, cacheDir.path)
        _coreStatus.value = if (err == null) "Núcleo PCSX2 ${Ps2Core.version()}: inicializado"
        else "Núcleo PCSX2 ${Ps2Core.version()}: falhou — $err"
        err
    }

    /** Espera a inicialização do núcleo PCSX2; null = pronto. Fora da thread de UI. */
    fun awaitCore(): String? {
        if (!coreInit.isDone) coreInit.run() // no-op se já está rodando em outra thread
        return coreInit.get()
    }

    companion object {
        lateinit var instance: EmberApp private set
    }
}
