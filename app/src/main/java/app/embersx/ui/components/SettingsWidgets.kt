package app.embersx.ui.components

import androidx.compose.foundation.clickable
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
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(top = 20.dp, bottom = 6.dp),
    )
}

/** Bloco de opções relacionadas, num cartão com cantos arredondados. */
@Composable
fun SettingsGroup(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) SectionTitle(title)
    Surface(
        shape = RoundedCornerShape(16.dp),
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
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) HelpText(subtitle)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun SliderRow(title: String, valueLabel: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, onChange: (Float) -> Unit) {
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
fun <T> ChipGroup(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { opt ->
            FilterChip(selected = opt == selected, onClick = { onSelect(opt) }, label = { Text(label(opt)) })
        }
    }
}

/** Seletor de qualidade em três faixas: Baixa / Nativa / Alta. */
@Composable
fun QualitySelector(selected: ResolutionScale, onSelect: (ResolutionScale) -> Unit) {
    Column(Modifier.padding(vertical = 6.dp)) {
        QualityGroup.entries.forEach { group ->
            Text(
                group.label,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
            )
            ChipGroup(ResolutionScale.entries.filter { it.group == group }, selected, { it.label }, onSelect)
        }
        HelpText("${selected.group.description}. Resolução interna: ${selected.detail}.", Modifier.padding(top = 6.dp))
    }
}

@Composable
fun AspectSelector(selected: AspectRatioMode, onSelect: (AspectRatioMode) -> Unit) {
    Column(Modifier.padding(vertical = 6.dp)) {
        ChipGroup(AspectRatioMode.entries, selected, { it.label }, onSelect)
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
        Text("Velocidade", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
        ChipGroup(SpeedLimit.entries, s.speed, { it.label }) { onChange(s.copy(speed = it)) }
        SwitchRow("Mostrar desempenho", "FPS, velocidade e resolução durante o jogo", s.showPerformanceOverlay) {
            onChange(s.copy(showPerformanceOverlay = it))
        }
    }
}

@Composable
fun AudioSettings(s: EmuSettings, onChange: (EmuSettings) -> Unit) {
    SettingsGroup("Áudio") {
        SwitchRow("Som", null, s.audioEnabled) { onChange(s.copy(audioEnabled = it)) }
        SliderRow("Volume", "${s.volume}%", s.volume.toFloat(), 0f..100f) { onChange(s.copy(volume = it.toInt())) }
    }
}

@Composable
fun ControlsSettings(s: EmuSettings, onChange: (EmuSettings) -> Unit) {
    SettingsGroup("Controles na tela") {
        SwitchRow("Mostrar controles na tela", "Somem sozinhos quando um controle físico é usado", s.touchControls) {
            onChange(s.copy(touchControls = it))
        }
        SliderRow("Opacidade", "${(s.touchOpacity * 100).toInt()}%", s.touchOpacity, 0.1f..1f) {
            onChange(s.copy(touchOpacity = it))
        }
        SliderRow("Tamanho", "${(s.touchScale * 100).toInt()}%", s.touchScale, 0.6f..1.6f) {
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
