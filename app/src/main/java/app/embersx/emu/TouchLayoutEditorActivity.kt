package app.embersx.emu

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.embersx.EmberApp
import app.embersx.ui.theme.EmberTheme

/**
 * Editor dos controles na tela: arraste cada elemento para posicioná-lo e ajuste o tamanho do
 * selecionado. Salva em AppPrefs.touchLayout (vale para todos os jogos).
 */
class TouchLayoutEditorActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val app = EmberApp.instance
        val settings = app.settings.global.value

        setContent {
            EmberTheme {
                var custom by remember { mutableStateOf(TouchCustom.fromJson(app.prefs.touchLayout)) }
                var selected by remember { mutableStateOf<TouchElement?>(null) }
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(Color(0xFF1B2B4A), Color(0xFF0A1222))),
                    ),
                ) {
                    TouchControls(
                        opacity = maxOf(settings.touchOpacity, 0.6f),
                        scale = settings.touchScale,
                        vibrate = false,
                        onButtons = {},
                        onStick = { _, _, _ -> },
                        custom = custom,
                        editing = true,
                        selected = selected,
                        onSelect = { selected = it },
                        onCustomChange = { custom = it },
                    )

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        modifier = Modifier.align(Alignment.Center).width(360.dp),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val sel = selected
                            if (sel == null) {
                                Text("Editar controles na tela", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Arraste qualquer botão para mudar a posição. Toque num botão para ajustar o tamanho.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                val c = custom.of(sel)
                                Text("${sel.label} · tamanho ${(c.scale * 100).toInt()}%", style = MaterialTheme.typography.titleSmall)
                                Slider(
                                    value = c.scale, valueRange = 0.5f..2f,
                                    onValueChange = { custom = custom.with(sel, c.copy(scale = it)) },
                                )
                                Row {
                                    TextButton(onClick = { custom = custom.with(sel, ElementCustom()) }) { Text("Restaurar este") }
                                    TextButton(onClick = { selected = null }) { Text("Pronto") }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { custom = TouchCustom(); selected = null }) { Text("Restaurar tudo") }
                                OutlinedButton(onClick = { finish() }) { Text("Cancelar") }
                                Button(onClick = {
                                    app.prefs.touchLayout = if (custom.elements.isEmpty()) null else custom.toJson()
                                    finish()
                                }) { Text("Salvar") }
                            }
                        }
                    }
                }
            }
        }
    }
}
