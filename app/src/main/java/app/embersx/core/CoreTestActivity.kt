package app.embersx.core

import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.embersx.EmberApp
import app.embersx.emu.GamepadMapper
import app.embersx.emu.PadInput
import app.embersx.emu.TouchControls
import app.embersx.ui.theme.EmberTheme
import kotlin.concurrent.thread

/**
 * Tela de teste do core do PCSX2 (M0.5): SurfaceView ligada ao GS (renderizador por software,
 * apresentado via Vulkan) + controles na tela/gamepad. Sem extras = só o BIOS (navegador do console).
 * Voltar encerra a emulação. A integração com a interface principal do app é o M3.
 */
class CoreTestActivity : ComponentActivity(), SurfaceHolder.Callback {
    private val pad = PadInput { b, lx, ly, rx, ry -> Ps2Core.sendInput(0, b, lx, ly, rx, ry) }
    private var status by mutableStateOf("Iniciando…")
    private var running = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val surfaceView = SurfaceView(this).apply { holder.addCallback(this@CoreTestActivity) }
        val uri = intent.getStringExtra(EXTRA_URI)
        val name = intent.getStringExtra(EXTRA_NAME) ?: "game.iso"
        val serial = intent.getStringExtra(EXTRA_SERIAL) ?: ""

        setContent {
            EmberTheme {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView(factory = { surfaceView }, modifier = Modifier.fillMaxSize())
                    TouchControls(
                        opacity = 0.5f, scale = 1f, vibrate = true,
                        onButtons = { pad.touchButtons = it },
                        onStick = { right, x, y -> pad.setTouchStick(right, x, y) },
                    )
                    Text(
                        status, color = Color.White,
                        modifier = Modifier.align(Alignment.TopCenter).padding(8.dp)
                            .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(8.dp)).padding(8.dp, 4.dp),
                    )
                }
            }
        }

        onBackPressedDispatcher.addCallback(this) { stopAndFinish() }

        thread(name = "ps2core-boot") {
            val app = EmberApp.instance
            val bios = app.bios.currentPath
            // Mesmos memory cards do gerenciador do app (inclusive "cartão por jogo"): o save feito
            // dentro do jogo aparece em Biblioteca → Memory cards.
            val (mc1, mc2) = app.memoryCards.pathsForGame(serial, app.settings.effectiveFor(serial))
            val err = when {
                !Ps2Core.available -> "libcore.so ausente"
                bios == null -> "Configure um BIOS primeiro"
                else -> Ps2Core.loadBios(bios)
                    ?: Ps2Core.setMemoryCards(java.io.File(mc1), java.io.File(mc2))
                    ?: Ps2Core.setPerformanceOverlay(true)
                    ?: Ps2Core.setHardwareRenderer(app.prefs.coreHardwareRenderer)
                    ?: Ps2Core.setVuMode(
                        runCatching { Ps2Core.VuMode.valueOf(app.prefs.coreVuMode) }.getOrDefault(Ps2Core.VuMode.JIT_MTVU)
                    )
                    ?: if (uri == null) Ps2Core.bootBios() else {
                    val fd = runCatching { contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.detachFd() }.getOrNull()
                    if (fd == null) "Não foi possível abrir $name" else Ps2Core.bootGame(fd, name)
                }
            }
            running = err == null
            status = err ?: "Núcleo PCSX2 ${Ps2Core.version()} — ${if (uri == null) "BIOS" else name}"
        }
    }

    private fun stopAndFinish() {
        thread(name = "ps2core-stop") {
            if (running) Ps2Core.stop()
            running = false
            runOnUiThread { finish() }
        }
    }

    override fun onPause() {
        super.onPause()
        if (running) thread { Ps2Core.pause() }
        pad.reset()
    }

    override fun onResume() {
        super.onResume()
        if (running) thread { Ps2Core.resume() }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Ps2Core.setSurface(holder.surface)
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Ps2Core.setSurface(holder.surface)
    override fun surfaceDestroyed(holder: SurfaceHolder) = Ps2Core.setSurface(null)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (GamepadMapper.isGamepad(event) && pad.onKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (GamepadMapper.isGamepad(event) && pad.onMotion(event)) return true
        return super.dispatchGenericMotionEvent(event)
    }

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_NAME = "name"
        const val EXTRA_SERIAL = "serial"
    }
}
