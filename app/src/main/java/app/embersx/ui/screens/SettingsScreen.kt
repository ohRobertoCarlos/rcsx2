package app.embersx.ui.screens

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import app.embersx.input.ButtonLabelStyle
import app.embersx.input.MenuCombo
import app.embersx.input.UiAction
import app.embersx.input.UiMode
import app.embersx.input.UiModePref
import app.embersx.ui.components.HintBar
import app.embersx.ui.components.focusSoon
import app.embersx.ui.theme.EmberTokens
import app.embersx.ui.theme.LocalUiMode
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.embersx.AppInfo
import app.embersx.BuildConfig
import app.embersx.EmberApp
import app.embersx.core.Ps2Core
import app.embersx.data.GameEntry
import app.embersx.data.SaveStateManager
import app.embersx.emu.TouchLayoutEditorActivity
import app.embersx.ui.components.AudioSettings
import app.embersx.ui.components.TvSettings
import app.embersx.ui.components.ChipGroup
import app.embersx.ui.components.ControlsSettings
import app.embersx.ui.components.EmuSettingsEditor
import app.embersx.ui.components.HelpText
import app.embersx.ui.components.SavesSettings
import app.embersx.ui.components.SettingsGroup
import app.embersx.ui.components.SwitchRow
import app.embersx.ui.components.VideoSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import app.embersx.ui.components.EmberOutlinedButton
import app.embersx.ui.components.EmberTextButton

/** Categorias das configurações, na ordem da tela inicial. */
enum class SettingsCategory(val title: String, val subtitle: String, val icon: ImageVector) {
    VIDEO("Vídeo", "Qualidade, formato da tela, velocidade", Icons.Filled.Star),
    AUDIO("Áudio", "Som e volume", Icons.Filled.Notifications),
    CONTROLS("Controles", "Controles na tela, opacidade, vibração", Icons.Filled.Phone),
    SAVES("Saves e memory cards", "Memory cards, continuar de onde parou", Icons.Filled.DateRange),
    SYSTEM("Sistema", "BIOS, pastas de jogos, armazenamento", Icons.Filled.Settings),
    ADVANCED(
        "Avançado",
        if (BuildConfig.DEBUG) "Renderizador, recompiladores, diagnóstico" else "Renderizador e recompiladores",
        Icons.Filled.Build,
    ),
    PRIVACY(
        "Privacidade e dados",
        if (BuildConfig.TELEMETRY_ENABLED) "Compartilhamento de dados, termos e política" else "Termos e política",
        Icons.Filled.Lock,
    ),
    ABOUT("Sobre", "Versão, licença e créditos", Icons.Filled.Info),
}

/** Tela com título, voltar e conteúdo rolável centralizado (largura máxima de leitura). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val console = LocalUiMode.current == UiMode.CONSOLE
    // No console a tela abre com o primeiro item já focado (o pedido no grupo entra no primeiro filho).
    val first = remember { FocusRequester() }
    LaunchedEffect(console) { if (console) first.focusSoon() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
        bottomBar = { if (console) HintBar(listOf(UiAction.CONFIRM to "Selecionar", UiAction.BACK to "Voltar")) },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().focusRequester(first)
                    // A seleção não sai do conteúdo (subir do primeiro item levava ao botão Voltar da barra, sem moldura).
                    .focusProperties { if (console) onExit = { cancelFocusChange() } }
                    .focusGroup()
                    .padding(horizontal = 16.dp).padding(bottom = 32.dp),
                content = content,
            )
        }
    }
}

@Composable
fun SettingsHomeScreen(onBack: () -> Unit, onOpen: (SettingsCategory) -> Unit) {
    SubScreen("Configurações", onBack) {
        Spacer(Modifier.height(8.dp))
        SettingsGroup {
            SettingsCategory.entries.forEachIndexed { i, c ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                NavRow(c.icon, c.title, c.subtitle) { onOpen(c) }
            }
        }
        HelpText(
            "Estas são as configurações padrão. Cada jogo pode ter as próprias (toque e segure o jogo na biblioteca).",
            Modifier.padding(top = 12.dp, start = 4.dp),
        )
    }
}

@Composable
private fun NavRow(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(shape = RoundedCornerShape(EmberTokens.cornerSmall), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(40.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) HelpText(subtitle)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun SettingsCategoryScreen(
    category: SettingsCategory,
    onBack: () -> Unit,
    onChangeBios: () -> Unit,
    onOpenMemoryCards: () -> Unit,
    onOpenControllerMapping: () -> Unit,
    onOpenDoc: (LegalDoc) -> Unit,
) {
    SubScreen(category.title, onBack) {
        CategoryContent(category, onChangeBios, onOpenMemoryCards, onOpenControllerMapping, onOpenDoc)
    }
}

/** Opções de uma categoria (tela própria no celular em pé; coluna da direita nas duas colunas). */
@Composable
fun ColumnScope.CategoryContent(
    category: SettingsCategory,
    onChangeBios: () -> Unit,
    onOpenMemoryCards: () -> Unit,
    onOpenControllerMapping: () -> Unit,
    onOpenDoc: (LegalDoc) -> Unit,
) {
    val app = EmberApp.instance
    val context = LocalContext.current
    val settings by app.settings.global.collectAsState()
    val update: (app.embersx.data.EmuSettings) -> Unit = { next -> app.settings.updateGlobal { next } }
    run {
        when (category) {
            SettingsCategory.VIDEO -> { VideoSettings(settings, onChange = update); TvSettings() }
            SettingsCategory.AUDIO -> AudioSettings(settings, update)
            SettingsCategory.CONTROLS -> {
                ControlsSettings(settings, update)
                SettingsGroup("Personalizar") {
                    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        EmberOutlinedButton(onClick = {
                            context.startActivity(android.content.Intent(context, TouchLayoutEditorActivity::class.java))
                        }) { Text("Editar posição dos botões na tela") }
                        EmberOutlinedButton(onClick = onOpenControllerMapping) { Text("Remapear botões do controle físico") }
                    }
                }
                HelpText(
                    "Controles físicos (Bluetooth ou USB) funcionam automaticamente. Para abrir o menu durante o jogo, " +
                        "use o botão central do controle (Home/Guide), a combinação escolhida em Sistema → Interface " +
                        "ou o botão ☰ na tela.",
                    Modifier.padding(top = 12.dp, start = 4.dp),
                )
            }
            SettingsCategory.SAVES -> {
                SavesSettings(settings, update)
                SettingsGroup("Memory cards") {
                    HelpText(
                        "Os saves feitos dentro dos jogos ficam nos memory cards virtuais, como no PS2.",
                        Modifier.padding(top = 8.dp),
                    )
                    EmberOutlinedButton(onClick = onOpenMemoryCards, modifier = Modifier.padding(vertical = 8.dp)) {
                        Text("Gerenciar memory cards")
                    }
                }
            }
            SettingsCategory.SYSTEM -> SystemSettings(onChangeBios)
            SettingsCategory.ADVANCED -> AdvancedSettings()
            SettingsCategory.PRIVACY -> PrivacySettings(onOpenDoc)
            SettingsCategory.ABOUT -> AboutContent()
        }
    }
}

@Composable
private fun SystemSettings(onChangeBios: () -> Unit) {
    val app = EmberApp.instance
    var folders by remember { mutableStateOf(app.library.folders) }
    InterfaceSettings()
    SettingsGroup("BIOS") {
        Text(app.bios.currentDescription ?: "Nenhum BIOS configurado", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
        EmberOutlinedButton(onClick = onChangeBios, modifier = Modifier.padding(vertical = 8.dp)) { Text("Trocar BIOS") }
    }
    SettingsGroup("Pastas de jogos") {
        if (folders.isEmpty()) HelpText("Nenhuma pasta. Adicione pela biblioteca.", Modifier.padding(vertical = 10.dp))
        folders.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    android.net.Uri.decode(f).substringAfterLast(':').ifEmpty { "Armazenamento interno" },
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = { app.library.removeFolder(f); folders = app.library.folders }) {
                    Icon(Icons.Filled.Delete, "Remover pasta")
                }
            }
        }
    }
    SettingsGroup("Armazenamento") {
        HelpText(
            "Saves, memory cards e configurações ficam em:\n${app.paths.root.path}\n" +
                "Dá para copiar essa pasta pelo computador para fazer backup.",
            Modifier.padding(vertical = 10.dp),
        )
    }
}

@Composable
private fun AdvancedSettings() {
    val app = EmberApp.instance
    val coreStatus by app.coreStatus.collectAsState()
    var hwRenderer by remember { mutableStateOf(app.prefs.coreHardwareRenderer) }
    var vuMode by remember {
        mutableStateOf(runCatching { Ps2Core.VuMode.valueOf(app.prefs.coreVuMode) }.getOrDefault(Ps2Core.VuMode.JIT_MTVU))
    }
    SettingsGroup("Renderizador") {
        SwitchRow(
            "Renderizador por hardware (Vulkan)",
            if (hwRenderer) "A GPU desenha: mais rápido e permite qualidade alta"
            else "A CPU desenha na resolução original: mais compatível, mais lento",
            hwRenderer,
        ) { hwRenderer = it; app.prefs.coreHardwareRenderer = it }
        HelpText("Se a imagem de um jogo sair errada, teste o renderizador por software.", Modifier.padding(bottom = 8.dp))
    }
    SettingsGroup("Unidades vetoriais (VU)") {
        Column(Modifier.padding(vertical = 8.dp)) {
            ChipGroup(Ps2Core.VuMode.entries.toList(), vuMode, { it.label }) { vuMode = it; app.prefs.coreVuMode = it.name }
            HelpText(
                "JIT + MTVU é o mais rápido. Se o 3D sair errado ou o jogo travar, teste os outros modos. Vale no próximo jogo aberto.",
                Modifier.padding(top = 6.dp),
            )
        }
    }
    // Ferramentas de desenvolvimento: só no build de debug (o R8 remove o código no release).
    if (BuildConfig.DEBUG) SettingsGroup("Diagnóstico") {
        Text(coreStatus, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        DiagnosticsSection()
    }
}

/** Ferramentas para investigar problemas do núcleo: autoteste, BIOS sozinho, bisseção do JIT. Só no debug. */
@Composable
private fun DiagnosticsSection() {
    val context = LocalContext.current
    var running by remember { mutableStateOf(false) }
    var lines by remember { mutableStateOf(listOf<String>()) }
    var result by remember { mutableStateOf<Boolean?>(null) }
    val scope = rememberCoroutineScope()

    fun runTool(tool: suspend (log: (String) -> Unit) -> Boolean) {
        running = true
        lines = emptyList()
        result = null
        scope.launch(Dispatchers.IO) {
            result = tool { line -> lines = lines + line }
            running = false
        }
    }

    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        EmberOutlinedButton(
            enabled = !running && Ps2Core.available,
            onClick = { context.startActivity(android.content.Intent(context, app.embersx.core.CoreTestActivity::class.java)) },
        ) { Text("Abrir só o BIOS (menu do console)") }
        EmberOutlinedButton(enabled = !running && Ps2Core.available, onClick = {
            runTool { log -> app.embersx.core.CoreSelfTest.run(context.applicationContext, log) }
        }) { Text(if (running) "Testando…" else "Testar o núcleo") }
        EmberOutlinedButton(enabled = !running && Ps2Core.available, onClick = {
            runTool { log -> app.embersx.core.JitBisect.run(context.applicationContext, log) }
        }) { Text("Diagnosticar o recompilador do EE (~2 min)") }
        HelpText("O log detalhado sai em: adb logcat -s PS2Core")
        RecFallbackField()
        lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        result?.let {
            Text(
                if (it) "Concluído sem erros" else "Falhou (veja o log)",
                color = if (it) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * Grupos do EE forçados ao interpretador no próximo jogo aberto: isola um defeito visual no próprio
 * jogo (se o defeito some com "fpu", o culpado é o JIT da FPU; "fpu:mul:madd" estreita por operação).
 */
@Composable
private fun RecFallbackField() {
    val app = EmberApp.instance
    var text by remember { mutableStateOf(app.prefs.coreRecFallback) }
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Forçar no interpretador (EE)", style = MaterialTheme.typography.titleSmall)
        androidx.compose.material3.OutlinedTextField(
            value = text,
            onValueChange = { text = it; app.prefs.coreRecFallback = it },
            singleLine = true,
            placeholder = { Text("vazio = JIT completo") },
            modifier = Modifier.fillMaxWidth(),
        )
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (preset in listOf("", "fpu", "cop2", "fpu,cop2")) {
                EmberOutlinedButton(onClick = { text = preset; app.prefs.coreRecFallback = preset }) {
                    Text(preset.ifEmpty { "nenhum" })
                }
            }
        }
        HelpText(
            "Vale no próximo jogo aberto. Grupos: arith, shift, move, multdiv, branch, cop0, loadstore, mmi, " +
                "fpu, cop2. Por operação: fpu:add:mul:madd (add sub mul div sqrt rsqrt adda suba mula madd msub " +
                "madda msuba abs neg mov max min cvtw ceq clt cle cf...).",
        )
    }
}

@Composable
private fun AboutContent() {
    SettingsGroup {
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(AppInfo.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            HelpText("Versão ${AppInfo.version} · núcleo PCSX2 ${Ps2Core.version()}")
        }
    }
    UpdateSettings()
    SettingsGroup("Licença") {
        Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "${AppInfo.name} é software livre, distribuído sob a GNU General Public License versão 3 (GPLv3). " +
                    "Você pode usar, estudar, modificar e redistribuir o app nos termos dessa licença, sem garantia de qualquer tipo.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (AppInfo.sourceUrl.isNotEmpty()) {
                Text("Código-fonte: ${AppInfo.sourceUrl}", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    SettingsGroup("Créditos") {
        Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("PCSX2 — o núcleo de emulação (GPLv3), pela equipe do PCSX2.", style = MaterialTheme.typography.bodyMedium)
            Text("ARMSX2 — recompiladores ARM64 e soluções para GPUs móveis (GPLv3).", style = MaterialTheme.typography.bodyMedium)
            HelpText(
                "O app não inclui BIOS nem jogos. Use o BIOS do seu próprio console e cópias dos seus próprios discos. " +
                    "Não é afiliado a nenhum fabricante de consoles.",
            )
        }
    }
}

/** Configuração própria de um jogo (gamesettings/<serial>.json). */
@Composable
fun GameSettingsScreen(game: GameEntry, onBack: () -> Unit) {
    val app = EmberApp.instance
    var custom by remember { mutableStateOf(app.settings.hasGameOverride(game.serial)) }
    var settings by remember { mutableStateOf(app.settings.effectiveFor(game.serial)) }
    var confirmDelete by remember { mutableStateOf(false) }

    SubScreen(game.title, onBack) {
        HelpText("${game.serial} · ${game.format}", Modifier.padding(top = 4.dp, start = 4.dp))
        SettingsGroup {
            SwitchRow(
                "Configurações próprias",
                if (custom) "Este jogo usa as opções abaixo" else "Usando as configurações padrão",
                custom,
            ) { on ->
                custom = on
                if (on) {
                    settings = app.settings.global.value
                    app.settings.saveGameOverride(game.serial, settings)
                } else {
                    app.settings.clearGameOverride(game.serial)
                    settings = app.settings.global.value
                }
            }
        }
        if (custom) {
            EmuSettingsEditor(settings) { next ->
                settings = next
                app.settings.saveGameOverride(game.serial, next)
            }
        }
        SettingsGroup("Save states") {
            EmberOutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.padding(vertical = 8.dp)) {
                Text("Apagar os save states deste jogo")
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Apagar save states?") },
            text = { Text("Os saves do memory card NÃO são afetados — só os estados rápidos.") },
            confirmButton = {
                EmberTextButton(onClick = {
                    (SaveStateManager.AUTO_SLOT..SaveStateManager.MAX_SLOT).forEach { app.saveStates.delete(game.serial, it) }
                    confirmDelete = false
                }) { Text("Apagar") }
            },
            dismissButton = { EmberTextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

/** Sistema → Interface: modo console, rótulos dos botões e atalhos do controle (especificação §7.1). */
@Composable
fun InterfaceSettings() {
    val app = EmberApp.instance
    val mode by app.uiMode.mode.collectAsState()
    var pref by remember { mutableStateOf(app.prefs.uiModePref) }
    var ask by remember { mutableStateOf(app.prefs.askConsoleOnConnect) }
    val labels by app.uiMode.labels.collectAsState()
    val swap by app.uiMode.swap.collectAsState()
    var combo by remember { mutableStateOf(app.prefs.menuCombo) }
    var quick by remember { mutableStateOf(app.prefs.quickSaveCombos) }
    SettingsGroup("Interface") {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ChipGroup(UiModePref.entries, pref, { it.label }, title = "Modo da interface") { pref = it; app.uiMode.setPref(it) }
            HelpText(
                "Modo console: tela cheia em paisagem, feita para usar só o controle. Automático: usa o toque e " +
                    "oferece o modo console quando um controle é conectado. Agora: ${if (mode == UiMode.CONSOLE) "console" else "toque"}.",
                Modifier.padding(horizontal = 4.dp),
            )
        }
        SwitchRow("Perguntar ao conectar um controle", "Só no modo automático", ask) { ask = it; app.prefs.askConsoleOnConnect = it }
        Column(Modifier.padding(vertical = 8.dp)) {
            ChipGroup(ButtonLabelStyle.entries, labels, { it.label }, title = "Rótulos dos botões") { app.uiMode.setLabels(it) }
            HelpText("Automático: letras do Xbox ou da Nintendo conforme o controle; nos outros, a posição do botão.", Modifier.padding(horizontal = 4.dp))
        }
        SwitchRow("Inverter confirmar e voltar", "Confirmar com o botão da direita e voltar com o de baixo", swap) { app.uiMode.setSwap(it) }
        Column(Modifier.padding(vertical = 8.dp)) {
            ChipGroup(MenuCombo.entries, combo, { it.label }, title = "Abrir o menu no jogo") { combo = it; app.prefs.menuCombo = it }
            HelpText("Segure a combinação por meio segundo. O botão Home do controle também abre o menu.", Modifier.padding(horizontal = 4.dp))
        }
        SwitchRow("Salvar e carregar rápido", "Select + R1 salva e Select + L1 carrega o slot 1, sem abrir o menu", quick) {
            quick = it; app.prefs.quickSaveCombos = it
        }
    }
}

/**
 * Configurações em duas colunas: categorias à esquerda, opções à direita. Usada no modo console e em
 * telas largas. No console, focar uma categoria já mostra as opções; direita entra nelas e voltar
 * devolve o foco às categorias.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPaneScreen(
    initial: SettingsCategory,
    onBack: () -> Unit,
    onChangeBios: () -> Unit,
    onOpenMemoryCards: () -> Unit,
    onOpenControllerMapping: () -> Unit,
    onOpenDoc: (LegalDoc) -> Unit,
) {
    val console = LocalUiMode.current == UiMode.CONSOLE
    var current by rememberSaveable { mutableStateOf(initial) }
    val requesters = remember { SettingsCategory.entries.associateWith { FocusRequester() } }
    var contentHasFocus by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(console) {
        if (console) requesters.getValue(current).focusSoon()
    }
    BackHandler(enabled = console && contentHasFocus) { runCatching { requesters.getValue(current).requestFocus() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Configurações") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
        bottomBar = {
            if (console) HintBar(
                if (contentHasFocus) listOf(UiAction.CONFIRM to "Alterar", UiAction.LEFT to "◀ ▶ valor", UiAction.BACK to "Categorias")
                else listOf(UiAction.CONFIRM to "Entrar", UiAction.BACK to "Voltar"),
            )
        },
    ) { pad ->
        Row(Modifier.fillMaxSize().padding(pad)) {
            Column(
                Modifier.width(300.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                SettingsCategory.entries.forEach { c ->
                    val sel = c == current
                    Row(
                        Modifier.fillMaxWidth()
                            .background(if (sel) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(EmberTokens.cornerSmall))
                            .focusRequester(requesters.getValue(c))
                            .onFocusChanged { if (it.isFocused && console) current = c }
                            .clickable {
                                current = c
                                if (console) focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Right)
                            }
                            .heightIn(min = if (console) 64.dp else 56.dp)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (sel) Box(Modifier.width(4.dp).height(24.dp).background(MaterialTheme.colorScheme.primary))
                        Icon(c.icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(start = 10.dp).size(20.dp))
                        Text(c.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 14.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).onFocusChanged { contentHasFocus = it.hasFocus }) {
                Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(start = 8.dp, end = 24.dp, bottom = 32.dp)) {
                    androidx.compose.runtime.key(current) {
                        CategoryContent(current, onChangeBios, onOpenMemoryCards, onOpenControllerMapping, onOpenDoc)
                    }
                }
            }
        }
    }
}
