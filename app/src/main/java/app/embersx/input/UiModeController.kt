package app.embersx.input

import app.embersx.data.AppPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Apresentação da interface. */
enum class UiMode { TOUCH, CONSOLE }

/** Preferência do usuário (Configurações → Sistema → Interface). */
enum class UiModePref(val label: String) {
    AUTO("Automático"),
    TOUCH("Sempre toque"),
    CONSOLE("Sempre console"),
}

/**
 * Regras da troca automática (§7.3), sem Android, para teste na JVM.
 *
 * - AUTO: começa no toque; um controle novo pede a troca (exceto se o usuário recusou nesta sessão
 *   ou pediu para não perguntar por aquele controle).
 * - Saiu o último controle com o console ligado pela troca automática: oferece voltar ao toque.
 */
object ModePolicy {
    data class State(
        val pref: UiModePref,
        val autoConsole: Boolean,
        val askOnConnect: Boolean,
        val ignored: Set<String>,
        val declinedThisSession: Set<String>,
    )

    data class Decision(val askSwitchFor: ControllerInfo? = null, val offerRevert: Boolean = false)

    fun mode(pref: UiModePref, autoConsole: Boolean): UiMode = when (pref) {
        UiModePref.TOUCH -> UiMode.TOUCH
        UiModePref.CONSOLE -> UiMode.CONSOLE
        UiModePref.AUTO -> if (autoConsole) UiMode.CONSOLE else UiMode.TOUCH
    }

    fun onControllersChanged(before: List<ControllerInfo>, now: List<ControllerInfo>, s: State): Decision {
        if (s.pref != UiModePref.AUTO) return Decision()
        if (s.autoConsole) {
            return Decision(offerRevert = before.isNotEmpty() && now.isEmpty())
        }
        if (!s.askOnConnect) return Decision()
        val known = before.map { it.descriptor }.toSet()
        val fresh = now.firstOrNull {
            it.descriptor !in known && it.descriptor !in s.ignored && it.descriptor !in s.declinedThisSession
        }
        return Decision(askSwitchFor = fresh)
    }
}

/** Estado do modo da interface no app inteiro (EmberApp). */
class UiModeController(private val prefs: AppPrefs, private val monitor: ControllerMonitor) {
    private val _mode = MutableStateFlow(ModePolicy.mode(prefs.uiModePref, false))
    val mode: StateFlow<UiMode> = _mode.asStateFlow()

    /** Controle recém-conectado à espera da resposta "mudar para o modo console?". */
    private val _askSwitch = MutableStateFlow<ControllerInfo?>(null)
    val askSwitch: StateFlow<ControllerInfo?> = _askSwitch.asStateFlow()

    /** Último controle saiu com o console ligado automaticamente: "voltar ao modo toque?". */
    private val _offerRevert = MutableStateFlow(false)
    val offerRevert: StateFlow<Boolean> = _offerRevert.asStateFlow()

    private val _labels = MutableStateFlow(prefs.buttonLabelStyle)
    val labels: StateFlow<ButtonLabelStyle> = _labels.asStateFlow()
    fun setLabels(v: ButtonLabelStyle) { prefs.buttonLabelStyle = v; _labels.value = v }

    private val _swap = MutableStateFlow(prefs.swapConfirmBack)
    val swap: StateFlow<Boolean> = _swap.asStateFlow()
    fun setSwap(v: Boolean) { prefs.swapConfirmBack = v; _swap.value = v }

    private var autoConsole = false
    private val declined = mutableSetOf<String>()
    private var last: List<ControllerInfo> = emptyList()

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            monitor.controllers.collect { now ->
                val d = ModePolicy.onControllersChanged(
                    last, now,
                    ModePolicy.State(prefs.uiModePref, autoConsole, prefs.askConsoleOnConnect, prefs.ignoredControllers, declined),
                )
                // Na abertura do app com um controle já conectado também pergunta (last vazio).
                last = now
                if (d.askSwitchFor != null) _askSwitch.value = d.askSwitchFor
                if (now.isEmpty()) _askSwitch.value = null
                if (d.offerRevert) _offerRevert.value = true
                if (now.isNotEmpty()) _offerRevert.value = false
            }
        }
    }

    /** Fabricante do primeiro controle conectado (rótulos automáticos). */
    val firstVendor: Int? get() = monitor.controllers.value.firstOrNull()?.vendorId

    fun answerSwitch(accept: Boolean, dontAskAgain: Boolean) {
        val c = _askSwitch.value ?: return
        _askSwitch.value = null
        if (dontAskAgain) prefs.ignoredControllers = prefs.ignoredControllers + c.descriptor
        if (accept) { autoConsole = true; refresh() } else declined += c.descriptor
    }

    fun answerRevert(revert: Boolean) {
        _offerRevert.value = false
        if (revert) useTouch()
    }

    /** Escolha explícita nas configurações. */
    fun setPref(pref: UiModePref) {
        prefs.uiModePref = pref
        if (pref != UiModePref.AUTO) autoConsole = false
        refresh()
    }

    /** "Usar modo toque" (barra que aparece ao tocar a tela no modo console). */
    fun useTouch() {
        if (prefs.uiModePref == UiModePref.CONSOLE) prefs.uiModePref = UiModePref.AUTO
        autoConsole = false
        refresh()
    }

    /** Atalho "Modo console" do menu da biblioteca. */
    fun useConsole() {
        if (prefs.uiModePref == UiModePref.TOUCH) prefs.uiModePref = UiModePref.AUTO
        autoConsole = true
        refresh()
    }

    private fun refresh() { _mode.value = ModePolicy.mode(prefs.uiModePref, autoConsole) }
}
