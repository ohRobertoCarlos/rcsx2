package app.embersx.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import app.embersx.EmberApp

/**
 * Perguntas da troca automática de modo (especificação §7.3): "controle conectado, mudar para o modo
 * console?" e "controle desconectado, voltar ao modo toque?". Quem chama decide quando mostrar (no
 * jogo, só com o menu de pausa aberto).
 */
@Composable
fun ModePrompts() {
    val app = EmberApp.instance
    val ask by app.uiMode.askSwitch.collectAsState()
    val revert by app.uiMode.offerRevert.collectAsState()
    ask?.let { controller ->
        var dontAsk by remember(controller.descriptor) { mutableStateOf(false) }
        EmberDialog(
            title = "Controle conectado",
            text = "${controller.name}. Mudar para o modo console? A interface fica em tela cheia e é toda usada pelo controle.",
            confirm = DialogButton("Mudar") { app.uiMode.answerSwitch(accept = true, dontAskAgain = dontAsk) },
            dismiss = DialogButton("Agora não") { app.uiMode.answerSwitch(accept = false, dontAskAgain = dontAsk) },
            onDismissRequest = { app.uiMode.answerSwitch(accept = false, dontAskAgain = dontAsk) },
            focusConfirm = true, // quem acabou de conectar um controle provavelmente quer usá-lo
            extra = {
                Row(
                    Modifier.fillMaxWidth().toggleable(dontAsk, role = Role.Checkbox) { dontAsk = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = dontAsk, onCheckedChange = null)
                    Text("Não perguntar de novo para este controle", style = MaterialTheme.typography.bodyMedium)
                }
            },
        )
    }
    if (revert && ask == null) {
        EmberDialog(
            title = "Controle desconectado",
            text = "Voltar ao modo toque?",
            confirm = DialogButton("Voltar ao toque") { app.uiMode.answerRevert(true) },
            dismiss = DialogButton("Manter o console") { app.uiMode.answerRevert(false) },
            onDismissRequest = { app.uiMode.answerRevert(false) },
            focusConfirm = true,
        )
    }
}
