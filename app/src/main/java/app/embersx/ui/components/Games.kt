package app.embersx.ui.components

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.embersx.core.Ps2Core
import app.embersx.data.GameEntry
import app.embersx.emu.EmuBackend
import app.embersx.emu.EmulationActivity
import app.embersx.ui.theme.EmberTokens

/** Núcleo usado para abrir jogos: o PCSX2; o demo só num build sem a libcore.so. */
val defaultBackend: EmuBackend get() = EmuBackend.forId(if (Ps2Core.available) EmuBackend.PCSX2 else EmuBackend.DEMO)

/** Abre um jogo; [loadSlot] ≥ 0 carrega esse save state logo depois do boot. */
fun launchGame(context: Context, game: GameEntry, loadSlot: Int = -1) {
    context.startActivity(
        Intent(context, EmulationActivity::class.java)
            .putExtra(EmulationActivity.EXTRA_URI, game.uri)
            .putExtra(EmulationActivity.EXTRA_NAME, game.fileName)
            .putExtra(EmulationActivity.EXTRA_TITLE, game.title)
            .putExtra(EmulationActivity.EXTRA_SERIAL, game.serial)
            .putExtra(EmulationActivity.EXTRA_CORE, defaultBackend.id)
            .putExtra(EmulationActivity.EXTRA_LOAD_SLOT, loadSlot),
    )
}

/** "há 2 dias", "hoje"... para o último uso de um jogo. */
fun playedAgo(millis: Long?, now: Long = System.currentTimeMillis()): String? {
    if (millis == null || millis <= 0) return null
    val days = ((now - millis) / 86_400_000L).toInt()
    return when {
        days <= 0 -> "jogado hoje"
        days == 1 -> "jogado ontem"
        days < 30 -> "jogado há $days dias"
        days < 365 -> "jogado há ${days / 30} ${if (days / 30 == 1) "mês" else "meses"}"
        else -> "jogado há mais de um ano"
    }
}

/** Capa provisória: cor sólida derivada do título e as iniciais do jogo. */
@Composable
fun CoverArt(game: GameEntry, modifier: Modifier = Modifier, showSerial: Boolean = false, initialsSize: Int = 34) {
    val hue = ((game.title.hashCode() % 360) + 360) % 360
    // Cor sólida e escura o bastante para as iniciais brancas ficarem nítidas.
    val fill = Color.hsv(hue.toFloat(), 0.5f, 0.36f)
    val initials = game.title.split(' ', '-', ':').filter { it.firstOrNull()?.isLetterOrDigit() == true }
        .take(2).joinToString("") { it.take(1) }.uppercase()
    val shape = RoundedCornerShape(EmberTokens.cornerSmall)
    Box(
        modifier.clip(shape).background(fill)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(initials, color = Color.White, fontSize = initialsSize.sp, fontWeight = FontWeight.Bold)
        if (showSerial && game.serial.isNotEmpty()) {
            Text(
                game.serial,
                color = Color.White,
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
