package app.embersx.ui.console

import android.content.Context
import android.os.BatteryManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.embersx.AppInfo
import app.embersx.EmberApp
import app.embersx.data.GameEntry
import app.embersx.data.SlotInfo
import app.embersx.input.UiAction
import app.embersx.input.UiActionHandler
import app.embersx.ui.components.CoverArt
import app.embersx.ui.components.DialogButton
import app.embersx.ui.components.EmberButton
import app.embersx.ui.components.EmberDialog
import app.embersx.ui.components.HintBar
import app.embersx.ui.components.ButtonGlyph
import app.embersx.ui.components.defaultBackend
import app.embersx.ui.components.focusSoon
import app.embersx.ui.components.focusWhenPossible
import app.embersx.ui.components.launchGame
import app.embersx.ui.components.playedAgo
import app.embersx.ui.screens.DeleteStatesDialog
import app.embersx.ui.screens.SettingsCategory
import app.embersx.ui.screens.SortMode
import app.embersx.ui.screens.sortGames
import app.embersx.ui.theme.EmberTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private enum class HomeTab(val label: String) { GAMES("Jogos"), RECENT("Recentes"), SETTINGS("Configurações") }

/** Letras do filtro (Select): "#" junta os títulos que começam com número ou símbolo. */
private val LETTERS = listOf("Todos") + ('A'..'Z').map { it.toString() } + "#"

/** Inicial de um título para o filtro e para o salto por letra (L2/R2). */
fun initialOf(title: String): String {
    val c = title.trim().firstOrNull()?.uppercaseChar() ?: return "#"
    return if (c in 'A'..'Z') c.toString() else "#"
}

/** Índice do primeiro jogo com outra inicial, para frente ou para trás (L2/R2). */
fun jumpIndex(titles: List<String>, from: Int, forward: Boolean): Int {
    if (titles.isEmpty()) return 0
    val cur = initialOf(titles[from.coerceIn(0, titles.lastIndex)])
    return if (forward) {
        (from + 1..titles.lastIndex).firstOrNull { initialOf(titles[it]) != cur } ?: titles.lastIndex
    } else {
        // Vai ao início do grupo anterior.
        var p = from - 1
        while (p >= 0 && initialOf(titles[p]) == cur) p--
        if (p < 0) return 0
        val group = initialOf(titles[p])
        while (p > 0 && initialOf(titles[p - 1]) == group) p--
        p
    }
}

/**
 * O que a tela inicial lembra ao sair dela (abrir configurações, jogo...): a tela sai da composição
 * e o remember se perde. Vive enquanto o processo vive.
 */
private object HomeMemory {
    var tab = HomeTab.GAMES
    var sort = SortMode.NAME
    var letter = "Todos"
    val focus = HashMap<HomeTab, Int>()
}

/** Tela inicial do modo console (especificação §6.2). */
@Composable
fun ConsoleHome(
    onOpenSettings: (SettingsCategory) -> Unit,
    onOpenGameSettings: (GameEntry) -> Unit,
) {
    val app = EmberApp.instance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val games by app.library.games.collectAsState()
    val scanning by app.library.scanning.collectAsState()
    var tab by remember { mutableStateOf(HomeMemory.tab) }
    var sort by remember { mutableStateOf(HomeMemory.sort) }
    var letter by remember { mutableStateOf(HomeMemory.letter) }
    var letterPicker by remember { mutableStateOf(false) }
    var lastPlayed by remember { mutableStateOf(app.prefs.lastPlayed) }
    var focusIndex by remember { mutableIntStateOf(HomeMemory.focus[HomeMemory.tab] ?: 0) }
    var focusTick by remember { mutableIntStateOf(0) } // pede foco de novo no item focusIndex
    var optionsFor by remember { mutableStateOf<GameEntry?>(null) }
    var askExit by remember { mutableStateOf(false) }
    var folders by remember { mutableStateOf(app.library.folders) }

    LifecycleResumeEffect(Unit) {
        lastPlayed = app.prefs.lastPlayed
        focusTick++
        onPauseOrDispose { }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            app.library.addFolder(uri)
            folders = app.library.folders
            scope.launch { app.library.rescan() }
        }
    }

    // Atualiza a lista ao abrir (arquivos novos, nomes do GameDB), como a biblioteca do modo toque.
    LaunchedEffect(Unit) { if (folders.isNotEmpty()) app.library.rescan() }

    // Só recalcula quando algo da lista muda (uma lista nova a cada recomposição perdia o foco).
    val list = remember(tab, games, sort, letter, lastPlayed) {
        when (tab) {
            HomeTab.GAMES -> sortGames(games.filter { letter == "Todos" || initialOf(it.title) == letter }, sort, lastPlayed)
            HomeTab.RECENT -> games.filter { lastPlayed.containsKey(it.uri) }.sortedByDescending { lastPlayed[it.uri] }
            HomeTab.SETTINGS -> emptyList()
        }
    }
    val focused = list.getOrNull(focusIndex.coerceIn(0, (list.size - 1).coerceAtLeast(0)))

    androidx.compose.runtime.SideEffect {
        HomeMemory.tab = tab; HomeMemory.sort = sort; HomeMemory.letter = letter; HomeMemory.focus[tab] = focusIndex
    }

    // Cada aba volta no item em que estava.
    fun openTab(n: HomeTab) { tab = n; focusIndex = HomeMemory.focus[n] ?: 0; focusTick++ }
    fun switchTab(delta: Int) = openTab(HomeTab.entries[(tab.ordinal + delta + HomeTab.entries.size) % HomeTab.entries.size])

    BackHandler(enabled = optionsFor == null && !letterPicker) { askExit = true }
    UiActionHandler(enabled = optionsFor == null && !letterPicker) { a ->
        when (a) {
            UiAction.TAB_PREV -> { switchTab(-1); true }
            UiAction.TAB_NEXT -> { switchTab(+1); true }
            UiAction.OPTIONS -> { focused?.let { optionsFor = it }; focused != null }
            UiAction.START -> { focused?.takeIf { it.playable }?.let { launchGame(context, it) }; true }
            UiAction.SECONDARY -> {
                if (tab == HomeTab.GAMES) { sort = if (sort == SortMode.NAME) SortMode.RECENT else SortMode.NAME; focusIndex = 0; focusTick++ }
                true
            }
            UiAction.SELECT -> { if (tab == HomeTab.GAMES) letterPicker = true; true }
            UiAction.PAGE_NEXT, UiAction.PAGE_PREV -> {
                if (list.isNotEmpty()) {
                    focusIndex = jumpIndex(list.map { it.title }, focusIndex, a == UiAction.PAGE_NEXT)
                    focusTick++
                }
                true
            }
            else -> false
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            ConsoleTopBar(
                tabs = HomeTab.entries.map { it.label },
                selected = tab.ordinal,
                onSelect = { openTab(HomeTab.entries[it]) },
                onCastClosed = { focusTick++ },
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    tab == HomeTab.SETTINGS -> SettingsTiles(focusIndex, focusTick, onFocus = { focusIndex = it }, onOpen = onOpenSettings)
                    games.isEmpty() && !scanning -> EmptyConsoleLibrary(folders.isNotEmpty()) { folderPicker.launch(null) }
                    list.isEmpty() -> Text(
                        if (tab == HomeTab.RECENT) "Nenhum jogo jogado ainda." else "Nenhum jogo com \"$letter\".",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    else -> Carousel(
                        list, focusIndex, focusTick, lastPlayed,
                        onFocus = { focusIndex = it },
                        onPlay = { if (it.playable) launchGame(context, it) else optionsFor = it },
                    )
                }
                if (tab == HomeTab.GAMES && letter != "Todos") {
                    Text(
                        "Filtro: $letter", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
                    )
                }
            }
            HintBar(
                when (tab) {
                    HomeTab.SETTINGS -> listOf(UiAction.CONFIRM to "Abrir", UiAction.TAB_NEXT to "Abas", UiAction.BACK to "Sair")
                    else -> listOfNotNull(
                        UiAction.CONFIRM to "Jogar",
                        UiAction.OPTIONS to "Opções do jogo",
                        (UiAction.SECONDARY to "Ordenar: ${if (sort == SortMode.NAME) "nome" else "recentes"}").takeIf { tab == HomeTab.GAMES },
                        (UiAction.SELECT to "Letra").takeIf { tab == HomeTab.GAMES },
                        UiAction.PAGE_NEXT to "Pular letra",
                        UiAction.BACK to "Sair",
                    )
                },
            )
        }

        if (letterPicker) {
            LetterPicker(
                current = letter,
                onPick = { letter = it; letterPicker = false; focusIndex = 0; focusTick++ },
                onClose = { letterPicker = false; focusTick++ },
            )
        }
        optionsFor?.let { game ->
            GameOptionsPanel(
                game = game,
                ago = playedAgo(lastPlayed[game.uri]),
                onClose = { optionsFor = null; focusTick++ },
                onPlay = { slot -> optionsFor = null; launchGame(context, game, slot) },
                onSettings = { optionsFor = null; onOpenGameSettings(game) },
            )
        }
    }

    if (askExit) {
        EmberDialog(
            title = "Sair do ${AppInfo.name}?",
            text = null,
            confirm = DialogButton("Sair") { askExit = false; (context as? android.app.Activity)?.finish() },
            dismiss = DialogButton("Cancelar") { askExit = false },
            onDismissRequest = { askExit = false },
        )
    }
}

// ---------------------------------------------------------------- barra superior

/** Barra do modo console: abas (L1/R1) à esquerda, controle, bateria e hora à direita. */
@Composable
fun ConsoleTopBar(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, onCastClosed: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().height(56.dp).background(EmberTokens.panel).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ButtonGlyph(UiAction.TAB_PREV)
        tabs.forEachIndexed { i, label ->
            val sel = i == selected
            Column(
                // Abas trocam com L1/R1; o foco (↑ a partir do conteúdo) só para no ícone da TV.
                Modifier.focusProperties { canFocus = false }.clickable { onSelect(i) }.padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    label.uppercase(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                    color = if (sel) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(Modifier.padding(top = 4.dp).width(28.dp).height(3.dp).background(if (sel) MaterialTheme.colorScheme.primary else Color.Transparent))
            }
        }
        ButtonGlyph(UiAction.TAB_NEXT)
        Spacer(Modifier.weight(1f))
        app.embersx.ui.components.CastButton(onDialogClosed = onCastClosed)
        StatusIcons()
    }
}

/** Controle conectado, bateria e hora (atualizados a cada 20 s). */
@Composable
fun StatusIcons() {
    val app = EmberApp.instance
    val context = LocalContext.current
    val controllers by app.controllers.controllers.collectAsState()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var battery by remember { mutableIntStateOf(batteryPercent(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(20_000)
            now = System.currentTimeMillis()
            battery = batteryPercent(context)
        }
    }
    val fg = MaterialTheme.colorScheme.onSurface
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (controllers.isNotEmpty()) {
            Canvas(Modifier.size(width = 26.dp, height = 16.dp)) {
                drawRoundRect(fg, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2), style = Stroke(2.dp.toPx()))
                drawCircle(fg, 2.dp.toPx(), androidx.compose.ui.geometry.Offset(size.width * 0.3f, size.height / 2))
                drawCircle(fg, 2.dp.toPx(), androidx.compose.ui.geometry.Offset(size.width * 0.7f, size.height / 2))
            }
        }
        if (battery >= 0) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Canvas(Modifier.size(width = 22.dp, height = 12.dp)) {
                    val w = 1.5.dp.toPx()
                    drawRect(fg, size = androidx.compose.ui.geometry.Size(size.width - 3.dp.toPx(), size.height), style = Stroke(w))
                    drawRect(fg, topLeft = androidx.compose.ui.geometry.Offset(size.width - 2.dp.toPx(), size.height * 0.3f),
                        size = androidx.compose.ui.geometry.Size(2.dp.toPx(), size.height * 0.4f))
                    val inner = (size.width - 3.dp.toPx() - 2 * w) * (battery / 100f)
                    drawRect(if (battery <= 15) Color(0xFFFF6B6B) else fg, topLeft = androidx.compose.ui.geometry.Offset(w, w),
                        size = androidx.compose.ui.geometry.Size(inner, size.height - 2 * w))
                }
                Text("$battery%", style = MaterialTheme.typography.labelMedium, color = fg)
            }
        }
        Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(now)), style = MaterialTheme.typography.titleSmall, color = fg)
    }
}

private fun batteryPercent(context: Context): Int =
    (context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager)
        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: -1

// ---------------------------------------------------------------- carrossel

@Composable
private fun Carousel(
    games: List<GameEntry>,
    focusIndex: Int,
    focusTick: Int,
    lastPlayed: Map<String, Long>,
    onFocus: (Int) -> Unit,
    onPlay: (GameEntry) -> Unit,
) {
    val state = rememberLazyListState()
    val target = focusIndex.coerceIn(0, games.lastIndex)
    // Um FocusRequester por jogo (pela uri, não pela posição), registrado enquanto o item existe.
    val requesters = remember { HashMap<String, FocusRequester>() }
    LaunchedEffect(focusTick, games) {
        // Leva o item ao campo de visão e dá foco (abrir aba, voltar de um jogo, L2/R2).
        if (target !in state.layoutInfo.visibleItemsInfo.map { it.index }) state.scrollToItem((target - 1).coerceAtLeast(0))
        val uri = games[target].uri
        focusWhenPossible { requesters[uri] }
    }
    val focused = games[target]
    Column(Modifier.fillMaxSize().padding(top = 24.dp)) {
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
        ) {
            itemsIndexed(games, key = { _, g -> g.uri }) { i, game ->
                val req = remember { FocusRequester() }
                androidx.compose.runtime.DisposableEffect(game.uri) {
                    requesters[game.uri] = req
                    onDispose { if (requesters[game.uri] === req) requesters.remove(game.uri) }
                }
                var hasFocus by remember { mutableStateOf(false) }
                Box(
                    Modifier.width(148.dp).aspectRatio(3f / 4f)
                        .graphicsLayer { val s = if (hasFocus) 1.06f else 1f; scaleX = s; scaleY = s }
                        .focusRequester(req)
                        .onFocusChanged { hasFocus = it.isFocused; if (it.isFocused) onFocus(i) }
                        .clickable { onPlay(game) },
                ) {
                    CoverArt(game, Modifier.fillMaxSize().padding(4.dp))
                }
            }
        }
        Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
            Text(focused.title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (focused.fileName.substringBeforeLast('.') != focused.title) {
                Text(focused.fileName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                listOfNotNull(focused.serial.ifEmpty { null }, focused.format.ifEmpty { null }, playedAgo(lastPlayed[focused.uri]))
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (focused.error.isNotEmpty()) Text(focused.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EmptyConsoleLibrary(hasFolders: Boolean, onAdd: () -> Unit) {
    val req = remember { FocusRequester() }
    LaunchedEffect(Unit) { req.focusSoon() }
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(if (hasFolders) "Nenhum jogo encontrado" else "Sua biblioteca está vazia", style = MaterialTheme.typography.headlineSmall)
        EmberButton(onClick = onAdd, modifier = Modifier.focusRequester(req).widthIn(min = 280.dp)) { Text("Escolher pasta de jogos") }
        Text(
            "O seletor de pastas do Android pode precisar de toques na tela.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------- aba de configurações

@Composable
private fun SettingsTiles(focusIndex: Int, focusTick: Int, onFocus: (Int) -> Unit, onOpen: (SettingsCategory) -> Unit) {
    val requesters = remember { SettingsCategory.entries.map { FocusRequester() } }
    LaunchedEffect(focusTick) { requesters[focusIndex.coerceIn(0, requesters.lastIndex)].focusSoon() }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(200.dp),
        contentPadding = PaddingValues(24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        gridItemsIndexed(SettingsCategory.entries) { i, c ->
            Surface(
                shape = RoundedCornerShape(EmberTokens.cornerSmall),
                color = EmberTokens.panelRaised,
                modifier = Modifier.heightIn(min = 104.dp)
                    .focusRequester(requesters[i])
                    .onFocusChanged { if (it.isFocused) onFocus(i) }
                    .clickable { onOpen(c) },
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(c.icon, null, tint = MaterialTheme.colorScheme.onSurface)
                    Text(c.title, style = MaterialTheme.typography.titleMedium)
                    Text(c.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- filtro por letra

@Composable
private fun LetterPicker(current: String, onPick: (String) -> Unit, onClose: () -> Unit) {
    BackHandler { onClose() }
    UiActionHandler { a -> if (a == UiAction.SELECT) { onClose(); true } else a != UiAction.CONFIRM && !a.isDirection }
    val req = remember { FocusRequester() }
    LaunchedEffect(Unit) { req.focusSoon() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(EmberTokens.cornerLarge), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Mostrar jogos que começam com", style = MaterialTheme.typography.titleMedium)
                LazyVerticalGrid(columns = GridCells.Fixed(10), modifier = Modifier.widthIn(max = 560.dp).heightIn(max = 220.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    gridItemsIndexed(LETTERS, span = { _, l -> androidx.compose.foundation.lazy.grid.GridItemSpan(if (l == "Todos") 2 else 1) }) { _, l ->
                        val sel = l == current
                        Box(
                            Modifier.height(44.dp)
                                .background(if (sel) MaterialTheme.colorScheme.primaryContainer else EmberTokens.panelRaised, RoundedCornerShape(EmberTokens.cornerSmall))
                                .then(if (sel) Modifier.focusRequester(req) else Modifier)
                                .clickable { onPick(l) },
                            contentAlignment = Alignment.Center,
                        ) { Text(l, style = MaterialTheme.typography.titleSmall) }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- opções do jogo

/** Painel lateral com as ações de um jogo (Y na tela inicial). */
@Composable
private fun GameOptionsPanel(
    game: GameEntry,
    ago: String?,
    onClose: () -> Unit,
    onPlay: (slot: Int) -> Unit,
    onSettings: () -> Unit,
) {
    val app = EmberApp.instance
    var slots by remember { mutableStateOf<List<SlotInfo>>(emptyList()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(game.serial, reload) {
        if (game.serial.isNotEmpty()) slots = app.saveStates.slots(game.serial, defaultBackend).filter { it.exists }
    }
    BackHandler { onClose() }
    UiActionHandler { a -> if (a == UiAction.OPTIONS) { onClose(); true } else a != UiAction.CONFIRM && !a.isDirection }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.focusSoon() }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onClose)) {
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(380.dp).background(EmberTokens.panel)
                .clickable(enabled = false) {}.padding(bottom = 40.dp),
        ) {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                CoverArt(game, Modifier.width(64.dp).aspectRatio(3f / 4f), initialsSize = 20)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(game.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(game.serial.ifEmpty { null }, ago).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            LazyColumn(Modifier.weight(1f)) {
                if (game.playable) {
                    item { PanelItem("Jogar", Modifier.focusRequester(first)) { onPlay(-1) } }
                    if (slots.isNotEmpty()) {
                        item {
                            Text("CARREGAR ESTADO", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 6.dp))
                        }
                        itemsIndexed(slots, key = { _, s -> s.slot }) { _, s ->
                            Row(
                                Modifier.fillMaxWidth().clickable { onPlay(s.slot) }.padding(horizontal = 20.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.width(80.dp).aspectRatio(4f / 3f).background(Color.Black)) {
                                    s.thumbnail?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                                }
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text(s.label, style = MaterialTheme.typography.titleSmall)
                                    Text(fmt.format(Date(s.timestampSeconds * 1000)), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    item { PanelItem("Configurações deste jogo") { onSettings() } }
                    item { PanelItem("Apagar save states", danger = true) { confirmDelete = true } }
                } else {
                    item {
                        Text(game.error.ifEmpty { "Este jogo não pode ser aberto." }, color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(20.dp))
                    }
                    item { PanelItem("Fechar", Modifier.focusRequester(first)) { onClose() } }
                }
            }
        }
        HintBar(listOf(UiAction.CONFIRM to "Selecionar", UiAction.BACK to "Fechar"), Modifier.align(Alignment.BottomCenter))
    }
    if (confirmDelete) {
        DeleteStatesDialog(game, onDone = { confirmDelete = false; reload++ }, onCancel = { confirmDelete = false })
    }
}

@Composable
fun PanelItem(label: String, modifier: Modifier = Modifier, danger: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 20.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall,
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    }
}
