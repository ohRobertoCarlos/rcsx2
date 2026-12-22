package app.embersx.input

import android.view.KeyEvent

/**
 * Ações da interface vindas do controle (modo console e menus). O mapeamento é fixo: não usa o
 * remapeamento do jogo (GamepadMapper), para um remapeamento errado não deixar o usuário sem navegar.
 */
enum class UiAction {
    UP, DOWN, LEFT, RIGHT,
    CONFIRM, BACK, OPTIONS, SECONDARY,
    TAB_PREV, TAB_NEXT, PAGE_PREV, PAGE_NEXT,
    START, SELECT,
    ;

    val isDirection get() = this == UP || this == DOWN || this == LEFT || this == RIGHT
}

/** Botões do controle → ações da UI. Os botões de ação são nomeados pela posição (A = sul). */
object UiKeyMap {
    fun action(keyCode: Int, swapConfirm: Boolean = false): UiAction? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> UiAction.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> UiAction.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> UiAction.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> UiAction.RIGHT
        KeyEvent.KEYCODE_BUTTON_A -> if (swapConfirm) UiAction.BACK else UiAction.CONFIRM
        KeyEvent.KEYCODE_BUTTON_B -> if (swapConfirm) UiAction.CONFIRM else UiAction.BACK
        KeyEvent.KEYCODE_BUTTON_Y -> UiAction.OPTIONS
        KeyEvent.KEYCODE_BUTTON_X -> UiAction.SECONDARY
        KeyEvent.KEYCODE_BUTTON_L1 -> UiAction.TAB_PREV
        KeyEvent.KEYCODE_BUTTON_R1 -> UiAction.TAB_NEXT
        KeyEvent.KEYCODE_BUTTON_L2 -> UiAction.PAGE_PREV
        KeyEvent.KEYCODE_BUTTON_R2 -> UiAction.PAGE_NEXT
        KeyEvent.KEYCODE_BUTTON_START -> UiAction.START
        KeyEvent.KEYCODE_BUTTON_SELECT -> UiAction.SELECT
        else -> null
    }

    /** Tecla de direção que o Compose entende (navegação de foco). */
    fun directionKey(action: UiAction): Int = when (action) {
        UiAction.UP -> KeyEvent.KEYCODE_DPAD_UP
        UiAction.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
        UiAction.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
        UiAction.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
        else -> error("não é direção: $action")
    }
}

/**
 * Analógico ou direcional por eixo (hat) → uma direção por vez, com zona morta e repetição ao segurar.
 * Puro: quem chama informa o tempo, e [poll] diz quando repetir.
 */
class StickNavigator(
    private val deadZone: Float = 0.5f,
    private val initialDelayMs: Long = 400,
    private val repeatMs: Long = 80,
) {
    var direction: UiAction? = null
        private set
    private var nextRepeatAt = 0L

    /** Novo valor dos eixos. Devolve a direção recém-pressionada (para disparar já) ou null. */
    fun update(x: Float, y: Float, nowMs: Long): UiAction? {
        val next = directionOf(x, y, deadZone)
        if (next == direction) return null
        direction = next
        if (next == null) return null
        nextRepeatAt = nowMs + initialDelayMs
        return next
    }

    /** Chamado periodicamente enquanto há direção: devolve a direção quando é hora de repetir. */
    fun poll(nowMs: Long): UiAction? {
        val d = direction ?: return null
        if (nowMs < nextRepeatAt) return null
        nextRepeatAt = nowMs + repeatMs
        return d
    }

    fun reset() { direction = null }

    companion object {
        /** Eixo dominante fora da zona morta. */
        fun directionOf(x: Float, y: Float, deadZone: Float): UiAction? {
            val ax = kotlin.math.abs(x)
            val ay = kotlin.math.abs(y)
            if (ax < deadZone && ay < deadZone) return null
            return if (ax >= ay) (if (x > 0) UiAction.RIGHT else UiAction.LEFT)
            else (if (y > 0) UiAction.DOWN else UiAction.UP)
        }
    }
}

/** Combinação de botões para abrir o menu de pausa dentro do jogo. */
enum class MenuCombo(val label: String, val keys: Set<Int>) {
    SELECT_START("Select + Start", setOf(KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_START)),
    L3_R3("L3 + R3", setOf(KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR)),
    NONE("Só o botão Home", emptySet()),
}

/**
 * Detecta uma combinação segurada (por exemplo Select + Start). Não engole os botões: eles seguem
 * para o jogo; quem chama só dispara a ação quando [onKey] avisa que a combinação está completa e
 * continua segurada por [holdMs] (conferido com [heldLongEnough]).
 */
class ComboDetector(private val keys: Set<Int>, private val holdMs: Long = 500) {
    private val down = mutableSetOf<Int>()
    private var completeSince = -1L
    private var fired = false

    /** Atualiza o estado. Devolve true quando a combinação acaba de ficar completa. */
    fun onKey(keyCode: Int, pressed: Boolean, nowMs: Long): Boolean {
        if (keys.isEmpty() || keyCode !in keys) return false
        if (pressed) down += keyCode else down -= keyCode
        val complete = down.containsAll(keys)
        if (!complete) { completeSince = -1L; fired = false; return false }
        if (completeSince < 0) { completeSince = nowMs; return true }
        return false
    }

    /** True uma única vez, quando a combinação está segurada há [holdMs]. */
    fun heldLongEnough(nowMs: Long): Boolean {
        if (completeSince < 0 || fired || nowMs - completeSince < holdMs) return false
        fired = true
        return true
    }

    fun reset() { down.clear(); completeSince = -1L; fired = false }
}
