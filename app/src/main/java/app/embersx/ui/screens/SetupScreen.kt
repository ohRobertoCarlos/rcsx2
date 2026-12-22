package app.embersx.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.embersx.AppInfo
import app.embersx.EmberApp
import kotlinx.coroutines.launch
import app.embersx.ui.components.EmberButton

/** Assistente inicial: pede o BIOS do próprio console do usuário e o valida. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(onDone: () -> Unit, onBack: (() -> Unit)? = null) {
    val app = EmberApp.instance
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var success by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val r = runCatching { app.bios.import(uri) }.getOrNull()
            busy = false
            success = r?.valid == true
            message = when {
                r == null -> "Falha ao importar o arquivo."
                r.valid -> "BIOS reconhecido: ${r.description}"
                else -> r.error
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (onBack == null) "" else "BIOS") },
            navigationIcon = {
                if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
            },
        )
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (onBack == null) {
                    Text("Bem-vindo ao ${AppInfo.name}", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Dois passos para começar: 1) escolher o BIOS do seu console; 2) escolher a pasta dos seus jogos.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                Text(
                    "O BIOS é o sistema do console e é necessário para jogar. Por questões legais o app não inclui nem " +
                        "indica onde baixar BIOS ou jogos: faça o dump do BIOS do seu próprio console " +
                        "(existem ferramentas homebrew para isso) e copie o arquivo (~4 MB) para o aparelho.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                app.bios.currentDescription?.let {
                    Card { Text("BIOS atual: $it", Modifier.padding(16.dp)) }
                }
                EmberButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) {
                    Text("Selecionar arquivo de BIOS")
                }
                if (busy) CircularProgressIndicator()
                message?.let {
                    Text(
                        it,
                        color = if (success) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                    )
                }
                if (success) {
                    Spacer(Modifier.height(8.dp))
                    EmberButton(onClick = onDone) { Text(if (onBack == null) "Continuar: escolher os jogos" else "Concluir") }
                }
            }
        }
    }
}
