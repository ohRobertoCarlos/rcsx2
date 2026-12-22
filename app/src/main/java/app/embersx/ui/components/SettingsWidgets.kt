package app.embersx.ui.components

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import app.embersx.input.UiMode
import app.embersx.ui.theme.EmberTokens
import app.embersx.ui.theme.LocalUiMode
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.embersx.data.AspectRatioMode
import app.embersx.data.EmuSettings
import app.embersx.data.QualityGroup
import app.embersx.data.QualityPreset
import app.embersx.data.ResolutionScale
import app.embersx.data.SpeedLimit

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(top = 20.dp, bottom = 6.dp, start = 4.dp),
    )
}

/** Bloco de opções relacionadas, num cartão com cantos arredondados. */
@Composable
fun SettingsGroup(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) SectionTitle(title)
    Surface(
        shape = RoundedCornerShape(EmberTokens.cornerLarge),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), content = content)
    }
}

/** Texto de ajuda discreto, abaixo de uma opção. */
@Composable
fun HelpText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable
fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    // A linha inteira é o alvo (toque ou foco do controle); o Switch só mostra o estado.
    val console = LocalUiMode.current == UiMode.CONSOLE
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (console) 64.dp else 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = if (console) 12.dp else 0.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) HelpText(subtitle)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
fun SliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    step: Float = (range.endInclusive - range.start) / 20f,
    onChange: (Float) -> Unit,
) {
    if (LocalUiMode.current == UiMode.CONSOLE) {
        StepSelector(title, valueLabel, value, range, step, onChange)
        return
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(valueLabel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChipGroup(options: List<T>, selected: T, label: (T) -> String, title: String? = null, onSelect: (T) -> Unit) {
    if (LocalUiMode.current == UiMode.CONSOLE) {
        // Seleção atual entre as opções: "◀ valor ▶". Sem seleção (ações rápidas): botões.
        if (selected in options) {
            CycleSelector(options, selected, label, onSelect, title)
        } else {
            if (title != null) Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { opt -> EmberOutlinedButton(onClick = { onSelect(opt) }) { Text(label(opt)) } }
            }
        }
        return
    }
    if (title != null) Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { opt ->
            FilterChip(selected = opt == selected, onClick = { onSelect(opt) }, label = { Text(label(opt)) })
        }
    }
}

/** Seletor de qualidade em três faixas: Baixa / Nativa / Alta. */
@Composable
fun QualitySelector(selected: ResolutionScale, onSelect: (ResolutionScale) -> Unit) {
    if (LocalUiMode.current == UiMode.CONSOLE) {
        Column(Modifier.padding(vertical = 6.dp)) {
            CycleSelector(ResolutionScale.entries, selected, { "${it.group.label} · ${it.label}" }, onSelect, "Qualidade")
            HelpText("${selected.group.description}. Resolução interna: ${selected.detail}.", Modifier.padding(top = 6.dp, start = 12.dp))
        }
        return
    }
    Column(Modifier.padding(vertical = 6.dp)) {
        QualityGroup.entries.forEach { group ->
            Text(
                group.label,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
            )
            ChipGroup(ResolutionScale.entries.filter { it.group == group }, selected, { it.label }, onSelect = onSelect)
        }
        HelpText("${selected.group.description}. Resolução interna: ${selected.detail}.", Modifier.padding(top = 6.dp))
    }
}

@Composable
fun AspectSelector(selected: AspectRatioMode, onSelect: (AspectRatioMode) -> Unit) {
    Column(Modifier.padding(vertical = 6.dp)) {
        ChipGroup(AspectRatioMode.entries, selected, { it.label }, onSelect = onSelect)
        HelpText(selected.detail, Modifier.padding(top = 4.dp))
    }
}

// ---------------------------------------------------------------- seções de opções do jogo
// Usadas nas configurações globais (por categoria), nas de um jogo e no menu de pausa.

@Composable
fun VideoSettings(s: EmuSettings, showPresets: Boolean = true, onChange: (EmuSettings) -> Unit) {
    if (showPresets) {
        SettingsGroup("Predefinição rápida") {
            Column(Modifier.padding(vertical = 6.dp)) {
                ChipGroup<QualityPreset?>(QualityPreset.entries, null, { it?.label.orEmpty() }) { p ->
                    if (p != null) onChange(s.withPreset(p))
                }
                HelpText("Ajusta qualidade e desempenho de uma vez.", Modifier.padding(top = 4.dp))
            }
        }
    }
    SettingsGroup("Qualidade") {
        QualitySelector(s.resolution) { onChange(s.copy(resolution = it)) }
    }
    SettingsGroup("Formato da tela") {
        AspectSelector(s.aspect) { onChange(s.copy(aspect = it)) }
        SwitchRow("Patches widescreen", "Usa 16:9 de verdade nos jogos que têm patch", s.widescreenPatches) {
            onChange(s.copy(widescreenPatches = it))
        }
        SwitchRow("Escala inteira", "Pixels uniformes; pode deixar bordas maiores", s.integerScaling) {
            onChange(s.copy(integerScaling = it))
        }
    }
    SettingsGroup("Imagem e desempenho") {
        SwitchRow("Suavizar imagem", "Filtro bilinear ao ampliar. Desligado = pixels nítidos", s.linearFilter) {
            onChange(s.copy(linearFilter = it))
        }
        SwitchRow("Pular quadros repetidos", "Economiza GPU quando o jogo repete a mesma imagem", s.frameskip > 0) {
            onChange(s.copy(frameskip = if (it) 1 else 0))
        }
        ChipGroup(SpeedLimit.entries, s.speed, { it.label }, title = "Velocidade") { onChange(s.copy(speed = it)) }
        SwitchRow("Mostrar desempenho", "FPS, velocidade e resolução durante o jogo", s.showPerformanceOverlay) {
            onChange(s.copy(showPerformanceOverlay = it))
        }
    }
}

/** Modo TV (segunda tela por cabo USB-C → HDMI ou Miracast). Preferências do app, não por jogo. */
@Composable
fun TvSettings() {
    val prefs = app.embersx.EmberApp.instance.prefs
    var output by remember { mutableStateOf(prefs.tvOutputRes) }
    var quality by remember { mutableStateOf(prefs.tvQuality) }
    var controls by remember { mutableStateOf(prefs.tvControlLayout) }
    var dim by remember { mutableStateOf(prefs.tvDimPhone) }
    if (!rememberTvAvailable()) {
        SettingsGroup("Jogar na TV") {
            Text(
                "Este aparelho não suporta transmitir para a TV: o sistema não tem transmissão sem fio (Miracast). " +
                    "Se ele tiver saída de vídeo pela USB-C, ligue a TV por cabo HDMI e as opções aparecem aqui.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            )
        }
        return
    }
    SettingsGroup("Jogar na TV") {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            ChipGroup(app.embersx.emu.tv.TvOutputRes.entries, output, { it.label }, title = "Resolução de saída") {
                output = it; prefs.tvOutputRes = it
            }
            ChipGroup(app.embersx.emu.tv.TvQuality.entries, quality, { it.label }, title = "Qualidade na TV") {
                quality = it; prefs.tvQuality = it
            }
            HelpText(quality.detail)
            ChipGroup(app.embersx.emu.tv.TvControlLayout.entries, controls, { it.label }, title = "Celular durante a transmissão") {
                controls = it; prefs.tvControlLayout = it
            }
            HelpText("Automático: painel (menu, salvar, carregar) com um controle conectado; controles na tela sem ele.")
        }
        SwitchRow("Escurecer o celular", "Economiza bateria enquanto o jogo está na TV; toque para clarear", dim) {
            dim = it; prefs.tvDimPhone = it
        }
    }
    HelpText(
        "Ligue a TV por cabo USB-C → HDMI ou pelo Miracast (Smart View, Screen Share...) e use \"Jogar na TV\" no menu do jogo. " +
            "Só a imagem e o som do jogo vão para a TV. O áudio segue o Android: no HDMI e no Miracast ele vai junto.",
        Modifier.padding(top = 8.dp, start = 4.dp),
    )
}

@Composable
fun AudioSettings(s: EmuSettings, onChange: (EmuSettings) -> Unit) {
    SettingsGroup("Áudio") {
        SwitchRow("Som", null, s.audioEnabled) { onChange(s.copy(audioEnabled = it)) }
        SliderRow("Volume", "${s.volume}%", s.volume.toFloat(), 0f..100f, step = 5f) { onChange(s.copy(volume = it.toInt())) }
    }
}

@Composable
fun ControlsSettings(s: EmuSettings, onChange: (EmuSettings) -> Unit) {
    SettingsGroup("Controles na tela") {
        SwitchRow("Mostrar controles na tela", "Somem sozinhos quando um controle físico é usado", s.touchControls) {
            onChange(s.copy(touchControls = it))
        }
        SliderRow("Opacidade", "${(s.touchOpacity * 100).toInt()}%", s.touchOpacity, 0.1f..1f, step = 0.05f) {
            onChange(s.copy(touchOpacity = it))
        }
        SliderRow("Tamanho", "${(s.touchScale * 100).toInt()}%", s.touchScale, 0.6f..1.6f, step = 0.1f) {
            onChange(s.copy(touchScale = it))
        }
        SwitchRow("Vibrar ao tocar", null, s.vibration) { onChange(s.copy(vibration = it)) }
    }
}

@Composable
fun SavesSettings(s: EmuSettings, onChange: (EmuSettings) -> Unit) {
    SettingsGroup("Saves") {
        SwitchRow(
            "Memory card separado por jogo",
            "Cada jogo usa o próprio cartão no slot 1 (evita encher o cartão compartilhado)",
            s.perGameMemoryCard,
        ) { onChange(s.copy(perGameMemoryCard = it)) }
        SwitchRow(
            "Continuar de onde parou",
            "Ao sair, grava um estado automático e oferece continuar na próxima vez",
            s.autoSaveStateOnExit,
        ) { onChange(s.copy(autoSaveStateOnExit = it)) }
    }
}

/** Todas as opções de um jogo, em sequência (configurações próprias de um jogo). */
@Composable
fun EmuSettingsEditor(s: EmuSettings, onChange: (EmuSettings) -> Unit) {
    Column {
        VideoSettings(s, onChange = onChange)
        AudioSettings(s, onChange)
        ControlsSettings(s, onChange)
        SavesSettings(s, onChange)
    }
}
