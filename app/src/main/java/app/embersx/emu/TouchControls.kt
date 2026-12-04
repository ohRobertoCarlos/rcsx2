package app.embersx.emu

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import kotlin.math.hypot
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONObject

/** Partes dos controles na tela que podem ser movidas e redimensionadas no editor. */
enum class TouchElement(val label: String) {
    DPAD("Direcional"), FACE("Botões de ação"), LSTICK("Analógico esquerdo"), RSTICK("Analógico direito"),
    L1("L1"), L2("L2"), R1("R1"), R2("R2"), SELECT("Select"), START("Start"), L3("L3"), R3("R3"),
}

/** Deslocamento (em dp, a partir da posição padrão) e escala de um elemento. */
data class ElementCustom(val dx: Float = 0f, val dy: Float = 0f, val scale: Float = 1f)

/** Personalização dos controles na tela (AppPrefs.touchLayout). */
data class TouchCustom(val elements: Map<TouchElement, ElementCustom> = emptyMap()) {
    fun of(e: TouchElement) = elements[e] ?: ElementCustom()
    fun with(e: TouchElement, c: ElementCustom) = TouchCustom(elements + (e to c))

    fun toJson(): String = JSONObject().apply {
        elements.forEach { (e, c) -> put(e.name, JSONArray(listOf(c.dx.toDouble(), c.dy.toDouble(), c.scale.toDouble()))) }
    }.toString()

    companion object {
        fun fromJson(json: String?): TouchCustom = runCatching {
            val o = JSONObject(json ?: return TouchCustom())
            TouchCustom(o.keys().asSequence().mapNotNull { k ->
                val e = runCatching { TouchElement.valueOf(k) }.getOrNull() ?: return@mapNotNull null
                val a = o.getJSONArray(k)
                e to ElementCustom(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat())
            }.toMap())
        }.getOrDefault(TouchCustom())
    }
}

private enum class Glyph { TRIANGLE, CIRCLE, CROSS, SQUARE, TEXT }

private data class TouchButton(
    val bit: Int, val center: Offset, val radius: Float, val label: String, val glyph: Glyph, val color: Color,
    val element: TouchElement,
)

/** Posições calculadas a partir do tamanho da tela (paisagem) e da personalização. Tudo em px. */
private class TouchLayout(size: IntSize, private val density: Float, scale: Float, private val custom: TouchCustom) {
    val w = size.width.toFloat()
    val h = size.height.toFloat()
    private val u = density * scale  // 1 "dp escalado"

    private fun pos(e: TouchElement, base: Offset) = custom.of(e).let { base + Offset(it.dx, it.dy) * density }
    private val s = TouchElement.entries.associateWith { custom.of(it).scale }

    val stickRadiusL = 52 * u * s.getValue(TouchElement.LSTICK)
    val stickRadiusR = 52 * u * s.getValue(TouchElement.RSTICK)
    val leftStick = pos(TouchElement.LSTICK, Offset(min(250 * u, w * 0.28f), h - 78 * u))
    val rightStick = pos(TouchElement.RSTICK, Offset(w - min(250 * u, w * 0.28f), h - 78 * u))

    val dpadCenter = pos(TouchElement.DPAD, Offset(105 * u, h * 0.52f))
    val dpadRadius = 62 * u * s.getValue(TouchElement.DPAD)

    private val faceScale = s.getValue(TouchElement.FACE)
    val face = pos(TouchElement.FACE, Offset(w - 105 * u, h * 0.52f))
    private val fo = 44 * u * faceScale
    private val fr = 24 * u * faceScale

    private fun small(e: TouchElement, bit: Int, base: Offset, r: Float, label: String) =
        TouchButton(bit, pos(e, base), r * u * s.getValue(e), label, Glyph.TEXT, Color.White, e)

    val buttons = listOf(
        TouchButton(PadButtons.TRIANGLE, face + Offset(0f, -fo), fr, "", Glyph.TRIANGLE, Color(0xFF63D6B4), TouchElement.FACE),
        TouchButton(PadButtons.CIRCLE, face + Offset(fo, 0f), fr, "", Glyph.CIRCLE, Color(0xFFFF6B7A), TouchElement.FACE),
        TouchButton(PadButtons.CROSS, face + Offset(0f, fo), fr, "", Glyph.CROSS, Color(0xFF8AB4FF), TouchElement.FACE),
        TouchButton(PadButtons.SQUARE, face + Offset(-fo, 0f), fr, "", Glyph.SQUARE, Color(0xFFF59BD8), TouchElement.FACE),
        small(TouchElement.L2, PadButtons.L2, Offset(62 * u, 34 * u), 24f, "L2"),
        small(TouchElement.L1, PadButtons.L1, Offset(62 * u, 88 * u), 24f, "L1"),
        small(TouchElement.R2, PadButtons.R2, Offset(w - 62 * u, 34 * u), 24f, "R2"),
        small(TouchElement.R1, PadButtons.R1, Offset(w - 62 * u, 88 * u), 24f, "R1"),
        small(TouchElement.SELECT, PadButtons.SELECT, Offset(w / 2 - 56 * u, h - 26 * u), 19f, "SEL"),
        small(TouchElement.START, PadButtons.START, Offset(w / 2 + 56 * u, h - 26 * u), 19f, "STA"),
        small(TouchElement.L3, PadButtons.L3, Offset(min(250 * u, w * 0.28f) + 82 * u, h - 26 * u), 17f, "L3"),
        small(TouchElement.R3, PadButtons.R3, Offset(w - min(250 * u, w * 0.28f) - 82 * u, h - 26 * u), 17f, "R3"),
    )

    fun dpadBits(p: Offset): Int {
        val d = p - dpadCenter
        val len = hypot(d.x, d.y)
        if (len > dpadRadius * 1.35f || len < dpadRadius * 0.18f) return 0
        var bits = 0
        // Zonas de 67° por direção permitem diagonais.
        if (d.y < -0.38f * len) bits = bits or PadButtons.UP
        if (d.y > 0.38f * len) bits = bits or PadButtons.DOWN
        if (d.x < -0.38f * len) bits = bits or PadButtons.LEFT
        if (d.x > 0.38f * len) bits = bits or PadButtons.RIGHT
        return bits
    }

    fun buttonBits(p: Offset): Int {
        var bits = 0
        for (b in buttons) if ((p - b.center).getDistance() <= b.radius * 1.3f) bits = bits or b.bit
        return bits or dpadBits(p)
    }

    /** 0 = esquerdo, 1 = direito, -1 = nenhum. */
    fun stickAt(p: Offset): Int = when {
        (p - leftStick).getDistance() <= stickRadiusL * 1.4f -> 0
        (p - rightStick).getDistance() <= stickRadiusR * 1.4f -> 1
        else -> -1
    }

    /** Centro e raio de cada elemento, para o editor (seleção e contorno). */
    fun bounds(e: TouchElement): Pair<Offset, Float> = when (e) {
        TouchElement.DPAD -> dpadCenter to dpadRadius * 1.1f
        TouchElement.FACE -> face to fo + fr * 1.1f
        TouchElement.LSTICK -> leftStick to stickRadiusL * 1.1f
        TouchElement.RSTICK -> rightStick to stickRadiusR * 1.1f
        else -> buttons.first { it.element == e }.let { it.center to it.radius * 1.3f }
    }

    /** O elemento sob o dedo (o menor que contém o ponto). */
    fun elementAt(p: Offset): TouchElement? = TouchElement.entries
        .map { it to bounds(it) }
        .filter { (_, b) -> (p - b.first).getDistance() <= b.second }
        .minByOrNull { (_, b) -> b.second }?.first
}

/**
 * Controles na tela com multitoque: botões, D-pad com diagonais, dois analógicos
 * (o dedo que começa no analógico fica "preso" nele até soltar).
 * Com [editing], os toques movem os elementos (arrastar) em vez de apertar botões.
 */
@Composable
fun TouchControls(
    opacity: Float,
    scale: Float,
    vibrate: Boolean,
    onButtons: (Int) -> Unit,
    onStick: (right: Boolean, x: Float, y: Float) -> Unit,
    modifier: Modifier = Modifier,
    custom: TouchCustom = TouchCustom(),
    editing: Boolean = false,
    selected: TouchElement? = null,
    onSelect: (TouchElement?) -> Unit = {},
    onCustomChange: (TouchCustom) -> Unit = {},
) {
    val density = LocalDensity.current.density
    val view = LocalView.current
    val measurer = rememberTextMeasurer()
    var size by remember { mutableStateOf(IntSize.Zero) }
    val layout = remember(size, scale, density, custom) { TouchLayout(size, density, scale, custom) }
    val currentCustom by rememberUpdatedState(custom)
    var pressed by remember { mutableIntStateOf(0) }
    var leftKnob by remember { mutableStateOf(Offset.Zero) }
    var rightKnob by remember { mutableStateOf(Offset.Zero) }

    val input = if (editing) {
        Modifier.pointerInput(size, scale) {
            awaitPointerEventScope {
                var dragging: TouchElement? = null
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull() ?: continue
                    if (c.pressed && !c.previousPressed) {
                        dragging = TouchLayout(size, density, scale, currentCustom).elementAt(c.position)
                        onSelect(dragging)
                    } else if (c.pressed && dragging != null) {
                        val d = (c.position - c.previousPosition) / density
                        val e = dragging!!
                        val cur = currentCustom.of(e)
                        onCustomChange(currentCustom.with(e, cur.copy(dx = cur.dx + d.x, dy = cur.dy + d.y)))
                    } else if (!c.pressed) {
                        dragging = null
                    }
                    c.consume()
                }
            }
        }
    } else {
        Modifier.pointerInput(layout) {
            val stickOwner = HashMap<PointerId, Int>()
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent()
                    var bits = 0
                    for (c in ev.changes) {
                        if (!c.pressed) {
                            when (stickOwner.remove(c.id)) {
                                0 -> { leftKnob = Offset.Zero; onStick(false, 0f, 0f) }
                                1 -> { rightKnob = Offset.Zero; onStick(true, 0f, 0f) }
                            }
                            continue
                        }
                        if (!c.previousPressed) {
                            val st = layout.stickAt(c.position)
                            if (st >= 0) stickOwner[c.id] = st
                        }
                        when (stickOwner[c.id]) {
                            0, 1 -> {
                                val right = stickOwner[c.id] == 1
                                val center = if (right) layout.rightStick else layout.leftStick
                                var d = (c.position - center) / (if (right) layout.stickRadiusR else layout.stickRadiusL)
                                val len = d.getDistance()
                                if (len > 1f) d /= len
                                if (right) rightKnob = d else leftKnob = d
                                onStick(right, d.x, d.y)
                            }
                            else -> bits = bits or layout.buttonBits(c.position)
                        }
                        c.consume()
                    }
                    if (bits != pressed) {
                        if (vibrate && (bits and pressed.inv()) != 0) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        }
                        pressed = bits
                        onButtons(bits)
                    }
                }
            }
        }
    }

    Canvas(modifier.fillMaxSize().onSizeChanged { size = it }.then(input)) {
        if (size == IntSize.Zero) return@Canvas
        val base = Color.White.copy(alpha = 0.18f * opacity / 0.55f)
        val line = Color.White.copy(alpha = opacity)
        val stroke = 2.5f * density

        // Analógicos
        for ((center, knob, r) in listOf(
            Triple(layout.leftStick, leftKnob, layout.stickRadiusL),
            Triple(layout.rightStick, rightKnob, layout.stickRadiusR),
        )) {
            drawCircle(base, r, center)
            drawCircle(line, r, center, style = Stroke(stroke))
            drawCircle(line.copy(alpha = opacity * 0.8f), r * 0.45f, center + knob * r * 0.6f)
        }

        // D-pad (cruz)
        val arm = layout.dpadRadius * 0.36f
        val dp = layout.dpadCenter
        for ((bit, dir) in listOf(PadButtons.UP to Offset(0f, -1f), PadButtons.DOWN to Offset(0f, 1f),
            PadButtons.LEFT to Offset(-1f, 0f), PadButtons.RIGHT to Offset(1f, 0f))) {
            val c = dp + dir * (layout.dpadRadius * 0.6f)
            val on = (pressed and bit) != 0
            drawRoundRect(
                if (on) line else base,
                topLeft = c - Offset(arm, arm), size = Size(arm * 2, arm * 2),
                cornerRadius = CornerRadius(6 * density),
            )
            drawRoundRect(line, c - Offset(arm, arm), Size(arm * 2, arm * 2), CornerRadius(6 * density), style = Stroke(stroke))
        }

        // Botões
        for (b in layout.buttons) {
            val on = (pressed and b.bit) != 0
            drawCircle(if (on) b.color.copy(alpha = opacity * 0.6f) else base, b.radius, b.center)
            drawCircle(line, b.radius, b.center, style = Stroke(stroke))
            drawGlyph(b, if (b.glyph == Glyph.TEXT) line else b.color.copy(alpha = opacity), stroke)
            if (b.glyph == Glyph.TEXT) {
                val t = measurer.measure(
                    b.label,
                    TextStyle(color = line, fontSize = (b.radius / density * 0.62f).sp, fontWeight = FontWeight.Bold),
                )
                drawText(t, topLeft = b.center - Offset(t.size.width / 2f, t.size.height / 2f))
            }
        }

        // Editor: contorno de cada elemento; o selecionado em destaque.
        if (editing) {
            for (e in TouchElement.entries) {
                val (c, r) = layout.bounds(e)
                val sel = e == selected
                drawCircle(
                    if (sel) Color(0xFF7FB0FF) else Color.White.copy(alpha = 0.35f), r, c,
                    style = Stroke(if (sel) stroke * 1.6f else stroke, pathEffect = if (sel) null else PathEffect.dashPathEffect(floatArrayOf(12f, 10f))),
                )
            }
        }
    }
}

private fun DrawScope.drawGlyph(b: TouchButton, color: Color, stroke: Float) {
    val r = b.radius * 0.45f
    val c = b.center
    when (b.glyph) {
        Glyph.CIRCLE -> drawCircle(color, r, c, style = Stroke(stroke * 1.2f))
        Glyph.SQUARE -> drawRect(color, c - Offset(r * 0.85f, r * 0.85f), Size(r * 1.7f, r * 1.7f), style = Stroke(stroke * 1.2f))
        Glyph.CROSS -> {
            drawLine(color, c + Offset(-r, -r), c + Offset(r, r), stroke * 1.3f)
            drawLine(color, c + Offset(-r, r), c + Offset(r, -r), stroke * 1.3f)
        }
        Glyph.TRIANGLE -> {
            val p = Path().apply {
                moveTo(c.x, c.y - r)
                lineTo(c.x + r * 0.95f, c.y + r * 0.7f)
                lineTo(c.x - r * 0.95f, c.y + r * 0.7f)
                close()
            }
            drawPath(p, color, style = Stroke(stroke * 1.2f))
        }
        Glyph.TEXT -> Unit
    }
}
