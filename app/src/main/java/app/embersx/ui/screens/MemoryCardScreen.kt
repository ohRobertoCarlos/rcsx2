package app.embersx.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.embersx.EmberApp
import app.embersx.data.MemoryCardInfo
import kotlinx.coroutines.launch
import app.embersx.ui.components.EmberTextButton

private sealed interface CardDialog {
    data object Create : CardDialog
    data class Wipe(val name: String) : CardDialog
    data class Delete(val name: String) : CardDialog
}

/** Gerenciador de memory cards: ver saves de cada cartão, criar, importar/exportar, escolher slots. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryCardScreen(onBack: () -> Unit) {
    val mc = EmberApp.instance.memoryCards
    val scope = rememberCoroutineScope()
    var cards by remember { mutableStateOf<List<MemoryCardInfo>>(emptyList()) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf<CardDialog?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var exportName by remember { mutableStateOf<String?>(null) }
    var slot1 by remember { mutableStateOf(mc.slot1) }
    var slot2 by remember { mutableStateOf(mc.slot2) }

    LaunchedEffect(refreshKey) { cards = mc.list() }
    fun refresh() { refreshKey++ }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "Importado"
            message = mc.import(uri, name) ?: "Cartão importado."
            refresh()
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val name = exportName
        if (uri != null && name != null) scope.launch { message = mc.export(name, uri) ?: "Cartão exportado." }
        exportName = null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Memory cards") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
                actions = { EmberTextButton(onClick = { importer.launch(arrayOf("*/*")) }) { Text("Importar") } },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { dialog = CardDialog.Create },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("Novo cartão") },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "O progresso é salvo como no console: use a opção de salvar dentro do jogo e ele " +
                        "grava no memory card do slot escolhido. Cartões novos vêm em branco — o jogo " +
                        "pede para formatar na primeira vez.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                message?.let { Text(it, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 8.dp)) }
            }
            if (cards.isEmpty()) {
                item { Text("Nenhum cartão ainda. Ele é criado automaticamente ao iniciar um jogo.") }
            }
            items(cards, key = { it.name }) { card ->
                MemoryCardItem(
                    card, slot1 = card.name == slot1, slot2 = card.name == slot2,
                    onSlot1 = { mc.slot1 = card.name; slot1 = card.name },
                    onSlot2 = { mc.slot2 = card.name; slot2 = card.name },
                    onExport = { exportName = card.name; exporter.launch(card.name) },
                    onWipe = { dialog = CardDialog.Wipe(card.name) },
                    onDelete = { dialog = CardDialog.Delete(card.name) },
                )
            }
        }
    }

    when (val d = dialog) {
        CardDialog.Create -> {
            var name by remember { mutableStateOf("Mcd00${cards.size + 1}") }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Novo memory card (8 MB)") },
                text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Nome") }) },
                confirmButton = {
                    EmberTextButton(onClick = {
                        dialog = null
                        scope.launch { message = mc.create(name) ?: "Cartão criado."; refresh() }
                    }) { Text("Criar") }
                },
                dismissButton = { EmberTextButton(onClick = { dialog = null }) { Text("Cancelar") } },
            )
        }
        is CardDialog.Wipe -> ConfirmDialog(
            "Apagar todo o conteúdo de ${d.name}?",
            "Todos os saves deste cartão serão perdidos. Exporte antes se quiser um backup.",
            onConfirm = { dialog = null; scope.launch { message = mc.wipe(d.name) ?: "Cartão apagado."; refresh() } },
            onDismiss = { dialog = null },
        )
        is CardDialog.Delete -> ConfirmDialog(
            "Excluir ${d.name}?",
            "O arquivo do cartão e todos os saves nele serão removidos.",
            onConfirm = { dialog = null; scope.launch { mc.delete(d.name); message = "Cartão excluído."; refresh() } },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

@Composable
private fun ConfirmDialog(title: String, text: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { EmberTextButton(onClick = onConfirm) { Text("Confirmar", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { EmberTextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemoryCardItem(
    card: MemoryCardInfo,
    slot1: Boolean,
    slot2: Boolean,
    onSlot1: () -> Unit,
    onSlot2: () -> Unit,
    onExport: () -> Unit,
    onWipe: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row {
                Text(card.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                val slots = listOfNotNull("Slot 1".takeIf { slot1 }, "Slot 2".takeIf { slot2 }).joinToString(" · ")
                if (slots.isNotEmpty()) Text(slots, color = MaterialTheme.colorScheme.primary)
            }
            val status = when {
                card.error.isNotEmpty() -> card.error
                !card.formatted -> "${card.sizeMb} MB · não formatado (o jogo/BIOS formata no primeiro uso)"
                else -> "${card.sizeMb} MB · ${card.saves.size} save(s) · ${card.freeBytes / 1024} KB livres"
            }
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (card.saves.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                card.saves.forEach { s ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(s.title, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                s.directory + if (s.modified.isNotEmpty()) " · ${s.modified}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text("${s.sizeBytes / 1024} KB", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                if (!slot1) AssistChip(onClick = onSlot1, label = { Text("Usar no slot 1") })
                if (!slot2) AssistChip(onClick = onSlot2, label = { Text("Usar no slot 2") })
                AssistChip(onClick = onExport, label = { Text("Exportar") })
                AssistChip(onClick = onWipe, label = { Text("Apagar conteúdo") })
                AssistChip(onClick = onDelete, label = { Text("Excluir") })
            }
        }
    }
}
