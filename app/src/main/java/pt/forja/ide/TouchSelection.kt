package pt.forja.ide

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.magnifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import pt.forja.core.Edit
import pt.forja.core.Editing
import kotlin.math.abs

/** Raio das pegas. */
private val KNOB = 10.dp

/**
 * Seleção com o dedo: premir seleciona a palavra e, sem levantar, a seleção segue o dedo; nas pegas é igual. Num espaço vazio é o cursor que anda.
 *
 * É feita aqui e não pelo Compose porque este soma os movimentos do dedo sem contar com o deslocamento do editor: assim que o texto
 * desliza, a seleção deixa de estar debaixo do dedo. Aqui as posições são sempre as da janela do editor, que não desliza.
 * O rato e o teclado continuam a cargo do Compose.
 */
internal class TouchSelection(private val vm: IdeViewModel, private val f: OpenFile, density: Density) {
    private val pad = with(density) { 8.dp.toPx() }
    private val knob = with(density) { KNOB.toPx() }
    private val zone = with(density) { 48.dp.toPx() }
    private val fast = with(density) { 700.dp.toPx() }
    private val bare = with(density) { 24.dp.toPx() }
    /** Largura dos números das linhas. */
    var gutter = 0
    var origin = Offset.Zero
    var mouse by mutableStateOf(false); private set
    /** O ponto a ampliar enquanto o dedo tapa o texto. */
    var lens by mutableStateOf(Offset.Unspecified); private set
    /** O cursor posto com o dedo tem pega; deixa de a ter quando se escreve ou o cursor muda por outra razão. */
    private var caret by mutableStateOf<Mark?>(null)
    private var menu by mutableStateOf<Mark?>(null)
    private var tapped = 0L
    private var tappedAt = Offset.Zero

    private data class Mark(val text: String, val selection: TextRange)
    private fun now() = Mark(f.value.text, f.value.selection)

    enum class Knob { START, END, CURSOR }

    /** Retângulo do cursor na posição [o], na janela do editor. */
    fun spot(o: Int): Rect? {
        val l = f.layout ?: return null
        return l.getCursorRect(o.coerceIn(0, l.layoutInput.text.length)).translate(gutter + pad - f.horizontal.value, pad - f.vertical.value)
    }
    private fun inside(p: Offset) = Offset(p.x.coerceIn(gutter.toFloat(), maxOf(gutter, f.window.width).toFloat()), p.y.coerceIn(0f, f.window.height.toFloat()))
    private fun offset(at: Offset): Int? {
        val l = f.layout ?: return null
        val p = inside(at)
        // por baixo da última linha é o fim do ficheiro
        if (p.y - pad + f.vertical.value > l.getLineBottom(l.lineCount - 1)) return f.value.text.length
        return l.getOffsetForPosition(Offset(p.x - gutter - pad + f.horizontal.value, p.y - pad + f.vertical.value)).coerceIn(0, f.value.text.length)
    }
    /** O dedo está depois do fim da linha ou por baixo da última? */
    private fun empty(p: Offset): Boolean {
        val l = f.layout ?: return true
        val y = p.y - pad + f.vertical.value
        return y > l.getLineBottom(l.lineCount - 1) || p.x - gutter - pad + f.horizontal.value > l.getLineRight(l.getLineForVerticalPosition(y)) + bare
    }

    /** O toque foi em cima de uma vírgula que vem a seguir a [o]: o cursor passa para depois dela, que é onde se continua a escrever. */
    private fun onComma(p: Offset, o: Int): Boolean {
        val l = f.layout ?: return false
        return f.value.text.getOrNull(o) == ',' && o < l.layoutInput.text.length && l.getBoundingBox(o).contains(Offset(p.x - gutter - pad + f.horizontal.value, p.y - pad + f.vertical.value))
    }

    fun knobs(): List<Pair<Knob, Offset>> {
        val s = f.value.selection
        if (mouse || !f.focused && !f.held) return emptyList()
        val l = if (!s.collapsed) listOf(Knob.START to s.min, Knob.END to s.max) else if (caret == now()) listOf(Knob.CURSOR to s.start) else return emptyList()
        return l.mapNotNull { (k, o) -> spot(o)?.let { k to Offset(it.left, it.bottom) } }.filter { (_, p) -> p.y > 0 && p.y <= f.window.height + 1 && p.x >= gutter }
    }
    private fun body(k: Knob, p: Offset) = when (k) { Knob.START -> Offset(p.x - knob, p.y + knob); Knob.END -> Offset(p.x + knob, p.y + knob); Knob.CURSOR -> Offset(p.x, p.y + knob * 1.4f) }

    private fun select(a: Int, b: Int, haptic: HapticFeedback?) {
        val r = TextRange(minOf(a, b), maxOf(a, b))
        if (r == f.value.selection) return
        vm.onEdit(f, TextFieldValue(f.value.text, r))
        haptic?.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    private fun magnify(p: Offset, o: Int) { lens = spot(o)?.let { Offset(inside(p).x, it.center.y) } ?: Offset.Unspecified }

    suspend fun PointerInputScope.gestures(haptic: HapticFeedback, focus: () -> Unit, keyboard: () -> Unit) = awaitEachGesture {
        // antes do campo de texto e do deslocamento: o que for consumido aqui já não lhes chega
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        mouse = down.type == PointerType.Mouse
        // com o texto a deslizar, o toque serve para o parar
        if (mouse || f.layout == null || f.vertical.isScrollInProgress || f.horizontal.isScrollInProgress) return@awaitEachGesture
        val from = down.position
        val grip = knobs().map { (k, p) -> Triple(k, p, (body(k, p) - from).getDistance()) }.filter { it.third < knob * 2 }.minByOrNull { it.third }
        try {
            if (grip != null) {
                down.consume()
                val (k, p) = grip
                val s = f.value.selection
                val old = menu
                menu = null; f.held = true
                // o dedo agarra a pega por baixo da linha: a diferença mantém-se até ao fim
                val line = spot(s.max)?.height ?: 0f
                val by = Offset(p.x, p.y - line / 2) - from
                val other = if (k == Knob.START) s.max else s.min
                val moved = follow(down.id, from) { at ->
                    val o = offset(at + by) ?: return@follow
                    if (k == Knob.CURSOR) { select(o, o, haptic); caret = now() } else if (o != other) select(other, o, haptic)
                    magnify(at + by, o)
                }
                menu = if (!moved && k == Knob.CURSOR && old != null) null else now()
                return@awaitEachGesture
            }
            if (from.x < gutter) return@awaitEachGesture
            val twice = down.uptimeMillis - tapped < viewConfiguration.doubleTapTimeoutMillis && (from - tappedAt).getDistance() < zone / 2
            tapped = 0L
            if (twice) down.consume() else when (withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { tap(down.id, from) }) {
                true -> {
                    val o = (offset(from) ?: return@awaitEachGesture).let { if (onComma(from, it)) it + 1 else it }
                    val on = !empty(from)
                    select(o, o, null); caret = now(); menu = null
                    tapped = down.uptimeMillis; tappedAt = from
                    focus(); keyboard()
                    if (on) vm.tapped(f)
                    return@awaitEachGesture
                }
                false -> return@awaitEachGesture
                null -> {}
            }
            val o = offset(from) ?: return@awaitEachGesture
            val (a, b) = if (empty(from)) o to o else Editing.wordAt(f.value.text, o)
            menu = null; f.held = true
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            select(a, b, null); caret = now(); magnify(from, o)
            follow(down.id, from) { at ->
                val to = offset(at) ?: return@follow
                // a palavra onde se começou fica sempre selecionada
                if (a == b) { select(to, to, haptic); caret = now() } else select(minOf(a, to), maxOf(b, to), haptic)
                magnify(at, to)
            }
            menu = now()
            // só agora, para o teclado não abrir com a seleção a meio
            focus()
        } finally { f.held = false; lens = Offset.Unspecified }
    }

    /** True se foi um toque, false se o dedo saiu do sítio. */
    private suspend fun AwaitPointerEventScope.tap(id: PointerId, from: Offset): Boolean {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val c = e.changes.firstOrNull { it.id == id } ?: return false
            if (e.changes.size > 1 || c.isConsumed || (c.position - from).getDistance() > viewConfiguration.touchSlop) return false
            if (!c.pressed) { c.consume(); return true }
        }
    }

    /** Segue o dedo até ele se levantar. Parado junto a uma ponta, o texto continua a deslizar. Devolve se o dedo saiu do sítio. */
    private suspend fun AwaitPointerEventScope.follow(id: PointerId, from: Offset, move: (Offset) -> Unit): Boolean {
        var at = from; var moved = false; var last = System.nanoTime()
        while (true) {
            val e = withTimeoutOrNull(16) { awaitPointerEvent(PointerEventPass.Initial) }
            if (e != null) {
                e.changes.forEach { it.consume() }
                val c = e.changes.firstOrNull { it.id == id } ?: return moved
                if (!c.pressed) return moved
                at = c.position
                if ((at - from).getDistance() > viewConfiguration.touchSlop / 2) moved = true
            }
            val t = System.nanoTime(); val dt = ((t - last) / 1e9f).coerceAtMost(0.05f); last = t
            if (!moved) continue
            scroll(at, from, dt); move(at)
        }
    }

    private fun scroll(at: Offset, from: Offset, dt: Float) {
        // quem começa já junto a uma ponta só faz deslizar se passar para lá de onde começou
        val y = Editing.pull(at.y, minOf(zone, from.y), maxOf(f.window.height - zone, from.y), zone)
        val l = f.layout ?: return
        // para baixo, só até à última linha: o resto é espaço vazio
        if (y < 0f || y > 0f && l.getLineBottom(l.lineCount - 1) + pad - f.vertical.value > f.window.height) f.vertical.dispatchRawDelta(y * abs(y) * fast * dt + y * 0.1f * fast * dt)
        val x = Editing.pull(at.x, minOf(gutter + zone / 2, from.x), maxOf(f.window.width - zone / 2, from.x), zone)
        // para a direita, só até ao fim da linha onde está o dedo
        val end = l.getLineRight(l.getLineForVerticalPosition(inside(at).y - pad + f.vertical.value)) + gutter + pad + bare - f.horizontal.value
        if (x < 0f || x > 0f && end > f.window.width) f.horizontal.dispatchRawDelta(x * fast / 2 * dt)
    }

    /** Onde mostrar o menu de copiar e colar, ou null se não for para mostrar. */
    private fun menuAt(): Rect? {
        if (f.held || !f.focused || menu == null || menu != now() || f.vertical.isScrollInProgress || f.horizontal.isScrollInProgress) return null
        val s = f.value.selection
        val a = spot(s.min) ?: return null; val b = spot(s.max) ?: return null
        val w = f.window.width.toFloat(); val h = f.window.height.toFloat()
        val same = a.top == b.top
        return Rect((if (same) a.left else gutter.toFloat()).coerceIn(0f, w), a.top.coerceIn(0f, h), (if (same) b.left else w).coerceIn(0f, w), (b.bottom + knob * 2).coerceIn(0f, h)).translate(origin)
    }

    @Composable
    fun Menu() {
        val bar = LocalTextToolbar.current
        val clip = LocalClipboardManager.current
        LaunchedEffect(this, bar) {
            snapshotFlow { menuAt() }.collect { r ->
                if (r == null) { bar.hide(); return@collect }
                val s = f.value.selection; val text = f.value.text
                fun copy() = clip.setText(AnnotatedString(f.value.text.substring(f.value.selection.min, f.value.selection.max)))
                fun put(x: String) = vm.apply(f) { Edit(it.text.replaceRange(minOf(it.start, it.end), maxOf(it.start, it.end), x), minOf(it.start, it.end) + x.length) }
                bar.showMenu(
                    r,
                    onCopyRequested = if (s.collapsed) null else ({ copy(); select(f.value.selection.max, f.value.selection.max, null) }),
                    onPasteRequested = if (clip.hasText()) ({ clip.getText()?.let { put(it.text) }; Unit }) else null,
                    onCutRequested = if (s.collapsed) null else ({ copy(); put("") }),
                    onSelectAllRequested = if (s.length == text.length) null else ({ select(0, f.value.text.length, null); menu = now() })
                )
            }
        }
        DisposableEffect(this, bar) { onDispose { bar.hide() } }
    }
}

/** Tem de ficar por fora do deslocamento, para as posições serem as da janela. */
internal fun Modifier.touchSelection(t: TouchSelection, color: Color, haptic: HapticFeedback, focus: () -> Unit, keyboard: () -> Unit) = this
    .onGloballyPositioned { t.origin = it.positionInRoot() }
    .magnifier(sourceCenter = { t.lens })
    .pointerInput(t) { with(t) { gestures(haptic, focus, keyboard) } }
    .drawWithContent { drawContent(); for ((k, p) in t.knobs()) knob(k, p, color) }

private fun DrawScope.knob(k: TouchSelection.Knob, p: Offset, color: Color) {
    val r = KNOB.toPx()
    // um círculo com o canto que aponta para o texto
    fun drop(side: Float) { drawCircle(color, r, Offset(p.x + side * r, p.y + r)); drawRect(color, Offset(if (side < 0) p.x - r else p.x, p.y), Size(r, r)) }
    when (k) { TouchSelection.Knob.START -> drop(-1f); TouchSelection.Knob.END -> drop(1f); TouchSelection.Knob.CURSOR -> rotate(45f, p) { drop(1f) } }
}

/** Para o dedo, o campo de texto nunca chega a ver um toque demorado nem duplo: as pegas dele apareceriam por cima destas. */
internal class NoLongPress(private val base: ViewConfiguration, private val t: TouchSelection) : ViewConfiguration by base {
    override val longPressTimeoutMillis get() = if (t.mouse) base.longPressTimeoutMillis else 3_600_000L
    override val doubleTapTimeoutMillis get() = if (t.mouse) base.doubleTapTimeoutMillis else 0L
}

/** O campo de texto esconderia o menu que [TouchSelection] mostra. */
internal object NoToolbar : TextToolbar {
    override val status = TextToolbarStatus.Hidden
    override fun hide() {}
    override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {}
}
