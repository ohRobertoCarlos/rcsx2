package app.embersx.emu

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.embersx.data.EmuSettings
import app.embersx.data.SaveStateManager
import app.embersx.data.SlotInfo
import app.embersx.ui.components.AudioSettings
import app.embersx.ui.components.ControlsSettings
import app.embersx.ui.components.HelpText
import app.embersx.ui.components.VideoSettings
import java.text.DateFormat
import java.util.Date

private enum class MenuTab(val label: String) {
    SAVE("Salvar estado"), LOAD("Carregar estado"), VIDEO("Vídeo"), CONTROLS("Controles e som"), HELP("Como salvar")
}

@Composable
fun PauseMenu(
    title: String,
    serial: String,
    coreName: String,
    settings: EmuSettings,
    slots: List<SlotInfo>,
    onSettingsChange: (EmuSettings) -> Unit,
    onSaveForGame: () -> Unit,
    onSaveAsDefault: () -> Unit,
    onSaveSlot: (Int) -> Unit,
    onLoadSlot: (Int) -> Unit,
    onReset: () -> Unit,
    onEditTouchLayout: () -> Unit,
    onResume: () -> Unit,
    onExit: () -> Unit,
) {
    var tab by remember { mutableStateOf(MenuTab.SAVE) }
    var confirm by remember { mutableStateOf<String?>(null) } // "reset" | "exit"
    var slotAction by remember { mutableStateOf<SlotAction?>(null) } // salvar/carregar à espera de confirmação
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.78f))) {
        Row(Modifier.fillMaxSize().padding(16.dp)) {
            Column(Modifier.width(230.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(serial, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onResume, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.PlayArrow, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Continuar")
                }
                Spacer(Modifier.height(8.dp))
                MenuTab.entries.forEach { t ->
                    NavigationDrawerItem(
                        label = { Text(t.label) }, selected = tab == t, onClick = { tab = t },
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { confirm = "reset" }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Refresh, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Reiniciar")
                }
                TextButton(onClick = { confirm = "exit" }, modifier = Modifier.fillMaxWidth()) {
                    Text("Sair do jogo", color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.width(16.dp))
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) {
                when (tab) {
                    MenuTab.SAVE -> SlotGrid(slots.filter { it.slot != SaveStateManager.AUTO_SLOT }, saving = true, fmt) {
                        slotAction = SlotAction(it, saving = true)
                    }
                    MenuTab.LOAD -> SlotGrid(slots.filter { it.exists }, saving = false, fmt) {
                        slotAction = SlotAction(it, saving = false)
                    }
                    MenuTab.VIDEO -> Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        VideoSettings(settings, showPresets = false, onChange = onSettingsChange)
                        ApplyButtons(onSaveForGame, onSaveAsDefault)
                    }
                    MenuTab.CONTROLS -> Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        ControlsSettings(settings, onSettingsChange)
                        OutlinedButton(onClick = onEditTouchLayout, modifier = Modifier.padding(top = 8.dp)) {
                            Text("Editar posição dos botões")
                        }
                        AudioSettings(settings, onSettingsChange)
                        ApplyButtons(onSaveForGame, onSaveAsDefault)
                    }
                    MenuTab.HELP -> HelpTab(coreName, settings.autoSaveStateOnExit)
                }
            }
        }
    }

    when (confirm) {
        "reset" -> AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Reiniciar o jogo?") },
            text = { Text("O progresso desde o último save será perdido, como ao apertar reset no console.") },
            confirmButton = { TextButton(onClick = { confirm = null; onReset() }) { Text("Reiniciar") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancelar") } },
        )
        "exit" -> AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Sair do jogo?") },
            text = {
                Text(
                    if (settings.autoSaveStateOnExit) "Um estado automático será gravado para você continuar de onde parou."
                    else "O progresso desde o último save será perdido.",
                )
            },
            confirmButton = { TextButton(onClick = { confirm = null; onExit() }) { Text("Sair") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancelar") } },
        )
    }

    slotAction?.let { action ->
        val s = action.slot
        val date = if (s.exists) fmt.format(Date(s.timestampSeconds * 1000)) else ""
        val name = if (s.slot == SaveStateManager.AUTO_SLOT) "o estado automático" else "o slot ${s.slot}"
        AlertDialog(
            onDismissRequest = { slotAction = null },
            title = {
                Text(
                    when {
                        !action.saving -> "Carregar $name?"
                        s.exists -> "Substituir $name?"
                        else -> "Salvar no slot ${s.slot}?"
                    },
                )
            },
            text = {
                Text(
                    when {
                        !action.saving -> "O jogo volta para o ponto salvo em $date. O progresso desde então será perdido."
                        s.exists -> "O estado salvo em $date será apagado e trocado pelo momento atual do jogo."
                        else -> "O momento atual do jogo será salvo neste slot."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    slotAction = null
                    if (action.saving) onSaveSlot(s.slot) else onLoadSlot(s.slot)
                }) { Text(if (action.saving) (if (s.exists) "Substituir" else "Salvar") else "Carregar") }
            },
            dismissButton = { TextButton(onClick = { slotAction = null }) { Text("Cancelar") } },
        )
    }
}

/** Salvar ou carregar um slot, à espera da confirmação do usuário. */
private data class SlotAction(val slot: SlotInfo, val saving: Boolean)

@Composable
private fun ApplyButtons(onSaveForGame: () -> Unit, onSaveAsDefault: () -> Unit) {
    HelpText(
        "As mudanças já valem agora. Para mantê-las nas próximas vezes:",
        Modifier.padding(top = 16.dp, bottom = 8.dp),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onSaveForGame) { Text("Salvar para este jogo") }
        OutlinedButton(onClick = onSaveAsDefault) { Text("Salvar como padrão") }
    }
}

@Composable
private fun HelpTab(coreName: String, autoSave: Boolean) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Duas formas de salvar", style = MaterialTheme.typography.titleMedium)
        Text(
            "Memory card — como no PS2: salve pelo menu do próprio jogo. O save fica no cartão virtual e " +
                "pode ser gerenciado em Configurações → Saves e memory cards.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "Save state — um recurso do emulador: guarda o jogo no instante exato, em qualquer ponto. " +
                "Use \"Salvar estado\" e \"Carregar estado\" neste menu." +
                if (autoSave) " Ao sair, um estado automático é gravado." else "",
            style = MaterialTheme.typography.bodyMedium,
        )
        HelpText("Núcleo: $coreName")
    }
}

@Composable
private fun SlotGrid(slots: List<SlotInfo>, saving: Boolean, fmt: DateFormat, onPick: (SlotInfo) -> Unit) {
    if (slots.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("Nenhum estado salvo ainda. Use \"Salvar estado\".", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(160.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(slots, key = { it.slot }) { s ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                modifier = Modifier.clickable { onPick(s) },
            ) {
                Column {
                    Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).background(Color.Black), contentAlignment = Alignment.Center) {
                        val bmp = s.thumbnail
                        if (bmp != null) {
                            Image(bmp.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        } else {
                            Text(if (saving) "Vazio" else "—", color = Color.Gray)
                        }
                    }
                    Column(Modifier.padding(8.dp)) {
                        Text(s.label, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (s.exists) fmt.format(Date(s.timestampSeconds * 1000)) else if (saving) "Toque para salvar" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
