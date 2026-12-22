package app.embersx.ui.theme

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.embersx.EmberApp
import app.embersx.input.ButtonLabelStyle
import app.embersx.input.UiMode
import kotlinx.coroutines.launch

// Paleta do PS2: preto fosco do console, azul profundo nos botões, azul claro nos destaques.
// Só cores sólidas. Texto claro sobre fundo escuro, com contraste WCAG AA ou melhor:
// texto principal 18:1, secundário 13:1, destaques azuis 11:1, branco sobre o azul dos botões 7,6:1.
// O fundo da janela antes do Compose desenhar fica em res/values/colors.xml (app_background).
private val Ps2Black = Color(0xFF0B0B0F)
private val Ps2Blue = Color(0xFF1E4BB8)
private val Ps2BlueLight = Color(0xFFA5C4FF)
private val TextMain = Color(0xFFF5F7FA)
private val TextSoft = Color(0xFFD0D4DE)

private val AppColors = darkColorScheme(
    primary = Ps2BlueLight,
    onPrimary = Color(0xFF00153D),
    primaryContainer = Ps2Blue,
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFA9BCDB),
    onSecondary = Color(0xFF0B1A33),
    secondaryContainer = Color(0xFF243256),
    onSecondaryContainer = Color.White,
    tertiary = Color(0xFFA9BCDB),
    background = Ps2Black,
    onBackground = TextMain,
    surface = Color(0xFF121218),
    onSurface = TextMain,
    surfaceVariant = Color(0xFF262632),
    onSurfaceVariant = TextSoft,
    surfaceTint = Color.Transparent, // sem véu azulado sobre as superfícies elevadas
    surfaceContainerLowest = Color(0xFF08080B),
    surfaceContainerLow = Color(0xFF141419),
    surfaceContainer = Color(0xFF18181F),
    surfaceContainerHigh = Color(0xFF1F1F29),
    surfaceContainerHighest = Color(0xFF262632),
    inverseSurface = TextMain,
    inverseOnSurface = Ps2Black,
    outline = Color(0xFF6A7084),
    outlineVariant = Color(0xFF363A4A),
    error = Color(0xFFFF9C9C),
    onError = Color.Black,
)

/** Tokens do visual (especificação §4) que o Material não cobre. */
object EmberTokens {
    val focus = Color(0xFFFFFFFF)
    val focusGlow = Color(0x59A5C4FF) // azul claro a 35%
    val panel = Color(0xFF141419)
    val panelRaised = Color(0xFF1F1F29)
    val hintBar = Color(0xFF08080B)
    val danger = Color(0xFFFF9C9C)
    /** Botão principal: azul do PS2 com texto branco; o de perigo, vermelho escuro com texto branco. */
    val button = Ps2Blue
    val buttonDanger = Color(0xFFB3261E)
    val cornerSmall = 4.dp
    val cornerLarge = 8.dp
    val focusStroke = 3.dp
}

/** Modo da interface (toque ou console), para as telas escolherem a apresentação. */
val LocalUiMode = compositionLocalOf { UiMode.TOUCH }

/** Estilo dos rótulos dos botões já resolvido (nunca AUTO). */
val LocalButtonLabels = compositionLocalOf { ButtonLabelStyle.POSITION }

/** Confirmar e voltar invertidos (afeta as dicas na tela). */
val LocalSwapConfirm = compositionLocalOf { false }

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(4.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(8.dp),
)

/** Títulos mais firmes e rótulos espaçados; no modo console, toda a escala sobe um passo. */
private fun typography(console: Boolean): Typography {
    val base = Typography()
    fun TextStyle.bump(): TextStyle = if (console) copy(fontSize = fontSize * 1.12f, lineHeight = lineHeight * 1.12f) else this
    fun TextStyle.title(): TextStyle = copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
    return base.copy(
        displaySmall = base.displaySmall.title().bump(),
        headlineLarge = base.headlineLarge.title().bump(),
        headlineMedium = base.headlineMedium.title().bump(),
        headlineSmall = base.headlineSmall.title().bump(),
        titleLarge = base.titleLarge.title().bump(),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold).bump(),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold).bump(),
        bodyLarge = base.bodyLarge.bump(),
        bodyMedium = base.bodyMedium.bump(),
        bodySmall = base.bodySmall.bump(),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp).bump(),
        labelMedium = base.labelMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp).bump(),
        labelSmall = base.labelSmall.copy(letterSpacing = 0.5.sp).bump(),
    )
}

@Composable
fun EmberTheme(content: @Composable () -> Unit) {
    val app = EmberApp.instance
    val mode by app.uiMode.mode.collectAsState()
    val labelPref by app.uiMode.labels.collectAsState()
    val swap by app.uiMode.swap.collectAsState()
    val controllers by app.controllers.controllers.collectAsState()
    val console = mode == UiMode.CONSOLE
    MaterialTheme(colorScheme = AppColors, shapes = AppShapes, typography = typography(console)) {
        CompositionLocalProvider(
            // Cor padrão de texto e ícones fora de Surface/Scaffold (a tela inicial, por exemplo):
            // sem isto o Compose usa preto, invisível no fundo escuro.
            LocalContentColor provides AppColors.onBackground,
            LocalUiMode provides mode,
            LocalButtonLabels provides ButtonLabelStyle.resolve(labelPref, controllers.firstOrNull()?.vendorId),
            LocalSwapConfirm provides swap,
            // No modo console todo elemento clicável mostra o foco com moldura (clickable usa LocalIndication).
            LocalIndication provides (if (console) FocusFrameIndication else LocalIndication.current),
            content = content,
        )
    }
}

/**
 * Indicação do modo console: fundo azul translúcido e borda branca de 3 dp no elemento focado,
 * leve clareada ao pressionar. Sem animação contínua (aparelho fraco).
 */
object FocusFrameIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = FocusFrameNode(interactionSource)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 7
}

private class FocusFrameNode(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode {
    private var focused = false
    private var pressed = false

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect { i ->
                when (i) {
                    is FocusInteraction.Focus -> focused = true
                    is FocusInteraction.Unfocus -> focused = false
                    is PressInteraction.Press -> pressed = true
                    is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
                }
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val r = CornerRadius(EmberTokens.cornerSmall.toPx())
        if (focused) drawRoundRect(EmberTokens.focusGlow, cornerRadius = r)
        drawContent()
        if (pressed) drawRoundRect(Color.White.copy(alpha = 0.12f), cornerRadius = r)
        if (focused) {
            val w = EmberTokens.focusStroke.toPx()
            drawRoundRect(
                EmberTokens.focus,
                topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2),
                size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
                cornerRadius = r,
                style = Stroke(w),
            )
        }
    }
}
