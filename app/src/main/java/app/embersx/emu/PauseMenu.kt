package app.embersx.emu

import androidx.compose.foundation.BorderStroke
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import app.embersx.input.UiAction
import app.embersx.input.UiMode
import app.embersx.ui.components.DialogButton
import app.embersx.ui.components.EmberDialog
import app.embersx.ui.components.HintBar
import app.embersx.ui.components.focusSoon
import app.embersx.ui.theme.EmberTokens
import app.embersx.ui.theme.LocalUiMode
import kotlinx.coroutines.delay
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import app.embersx.ui.components.TvSettings
import java.text.DateFormat
import java.util.Date
import app.embersx.ui.components.EmberButton
import app.embersx.ui.components.EmberOutlinedButton
import app.embersx.ui.components.EmberTextButton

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
    /** Jogo na TV agora; o item alterna entre "Jogar na TV" e "Voltar para o celular". */
    onTv: Boolean = false,
    onToggleTv: (() -> Unit)? = null,
) {
    val console = LocalUiMode.current == UiMode.CONSOLE
    var tab by remember { mutableStateOf(MenuTab.SAVE) }
    var confirm by remember { mutableStateOf<String?>(null) } // "reset" | "exit"
    var slotAction by remember { mutableStateOf<SlotAction?>(null) } // salvar/carregar à espera de confirmação
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val resumeFocus = remember { FocusRequester() }
    val tabFocus = remember { MenuTab.entries.associateWith { FocusRequester() } }
    var contentHasFocus by remember { mutableStateOf(false) }

    // Console: o foco começa em Continuar; voltar com o foco nas opções devolve o foco à coluna.
    LaunchedEffect(console) { if (console) resumeFocus.focusSoon() }
    BackHandler(enabled = console && contentHasFocus) { runCatching { tabFocus.getValue(tab).requestFocus() } }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.82f))) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
                Column(Modifier.width(250.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(serial, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    MenuItem("Continuar", selected = false, primary = true, modifier = Modifier.focusRequester(resumeFocus), icon = Icons.Filled.PlayArrow) { onResume() }
                    Spacer(Modifier.height(6.dp))
                    MenuTab.entries.forEach { t ->
                        MenuItem(
                            t.label, selected = tab == t,
                            modifier = Modifier.focusRequester(tabFocus.getValue(t)).onFocusChanged { if (it.isFocused && console) tab = t },
                        ) { tab = t }
                    }
                    Spacer(Modifier.height(6.dp))
                    if (onToggleTv != null) MenuItem(if (onTv) "Voltar para o celular" else "Jogar na TV", selected = false) { onToggleTv() }
                    MenuItem("Reiniciar", selected = false, icon = Icons.Filled.Refresh) { confirm = "reset" }
                    MenuItem("Sair do jogo", selected = false, danger = true) { confirm = "exit" }
                }
                Spacer(Modifier.width(16.dp))
                Surface(
                    shape = RoundedCornerShape(EmberTokens.cornerLarge),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.weight(1f).fillMaxHeight().onFocusChanged { contentHasFocus = it.hasFocus },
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
                            if (onToggleTv != null) TvSettings()
                        }
                        MenuTab.CONTROLS -> Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                            ControlsSettings(settings, onSettingsChange)
                            EmberOutlinedButton(onClick = onEditTouchLayout, modifier = Modifier.padding(top = 8.dp)) {
                                Text("Editar posição dos botões")
                            }
                            AudioSettings(settings, onSettingsChange)
                            ApplyButtons(onSaveForGame, onSaveAsDefault)
                        }
                        MenuTab.HELP -> HelpTab(coreName, settings.autoSaveStateOnExit)
                    }
                }
            }
            if (console) {
                HintBar(
                    if (contentHasFocus) listOf(UiAction.CONFIRM to "Selecionar", UiAction.BACK to "Voltar ao menu")
                    else listOf(UiAction.CONFIRM to "Selecionar", UiAction.BACK to "Voltar ao jogo"),
                )
            }
        }
    }

    when (confirm) {
        "reset" -> EmberDialog(
            title = "Reiniciar o jogo?",
            text = "O progresso desde o último save será perdido, como ao apertar reset no console.",
            confirm = DialogButton("Reiniciar", danger = true) { confirm = null; onReset() },
            dismiss = DialogButton("Cancelar") { confirm = null },
            onDismissRequest = { confirm = null },
        )
        "exit" -> EmberDialog(
            title = "Sair do jogo?",
            text = if (settings.autoSaveStateOnExit) "Um estado automático será gravado para você continuar de onde parou."
            else "O progresso desde o último save será perdido.",
            confirm = DialogButton("Sair", danger = !settings.autoSaveStateOnExit) { confirm = null; onExit() },
            dismiss = DialogButton("Cancelar") { confirm = null },
            onDismissRequest = { confirm = null },
        )
    }

    slotAction?.let { action ->
        val s = action.slot
        val date = if (s.exists) fmt.format(Date(s.timestampSeconds * 1000)) else ""
        val name = if (s.slot == SaveStateManager.AUTO_SLOT) "o estado automático" else "o slot ${s.slot}"
        EmberDialog(
            title = when {
                !action.saving -> "Carregar $name?"
                s.exists -> "Substituir $name?"
                else -> "Salvar no slot ${s.slot}?"
            },
            text = when {
                !action.saving -> "O jogo volta para o ponto salvo em $date. O progresso desde então será perdido."
                s.exists -> "O estado salvo em $date será apagado e trocado pelo momento atual do jogo."
                else -> "O momento atual do jogo será salvo neste slot."
            },
            confirm = DialogButton(if (action.saving) (if (s.exists) "Substituir" else "Salvar") else "Carregar") {
                slotAction = null
                if (action.saving) onSaveSlot(s.slot) else onLoadSlot(s.slot)
            },
            dismiss = DialogButton("Cancelar") { slotAction = null },
            onDismissRequest = { slotAction = null },
            focusConfirm = action.saving && !s.exists, // salvar num slot vazio não perde nada
        )
    }
}

/** Item da coluna do menu: retangular, com barra à esquerda quando selecionado. */
@Composable
private fun MenuItem(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    val console = LocalUiMode.current == UiMode.CONSOLE
    val cs = MaterialTheme.colorScheme
    val bg = when {
        primary -> EmberTokens.button
        selected -> cs.secondaryContainer
        else -> Color.Transparent
    }
    val fg = when {
        primary -> Color.White
        danger -> cs.error
        selected -> cs.onSecondaryContainer
        else -> cs.onSurface
    }
    Row(
        modifier.fillMaxWidth().padding(vertical = 2.dp)
            .background(bg, RoundedCornerShape(EmberTokens.cornerSmall))
            .clickable(onClick = onClick)
            .heightIn(min = if (console) 52.dp else 46.dp)
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).height(24.dp).background(if (selected) cs.primary else Color.Transparent))
        Spacer(Modifier.width(10.dp))
        if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(
            if (console) label.uppercase() else label,
            style = MaterialTheme.typography.labelLarge, color = fg,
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
        EmberOutlinedButton(onClick = onSaveForGame) { Text("Salvar para este jogo") }
        EmberOutlinedButton(onClick = onSaveAsDefault) { Text("Salvar como padrão") }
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
                shape = RoundedCornerShape(EmberTokens.cornerSmall),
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
                            Text(if (saving) "Vazio" else "—", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Column(Modifier.padding(8.dp)) {
                        Text(s.label, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (s.exists) fmt.format(Date(s.timestampSeconds * 1000)) else if (saving) "Vazio: salvar aqui" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
