package app.embersx.emu

import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import app.embersx.NativeBridge
import kotlin.math.abs
import kotlin.math.max

/** Bits iguais a ember::PadButton (core/common.h). */
object PadButtons {
    const val SELECT = 1 shl 0
    const val L3 = 1 shl 1
    const val R3 = 1 shl 2
    const val START = 1 shl 3
    const val UP = 1 shl 4
    const val RIGHT = 1 shl 5
    const val DOWN = 1 shl 6
    const val LEFT = 1 shl 7
    const val L2 = 1 shl 8
    const val R2 = 1 shl 9
    const val L1 = 1 shl 10
    const val R1 = 1 shl 11
    const val TRIANGLE = 1 shl 12
    const val CIRCLE = 1 shl 13
    const val CROSS = 1 shl 14
    const val SQUARE = 1 shl 15
}

/**
 * Junta a entrada do controle físico e dos controles na tela num único DualShock 2 virtual
 * (porta 1) e envia ao core só quando algo muda.
 */
class PadInput(
    /** Para onde vai o estado do pad (porta 1): por padrão o núcleo demo (libembersx). */
    private val sink: (buttons: Int, lx: Float, ly: Float, rx: Float, ry: Float) -> Unit =
        { b, lx, ly, rx, ry -> NativeBridge.setPadState(0, b, lx, ly, rx, ry) },
) {
    private var keyButtons = 0
    private var hatButtons = 0
    private var triggerButtons = 0
    var touchButtons = 0
        set(v) { if (field != v) { field = v; push() } }

    private val padAxes = FloatArray(4)    // lx, ly, rx, ry do controle físico
    private val touchAxes = FloatArray(4)  // dos analógicos na tela
    private var lastSent = -1
    private val lastAxes = FloatArray(4) { Float.NaN }

    fun setTouchStick(right: Boolean, x: Float, y: Float) {
        val i = if (right) 2 else 0
        touchAxes[i] = x
        touchAxes[i + 1] = y
        push()
    }

    /** Retorna true se o evento foi consumido. */
    fun onKey(event: KeyEvent): Boolean {
        val bit = GamepadMapper.buttonFor(event.keyCode)
        if (bit == 0) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> keyButtons = keyButtons or bit
            KeyEvent.ACTION_UP -> keyButtons = keyButtons and bit.inv()
        }
        push()
        return true
    }

    fun onMotion(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_MOVE) return false
        val dev = event.device ?: return false
        fun axis(a: Int): Float {
            val range = dev.getMotionRange(a, event.source) ?: return 0f
            val v = event.getAxisValue(a)
            val dead = max(range.flat, 0.12f)
            return if (abs(v) < dead) 0f else v
        }
        padAxes[0] = axis(MotionEvent.AXIS_X)
        padAxes[1] = axis(MotionEvent.AXIS_Y)
        // Analógico direito: Z/RZ na maioria dos controles; RX/RY em alguns (ex.: alguns 8BitDo).
        val z = axis(MotionEvent.AXIS_Z)
        val rz = axis(MotionEvent.AXIS_RZ)
        if (z != 0f || rz != 0f) {
            padAxes[2] = z
            padAxes[3] = rz
        } else {
            padAxes[2] = axis(MotionEvent.AXIS_RX)
            padAxes[3] = axis(MotionEvent.AXIS_RY)
        }
        val lt = max(axis(MotionEvent.AXIS_LTRIGGER), axis(MotionEvent.AXIS_BRAKE))
        val rt = max(axis(MotionEvent.AXIS_RTRIGGER), axis(MotionEvent.AXIS_GAS))
        triggerButtons = (if (lt > 0.5f) PadButtons.L2 else 0) or (if (rt > 0.5f) PadButtons.R2 else 0)
        val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        hatButtons = (if (hx < -0.5f) PadButtons.LEFT else 0) or (if (hx > 0.5f) PadButtons.RIGHT else 0) or
            (if (hy < -0.5f) PadButtons.UP else 0) or (if (hy > 0.5f) PadButtons.DOWN else 0)
        push()
        return true
    }

    fun reset() {
        keyButtons = 0; hatButtons = 0; triggerButtons = 0; touchButtons = 0
        padAxes.fill(0f); touchAxes.fill(0f)
        push()
    }

    private fun push() {
        val buttons = keyButtons or hatButtons or triggerButtons or touchButtons
        val axes = FloatArray(4) { i -> if (abs(touchAxes[i]) > abs(padAxes[i])) touchAxes[i] else padAxes[i] }
        if (buttons == lastSent && axes.contentEquals(lastAxes)) return
        lastSent = buttons
        axes.copyInto(lastAxes)
        sink(buttons, axes[0], axes[1], axes[2], axes[3])
    }
}

object GamepadMapper {
    fun isGamepad(event: InputEvent): Boolean {
        val s = event.source
        return (s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            ((s and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD && event.device?.isVirtual == false)
    }

    /** Layout posicional (padrão Xbox/Android): A=baixo, B=direita, X=esquerda, Y=cima. */
    val DEFAULT: Map<Int, Int> = mapOf(
        KeyEvent.KEYCODE_BUTTON_A to PadButtons.CROSS,
        KeyEvent.KEYCODE_BUTTON_B to PadButtons.CIRCLE,
        KeyEvent.KEYCODE_BUTTON_X to PadButtons.SQUARE,
        KeyEvent.KEYCODE_BUTTON_Y to PadButtons.TRIANGLE,
        KeyEvent.KEYCODE_BUTTON_L1 to PadButtons.L1,
        KeyEvent.KEYCODE_BUTTON_R1 to PadButtons.R1,
        KeyEvent.KEYCODE_BUTTON_L2 to PadButtons.L2,
        KeyEvent.KEYCODE_BUTTON_R2 to PadButtons.R2,
        KeyEvent.KEYCODE_BUTTON_THUMBL to PadButtons.L3,
        KeyEvent.KEYCODE_BUTTON_THUMBR to PadButtons.R3,
        KeyEvent.KEYCODE_BUTTON_START to PadButtons.START,
        KeyEvent.KEYCODE_BUTTON_SELECT to PadButtons.SELECT,
        KeyEvent.KEYCODE_BACK to PadButtons.SELECT,
        KeyEvent.KEYCODE_DPAD_UP to PadButtons.UP,
        KeyEvent.KEYCODE_DPAD_DOWN to PadButtons.DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT to PadButtons.LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT to PadButtons.RIGHT,
    )

    /** Mapeamento em uso (keyCode → bit). Remapeável em Configurações → Controles. */
    @Volatile
    var mapping: Map<Int, Int> = DEFAULT
        private set

    fun load(json: String?) {
        mapping = parse(json) ?: DEFAULT
    }

    fun parse(json: String?): Map<Int, Int>? = json?.let {
        runCatching {
            val o = org.json.JSONObject(it)
            o.keys().asSequence().associate { k -> k.toInt() to o.getInt(k) }
        }.getOrNull()
    }

    fun toJson(m: Map<Int, Int>): String =
        org.json.JSONObject().apply { m.forEach { (k, v) -> put(k.toString(), v) } }.toString()

    fun buttonFor(keyCode: Int): Int = mapping[keyCode] ?: 0

    /** Nome curto de uma tecla para a interface ("BUTTON_A" → "A"). */
    fun keyName(keyCode: Int): String =
        KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_").removePrefix("BUTTON_").replace('_', ' ')
}
