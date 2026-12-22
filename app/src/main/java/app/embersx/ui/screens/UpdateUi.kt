package app.embersx.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.embersx.AppInfo
import app.embersx.EmberApp
import app.embersx.ui.components.HelpText
import app.embersx.ui.components.SettingsGroup
import app.embersx.ui.components.SwitchRow
import app.embersx.update.UpdateChecker
import app.embersx.update.UpdateInfo
import app.embersx.update.UpdateResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.embersx.ui.components.EmberOutlinedButton
import app.embersx.ui.components.EmberTextButton

/** Verificação automática ao abrir o app: no máximo uma vez por dia; mostra o aviso se houver versão nova. */
@Composable
fun AutoUpdateCheck() {
    val prefs = EmberApp.instance.prefs
    var found by remember { mutableStateOf<UpdateInfo?>(null) }
    LaunchedEffect(Unit) {
        if (!UpdateChecker.supported || !prefs.updateCheckEnabled) return@LaunchedEffect
        if (System.currentTimeMillis() - prefs.lastUpdateCheck < UpdateChecker.INTERVAL_MS) return@LaunchedEffect
        val result = withContext(Dispatchers.IO) { UpdateChecker.check() }
        if (result != UpdateResult.Failed) prefs.lastUpdateCheck = System.currentTimeMillis() // falhou: tenta na próxima abertura
        if (result is UpdateResult.Available) found = result.info
    }
    found?.let { info -> UpdateDialog(info, onDismiss = { found = null }) }
}

/** Aviso de versão nova: novidades e um botão que abre a página do release no navegador. */
@Composable
fun UpdateDialog(info: UpdateInfo, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nova versão: ${info.version}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HelpText("Você tem a ${AppInfo.version}. Baixe o APK na página que vai abrir e instale por cima: jogos, saves e configurações continuam.")
                if (info.notes.isNotBlank()) {
                    Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) { LegalBody(info.notes) }
                }
            }
        },
        confirmButton = { EmberTextButton(onClick = { onDismiss(); openPage(context, info.pageUrl) }) { Text("Baixar") } },
        dismissButton = { EmberTextButton(onClick = onDismiss) { Text("Agora não") } },
    )
}

/** Configurações → Sobre: liga/desliga a verificação diária e verifica na hora. */
@Composable
fun UpdateSettings() {
    if (!UpdateChecker.supported) return
    val prefs = EmberApp.instance.prefs
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(prefs.updateCheckEnabled) }
    var checking by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<UpdateInfo?>(null) }

    SettingsGroup("Atualizações") {
        SwitchRow(
            "Avisar quando sair versão nova",
            "Consulta o GitHub uma vez por dia. Nada é baixado sem você pedir.",
            enabled,
        ) { enabled = it; prefs.updateCheckEnabled = it }
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            EmberOutlinedButton(enabled = !checking, onClick = {
                checking = true
                status = null
                scope.launch {
                    val result = withContext(Dispatchers.IO) { UpdateChecker.check() }
                    checking = false
                    status = when (result) {
                        UpdateResult.UpToDate -> "Você já tem a versão mais recente (${AppInfo.version})."
                        is UpdateResult.Available -> { found = result.info; "Versão ${result.info.version} disponível." }
                        UpdateResult.Failed -> "Não foi possível verificar. Confira a conexão e tente de novo."
                    }
                    if (result != UpdateResult.Failed) prefs.lastUpdateCheck = System.currentTimeMillis()
                }
            }) { Text(if (checking) "Verificando…" else "Verificar agora") }
            status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
    found?.let { info -> UpdateDialog(info, onDismiss = { found = null }) }
}

private fun openPage(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // Sem navegador: não há o que fazer além de não travar.
    }
}
