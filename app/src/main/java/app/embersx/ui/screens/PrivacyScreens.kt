package app.embersx.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import app.embersx.ui.components.EmberButton
import app.embersx.ui.components.EmberOutlinedButton
import app.embersx.ui.components.EmberTextButton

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
    var askShare by remember { mutableStateOf(false) }

    fun finish(shareData: Boolean) {
        app.privacy.accept(shareData = shareData)
        onDone()
    }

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
                    EmberOutlinedButton(onClick = { reading = LegalDoc.TERMS }) { Text("Termos de Uso") }
                    EmberOutlinedButton(onClick = { reading = LegalDoc.PRIVACY }) { Text("Privacidade") }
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
                EmberButton(
                    onClick = {
                        // Compartilhamento desligado: explica uma vez por que ele importa. Recusar segue normal.
                        if (BuildConfig.TELEMETRY_ENABLED && !share) askShare = true else finish(share)
                    },
                    enabled = accepted,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Continuar") }
            }
        }
    }

    if (askShare) {
        AlertDialog(
            onDismissRequest = { askShare = false },
            title = { Text("Ajude a melhorar o ${AppInfo.name}") },
            text = {
                Text(
                    "Os dados de uso e erros mostram em quais aparelhos e jogos o emulador trava ou fica lento. " +
                        "É assim que sabemos o que corrigir primeiro.\n\n" +
                        "São anônimos: aparelho, desempenho e erros. Nada de arquivos, contas ou localização.",
                )
            },
            confirmButton = { EmberTextButton(onClick = { askShare = false; finish(true) }) { Text("Compartilhar") } },
            dismissButton = { EmberTextButton(onClick = { askShare = false; finish(false) }) { Text("Agora não") } },
        )
    }
}

/** Configurações → Privacidade e dados. */
@Composable
fun PrivacySettings(onOpenDoc: (LegalDoc) -> Unit) {
    val app = EmberApp.instance
    var share by remember { mutableStateOf(app.privacy.shareUsageData) }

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
            }
        }
        if (BuildConfig.TELEMETRY_URL.isEmpty()) {
            HelpText("Esta versão não tem servidor configurado: mesmo ligado, os dados ficam só no aparelho.", Modifier.padding(bottom = 10.dp))
        }
    }
    SentDataTable()
    SettingsGroup("Seus dados") {
        Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Identificador desta instalação", style = MaterialTheme.typography.bodyLarge)
            Text(app.privacy.installId, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            HelpText("Aleatório, não identifica o aparelho. Informe-o para pedir a exclusão dos dados já enviados.")
            AcceptedAt(app.privacy.acceptedAt)
        }
    }
    LegalDocsGroup(onOpenDoc)
}

/**
 * O que é enviado, em tabela: os dados do aparelho com os valores reais deste aparelho (os mesmos que
 * DeviceInfo.collect põe em cada lote) e, para sessões e erros, o que vai e quando.
 */
@Composable
private fun SentDataTable() {
    val context = LocalContext.current
    var device by remember { mutableStateOf<org.json.JSONObject?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        // Fora da thread de UI: a GPU é lida por um contexto EGL na primeira vez.
        device = withContext(Dispatchers.IO) { runCatching { app.embersx.telemetry.DeviceInfo.collect(context) }.getOrNull() }
    }
    fun v(key: String): String = device?.opt(key)?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: "—"
    val d = device

    SettingsGroup("Aparelho (valores deste aparelho)") {
        if (d == null) {
            HelpText("Lendo…", Modifier.padding(vertical = 10.dp))
        } else {
            val cpuMhz = d.optJSONArray("cpu_max_mhz")?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty()
            DataTable(
                listOf(
                    "Fabricante" to v("manufacturer"),
                    "Modelo" to v("model"),
                    "Código do modelo" to "${v("device")} · ${v("hardware")}",
                    "Chip (SoC)" to listOf(v("soc_manufacturer"), v("soc_model")).filter { it != "—" }.joinToString(" ").ifEmpty { "—" },
                    "GPU" to v("gpu"),
                    "Arquitetura" to v("abi"),
                    "RAM" to "${v("ram_mb")} MB",
                    "CPU" to "${v("cpu_cores")} núcleos" +
                        if (cpuMhz.isNotEmpty()) " · até ${cpuMhz.distinct().sortedDescending().joinToString(" / ")} MHz" else "",
                    "Tamanho de página" to "${v("page_size")} bytes",
                    "Tela" to v("screen"),
                    "Android" to "${v("android_release")} (API ${v("android_sdk")})",
                    "App / núcleo" to "${v("app_version")} / ${v("core_version")}",
                ),
            )
        }
        HelpText("Vão junto de cada envio.", Modifier.padding(bottom = 10.dp))
    }
    SettingsGroup("Sessões de jogo (enviadas uma vez por dia)") {
        DataTable(
            listOf(
                "Jogo" to "Código do disco e do executável (ex.: SLUS-21358)",
                "Tempo" to "Tempo para iniciar e tempo jogado",
                "Desempenho" to "FPS, velocidade da emulação, tempo por quadro, resolução interna",
                "Configurações" to "Renderizador, unidades vetoriais, qualidade, formato da tela, velocidade, widescreen",
            ),
        )
    }
    SettingsGroup("Erros e travamentos (enviados na hora)") {
        DataTable(
            listOf(
                "Erros" to "Falha ao abrir um jogo ou ao salvar/carregar estado: a mensagem do erro e o jogo",
                "Travamentos" to "Fechamento inesperado, app sem resposta ou falta de memória: tipo, registro técnico, " +
                    "uso de memória e o jogo. Os do núcleo saem na próxima vez que o app abrir",
            ),
        )
    }
    SettingsGroup("Em todo envio") {
        DataTable(
            listOf(
                "Identificador" to EmberApp.instance.privacy.installId,
                "Data e hora" to "De cada evento",
            ),
        )
        HelpText(
            "Nunca: nomes de arquivos ou pastas, contas, localização, endereço IP ou o ID do aparelho.",
            Modifier.padding(bottom = 10.dp),
        )
    }
}

@Composable
private fun DataTable(rows: List<Pair<String, String>>) {
    Column(Modifier.padding(vertical = 8.dp)) {
        rows.forEachIndexed { i, (label, value) ->
            if (i > 0) androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(0.38f).padding(end = 8.dp),
                )
                Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.62f))
            }
        }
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
            EmberTextButton(onClick = { onOpenDoc(LegalDoc.TERMS) }) { Text("Termos de Uso") }
            EmberTextButton(onClick = { onOpenDoc(LegalDoc.PRIVACY) }) { Text("Política de Privacidade") }
        }
    }
}
