package app.embersx.ui.screens

import android.content.Intent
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.embersx.AppInfo
import app.embersx.EmberApp
import app.embersx.core.Ps2Core
import app.embersx.data.GameEntry
import app.embersx.data.SaveStateManager
import app.embersx.emu.EmuBackend
import app.embersx.emu.EmulationActivity
import app.embersx.ui.components.ChipGroup
import kotlinx.coroutines.launch

private enum class SortMode(val label: String) { NAME("Nome"), RECENT("Recentes") }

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

    fun launch(game: GameEntry) {
        // Sem a libcore.so (build sem o núcleo), o núcleo de demonstração mantém o app utilizável.
        val core = if (Ps2Core.available) EmuBackend.PCSX2 else EmuBackend.DEMO
        context.startActivity(
            Intent(context, EmulationActivity::class.java)
                .putExtra(EmulationActivity.EXTRA_URI, game.uri)
                .putExtra(EmulationActivity.EXTRA_NAME, game.fileName)
                .putExtra(EmulationActivity.EXTRA_TITLE, game.title)
                .putExtra(EmulationActivity.EXTRA_SERIAL, game.serial)
                .putExtra(EmulationActivity.EXTRA_CORE, core),
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        TextField(
                            value = query, onValueChange = { query = it }, singleLine = true,
                            placeholder = { Text("Buscar por nome ou serial") },
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(AppInfo.name, fontWeight = FontWeight.Bold)
                    }
                },
                actions = {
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
                        }
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (games.isEmpty()) {
                if (!scanning) EmptyLibrary(hasFolders = folders.isNotEmpty(), onAdd = { folderPicker.launch(null) })
                return@Column
            }

            val filtered = games.filter {
                query.isBlank() || it.title.contains(query, true) || it.serial.contains(query, true)
            }.let { list ->
                when (sort) {
                    SortMode.NAME -> list.sortedBy { it.title.lowercase() }
                    SortMode.RECENT -> list.sortedByDescending { lastPlayed[it.uri] ?: 0L }
                }
            }
            val recent = games.filter { it.playable && lastPlayed.containsKey(it.uri) }
                .sortedByDescending { lastPlayed[it.uri] }
                .take(10)

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 132.dp),
                contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (recent.isNotEmpty() && query.isBlank()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column {
                            SectionHeader("Continuar jogando")
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(recent, key = { "r" + it.uri }) { game ->
                                    RecentCard(game, onPlay = { launch(game) }, onMore = { sheetGame = game })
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
                        onClick = { if (game.playable) launch(game) else sheetGame = game },
                        onLongClick = { sheetGame = game },
                    )
                }
            }
        }
    }

    sheetGame?.let { game ->
        GameSheet(
            game,
            onDismiss = { sheetGame = null },
            onPlay = { sheetGame = null; launch(game) },
            onSettings = { sheetGame = null; onOpenGameSettings(game) },
        )
    }
}

@Composable
private fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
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
            Button(onClick = onAdd) { Text("Escolher pasta de jogos") }
        }
    }
}

/** Capa provisória: degradê com a cor derivada do título e as iniciais do jogo. */
@Composable
private fun CoverArt(game: GameEntry, modifier: Modifier = Modifier) {
    val hue = ((game.title.hashCode() % 360) + 360) % 360
    val top = Color.hsv(hue.toFloat(), 0.55f, 0.55f)
    val bottom = Color.hsv(((hue + 40) % 360).toFloat(), 0.65f, 0.25f)
    val initials = game.title.split(' ', '-', ':').filter { it.firstOrNull()?.isLetterOrDigit() == true }
        .take(2).joinToString("") { it.take(1) }.uppercase()
    Box(
        modifier.clip(RoundedCornerShape(14.dp)).background(Brush.verticalGradient(listOf(top, bottom))),
        contentAlignment = Alignment.Center,
    ) {
        Text(initials, color = Color.White.copy(alpha = 0.92f), fontSize = 34.sp, fontWeight = FontWeight.Bold)
        if (game.serial.isNotEmpty()) {
            Text(
                game.serial,
                color = Color.White.copy(alpha = 0.75f),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
            )
        }
        if (!game.playable) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                Text("Indisponível", color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CoverCard(game: GameEntry, onClick: () -> Unit, onLongClick: () -> Unit) {
    Column(Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        CoverArt(game, Modifier.fillMaxWidth().aspectRatio(3f / 4f))
        Spacer(Modifier.height(6.dp))
        Text(game.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentCard(game: GameEntry, onPlay: () -> Unit, onMore: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.width(280.dp).combinedClickable(onClick = onPlay, onLongClick = onMore),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverArt(game, Modifier.width(60.dp).aspectRatio(3f / 4f))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(game.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(game.serial, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onPlay) { Icon(Icons.Filled.PlayArrow, "Jogar", tint = MaterialTheme.colorScheme.primary) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GameSheet(game: GameEntry, onDismiss: () -> Unit, onPlay: () -> Unit, onSettings: () -> Unit) {
    val app = EmberApp.instance
    var confirmDelete by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverArt(game, Modifier.width(72.dp).aspectRatio(3f / 4f))
                Column(Modifier.padding(start = 16.dp)) {
                    Text(game.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOf(game.serial, game.format, game.videoMode).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(game.fileName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (game.error.isNotEmpty()) {
                Text(game.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            if (game.playable) {
                Button(onClick = onPlay, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.PlayArrow, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Jogar")
                }
                FilledTonalButton(onClick = onSettings, modifier = Modifier.fillMaxWidth()) { Text("Configurações deste jogo") }
                OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) { Text("Apagar save states") }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Apagar save states?") },
            text = { Text("Os saves do memory card NÃO são afetados — só os estados rápidos de \"${game.title}\".") },
            confirmButton = {
                TextButton(onClick = {
                    (SaveStateManager.AUTO_SLOT..SaveStateManager.MAX_SLOT).forEach { app.saveStates.delete(game.serial, it) }
                    confirmDelete = false
                    onDismiss()
                }) { Text("Apagar") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}
