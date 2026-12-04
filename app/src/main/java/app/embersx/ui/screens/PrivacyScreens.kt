package app.embersx.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.embersx.AppInfo
import app.embersx.BuildConfig
import app.embersx.EmberApp
import app.embersx.telemetry.Telemetry
import app.embersx.ui.components.HelpText
import app.embersx.ui.components.SettingsGroup
import app.embersx.ui.components.SwitchRow
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Documentos legais em assets/legal (Markdown simples; {APP} e {CONTATO} vêm do gradle.properties). */
enum class LegalDoc(val title: String, val asset: String) {
    TERMS("Termos de Uso", "legal/termos.md"),
    PRIVACY("Política de Privacidade", "legal/privacidade.md"),
}

@Composable
private fun legalText(doc: LegalDoc): String {
    val context = LocalContext.current
    return remember(doc) {
        val contact = BuildConfig.PRIVACY_CONTACT.ifEmpty { "Contato do responsável: a definir (app.privacyContact no gradle.properties)." }
        runCatching { context.assets.open(doc.asset).bufferedReader().readText() }.getOrDefault("")
            .let { selectVariant(it, BuildConfig.TELEMETRY_ENABLED) }
            .replace("{APP}", AppInfo.name)
            .replace("{CONTATO}", contact)
    }
}

/**
 * Os textos legais têm trechos para cada configuração do build: linhas entre `[[com-coleta]]` e
 * `[[/com-coleta]]` só valem com a telemetria ligada; entre `[[sem-coleta]]` e `[[/sem-coleta]]`, só desligada.
 */
fun selectVariant(text: String, telemetry: Boolean): String {
    var keep = true
    return text.lines().filter { line ->
        when (line.trim()) {
            "[[com-coleta]]" -> { keep = telemetry; false }
            "[[sem-coleta]]" -> { keep = !telemetry; false }
            "[[/com-coleta]]", "[[/sem-coleta]]" -> { keep = true; false }
            else -> keep
        }
    }.joinToString("\n")
}

/** Renderiza o Markdown simples dos textos legais: # título, ## seção, - item, parágrafos. */
@Composable
fun LegalBody(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        text.lines().forEach { raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("## ") -> Text(line.drop(3), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                line.startsWith("# ") -> Text(line.drop(2), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                line.startsWith("- ") -> Row {
                    Text("•  ", style = MaterialTheme.typography.bodyMedium)
                    Text(line.drop(2), style = MaterialTheme.typography.bodyMedium)
                }
                else -> Text(line, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Tela de um documento legal. */
@Composable
fun LegalScreen(doc: LegalDoc, onBack: () -> Unit) {
    val text = legalText(doc)
    SubScreen(doc.title, onBack) {
        Spacer(Modifier.padding(top = 8.dp))
        LegalBody(text)
    }
}

/**
 * Primeiro uso: aceite dos Termos e da Política (obrigatório) e, à parte, a escolha de compartilhar
 * dados (desligada por padrão: o consentimento tem de ser uma ação da pessoa).
 */
@Composable
fun ConsentScreen(onDone: () -> Unit) {
    val app = EmberApp.instance
    var accepted by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf<LegalDoc?>(null) }

    reading?.let { doc ->
        LegalScreen(doc, onBack = { reading = null })
        return
    }

    Scaffold { pad ->
        Box(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 600.dp).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Bem-vindo ao ${AppInfo.name}", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Antes de começar, leia e aceite os Termos de Uso e a Política de Privacidade.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { reading = LegalDoc.TERMS }) { Text("Termos de Uso") }
                    OutlinedButton(onClick = { reading = LegalDoc.PRIVACY }) { Text("Privacidade") }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { accepted = !accepted },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = accepted, onCheckedChange = { accepted = it })
                    Text("Li e aceito os Termos de Uso e a Política de Privacidade.", style = MaterialTheme.typography.bodyMedium)
                }
                if (BuildConfig.TELEMETRY_ENABLED) {
                    SettingsGroup("Opcional") {
                        SwitchRow(
                            "Compartilhar dados de uso e erros",
                            "Anônimos: modelo do aparelho, desempenho, tempo jogado, código do jogo e erros. " +
                                "Ajuda a encontrar e corrigir problemas. Dá para mudar depois em Configurações → Privacidade e dados.",
                            share,
                        ) { share = it }
                    }
                }
                Button(
                    onClick = {
                        app.privacy.accept(shareData = share)
                        onDone()
                    },
                    enabled = accepted,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Continuar") }
            }
        }
    }
}

/** Configurações → Privacidade e dados. */
@Composable
fun PrivacySettings(onOpenDoc: (LegalDoc) -> Unit) {
    val app = EmberApp.instance
    var share by remember { mutableStateOf(app.privacy.shareUsageData) }
    var installId by remember { mutableStateOf(app.privacy.installId) }
    var pending by remember { mutableStateOf(Telemetry.pendingCount()) }
    var preview by remember { mutableStateOf<String?>(null) }
    var loadingPreview by remember { mutableStateOf(false) }

    if (!BuildConfig.TELEMETRY_ENABLED) {
        SettingsGroup("Seus dados") {
            Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Nenhum dado sai do aparelho", style = MaterialTheme.typography.bodyLarge)
                HelpText("Esta versão não coleta nem envia dados de uso ou erros.")
                AcceptedAt(app.privacy.acceptedAt)
            }
        }
        LegalDocsGroup(onOpenDoc)
        return
    }

    SettingsGroup("Compartilhamento") {
        SwitchRow(
            "Compartilhar dados de uso e erros",
            if (share) "Ligado: dados técnicos anônimos são enviados para ajudar a corrigir problemas"
            else "Desligado: nada sai do aparelho",
            share,
        ) { on ->
            share = on
            app.privacy.shareUsageData = on
            if (!on) {
                Telemetry.clearQueue() // revogar o consentimento descarta o que ainda não foi enviado
                pending = 0
            }
        }
        HelpText(
            "Enviado: modelo do aparelho, chip, GPU, RAM, núcleos da CPU, versão do Android e do app; código do jogo " +
                "(ex.: SLUS-21358); tempo jogado, FPS e velocidade; configurações de emulação; erros e travamentos. " +
                "Nunca: nomes de arquivos ou pastas, contas, localização ou o ID do aparelho.",
            Modifier.padding(bottom = 10.dp),
        )
        if (BuildConfig.TELEMETRY_URL.isEmpty()) {
            HelpText("Esta versão não tem servidor configurado: mesmo ligado, os dados ficam só no aparelho.", Modifier.padding(bottom = 10.dp))
        }
    }
    SettingsGroup("Seus dados") {
        Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Identificador desta instalação", style = MaterialTheme.typography.bodyLarge)
            Text(installId, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            HelpText("Aleatório, não identifica o aparelho. Informe-o para pedir a exclusão dos dados já enviados.")
            TextButton(onClick = { installId = app.privacy.newInstallId() }) { Text("Gerar novo identificador") }
            AcceptedAt(app.privacy.acceptedAt)
            Text("Eventos aguardando envio: $pending", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !loadingPreview, onClick = { loadingPreview = true }) { Text("Ver dados") }
                OutlinedButton(enabled = pending > 0, onClick = { Telemetry.clearQueue(); pending = 0 }) { Text("Apagar pendentes") }
            }
        }
    }
    LegalDocsGroup(onOpenDoc)

    if (loadingPreview) {
        androidx.compose.runtime.LaunchedEffect(Unit) {
            preview = withContext(Dispatchers.IO) { Telemetry.preview() }
            loadingPreview = false
        }
    }
    preview?.let { json ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("Dados que seriam enviados") },
            text = {
                Box(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                    Text(json, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            },
            confirmButton = { TextButton(onClick = { preview = null }) { Text("Fechar") } },
        )
    }
}

@Composable
private fun AcceptedAt(millis: Long) {
    if (millis <= 0) return
    val aceite = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))
    Text("Termos aceitos em $aceite", style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun LegalDocsGroup(onOpenDoc: (LegalDoc) -> Unit) {
    SettingsGroup("Documentos") {
        Column(Modifier.padding(vertical = 8.dp)) {
            TextButton(onClick = { onOpenDoc(LegalDoc.TERMS) }) { Text("Termos de Uso") }
            TextButton(onClick = { onOpenDoc(LegalDoc.PRIVACY) }) { Text("Política de Privacidade") }
        }
    }
}
