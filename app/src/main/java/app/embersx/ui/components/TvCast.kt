package app.embersx.ui.components

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.embersx.EmberApp

/**
 * Ícone de transmissão (barra superior da biblioteca nos dois modos) e o diálogo "Jogar na TV".
 *
 * O Android não deixa um app comum conectar no Miracast (exige CONFIGURE_WIFI_DISPLAY, só do
 * sistema): o botão abre o painel do próprio aparelho (Smart View no Galaxy, Transmitir nos outros).
 * Conectada, a TV vira uma segunda tela (`TvDisplays`) e o jogo abre nela.
 */
object TvConnect {
    private const val TAG = "PS2Core"
    private const val SAMSUNG_SMART_VIEW = "com.samsung.android.smartmirroring"

    /** O que abriu: o Smart View, o painel rápido (o usuário toca em Smart View) ou a tela de transmissão do Android. */
    enum class Opened { SMART_VIEW, QUICK_PANEL, CAST_SETTINGS, NOTHING }

    /**
     * Abre a busca de TVs do aparelho. A busca em si é do sistema: um app comum não pode procurar
     * telas Miracast (DisplayManager.startWifiDisplayScan também exige CONFIGURE_WIFI_DISPLAY).
     * No Galaxy, a tela genérica de transmissão do Android não acha TVs Miracast ("No nearby devices
     * were found"): só o Smart View acha. Por isso ele vem primeiro e, sem ele, o painel rápido.
     */
    fun openSystemCast(context: Context): Opened {
        val samsung = isInstalled(context, SAMSUNG_SMART_VIEW)
        if (samsung) {
            for (intent in smartViewIntents(context)) if (start(context, intent)) return Opened.SMART_VIEW
            if (expandQuickSettings(context)) return Opened.QUICK_PANEL
        }
        for (intent in listOf(Intent(Settings.ACTION_CAST_SETTINGS), Intent("android.settings.WIFI_DISPLAY_SETTINGS"))) {
            if (start(context, intent)) return Opened.CAST_SETTINGS
        }
        if (!samsung && expandQuickSettings(context)) return Opened.QUICK_PANEL
        return Opened.NOTHING
    }

    private fun isInstalled(context: Context, pkg: String) =
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    /**
     * Telas do Smart View que outro app pode abrir. Os nomes mudam entre versões do One UI, então a
     * lista vem do próprio pacote (atividades exportadas), as de nome mais provável primeiro.
     */
    private fun smartViewIntents(context: Context): List<Intent> {
        val pm = context.packageManager
        val activities = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(SAMSUNG_SMART_VIEW, android.content.pm.PackageManager.GET_ACTIVITIES).activities
        }.getOrNull().orEmpty().filter { it.exported && it.permission == null }
        Log.i(TAG, "Smart View: telas exportadas ${activities.map { it.name.substringAfterLast('.') }}")
        fun rank(name: String) = when {
            name.contains("CastingDialog", true) -> 0
            name.contains("Casting", true) || name.contains("Mirroring", true) -> 1
            name.contains("Dialog", true) || name.contains("Main", true) -> 2
            else -> 9
        }
        val byName = activities.filter { rank(it.name) < 9 }.sortedBy { rank(it.name) }
            .map { Intent().setComponent(ComponentName(SAMSUNG_SMART_VIEW, it.name)) }
        return listOfNotNull(pm.getLaunchIntentForPackage(SAMSUNG_SMART_VIEW)) + byName
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Log.i(TAG, "Transmissão: abriu ${intent.component?.className ?: intent.action}")
        true
    } catch (e: Exception) {
        Log.i(TAG, "Transmissão: ${intent.component?.className ?: intent.action} indisponível (${e.javaClass.simpleName})")
        false
    }

    /** Abre o painel rápido (onde fica o atalho Smart View/Transmitir). Pode não funcionar em todo aparelho. */
    private fun expandQuickSettings(context: Context): Boolean = try {
        val sb = context.getSystemService("statusbar")
        sb!!.javaClass.getMethod("expandSettingsPanel").invoke(sb)
        Log.i(TAG, "Transmissão: abriu o painel rápido")
        true
    } catch (e: Throwable) {
        Log.i(TAG, "Transmissão: painel rápido indisponível (${e.javaClass.simpleName})")
        false
    }
}

object CastIcons {
    private fun icon(name: String, vararg paths: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        paths.forEach { addPath(addPathNodes(it), fill = SolidColor(Color.Black)) }
    }.build()

    // Desenhos do Material Icons (Apache 2.0).
    private const val BASE = "M21,3L3,3c-1.1,0 -2,0.9 -2,2v3h2L3,5h18v14h-7v2h7c1.1,0 2,-0.9 2,-2L23,5c0,-1.1 -0.9,-2 -2,-2z" +
        "M1,18v3h3c0,-1.66 -1.34,-3 -3,-3zM1,14v2c2.76,0 5,2.24 5,5h2c0,-3.87 -3.13,-7 -7,-7z" +
        "M1,10v2c4.97,0 9,4.03 9,9h2c0,-6.08 -4.93,-11 -11,-11z"

    val Cast: ImageVector by lazy { icon("Cast", BASE) }
    val CastConnected: ImageVector by lazy { icon("CastConnected", BASE, "M19,7L5,7v1.63c3.96,1.28 7.09,4.41 8.37,8.37L19,17L19,7z") }
}

/** "Jogar na TV" está disponível: o aparelho tem Miracast ou já há uma TV ligada (cabo). */
@Composable
fun rememberTvAvailable(): Boolean {
    val app = EmberApp.instance
    val tvs by app.tvDisplays.displays.collectAsState()
    return app.tvWireless || tvs.isNotEmpty()
}

/**
 * Botão da barra superior: aceso quando há uma TV conectada; abre o diálogo "Jogar na TV".
 * Não aparece em aparelhos sem suporte (Configurações → Vídeo explica).
 */
@Composable
fun CastButton(modifier: Modifier = Modifier, onDialogClosed: () -> Unit = {}) {
    val tvs by EmberApp.instance.tvDisplays.displays.collectAsState()
    var open by rememberSaveable { mutableStateOf(false) }
    if (!rememberTvAvailable()) return
    // clickable usa a LocalIndication: no modo console mostra a moldura de foco (o IconButton do M3 não).
    Box(
        modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { open = true },
        contentAlignment = Alignment.Center,
    ) {
        if (tvs.isEmpty()) Icon(CastIcons.Cast, "Jogar na TV")
        else Icon(CastIcons.CastConnected, "Jogar na TV (conectada)", tint = MaterialTheme.colorScheme.primary)
    }
    if (open) TvConnectDialog(onClose = { open = false; onDialogClosed() })
}

@Composable
fun TvConnectDialog(onClose: () -> Unit) {
    val app = EmberApp.instance
    val context = LocalContext.current
    val tvs by app.tvDisplays.displays.collectAsState()
    var autoStart by remember { mutableStateOf(app.prefs.tvAutoStart) }
    var opened by remember { mutableStateOf<TvConnect.Opened?>(null) }
    val connected = tvs.isNotEmpty()
    fun search() { opened = TvConnect.openSystemCast(context) }
    EmberDialog(
        title = if (connected) "TV conectada" else "Jogar na TV",
        text = if (connected) {
            tvs.joinToString("\n") { "${it.name} · ${it.mode.physicalWidth}×${it.mode.physicalHeight}" } +
                "\n\nAbra um jogo: a imagem vai para a TV e o celular vira o controle. Para desconectar, use o painel de transmissão do sistema."
        } else {
            "Toque em Buscar dispositivos e escolha a sua TV (Miracast: Smart View, Screen Share...). " +
                "Também funciona por cabo USB-C → HDMI. Depois de conectar, volte aqui: a TV aparece nesta janela e os jogos abrem nela."
        },
        confirm = DialogButton(if (connected) "Painel de transmissão" else "Buscar dispositivos") { search() },
        dismiss = DialogButton("Fechar", onClick = onClose),
        onDismissRequest = onClose,
        focusConfirm = true,
        extra = {
            Column(Modifier.fillMaxWidth()) {
                SwitchRow("Abrir os jogos na TV", "Quando uma TV estiver conectada", autoStart) {
                    autoStart = it; app.prefs.tvAutoStart = it
                }
                val hint = when (opened) {
                    TvConnect.Opened.QUICK_PANEL -> "No painel rápido, toque em Smart View (ou Transmitir) e escolha a TV."
                    TvConnect.Opened.NOTHING -> "Este aparelho não tem uma busca de TVs que o app consiga abrir. Use o atalho Smart View/Transmitir do painel rápido."
                    else -> null
                }
                if (hint != null) {
                    Text(hint, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp))
                }
                if (!connected) {
                    HelpText(
                        "Se nenhuma TV aparecer na busca:\n" +
                            "• ative o espelhamento na TV (Screen Mirroring, Screen Share, Espelhamento);\n" +
                            "• deixe o Wi-Fi e a localização do celular ligados e fique perto da TV;\n" +
                            "• Chromecast e Google TV não aceitam Miracast; TVs Samsung, LG, Fire TV e Roku em geral aceitam.",
                        Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
    )
}
