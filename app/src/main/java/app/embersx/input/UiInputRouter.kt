package app.embersx.input

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import app.embersx.EmberApp
import app.embersx.emu.GamepadMapper

/**
 * O Compose só deixa focar um clickable fora do "modo toque" (Focusability.SystemDefined). Quem tira a
 * janela desse modo é o ViewRootImpl, ao ver uma tecla de direção real; as que o roteador sintetiza
 * (hat, analógico, A → DPAD_CENTER) não passam por lá. Sem isto a moldura de foco nunca aparece.
 */
object TouchModeExit {
    /** true se a janela estava em modo toque e saiu agora. */
    fun leave(view: View): Boolean {
        if (!view.isInTouchMode) return false
        val root = view.rootView
        (root.findFocus() ?: root).requestFocusFromTouch()
        return true
    }
}

/** Pilha de quem quer ouvir as ações da UI que não são foco/clique (abas, opções, busca...). */
class UiActionDispatcher {
    private val handlers = mutableListOf<(UiAction) -> Boolean>()
    fun register(h: (UiAction) -> Boolean) { handlers += h }
    fun unregister(h: (UiAction) -> Boolean) { handlers -= h }
    /** O último registrado (a tela ou painel mais à frente) tem prioridade. */
    fun dispatch(a: UiAction): Boolean = handlers.asReversed().toList().any { it(a) }
}

val LocalUiActions = staticCompositionLocalOf { UiActionDispatcher() }

/** Ouve ações do controle enquanto estiver na composição. Devolva true para consumir. */
@Composable
fun UiActionHandler(enabled: Boolean = true, onAction: (UiAction) -> Boolean) {
    val dispatcher = LocalUiActions.current
    val latest by rememberUpdatedState(onAction)
    DisposableEffect(dispatcher, enabled) {
        if (!enabled) return@DisposableEffect onDispose { }
        val h: (UiAction) -> Boolean = { latest(it) }
        dispatcher.register(h)
        onDispose { dispatcher.unregister(h) }
    }
}

/**
 * Traduz o controle para a interface Compose de uma Activity:
 * - direcional: segue como está (o Compose move o foco);
 * - confirmar: vira DPAD_CENTER (o clickable do Compose clica);
 * - voltar: onBackPressed (os BackHandler da tela decidem);
 * - analógico e hat: viram direcional, com repetição ao segurar;
 * - o resto (L1/R1, Y, X, Start, Select...) vai para o [dispatcher].
 */
class UiInputRouter(
    private val activity: ComponentActivity,
    val dispatcher: UiActionDispatcher,
    private val superDispatch: (KeyEvent) -> Boolean,
) {
    private val stick = StickNavigator()
    private val handler = Handler(Looper.getMainLooper())
    private val repeater = object : Runnable {
        override fun run() {
            val d = stick.poll(SystemClock.uptimeMillis())
            if (d != null) sendDirection(d)
            if (stick.direction != null) handler.postDelayed(this, 20)
        }
    }

    /** null = não é do controle; quem chama segue com o despacho normal. */
    fun onKey(e: KeyEvent): Boolean? {
        if (!GamepadMapper.isGamepad(e)) return null
        val action = UiKeyMap.action(e.keyCode, EmberApp.instance.uiMode.swap.value) ?: return null
        // Primeira tecla depois de um toque: só sai do modo toque (como o Android faz com o direcional),
        // para não clicar no que o Compose focar sozinho.
        if (e.action == KeyEvent.ACTION_DOWN && TouchModeExit.leave(activity.window.decorView) &&
            (action.isDirection || action == UiAction.CONFIRM)) return true
        when {
            action.isDirection -> return null
            action == UiAction.CONFIRM -> superDispatch(
                KeyEvent(e.downTime, e.eventTime, e.action, KeyEvent.KEYCODE_DPAD_CENTER, e.repeatCount,
                    e.metaState, e.deviceId, e.scanCode, e.flags, InputDevice.SOURCE_DPAD),
            )
            action == UiAction.BACK -> if (e.action == KeyEvent.ACTION_UP) activity.onBackPressedDispatcher.onBackPressed()
            e.action == KeyEvent.ACTION_DOWN && (e.repeatCount == 0 || action == UiAction.PAGE_PREV || action == UiAction.PAGE_NEXT) ->
                dispatcher.dispatch(action)
        }
        return true
    }

    fun onMotion(e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_MOVE || !GamepadMapper.isGamepad(e)) return false
        if ((e.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK) return false
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val hat = hx != 0f || hy != 0f
        // Direcional (hat) e analógico esquerdo movem a seleção; o analógico direito rola a tela.
        val (x, y) = if (hat) hx to hy else e.getAxisValue(MotionEvent.AXIS_X) to e.getAxisValue(MotionEvent.AXIS_Y)
        // Analógico direito: Z/RZ na maioria dos controles; RX/RY em alguns (como em PadInput).
        val z = e.getAxisValue(MotionEvent.AXIS_Z)
        val rz = e.getAxisValue(MotionEvent.AXIS_RZ)
        val ry = if (abs(z) > 0.01f || abs(rz) > 0.01f) rz else e.getAxisValue(MotionEvent.AXIS_RY)
        setScroll(if (abs(ry) > SCROLL_DEAD_ZONE) ry else 0f)
        val fresh = stick.update(x, y, SystemClock.uptimeMillis())
        if (fresh != null) {
            if (!TouchModeExit.leave(activity.window.decorView)) sendDirection(fresh)
            handler.removeCallbacks(repeater)
            handler.postDelayed(repeater, 20)
        }
        if (stick.direction == null) handler.removeCallbacks(repeater)
        return true
    }

    // ---- rolagem pelo analógico: vira "roda do mouse" no meio da tela, que todo verticalScroll/LazyColumn entende

    private var scrollSpeed = 0f
    private val scroller = object : Runnable {
        override fun run() {
            if (scrollSpeed == 0f) return
            sendScroll(scrollSpeed)
            handler.postDelayed(this, 16)
        }
    }

    private fun setScroll(v: Float) {
        val was = scrollSpeed
        scrollSpeed = v
        if (v != 0f && was == 0f) { handler.removeCallbacks(scroller); handler.post(scroller) }
        if (v == 0f) handler.removeCallbacks(scroller)
    }

    private fun sendScroll(axisY: Float) {
        val root = activity.window.decorView
        if (root.width == 0) return
        // Curva quadrática: inclinar pouco rola devagar; até ~1 "clique" de roda por quadro no máximo.
        val amount = -axisY * abs(axisY) * SCROLL_PER_FRAME
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val coords = MotionEvent.PointerCoords().apply {
            x = root.width / 2f; y = root.height * 0.55f
            setAxisValue(MotionEvent.AXIS_VSCROLL, amount)
        }
        val now = SystemClock.uptimeMillis()
        val ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, arrayOf(props), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        root.dispatchGenericMotionEvent(ev)
        ev.recycle()
    }

    private companion object {
        const val SCROLL_DEAD_ZONE = 0.3f
        const val SCROLL_PER_FRAME = 0.6f
    }

    fun reset() {
        stick.reset()
        handler.removeCallbacks(repeater)
        setScroll(0f)
    }

    private fun sendDirection(d: UiAction) {
        val now = SystemClock.uptimeMillis()
        val code = UiKeyMap.directionKey(d)
        superDispatch(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, -1, 0, 0, InputDevice.SOURCE_DPAD))
        superDispatch(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, 0, -1, 0, 0, InputDevice.SOURCE_DPAD))
    }
}
