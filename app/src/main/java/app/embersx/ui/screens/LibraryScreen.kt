package app.embersx.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.embersx.AppInfo
import app.embersx.EmberApp
import app.embersx.data.GameEntry
import app.embersx.data.SaveStateManager
import app.embersx.ui.components.CastButton
import app.embersx.ui.components.ChipGroup
import app.embersx.ui.components.CoverArt
import app.embersx.ui.components.DialogButton
import app.embersx.ui.components.EmberButton
import app.embersx.ui.components.EmberDialog
import app.embersx.ui.components.EmberOutlinedButton
import app.embersx.ui.components.EmberTonalButton
import app.embersx.ui.components.launchGame
import app.embersx.ui.components.playedAgo
import app.embersx.ui.theme.EmberTokens
import kotlinx.coroutines.launch

enum class SortMode(val label: String) { NAME("Nome"), RECENT("Recentes") }

/** Lista da biblioteca já filtrada e ordenada (compartilhada com a tela inicial do modo console). */
fun sortGames(games: List<GameEntry>, sort: SortMode, lastPlayed: Map<String, Long>): List<GameEntry> = when (sort) {
    SortMode.NAME -> games.sortedBy { it.title.lowercase() }
    SortMode.RECENT -> games.sortedWith(compareByDescending<GameEntry> { lastPlayed[it.uri] ?: 0L }.thenBy { it.title.lowercase() })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onOpenSettings: () -> Unit,
    onOpenMemoryCards: () -> Unit,
    onOpenGameSettings: (GameEntry) -> Unit,
) {
    val app = EmberApp.instance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val games by app.library.games.collectAsState()
    val scanning by app.library.scanning.collectAsState()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var folders by remember { mutableStateOf(app.library.folders) }
    var menu by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(SortMode.NAME) }
    var lastPlayed by remember { mutableStateOf(app.prefs.lastPlayed) }
    var sheetGame by remember { mutableStateOf<GameEntry?>(null) }

    // Volta de um jogo: atualiza "Continuar jogando".
    LifecycleResumeEffect(Unit) {
        lastPlayed = app.prefs.lastPlayed
        onPauseOrDispose { }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            app.library.addFolder(uri)
            folders = app.library.folders
            scope.launch { app.library.rescan() }
        }
    }

    LaunchedEffect(Unit) {
        if (folders.isNotEmpty()) app.library.rescan()
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        // Cabeçalho próprio (56 dp): nome do app ou busca, e as ações.
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (searching) {
                TextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text("Buscar por nome ou serial") },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                    ),
                    modifier = Modifier.weight(1f),
                )
            } else {
                Text(AppInfo.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            }
            if (!searching) CastButton()
            IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                Icon(if (searching) Icons.Filled.Close else Icons.Filled.Search, if (searching) "Fechar busca" else "Buscar")
            }
            IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "Configurações") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Mais opções") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Adicionar pasta de jogos") }, onClick = { menu = false; folderPicker.launch(null) })
                    DropdownMenuItem(
                        text = { Text("Atualizar biblioteca") }, enabled = !scanning && folders.isNotEmpty(),
                        onClick = { menu = false; scope.launch { app.library.rescan() } },
                    )
                    DropdownMenuItem(text = { Text("Memory cards") }, onClick = { menu = false; onOpenMemoryCards() })
                    DropdownMenuItem(text = { Text("Modo console") }, onClick = { menu = false; app.uiMode.useConsole() })
                }
            }
        }
        if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (games.isEmpty()) {
            if (!scanning) EmptyLibrary(hasFolders = folders.isNotEmpty(), onAdd = { folderPicker.launch(null) })
            return@Column
        }

        val filtered = sortGames(
            games.filter { query.isBlank() || it.title.contains(query, true) || it.serial.contains(query, true) },
            sort, lastPlayed,
        )
        val recent = games.filter { it.playable && lastPlayed.containsKey(it.uri) }
            .sortedByDescending { lastPlayed[it.uri] }
            .take(10)

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 132.dp),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (recent.isNotEmpty() && query.isBlank()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        SectionHeader("Continuar jogando")
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            item(key = "featured") {
                                val game = recent.first()
                                FeaturedCard(game, playedAgo(lastPlayed[game.uri]), onPlay = { launchGame(context, game) }, onMore = { sheetGame = game })
                            }
                            items(recent.drop(1), key = { "r" + it.uri }) { game ->
                                RecentCard(game, onPlay = { launchGame(context, game) }, onMore = { sheetGame = game })
                            }
                        }
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    SectionHeader(if (query.isBlank()) "Todos os jogos · ${games.size}" else "Resultados · ${filtered.size}", Modifier.weight(1f))
                    ChipGroup(SortMode.entries, sort, { it.label }) { sort = it }
                }
            }
            items(filtered, key = { it.uri }) { game ->
                CoverCard(
                    game,
                    onClick = { if (game.playable) launchGame(context, game) else sheetGame = game },
                    onMore = { sheetGame = game },
                )
            }
        }
    }

    sheetGame?.let { game ->
        GameSheet(
            game,
            playedAgo = playedAgo(lastPlayed[game.uri]),
            onDismiss = { sheetGame = null },
            onPlay = { sheetGame = null; launchGame(context, game) },
            onSettings = { sheetGame = null; onOpenGameSettings(game) },
        )
    }
}

@Composable
private fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(top = 12.dp, bottom = 10.dp),
    )
}

@Composable
private fun EmptyLibrary(hasFolders: Boolean, onAdd: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.widthIn(max = 420.dp),
        ) {
            Text(
                if (hasFolders) "Nenhum jogo encontrado" else "Sua biblioteca está vazia",
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Text(
                if (hasFolders) "Confira se a pasta tem imagens de disco (ISO, BIN, CHD, CSO) ou adicione outra."
                else "Escolha a pasta do aparelho onde ficam as imagens dos seus jogos (ISO, BIN, CHD, CSO).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            EmberButton(onClick = onAdd) { Text("Escolher pasta de jogos") }
        }
    }
}

/** Capa da grade: o toque abre o jogo; ⋮ (ou toque longo) abre as ações. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CoverCard(game: GameEntry, onClick: () -> Unit, onMore: () -> Unit) {
    Column {
        Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
            CoverArt(game, Modifier.fillMaxSize().combinedClickable(onClick = onClick, onLongClick = onMore))
            Box(
                Modifier.align(Alignment.TopEnd).padding(4.dp).size(32.dp)
                    .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(EmberTokens.cornerSmall)),
                contentAlignment = Alignment.Center,
            ) {
                IconButton(onClick = onMore, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.MoreVert, "Ações de ${game.title}", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(game.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** O último jogo, em destaque: capa, título, quando foi jogado e "Continuar". */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FeaturedCard(game: GameEntry, ago: String?, onPlay: () -> Unit, onMore: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(EmberTokens.cornerLarge),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.width(340.dp).combinedClickable(onClick = onPlay, onLongClick = onMore),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverArt(game, Modifier.width(84.dp).aspectRatio(3f / 4f), initialsSize = 24)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(game.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(game.serial.ifEmpty { null }, ago).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                EmberButton(onClick = onPlay, modifier = Modifier.padding(top = 6.dp)) {
                    Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                    Text("Continuar")
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentCard(game: GameEntry, onPlay: () -> Unit, onMore: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(EmberTokens.cornerLarge),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.width(240.dp).combinedClickable(onClick = onPlay, onLongClick = onMore),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverArt(game, Modifier.width(56.dp).aspectRatio(3f / 4f), initialsSize = 18)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(game.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(game.serial, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onPlay) { Icon(Icons.Filled.PlayArrow, "Jogar", tint = MaterialTheme.colorScheme.onSurface) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GameSheet(game: GameEntry, playedAgo: String?, onDismiss: () -> Unit, onPlay: () -> Unit, onSettings: () -> Unit) {
    val app = EmberApp.instance
    var confirmDelete by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, shape = RoundedCornerShape(topStart = EmberTokens.cornerLarge, topEnd = EmberTokens.cornerLarge)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverArt(game, Modifier.width(72.dp).aspectRatio(3f / 4f), initialsSize = 22)
                Column(Modifier.padding(start = 16.dp)) {
                    Text(game.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOf(game.serial, game.format, game.videoMode).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (playedAgo != null) {
                        Text(playedAgo, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(game.fileName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (game.error.isNotEmpty()) {
                Text(game.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            if (game.playable) {
                EmberButton(onClick = onPlay, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.PlayArrow, null)
                    Text("Jogar")
                }
                EmberTonalButton(onClick = onSettings, modifier = Modifier.fillMaxWidth()) { Text("Configurações deste jogo") }
                EmberOutlinedButton(onClick = { confirmDelete = true }, danger = true, modifier = Modifier.fillMaxWidth()) { Text("Apagar save states") }
            }
        }
    }
    if (confirmDelete) {
        DeleteStatesDialog(game, onDone = { confirmDelete = false; onDismiss() }, onCancel = { confirmDelete = false })
    }
}

/** Confirmação para apagar os save states de um jogo (o memory card não é afetado). */
@Composable
fun DeleteStatesDialog(game: GameEntry, onDone: () -> Unit, onCancel: () -> Unit) {
    val app = EmberApp.instance
    EmberDialog(
        title = "Apagar save states?",
        text = "Os saves do memory card NÃO são afetados — só os estados rápidos de \"${game.title}\".",
        confirm = DialogButton("Apagar", danger = true) {
            (SaveStateManager.AUTO_SLOT..SaveStateManager.MAX_SLOT).forEach { app.saveStates.delete(game.serial, it) }
            onDone()
        },
        dismiss = DialogButton("Cancelar", onClick = onCancel),
        onDismissRequest = onCancel,
    )
}
