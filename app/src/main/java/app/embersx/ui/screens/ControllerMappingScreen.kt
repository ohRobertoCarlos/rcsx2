package app.embersx.ui.screens

import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import app.embersx.EmberApp
import app.embersx.emu.GamepadMapper
import app.embersx.emu.PadButtons
import app.embersx.ui.components.HelpText
import app.embersx.ui.components.SettingsGroup
import app.embersx.ui.components.EmberOutlinedButton
import app.embersx.ui.components.EmberTextButton

/** Botões do PS2 na ordem da tela de remapeamento. */
private val PS2_BUTTONS = listOf(
    "✕ (Cruz)" to PadButtons.CROSS, "○ (Círculo)" to PadButtons.CIRCLE,
    "□ (Quadrado)" to PadButtons.SQUARE, "△ (Triângulo)" to PadButtons.TRIANGLE,
    "L1" to PadButtons.L1, "R1" to PadButtons.R1, "L2" to PadButtons.L2, "R2" to PadButtons.R2,
    "L3 (apertar o analógico esquerdo)" to PadButtons.L3, "R3 (apertar o analógico direito)" to PadButtons.R3,
    "Start" to PadButtons.START, "Select" to PadButtons.SELECT,
    "Direcional ↑" to PadButtons.UP, "Direcional ↓" to PadButtons.DOWN,
    "Direcional ←" to PadButtons.LEFT, "Direcional →" to PadButtons.RIGHT,
)

/** Remapeamento do controle físico (Bluetooth/USB): cada botão do PS2 recebe uma tecla do controle. */
@Composable
fun ControllerMappingScreen(onBack: () -> Unit) {
    val app = EmberApp.instance
    var mapping by remember { mutableStateOf(GamepadMapper.mapping) }
    var capturing by remember { mutableStateOf<Pair<String, Int>?>(null) }

    fun save(m: Map<Int, Int>) {
        mapping = m
        app.prefs.padMapping = if (m == GamepadMapper.DEFAULT) null else GamepadMapper.toJson(m)
        GamepadMapper.load(app.prefs.padMapping)
    }

    SubScreen("Controle físico", onBack) {
        HelpText(
            "Toque num botão do PS2 e aperte, no controle, o botão que deve fazer essa função. " +
                "Os analógicos e os gatilhos analógicos (L2/R2) funcionam automaticamente.",
            Modifier.padding(top = 8.dp, start = 4.dp),
        )
        SettingsGroup {
            PS2_BUTTONS.forEachIndexed { i, (label, bit) ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                val keys = mapping.filterValues { it == bit }.keys.map(GamepadMapper::keyName)
                Row(
                    Modifier.fillMaxWidth().clickable { capturing = label to bit }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(
                        keys.joinToString(" / ").ifEmpty { "—" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        EmberOutlinedButton(onClick = { save(GamepadMapper.DEFAULT) }, modifier = Modifier.padding(top = 12.dp)) {
            Text("Restaurar padrão")
        }
    }

    capturing?.let { (label, bit) ->
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        AlertDialog(
            onDismissRequest = { capturing = null },
            title = { Text(label) },
            text = {
                Box(
                    Modifier.focusRequester(focus).focusable().onPreviewKeyEvent { e ->
                        val native = e.nativeKeyEvent
                        val fromPad = (native.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                            (native.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                            (native.source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
                        if (!fromPad || native.keyCode == KeyEvent.KEYCODE_BUTTON_MODE) return@onPreviewKeyEvent false
                        if (e.type == KeyEventType.KeyDown) {
                            // Uma tecla comanda um botão só: sai de onde estava, e o botão perde as teclas antigas.
                            val next = mapping.filter { (k, v) -> k != native.keyCode && v != bit } + (native.keyCode to bit)
                            save(next)
                            capturing = null
                        }
                        true
                    },
                ) {
                    Column {
                        Text("Aperte o botão no controle…")
                        HelpText("O botão central (Home/Guide) fica reservado para abrir o menu do jogo.", Modifier.padding(top = 8.dp))
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                Row {
                    EmberTextButton(onClick = { save(mapping.filterValues { it != bit }); capturing = null }) { Text("Deixar sem tecla") }
                    EmberTextButton(onClick = { capturing = null }) { Text("Cancelar") }
                }
            },
        )
    }
}
