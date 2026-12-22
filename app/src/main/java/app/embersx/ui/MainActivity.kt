package app.embersx.ui

import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.embersx.EmberApp
import app.embersx.data.GameEntry
import app.embersx.input.LocalUiActions
import app.embersx.input.UiActionDispatcher
import app.embersx.input.UiInputRouter
import app.embersx.input.UiMode
import app.embersx.ui.components.EmberTextButton
import app.embersx.ui.components.ModePrompts
import app.embersx.ui.console.ConsoleHome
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
import app.embersx.ui.screens.SettingsPaneScreen
import app.embersx.ui.screens.SetupScreen
import app.embersx.ui.theme.EmberTheme
import app.embersx.ui.theme.EmberTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val router by lazy { UiInputRouter(this, UiActionDispatcher()) { super.dispatchKeyEvent(it) } }

    /** Toques na tela no modo console: mostra a barra "usar o modo toque". */
    private var touchedInConsole by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            EmberTheme {
                CompositionLocalProvider(LocalUiActions provides router.dispatcher) { AppRoot(touchedInConsole) }
            }
        }
        // Modo console: paisagem e tela cheia; modo toque: livre e com as barras do sistema.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                EmberApp.instance.uiMode.mode.collect { applyWindowMode(it) }
            }
        }
    }

    private fun applyWindowMode(mode: UiMode) {
        val insets = WindowInsetsControllerCompat(window, window.decorView)
        if (mode == UiMode.CONSOLE) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            WindowCompat.setDecorFitsSystemWindows(window, false)
            insets.hide(WindowInsetsCompat.Type.systemBars())
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            insets.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = router.onKey(event) ?: super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        router.onMotion(event) || super.dispatchGenericMotionEvent(event)

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && EmberApp.instance.uiMode.mode.value == UiMode.CONSOLE) touchedInConsole++
        return super.dispatchTouchEvent(ev)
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
private fun AppRoot(touchedInConsole: Int) {
    val app = EmberApp.instance
    val mode by app.uiMode.mode.collectAsState()
    val console = mode == UiMode.CONSOLE
    var biosReady by remember { mutableStateOf(app.bios.currentPath != null) }
    var consentDone by remember { mutableStateOf(!app.privacy.needsAcceptance) }
    var stack by remember { mutableStateOf(listOf<Screen>(Screen.Library)) }
    // Configurações em duas colunas só no toque em telas largas (tablet). No console cada bloco da
    // tela inicial já é uma categoria: abre só ela, e voltar leva de novo aos blocos.
    val twoPane = !console && LocalConfiguration.current.screenWidthDp >= 840

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when {
            !consentDone -> ConsentScreen(onDone = { consentDone = true })
            !biosReady -> SetupScreen(onDone = { biosReady = true })
            else -> {
                fun push(s: Screen) { stack = stack + s }
                fun pop() { if (stack.size > 1) stack = stack.dropLast(1) }
                BackHandler(enabled = stack.size > 1) { pop() }
                AutoUpdateCheck()

                val settingsActions = SettingsActions(
                    onBack = ::pop,
                    onChangeBios = { push(Screen.Bios) },
                    onOpenMemoryCards = { push(Screen.MemoryCards) },
                    onOpenControllerMapping = { push(Screen.ControllerMapping) },
                    onOpenDoc = { push(Screen.Legal(it)) },
                )
                when (val current = stack.last()) {
                    Screen.Library -> if (console) {
                        ConsoleHome(
                            onOpenSettings = { push(Screen.SettingsPage(it)) },
                            onOpenGameSettings = { push(Screen.GameSettings(it)) },
                        )
                    } else {
                        LibraryScreen(
                            onOpenSettings = { push(Screen.Settings) },
                            onOpenMemoryCards = { push(Screen.MemoryCards) },
                            onOpenGameSettings = { push(Screen.GameSettings(it)) },
                        )
                    }
                    Screen.Settings -> if (twoPane) SettingsPane(SettingsCategory.VIDEO, settingsActions)
                    else SettingsHomeScreen(onBack = ::pop, onOpen = { push(Screen.SettingsPage(it)) })
                    is Screen.SettingsPage -> if (twoPane) SettingsPane(current.category, settingsActions)
                    else SettingsCategoryScreen(
                        current.category,
                        onBack = ::pop,
                        onChangeBios = settingsActions.onChangeBios,
                        onOpenMemoryCards = settingsActions.onOpenMemoryCards,
                        onOpenControllerMapping = settingsActions.onOpenControllerMapping,
                        onOpenDoc = settingsActions.onOpenDoc,
                    )
                    is Screen.Legal -> LegalScreen(current.doc, onBack = ::pop)
                    Screen.ControllerMapping -> ControllerMappingScreen(onBack = ::pop)
                    Screen.MemoryCards -> MemoryCardScreen(onBack = ::pop)
                    Screen.Bios -> SetupScreen(onDone = ::pop, onBack = ::pop)
                    is Screen.GameSettings -> GameSettingsScreen(current.game, onBack = ::pop)
                }
            }
        }
        ModePrompts()
        if (console) UseTouchBar(touchedInConsole, Modifier.align(Alignment.BottomCenter))
    }
}

private class SettingsActions(
    val onBack: () -> Unit,
    val onChangeBios: () -> Unit,
    val onOpenMemoryCards: () -> Unit,
    val onOpenControllerMapping: () -> Unit,
    val onOpenDoc: (LegalDoc) -> Unit,
)

@Composable
private fun SettingsPane(initial: SettingsCategory, a: SettingsActions) =
    SettingsPaneScreen(initial, a.onBack, a.onChangeBios, a.onOpenMemoryCards, a.onOpenControllerMapping, a.onOpenDoc)

/** Tocou na tela no modo console: oferece voltar ao toque, numa barra discreta por 5 s (não um diálogo). */
@Composable
private fun UseTouchBar(touches: Int, modifier: Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(touches) {
        if (touches == 0) return@LaunchedEffect
        visible = true
        delay(5000)
        visible = false
    }
    if (!visible) return
    Row(
        modifier.navigationBarsPadding().padding(bottom = 52.dp)
            .background(EmberTokens.panelRaised, RoundedCornerShape(EmberTokens.cornerSmall))
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Usando a tela de toque?", style = MaterialTheme.typography.bodyMedium)
        EmberTextButton(onClick = { visible = false; EmberApp.instance.uiMode.useTouch() }) { Text("Mudar para o modo toque") }
    }
}
