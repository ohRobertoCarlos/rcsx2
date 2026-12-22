package app.embersx.emu

import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.util.Log
import android.view.Display
import android.view.Surface
import app.embersx.emu.tv.TvDisplays
import app.embersx.ui.components.TvConnect
import app.embersx.emu.tv.TvMath
import app.embersx.emu.tv.TvMode
import app.embersx.emu.tv.TvPresentation
import app.embersx.emu.tv.TvQuality
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import app.embersx.input.ComboDetector
import app.embersx.input.LocalUiActions
import app.embersx.input.UiActionDispatcher
import app.embersx.input.UiInputRouter
import app.embersx.ui.components.DialogButton
import app.embersx.ui.components.EmberButton
import app.embersx.ui.components.EmberDialog
import app.embersx.ui.components.EmberOutlinedButton
import app.embersx.ui.components.ModePrompts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import app.embersx.EmberApp
import app.embersx.core.Ps2Core
import app.embersx.data.EmuSettings
import app.embersx.data.SaveStateManager
import app.embersx.data.SlotInfo
import app.embersx.telemetry.GameRef
import app.embersx.telemetry.SessionTracker
import app.embersx.telemetry.Telemetry
import app.embersx.ui.theme.EmberTheme
import app.embersx.ui.theme.EmberTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class EmulationActivity : ComponentActivity() {
    private val app get() = EmberApp.instance
    private lateinit var gameUri: String
    private lateinit var fileName: String
    private lateinit var gameTitle: String
    private lateinit var serial: String

    private lateinit var core: EmuBackend
    private val pad = PadInput { b, lx, ly, rx, ry -> core.setPad(b, lx, ly, rx, ry) }
    private var started by mutableStateOf(false)
    private var exiting = false

    private var settings by mutableStateOf(EmuSettings())
    private var menuOpen by mutableStateOf(false)
    private var askResume by mutableStateOf(false)
    private var fatalError by mutableStateOf<String?>(null)
    private var gamepadActive by mutableStateOf(false)
    private var notice by mutableStateOf<String?>(null)
    private var slots by mutableStateOf<List<SlotInfo>>(emptyList())
    private var coreName by mutableStateOf("")
    private var touchCustom by mutableStateOf(TouchCustom())
    private var session: SessionTracker? = null

    // Saída de vídeo: celular ou TV (segunda tela por cabo/Miracast, especificação §7.2 modo A).
    private val tvDisplays get() = app.tvDisplays
    /** Displays já vistos: um novo (TV conectada agora, ou já ligada ao abrir o jogo) recebe o jogo. */
    private val seenDisplays = HashSet<Int>()
    private var tvList by mutableStateOf<List<Display>>(emptyList())
    private var onTv by mutableStateOf(false)
    /**
     * Menu aberto com o jogo na TV: a Presentation fica escondida e a TV volta a espelhar o celular,
     * então o menu (e o app) aparecem na TV; o núcleo desenha na superfície do celular enquanto isso.
     */
    private var tvMirror by mutableStateOf(false)
    private val outputIsTv get() = onTv && !tvMirror
    private var tvInfo by mutableStateOf("")
    private var tvChooser by mutableStateOf(false)
    private var tv: TvPresentation? = null
    private var tvDisplay: Display? = null
    private var tvHeight = 1080
    /** TV que caiu sem o usuário pedir: o jogo volta para ela quando reconectar. */
    private var tvLostName: String? = null
    private var appliedTvQuality: TvQuality? = null
    private var phoneSurface: Surface? = null
    private var tvSurface: Surface? = null
    private var lastTouch = 0L
    private var dimmed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gameUri = intent.getStringExtra(EXTRA_URI) ?: return finish()
        fileName = intent.getStringExtra(EXTRA_NAME) ?: "game.iso"
        gameTitle = intent.getStringExtra(EXTRA_TITLE) ?: fileName
        serial = intent.getStringExtra(EXTRA_SERIAL) ?: ""
        core = EmuBackend.forId(intent.getStringExtra(EXTRA_CORE))

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        settings = app.settings.effectiveFor(serial)
        val surfaceView = SurfaceView(this).apply { holder.addCallback(phoneCallback) }
        lifecycleScope.launch { tvDisplays.displays.collect(::onDisplaysChanged) }
        lifecycleScope.launch { dimLoop() }

        setContent {
            EmberTheme {
                CompositionLocalProvider(LocalUiActions provides router.dispatcher) { Screen(surfaceView) }
            }
        }

        onBackPressedDispatcher.addCallback(this) { if (menuOpen) closeMenu() else openMenu() }

        // Sem controle, os controles na tela voltam (e o menu ☰ fica ao alcance).
        lifecycleScope.launch {
            app.controllers.controllers.collect { if (it.isEmpty()) gamepadActive = false }
        }

        val requestedSlot = intent.getIntExtra(EXTRA_LOAD_SLOT, -1)
        when {
            requestedSlot >= 0 -> startEmulation(loadSlot = requestedSlot)
            settings.autoSaveStateOnExit && serial.isNotEmpty() && app.saveStates.hasAutoState(serial, core) -> askResume = true
            else -> startEmulation(loadSlot = null)
        }
    }

    // ------------------------------------------------------------------ ciclo de vida

    /** [loadSlot]: save state carregado logo depois do boot (o automático para "continuar"). */
    private fun startEmulation(loadSlot: Int?) {
        val bios = app.bios.currentPath ?: run { fatalError = "Nenhum BIOS configurado."; return }
        val fd = runCatching { contentResolver.openFileDescriptor(Uri.parse(gameUri), "r")?.detachFd() }.getOrNull()
            ?: run { fatalError = "Não foi possível abrir o arquivo do jogo (a pasta ainda está acessível?)."; return }
        val (mc1, mc2) = app.memoryCards.pathsForGame(serial, settings)
        val startSettings = settings
        val tracker = SessionTracker(GameRef(serial), core.id, sessionSettings(startSettings))
        lifecycleScope.launch {
            val err = withContext(Dispatchers.IO) { core.start(bios, fd, fileName, mc1, mc2, startSettings) }
            if (err != null) {
                fatalError = err
                Telemetry.recordError("boot_failed", err, GameRef(serial), JSONObject().put("core", core.id))
                return@launch
            }
            started = true
            session = tracker
            tracker.booted()
            Telemetry.setRunningGame(GameRef(serial))
            sampleSession(tracker)
            notice = null
            coreName = core.displayName
            app.prefs.markPlayed(gameUri)
            // Configurações mudadas no menu durante o boot.
            if (settings != startSettings || onTv) core.applySettings(coreSettings())
            if (loadSlot != null) {
                val e = withContext(Dispatchers.IO) {
                    core.loadState(app.saveStates.slotFile(serial, loadSlot, core).path)
                }
                notice = e?.let { "Não foi possível carregar o estado: $it" }
                    ?: if (loadSlot == SaveStateManager.AUTO_SLOT) "Continuando de onde parou" else "Estado do slot $loadSlot carregado"
            }
        }
    }

    /** Configurações que importam para desempenho/compatibilidade, no evento de sessão. */
    private fun sessionSettings(s: EmuSettings) = JSONObject().apply {
        put("hw_renderer", app.prefs.coreHardwareRenderer)
        put("vu_mode", app.prefs.coreVuMode)
        put("resolution", s.resolution.name)
        put("aspect", s.aspect.name)
        put("speed", s.speed.name)
        put("widescreen_patches", s.widescreenPatches)
    }

    /** Amostra o desempenho a cada 2 s com o jogo rodando; descobre o CRC quando o jogo carrega. */
    private fun sampleSession(tracker: SessionTracker) {
        lifecycleScope.launch {
            while (true) {
                delay(2000)
                if (exiting) break
                if (menuOpen || !isResumedNow) {
                    tracker.paused()
                    continue
                }
                if (!tracker.hasCrc && core.id == EmuBackend.PCSX2) {
                    val crc = withContext(Dispatchers.IO) { Ps2Core.gameCrc() }
                    if (crc != 0) {
                        tracker.setCrc("%08X".format(crc))
                        Telemetry.setRunningGame(tracker.gameRef())
                    }
                }
                tracker.sample(withContext(Dispatchers.IO) { core.stats() })
            }
        }
    }

    private fun endSession(reason: String) {
        session?.end(reason)
        session = null
        Telemetry.setRunningGame(null)
    }

    private val isResumedNow get() = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)

    override fun onPause() {
        super.onPause()
        if (started) core.setPaused(true)
        pad.reset()
    }

    override fun onResume() {
        super.onResume()
        combo = ComboDetector(app.prefs.menuCombo.keys)
        touchCustom = TouchCustom.fromJson(app.prefs.touchLayout) // pode ter mudado no editor
        if (started && !menuOpen) core.setPaused(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        tv?.dismiss()
        tv = null
        // Saída não planejada (ex.: sistema fechou a Activity): ao menos grava os memory cards.
        if (started && !exiting && isFinishing) {
            endSession("destroyed")
            kotlin.concurrent.thread(name = "emu-stop") { core.stop() }
        }
    }

    private fun exitGame() {
        if (exiting) return
        exiting = true
        endSession("exit")
        lifecycleScope.launch {
            withContext(Dispatchers.IO + NonCancellable) {
                if (started) {
                    if (settings.autoSaveStateOnExit && serial.isNotEmpty()) {
                        core.saveState(app.saveStates.slotFile(serial, SaveStateManager.AUTO_SLOT, core).path)
                    }
                    core.stop()
                }
            }
            finish()
        }
    }

    // ------------------------------------------------------------------ superfície de vídeo

    // O núcleo desenha numa superfície só: a do celular ou a da TV. Cada SurfaceView guarda a sua e só
    // repassa ao núcleo se for a saída atual (a troca passa pela thread da CPU em nativeSetSurface).

    private val phoneCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) { phoneSurface = holder.surface; if (!outputIsTv) core.setSurface(holder.surface) }
        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            phoneSurface = holder.surface; if (!outputIsTv) core.setSurface(holder.surface)
        }
        override fun surfaceDestroyed(holder: SurfaceHolder) { phoneSurface = null; if (!outputIsTv) core.setSurface(null) }
    }

    private val tvCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) { tvSurface = holder.surface; if (outputIsTv) core.setSurface(holder.surface) }
        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            tvSurface = holder.surface; if (outputIsTv) core.setSurface(holder.surface)
        }
        // A TV caiu (o sistema fecha a Presentation sozinho): larga a janela antes que ela suma.
        override fun surfaceDestroyed(holder: SurfaceHolder) { tvSurface = null; if (outputIsTv) core.setSurface(null) }
    }

    private fun applySurface() = core.setSurface(if (outputIsTv) tvSurface else phoneSurface)

    /** Menu aberto ou fechado com o jogo na TV: troca entre espelhar o celular e o jogo em tela cheia. */
    private fun mirrorTv(mirror: Boolean) {
        if (!onTv || mirror == tvMirror) return
        tvMirror = mirror
        if (mirror) tv?.hide() else tv?.show()
        applySurface() // a outra superfície chega pelo callback quando for (re)criada
    }

    /** Configurações que vão ao núcleo: na TV, a resolução interna segue o preset do modo TV. */
    private fun coreSettings(): EmuSettings =
        if (onTv) settings.copy(resolution = TvMath.scaleFor(tvHeight, app.prefs.tvQuality, settings.resolution)) else settings

    private fun applyCoreSettings() {
        appliedTvQuality = if (onTv) app.prefs.tvQuality else null
        if (started) core.applySettings(coreSettings())
    }

    // ------------------------------------------------------------------ TV

    private fun onDisplaysChanged(list: List<Display>) {
        tvList = list
        val current = tvDisplay
        if (onTv && current != null && list.none { it.displayId == current.displayId }) {
            Log.i("PS2Core", "TV desconectada durante o jogo: pausado, imagem de volta no celular")
            tvLostName = current.name
            stopTv()
            if (started && !menuOpen) openMenu()
            notice = "TV desconectada: jogo pausado. Ele volta para a TV quando ela reconectar."
        } else if (!onTv && tvLostName != null) {
            // Miracast costuma voltar com outro id: reconhece a TV pelo nome.
            list.firstOrNull { it.name == tvLostName }?.let {
                startTv(it)
                notice = "TV reconectada"
            }
        } else if (!onTv && app.prefs.tvAutoStart) {
            // TV conectada pelo ícone da biblioteca ou pelo painel do sistema: o jogo vai para ela.
            list.firstOrNull { it.displayId !in seenDisplays }?.let { startTv(it) }
        }
        seenDisplays.retainAll(list.map { it.displayId }.toSet())
        seenDisplays.addAll(list.map { it.displayId })
    }

    private fun startTv(d: Display) {
        if (onTv) return
        val mode = TvMath.pickMode(TvDisplays.modesOf(d), app.prefs.tvOutputRes)
        val p = TvPresentation(this, d, mode?.id, core.surfaceAspect(settings), tvCallback)
        try {
            p.show()
        } catch (e: WindowManager.InvalidDisplayException) {
            notice = "A TV não aceitou a imagem (${e.message})"
            return
        }
        val m = mode ?: TvMode(0, d.mode.physicalWidth, d.mode.physicalHeight, d.mode.refreshRate)
        tv = p
        tvDisplay = d
        tvLostName = null
        tvHeight = m.height
        tvInfo = "${d.name} · ${m.width}×${m.height} · ${"%.0f".format(m.refresh)} Hz"
        onTv = true
        tvMirror = false
        if (menuOpen) mirrorTv(true) // escolhido no menu: a TV mostra o menu até continuar o jogo
        applySurface() // a superfície da TV chega pelo tvCallback; até lá o núcleo fica sem janela
        applyCoreSettings()
        lastTouch = SystemClock.uptimeMillis()
        Log.i("PS2Core", "Jogo na TV: $tvInfo")
    }

    private fun stopTv() {
        if (!onTv) return
        onTv = false
        tvMirror = false
        val p = tv
        tv = null
        tvDisplay = null
        applySurface() // solta a janela da TV antes de fechá-la; a do celular volta com o SurfaceView
        p?.dismiss()
        applyCoreSettings()
        setDimmed(false)
    }

    private fun toggleTv() {
        when {
            onTv -> { tvLostName = null; stopTv(); notice = "Jogo de volta no celular" }
            tvList.size == 1 -> startTv(tvList[0])
            else -> tvChooser = true // lista de TVs, ou o guia quando não há nenhuma
        }
    }

    /** Escurece o celular depois de 15 s sem toque enquanto o jogo está na TV (economiza bateria). */
    private suspend fun dimLoop() {
        while (true) {
            delay(1000)
            val idle = SystemClock.uptimeMillis() - lastTouch > 15_000
            setDimmed(onTv && app.prefs.tvDimPhone && !menuOpen && !tvChooser && idle)
        }
    }

    private fun setDimmed(d: Boolean) {
        if (d == dimmed) return
        dimmed = d
        window.attributes = window.attributes.apply {
            screenBrightness = if (d) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastTouch = SystemClock.uptimeMillis()
        setDimmed(false)
        return super.dispatchTouchEvent(ev)
    }

    // ------------------------------------------------------------------ menu

    private fun openMenu() {
        if (!started) return
        combo.reset()
        selectHeld = false
        menuOpen = true
        core.setPaused(true)
        mirrorTv(true)
        pad.reset()
        refreshSlots()
    }

    private fun closeMenu() {
        router.reset()
        menuOpen = false
        mirrorTv(false)
        lastTouch = SystemClock.uptimeMillis()
        if (onTv && app.prefs.tvQuality != appliedTvQuality) applyCoreSettings() // mudou no menu
        if (started) core.setPaused(false)
    }

    private fun refreshSlots() {
        if (serial.isEmpty()) return
        lifecycleScope.launch { slots = app.saveStates.slots(serial, core) }
    }

    private fun updateSettings(next: EmuSettings) {
        settings = next
        tv?.setAspect(core.surfaceAspect(next))
        applyCoreSettings()
    }

    private fun saveSlot(slot: Int) {
        lifecycleScope.launch {
            val err = withContext(Dispatchers.IO) { core.saveState(app.saveStates.slotFile(serial, slot, core).path) }
            notice = err ?: "Estado salvo no slot $slot"
            err?.let { Telemetry.recordError("save_state_failed", it, session?.gameRef()) }
            refreshSlots()
        }
    }

    private fun loadSlot(slot: Int) {
        lifecycleScope.launch {
            val err = withContext(Dispatchers.IO) { core.loadState(app.saveStates.slotFile(serial, slot, core).path) }
            notice = err ?: "Estado carregado (${if (slot == 0) "automático" else "slot $slot"})"
            err?.let { Telemetry.recordError("load_state_failed", it, session?.gameRef()) }
            if (err == null) closeMenu()
        }
    }

    private fun resetGame() {
        lifecycleScope.launch {
            val err = withContext(Dispatchers.IO) { core.reset() }
            notice = err ?: "Jogo reiniciado"
            if (err == null) closeMenu()
        }
    }

    // ------------------------------------------------------------------ controle físico

    private val router by lazy { UiInputRouter(this, UiActionDispatcher()) { super.dispatchKeyEvent(it) } }
    private var combo = ComboDetector(emptySet())
    private var selectHeld = false
    private val comboHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val comboCheck = Runnable {
        if (!menuOpen && started && combo.heldLongEnough(SystemClock.uptimeMillis())) openMenu()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (GamepadMapper.isGamepad(event)) {
            if (event.keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
                if (event.action == KeyEvent.ACTION_UP) { if (menuOpen) closeMenu() else openMenu() }
                return true
            }
            if (menuOpen) {
                // Menu aberto: o controle navega na interface (modo toque ou console).
                router.onKey(event)?.let { return it }
            } else if (started) {
                gamepadActive = true
                trackCombos(event)
                if (pad.onKey(event)) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * Combinação segurada que abre o menu e, se ligados, Select + R1/L1 (salvar/carregar o slot 1).
     * Os botões continuam chegando ao jogo: só a combinação completa dispara a ação.
     */
    private fun trackCombos(event: KeyEvent) {
        if (event.repeatCount != 0) return
        val down = event.action == KeyEvent.ACTION_DOWN
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) selectHeld = down
        if (combo.onKey(event.keyCode, down, SystemClock.uptimeMillis())) {
            comboHandler.removeCallbacks(comboCheck)
            comboHandler.postDelayed(comboCheck, 520)
        }
        if (down && selectHeld && app.prefs.quickSaveCombos && serial.isNotEmpty()) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_R1 -> saveSlot(1)
                KeyEvent.KEYCODE_BUTTON_L1 -> loadSlot(1)
            }
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (menuOpen && router.onMotion(event)) return true
        if (!menuOpen && started && GamepadMapper.isGamepad(event) && pad.onMotion(event)) {
            gamepadActive = true
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    // ------------------------------------------------------------------ UI

    @Composable
    private fun Screen(surfaceView: SurfaceView) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val aspect = core.surfaceAspect(settings)
            // Na TV o celular não desenha o jogo (o SurfaceView sai e o núcleo usa a janela da TV).
            if (!outputIsTv) AndroidView(
                factory = { surfaceView },
                modifier = if (aspect == null) Modifier.fillMaxSize()
                else Modifier.align(Alignment.Center).aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 2f),
            )
            val tvPanel = onTv && TvMath.usePanel(app.prefs.tvControlLayout, gamepadActive)
            if (onTv && !menuOpen && started) TvControlScreen(tvPanel)

            val showTouch = if (onTv) !tvPanel else settings.touchControls && !gamepadActive
            if (showTouch && !menuOpen && started) {
                TouchControls(
                    // Na TV não há imagem atrás: controles bem visíveis.
                    opacity = if (onTv) maxOf(settings.touchOpacity, 0.9f) else settings.touchOpacity,
                    scale = settings.touchScale,
                    vibrate = settings.vibration,
                    onButtons = { pad.touchButtons = it },
                    onStick = { right, x, y -> pad.setTouchStick(right, x, y) },
                    custom = touchCustom,
                )
            }

            if (!started && fatalError == null && !askResume) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.material3.CircularProgressIndicator()
                    Text("Carregando $gameTitle…", color = Color.White, modifier = Modifier.padding(top = 16.dp))
                }
            }

            if (!menuOpen && started) {
                IconButton(
                    onClick = { gamepadActive = false; openMenu() },
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp).size(40.dp)
                        .background(Color.Black.copy(alpha = 0.35f), CircleShape),
                ) { Icon(Icons.Filled.Menu, "Menu", tint = Color.White) }
                if (!onTv && tvList.isNotEmpty()) {
                    androidx.compose.material3.TextButton(
                        onClick = ::toggleTv,
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 12.dp)
                            .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(EmberTokens.cornerSmall)),
                    ) { Text("Jogar na TV", color = Color.White) }
                }
            }

            if (settings.showPerformanceOverlay && started && !menuOpen) PerformanceOverlay(Modifier.align(Alignment.TopStart))

            if (menuOpen) {
                PauseMenu(
                    title = gameTitle,
                    serial = serial,
                    coreName = coreName,
                    settings = settings,
                    slots = slots,
                    onSettingsChange = ::updateSettings,
                    onSaveForGame = { app.settings.saveGameOverride(serial, settings); notice = "Salvo para este jogo" },
                    onSaveAsDefault = { app.settings.updateGlobal { settings }; notice = "Salvo como padrão" },
                    onSaveSlot = ::saveSlot,
                    onLoadSlot = ::loadSlot,
                    onReset = ::resetGame,
                    onEditTouchLayout = {
                        startActivity(android.content.Intent(this@EmulationActivity, TouchLayoutEditorActivity::class.java))
                    },
                    onResume = ::closeMenu,
                    onExit = ::exitGame,
                    onTv = onTv,
                    // Sem Miracast e sem TV no cabo, o menu não oferece "Jogar na TV".
                    onToggleTv = if (app.tvWireless || tvList.isNotEmpty() || onTv) ::toggleTv else null,
                )
                // Troca automática de modo: no jogo, só com o menu aberto (nunca interrompe a partida).
                ModePrompts()
            }

            notice?.let { msg ->
                LaunchedEffect(msg) { delay(2500); notice = null }
                Text(
                    msg, color = Color.White,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp)
                        .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(12.dp)).padding(12.dp, 8.dp),
                )
            }

        }

        if (tvChooser) {
            EmberDialog(
                title = if (tvList.isEmpty()) "Nenhuma TV encontrada" else "Jogar na TV",
                text = if (tvList.isEmpty()) {
                    "• Ligue um cabo USB-C → HDMI (o celular precisa ter saída de vídeo pela USB-C).\n" +
                        "• Ou ative a transmissão sem fio (Smart View, Screen Share, Transmitir tela) e escolha a sua TV. " +
                        "Com ela ligada, volte aqui: a TV aparece nesta lista.\n\n" +
                        "O espelhamento comum mostra a tela toda; por aqui só a imagem e o som do jogo vão para a TV."
                } else "Escolha onde mostrar o jogo. O celular vira o controle.",
                confirm = if (tvList.isEmpty()) {
                    DialogButton("Buscar dispositivos") {
                        tvChooser = false
                        notice = when (TvConnect.openSystemCast(this@EmulationActivity)) {
                            TvConnect.Opened.QUICK_PANEL -> "Toque em Smart View (ou Transmitir) e escolha a TV"
                            TvConnect.Opened.NOTHING -> "Use o atalho Smart View/Transmitir do painel rápido"
                            else -> null
                        }
                    }
                } else DialogButton("Fechar") { tvChooser = false },
                dismiss = if (tvList.isEmpty()) DialogButton("Fechar") { tvChooser = false } else null,
                onDismissRequest = { tvChooser = false },
                extra = if (tvList.isEmpty()) null else ({
                    tvList.forEach { d ->
                        EmberOutlinedButton(onClick = { tvChooser = false; startTv(d) }, modifier = Modifier.fillMaxWidth()) {
                            Text("${d.name}  ·  ${d.mode.physicalWidth}×${d.mode.physicalHeight}")
                        }
                    }
                }),
            )
        }

        if (askResume) {
            EmberDialog(
                title = gameTitle,
                text = "Continuar exatamente de onde você parou, ou iniciar o jogo do começo (carregando pelo memory card)?",
                confirm = DialogButton("Continuar") { askResume = false; startEmulation(loadSlot = SaveStateManager.AUTO_SLOT) },
                dismiss = DialogButton("Iniciar do começo") { askResume = false; startEmulation(loadSlot = null) },
                onDismissRequest = { finish() },
                focusConfirm = true,
            )
        }

        fatalError?.let { err ->
            EmberDialog(
                title = "Não foi possível iniciar",
                text = err,
                confirm = DialogButton("Voltar") { finish() },
                dismiss = null,
                onDismissRequest = { finish() },
            )
        }
    }

    /** O que o celular mostra com o jogo na TV: estado da transmissão e, no modo painel, os atalhos. */
    @Composable
    private fun androidx.compose.foundation.layout.BoxScope.TvControlScreen(panel: Boolean) {
        Column(
            Modifier.align(if (panel) Alignment.Center else Alignment.TopCenter).padding(top = if (panel) 0.dp else 56.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Jogando na TV", color = Color.White, style = MaterialTheme.typography.titleLarge)
            Text(tvInfo, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            if (panel) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    EmberButton(onClick = { gamepadActive = false; openMenu() }) { Text("Menu") }
                    if (serial.isNotEmpty()) {
                        EmberOutlinedButton(onClick = { saveSlot(1) }) { Text("Salvar (slot 1)") }
                        EmberOutlinedButton(onClick = { loadSlot(1) }) { Text("Carregar (slot 1)") }
                    }
                }
                EmberOutlinedButton(onClick = ::toggleTv) { Text("Voltar para o celular") }
                Text(
                    "Botão Home ou ${app.prefs.menuCombo.label} abre o menu.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    @Composable
    private fun PerformanceOverlay(modifier: Modifier) {
        var text by androidx.compose.runtime.remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            while (true) {
                val s = core.stats()
                text = "FPS %.0f  ·  %.0f%%\n%d×%d  ·  %.1f ms".format(s[0], s[1], s[2].toInt(), s[3].toInt(), s[4])
                delay(500)
            }
        }
        Column(modifier.padding(8.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(8.dp)).padding(8.dp, 4.dp)) {
            Text(text, color = Color(0xFF9CFF9C), fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
    }

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_NAME = "name"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SERIAL = "serial"
        /** EmuBackend.PCSX2 (padrão) ou EmuBackend.DEMO. */
        const val EXTRA_CORE = "core"
        /** Save state (slot) carregado logo depois do boot; -1 = nenhum. */
        const val EXTRA_LOAD_SLOT = "load_slot"
    }
}
