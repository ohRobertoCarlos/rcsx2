package app.embersx.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.embersx.EmberApp
import app.embersx.data.GameEntry
import app.embersx.ui.screens.AutoUpdateCheck
import app.embersx.ui.screens.ConsentScreen
import app.embersx.ui.screens.ControllerMappingScreen
import app.embersx.ui.screens.GameSettingsScreen
import app.embersx.ui.screens.LegalDoc
import app.embersx.ui.screens.LegalScreen
import app.embersx.ui.screens.LibraryScreen
import app.embersx.ui.screens.MemoryCardScreen
import app.embersx.ui.screens.SettingsCategory
import app.embersx.ui.screens.SettingsCategoryScreen
import app.embersx.ui.screens.SettingsHomeScreen
import app.embersx.ui.screens.SetupScreen
import app.embersx.ui.theme.EmberTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { EmberTheme { AppRoot() } }
    }
}

sealed interface Screen {
    data object Library : Screen
    data object Settings : Screen
    data class SettingsPage(val category: SettingsCategory) : Screen
    data object MemoryCards : Screen
    data object ControllerMapping : Screen
    data class Legal(val doc: LegalDoc) : Screen
    data object Bios : Screen
    data class GameSettings(val game: GameEntry) : Screen
}

@Composable
private fun AppRoot() {
    val app = EmberApp.instance
    var biosReady by remember { mutableStateOf(app.bios.currentPath != null) }
    var consentDone by remember { mutableStateOf(!app.privacy.needsAcceptance) }
    var stack by remember { mutableStateOf(listOf<Screen>(Screen.Library)) }

    if (!consentDone) {
        ConsentScreen(onDone = { consentDone = true })
        return
    }

    if (!biosReady) {
        SetupScreen(onDone = { biosReady = true })
        return
    }

    fun push(s: Screen) { stack = stack + s }
    fun pop() { if (stack.size > 1) stack = stack.dropLast(1) }
    BackHandler(enabled = stack.size > 1) { pop() }
    AutoUpdateCheck()

    when (val current = stack.last()) {
        Screen.Library -> LibraryScreen(
            onOpenSettings = { push(Screen.Settings) },
            onOpenMemoryCards = { push(Screen.MemoryCards) },
            onOpenGameSettings = { push(Screen.GameSettings(it)) },
        )
        Screen.Settings -> SettingsHomeScreen(onBack = ::pop, onOpen = { push(Screen.SettingsPage(it)) })
        is Screen.SettingsPage -> SettingsCategoryScreen(
            current.category,
            onBack = ::pop,
            onChangeBios = { push(Screen.Bios) },
            onOpenMemoryCards = { push(Screen.MemoryCards) },
            onOpenControllerMapping = { push(Screen.ControllerMapping) },
            onOpenDoc = { push(Screen.Legal(it)) },
        )
        is Screen.Legal -> LegalScreen(current.doc, onBack = ::pop)
        Screen.ControllerMapping -> ControllerMappingScreen(onBack = ::pop)
        Screen.MemoryCards -> MemoryCardScreen(onBack = ::pop)
        Screen.Bios -> SetupScreen(onDone = ::pop, onBack = ::pop)
        is Screen.GameSettings -> GameSettingsScreen(current.game, onBack = ::pop)
    }
}
