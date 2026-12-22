package app.embersx.input

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Um controle físico conectado. [descriptor] é estável entre conexões do mesmo aparelho. */
data class ControllerInfo(
    val id: Int,
    val name: String,
    val vendorId: Int,
    val productId: Int,
    val descriptor: String,
)

/** Estilo dos rótulos dos botões na tela (§6.4 da especificação). */
enum class ButtonLabelStyle(val label: String) {
    AUTO("Automático"),
    XBOX("Estilo Xbox (A B X Y)"),
    NINTENDO("Estilo Nintendo (B A Y X)"),
    POSITION("Posição (sem letras)"),
    ;

    companion object {
        /** Automático: pelo fabricante do controle. Sony e desconhecidos → posição (sem os símbolos dela). */
        fun forVendor(vendorId: Int?): ButtonLabelStyle = when (vendorId) {
            0x045E -> XBOX
            0x057E -> NINTENDO
            else -> POSITION
        }

        fun resolve(pref: ButtonLabelStyle, vendorId: Int?): ButtonLabelStyle =
            if (pref == AUTO) forVendor(vendorId) else pref
    }
}

object ControllerClassifier {
    /**
     * Controle de jogo: externo, com fonte de gamepad ou joystick e com os botões A e B. Teclados e
     * controles remotos que só têm direcional não contam.
     */
    fun isController(sources: Int, isVirtual: Boolean, hasAandB: Boolean): Boolean {
        if (isVirtual) return false
        val pad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        return pad && hasAandB
    }
}

/** Controles conectados, atualizados pelo InputManager. Vive no EmberApp (vale para todas as telas). */
class ControllerMonitor(context: Context) {
    private val inputManager = context.getSystemService(Context.INPUT_SERVICE) as InputManager
    private val _controllers = MutableStateFlow<List<ControllerInfo>>(emptyList())
    val controllers: StateFlow<List<ControllerInfo>> = _controllers.asStateFlow()

    private val listener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = rescan()
        override fun onInputDeviceRemoved(deviceId: Int) = rescan()
        override fun onInputDeviceChanged(deviceId: Int) = rescan()
    }

    init {
        inputManager.registerInputDeviceListener(listener, Handler(Looper.getMainLooper()))
        rescan()
    }

    fun rescan() {
        _controllers.value = InputDevice.getDeviceIds().toList().mapNotNull { id ->
            val d = InputDevice.getDevice(id) ?: return@mapNotNull null
            val ab = d.hasKeys(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B).all { it }
            if (!ControllerClassifier.isController(d.sources, d.isVirtual, ab)) return@mapNotNull null
            ControllerInfo(id, d.name ?: "Controle", d.vendorId, d.productId, d.descriptor ?: "id:$id")
        }
    }
}
