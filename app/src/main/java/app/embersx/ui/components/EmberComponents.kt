package app.embersx.ui.components

import android.view.InputDevice
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.embersx.EmberApp
import app.embersx.input.ButtonLabelStyle
import app.embersx.input.UiAction
import app.embersx.input.UiKeyMap
import app.embersx.input.UiMode
import app.embersx.ui.theme.EmberTokens
import app.embersx.ui.theme.LocalButtonLabels
import app.embersx.ui.theme.LocalSwapConfirm
import app.embersx.ui.theme.LocalUiMode

// ---------------------------------------------------------------- botões

private enum class ButtonKind { PRIMARY, TONAL, OUTLINED, TEXT }

/**
 * Botão retangular (cantos de 4 dp). Usa o clickable com LocalIndication: no modo toque, ripple; no
 * modo console, a moldura de foco.
 */
@Composable
private fun EmberButtonBase(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    kind: ButtonKind,
    danger: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(EmberTokens.cornerSmall)
    val (bg, fg) = when (kind) {
        ButtonKind.PRIMARY -> (if (danger) EmberTokens.buttonDanger else EmberTokens.button) to Color.White
        ButtonKind.TONAL -> cs.secondaryContainer to (if (danger) cs.error else cs.onSecondaryContainer)
        ButtonKind.OUTLINED, ButtonKind.TEXT -> Color.Transparent to (if (danger) cs.error else cs.primary)
    }
    val alpha = if (enabled) 1f else 0.38f
    val console = LocalUiMode.current == UiMode.CONSOLE
    var m = modifier
        .defaultMinSize(minHeight = if (console) 48.dp else 40.dp)
        .clip(shape)
        .background(bg.copy(alpha = bg.alpha * alpha))
    if (kind == ButtonKind.OUTLINED) m = m.border(1.dp, (if (danger) cs.error else cs.outline).copy(alpha = alpha), shape)
    Row(
        m.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (kind == ButtonKind.TEXT) 12.dp else 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides fg.copy(alpha = alpha),
            LocalTextStyle provides MaterialTheme.typography.labelLarge,
        ) { content() }
    }
}

@Composable
fun EmberButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, content: @Composable RowScope.() -> Unit) =
    EmberButtonBase(onClick, modifier, enabled, ButtonKind.PRIMARY, danger, content)

@Composable
fun EmberTonalButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, content: @Composable RowScope.() -> Unit) =
    EmberButtonBase(onClick, modifier, enabled, ButtonKind.TONAL, danger, content)

@Composable
fun EmberOutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, content: @Composable RowScope.() -> Unit) =
    EmberButtonBase(onClick, modifier, enabled, ButtonKind.OUTLINED, danger, content)

@Composable
fun EmberTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, content: @Composable RowScope.() -> Unit) =
    EmberButtonBase(onClick, modifier, enabled, ButtonKind.TEXT, danger, content)

// ---------------------------------------------------------------- rótulos dos botões do controle

/** Botão físico, pela posição. */
enum class PadKey { SOUTH, EAST, WEST, NORTH, L1, R1, L2, R2, START, SELECT, DPAD }

/** Que botão físico faz a ação na UI (considera confirmar/voltar invertidos). */
fun padKeyFor(action: UiAction, swap: Boolean): PadKey = when (action) {
    UiAction.CONFIRM -> if (swap) PadKey.EAST else PadKey.SOUTH
    UiAction.BACK -> if (swap) PadKey.SOUTH else PadKey.EAST
    UiAction.OPTIONS -> PadKey.NORTH
    UiAction.SECONDARY -> PadKey.WEST
    UiAction.TAB_PREV -> PadKey.L1
    UiAction.TAB_NEXT -> PadKey.R1
    UiAction.PAGE_PREV -> PadKey.L2
    UiAction.PAGE_NEXT -> PadKey.R2
    UiAction.START -> PadKey.START
    UiAction.SELECT -> PadKey.SELECT
    else -> PadKey.DPAD
}

/** Texto do botão no estilo escolhido; null = desenhar a posição (losango com o ponto preenchido). */
fun padKeyLabel(key: PadKey, style: ButtonLabelStyle): String? = when (style) {
    ButtonLabelStyle.XBOX, ButtonLabelStyle.AUTO -> when (key) {
        PadKey.SOUTH -> "A"; PadKey.EAST -> "B"; PadKey.WEST -> "X"; PadKey.NORTH -> "Y"
        PadKey.L1 -> "LB"; PadKey.R1 -> "RB"; PadKey.L2 -> "LT"; PadKey.R2 -> "RT"
        PadKey.START -> "Menu"; PadKey.SELECT -> "View"; PadKey.DPAD -> "✚"
    }
    ButtonLabelStyle.NINTENDO -> when (key) {
        PadKey.SOUTH -> "B"; PadKey.EAST -> "A"; PadKey.WEST -> "Y"; PadKey.NORTH -> "X"
        PadKey.L1 -> "L"; PadKey.R1 -> "R"; PadKey.L2 -> "ZL"; PadKey.R2 -> "ZR"
        PadKey.START -> "+"; PadKey.SELECT -> "−"; PadKey.DPAD -> "✚"
    }
    ButtonLabelStyle.POSITION -> when (key) {
        PadKey.SOUTH, PadKey.EAST, PadKey.WEST, PadKey.NORTH -> null
        PadKey.L1 -> "L1"; PadKey.R1 -> "R1"; PadKey.L2 -> "L2"; PadKey.R2 -> "R2"
        PadKey.START -> "Start"; PadKey.SELECT -> "Select"; PadKey.DPAD -> "✚"
    }
}

/** Rótulo de um botão do controle (letra, nome ou posição desenhada). */
@Composable
fun ButtonGlyph(action: UiAction, size: Dp = 22.dp) {
    val key = padKeyFor(action, LocalSwapConfirm.current)
    val text = padKeyLabel(key, LocalButtonLabels.current)
    val fg = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.heightIn(min = size).widthIn(min = size).clip(RoundedCornerShape(4.dp))
            .background(fg.copy(alpha = 0.16f)).padding(horizontal = if (text != null && text.length > 1) 5.dp else 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (text != null) {
            Text(text, color = fg, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        } else {
            val filled = key
            Canvas(Modifier.size(size - 6.dp)) {
                val r = this.size.minDimension / 7f
                val c = this.center
                val d = this.size.minDimension / 2f - r
                val spots = listOf(
                    PadKey.NORTH to androidx.compose.ui.geometry.Offset(c.x, c.y - d),
                    PadKey.SOUTH to androidx.compose.ui.geometry.Offset(c.x, c.y + d),
                    PadKey.WEST to androidx.compose.ui.geometry.Offset(c.x - d, c.y),
                    PadKey.EAST to androidx.compose.ui.geometry.Offset(c.x + d, c.y),
                )
                spots.forEach { (k, o) ->
                    if (k == filled) drawCircle(fg, r * 1.25f, o)
                    else drawCircle(fg.copy(alpha = 0.45f), r, o, style = androidx.compose.ui.graphics.drawscope.Stroke(r / 2))
                }
            }
        }
    }
}

/** Barra de dicas no rodapé (modo console): as ações que valem na tela atual. */
@Composable
fun HintBar(hints: List<Pair<UiAction, String>>, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().height(40.dp).background(EmberTokens.hintBar).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        hints.forEach { (action, label) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ButtonGlyph(action)
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

// ---------------------------------------------------------------- diálogo

/** Um botão do [EmberDialog]. */
class DialogButton(val label: String, val danger: Boolean = false, val onClick: () -> Unit)

/**
 * Diálogo de confirmação usável com o controle: no modo console o foco começa no botão seguro
 * ([dismiss]) — ou no [confirm] com [focusConfirm] — e o botão de voltar sempre cancela. A janela do
 * diálogo não passa pela Activity, então ele mesmo trata confirmar/voltar (inclusive invertidos).
 */
@Composable
fun EmberDialog(
    title: String,
    text: String?,
    confirm: DialogButton,
    dismiss: DialogButton?,
    onDismissRequest: () -> Unit,
    focusConfirm: Boolean = false,
    extra: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val console = LocalUiMode.current == UiMode.CONSOLE
    val initial = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val view = LocalView.current // a janela do diálogo, não a da Activity
        Surface(
            shape = RoundedCornerShape(EmberTokens.cornerLarge),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.padding(24.dp).widthIn(max = 520.dp).gamepadDialogKeys(view, onDismissRequest),
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                extra?.invoke(this)
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                    if (dismiss != null) {
                        EmberOutlinedButton(
                            onClick = dismiss.onClick, danger = dismiss.danger,
                            modifier = if (!focusConfirm) Modifier.focusRequester(initial) else Modifier,
                        ) { Text(dismiss.label) }
                    }
                    EmberButton(
                        onClick = confirm.onClick, danger = confirm.danger,
                        modifier = if (focusConfirm || dismiss == null) Modifier.focusRequester(initial) else Modifier,
                    ) { Text(confirm.label) }
                }
            }
        }
        if (console) LaunchedEffect(Unit) { initial.focusSoon() }
        if (console) DisposableEffect(view) {
            // Sem nada focado (modo toque) a tecla nem chega ao onPreviewKeyEvent: sai do modo toque aqui.
            val l = android.view.View.OnUnhandledKeyEventListener { _, ev ->
                (ev.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD &&
                    ev.action == AndroidKeyEvent.ACTION_DOWN && app.embersx.input.TouchModeExit.leave(view)
            }
            view.addOnUnhandledKeyEventListener(l)
            onDispose { view.removeOnUnhandledKeyEventListener(l) }
        }
    }
}

/**
 * Dentro de uma janela de diálogo: voltar (leste, ou sul invertido) fecha; confirmar vira
 * DPAD_CENTER, que o Compose entende como clique no elemento focado.
 */
fun Modifier.gamepadDialogKeys(view: android.view.View, onBack: () -> Unit): Modifier = onPreviewKeyEvent { ev ->
    val native = ev.nativeKeyEvent
    if ((native.source and InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD) return@onPreviewKeyEvent false
    if (native.action == AndroidKeyEvent.ACTION_DOWN && app.embersx.input.TouchModeExit.leave(view)) return@onPreviewKeyEvent true
    when (UiKeyMap.action(native.keyCode, EmberApp.instance.uiMode.swap.value)) {
        UiAction.BACK -> { if (ev.type == KeyEventType.KeyUp) onBack(); true }
        UiAction.CONFIRM -> {
            view.rootView.dispatchKeyEvent(
                AndroidKeyEvent(native.downTime, native.eventTime, native.action, AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                    native.repeatCount, native.metaState, native.deviceId, native.scanCode, native.flags, InputDevice.SOURCE_DPAD),
            )
            true
        }
        else -> false
    }
}

// ---------------------------------------------------------------- seletores focáveis

/**
 * Seletor "◀ valor ▶" (modo console): esquerda/direita trocam o valor, confirmar avança.
 * Substitui chips e listas curtas de opções.
 */
@Composable
fun <T> CycleSelector(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    title: String? = null,
    modifier: Modifier = Modifier,
) {
    val i = options.indexOf(selected).coerceAtLeast(0)
    fun go(delta: Int): Boolean {
        val n = (i + delta).coerceIn(0, options.lastIndex)
        if (n != i) onSelect(options[n])
        return true
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp)
            // O tratador de teclas precisa vir ANTES do elemento focável: só recebe o evento quem envolve o foco.
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.DirectionLeft -> go(-1)
                    Key.DirectionRight -> go(+1)
                    else -> false
                }
            }
            .clickable { onSelect(options[(i + 1) % options.size]) }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (title != null) Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        else Spacer(Modifier.weight(1f))
        Arrow("◀", i > 0)
        Text(
            label(options[i]),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 12.dp).widthIn(min = 96.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Arrow("▶", i < options.lastIndex)
    }
}

@Composable
private fun Arrow(s: String, active: Boolean) {
    Text(s, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (active) 1f else 0.45f), fontSize = 14.sp)
}

/** Valor numérico em passos (modo console): esquerda/direita diminuem/aumentam. Substitui o slider. */
@Composable
fun StepSelector(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    onChange: (Float) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    fun go(delta: Float): Boolean {
        val n = ((value + delta) / step).let { kotlin.math.round(it) * step }.coerceIn(range.start, range.endInclusive)
        if (n != value) onChange(n)
        return true
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            // Antes do focusable, pelo mesmo motivo do CycleSelector.
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.DirectionLeft -> go(-step)
                    Key.DirectionRight -> go(+step)
                    else -> false
                }
            }
            .indication(source, LocalIndication.current)
            .focusable(interactionSource = source)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Arrow("◀", value > range.start)
        Box(Modifier.padding(horizontal = 12.dp).width(120.dp).height(6.dp).clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.outlineVariant)) {
            val f = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth(f).height(6.dp).background(MaterialTheme.colorScheme.primary))
        }
        Text(valueLabel, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.widthIn(min = 52.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
        Spacer(Modifier.width(8.dp))
        Arrow("▶", value < range.endInclusive)
    }
}

// ---------------------------------------------------------------- foco

/**
 * Dá o foco assim que o elemento existir: tenta a cada quadro (até [frames]). Itens de listas
 * preguiçosas e de telas recém-abertas só são compostos alguns quadros depois de quem pede o foco,
 * e um requestFocus cedo demais falha sem aviso.
 */
suspend fun FocusRequester.focusSoon(frames: Int = 30): Boolean = focusWhenPossible(frames) { this }

/**
 * Tenta dar foco até conseguir: a cada quadro no início (o item pode ainda não existir) e depois a cada
 * 150 ms, porque em modo toque nenhum clickable aceita foco até o controle tirar a janela desse modo
 * ([app.embersx.input.TouchModeExit]). Termina quando o efeito que chamou sai da composição.
 */
suspend fun focusWhenPossible(frames: Int = 30, get: () -> FocusRequester?): Boolean {
    var n = 0
    while (true) {
        if (n++ < frames) androidx.compose.runtime.withFrameNanos { } else kotlinx.coroutines.delay(150)
        val r = get() ?: continue
        if (runCatching { r.requestFocus(androidx.compose.ui.focus.FocusDirection.Enter) }.getOrDefault(false)) return true
    }
}
