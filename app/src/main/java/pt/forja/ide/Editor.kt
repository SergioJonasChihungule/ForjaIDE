package pt.forja.ide

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.filterNotNull
import pt.forja.core.Editing
import pt.forja.core.Highlighter
import pt.forja.core.Lexer
import pt.forja.core.Problem
import pt.forja.core.Severity
import pt.forja.core.Span
import pt.forja.core.Style
import kotlin.math.ceil

private const val MARGIN = 60
private const val MAX_HIGHLIGHT = 300_000
/** Altura da linha em relação à letra. */
internal const val LINE = 1.3f

@Composable
fun Editor(vm: IdeViewModel, f: OpenFile, modifier: Modifier = Modifier) {
    Column(modifier) {
        if (vm.finding) FindBar(vm, f)
        CodeArea(vm, f, Modifier.weight(1f).fillMaxWidth())
    }
}

@Composable
private fun CodeArea(vm: IdeViewModel, f: OpenFile, modifier: Modifier) {
    val vs = f.vertical
    val hs = f.horizontal
    val density = LocalDensity.current
    val colors = LocalCode.current
    val cs = MaterialTheme.colorScheme
    val lineSp = (vm.fontSize * LINE).sp
    val guess = with(density) { lineSp.toPx() }
    val linePx by remember(f, guess) { derivedStateOf { f.layout?.let { (it.getLineBottom(it.lineCount - 1) - it.getLineTop(0)) / it.lineCount }?.takeIf { it > 0 } ?: guess } }
    val height = f.window.height
    val text = f.value.text
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = vm.fontSize.sp, lineHeight = lineSp, color = cs.onSurface)
    val lines = remember(text) { text.count { it == '\n' } + 1 }
    val spans = remember(text, f.path) { if (text.length > MAX_HIGHLIGHT) emptyList() else Highlighter.highlight(f.path, text) }
    val starts = remember(text) { IntArray(lines).also { a -> var k = 1; text.forEachIndexed { i, c -> if (c == '\n') a[k++] = i + 1 } } }
    // Só se colorem as linhas perto do ecrã: milhares de spans tornariam a escrita lenta
    val first by remember(f) { derivedStateOf { (vs.value / linePx).toInt() / 30 * 30 } }
    val shown = (height / linePx).toInt() + 30
    val from = starts[(first - MARGIN).coerceIn(0, lines - 1)]
    val to = (first + shown + MARGIN).let { if (it < lines) starts[it] else text.length }
    val problems = f.problems
    val found = remember(text, vm.finding, vm.findText, vm.findCase) { vm.matches(text) }
    val word = remember(text, f.value.selection) { if (f.value.selection.start != f.value.selection.end) null else vm.word()?.takeIf { it.length > 1 && it !in Lexer.KEYWORDS } }
    val marks = remember(text, f.value.selection, found, from, to) { found.map { it.first to it.last + 1 } + braces(text, f.value.selection.start) + same(text, word, from, to) }
    val transform = remember(text, spans, from, to, marks, colors, cs) {
        VisualTransformation { t -> TransformedText(paint(t.text, spans, from, to, colors, marks, cs), OffsetMapping.Identity) }
    }
    val line = remember(text, f.value.selection) { Editing.lineOf(text, f.value.selection.start) }

    LaunchedEffect(f.jump, height, f.layout != null) {
        val l = f.layout
        if (f.jump > 0 && height > 0 && l != null) { vs.animateScrollTo((l.getLineTop((f.jump - 1).coerceIn(0, l.lineCount - 1)) - height / 3f).toInt().coerceAtLeast(0)); f.jump = 0 }
    }

    FollowCursor(f, density)
    val touch = remember(f, density) { TouchSelection(vm, f, density) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val timing = LocalViewConfiguration.current.let { remember(it, touch) { NoLongPress(it, touch) } }
    // o campo de texto acabou de receber o valor atual
    SideEffect { f.touch = touch; f.sent = null }
    touch.Menu()

    // o que flutua sobre o fundo do editor não conta como espaço visível: o cursor e as sugestões ficam por cima
    var whole by remember(f) { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(f, whole, vm.cover) { f.window = IntSize(whole.width, (whole.height - vm.cover).coerceAtLeast(0)) }

    // o Compose tentaria mostrar o campo de texto inteiro e mexia o ecrã sozinho; quem segue o cursor é FollowCursor
    CompositionLocalProvider(LocalBringIntoViewSpec provides STILL) {
    val swatches = remember(text) { if (text.length > MAX_HIGHLIGHT) emptyList() else COLOR.findAll(text).map { Editing.lineOf(text, it.range.first) to Color(it.groupValues[1].toLong(16)) }.toList() }
    var gutter by remember { mutableIntStateOf(0) }
    SideEffect { touch.gutter = gutter }
    Box(modifier.background(cs.surface).onSizeChanged { whole = it }) {
    val stops = remember(text, vm.breakpoints.list) { vm.breakpoints.lines(f) }
    val halted = DebugLink.stop?.takeIf { it.file == f.path }?.line
    // por baixo da última linha o campo de texto não dá por nada: um toque aí põe o cursor no fim
    val below = Modifier.pointerInput(f) {
        detectTapGestures { p ->
            val l = f.layout ?: return@detectTapGestures
            if (p.x < gutter || p.y + vs.value < 8.dp.toPx() + l.getLineBottom(l.lineCount - 1)) return@detectTapGestures
            vm.onEdit(f, f.value.copy(selection = TextRange(f.value.text.length))); focus.requestFocus(); keyboard?.show()
        }
    }
    Row(Modifier.fillMaxSize().then(below).touchSelection(touch, cs.primary, LocalHapticFeedback.current, { focus.requestFocus() }, { keyboard?.show() }).verticalScroll(vs)) {
        val worst = remember(problems) { problems.groupBy { it.line }.mapValues { (_, l) -> l.minOf { it.severity } } }
        Text(
            buildAnnotatedString {
                for (i in 1..lines) {
                    val c = worst[i]?.let { colors[it] } ?: if (i == line) cs.onSurface else cs.outline
                    val a = length; append(i.toString()); addStyle(SpanStyle(color = c), a, length)
                    if (i < lines) append('\n')
                }
            },
            Modifier.onSizeChanged { gutter = it.width }.pointerInput(f, linePx) { detectTapGestures { p -> val l = ((p.y - 8.dp.toPx()) / linePx).toInt() + 1; if (l in 1..f.value.text.count { it == '\n' } + 1) vm.breakpoints.toggle(f, l) } }.drawBehind {
                // a linha do cursor atravessa também os números
                row(f, line)?.let { (y, h) -> drawRect(cs.surfaceContainerHighest, Offset(0f, 8.dp.toPx() + y), Size(size.width, h)) }
                stops.forEach { l -> drawRect(cs.error.copy(alpha = 0.45f), Offset(0f, 8.dp.toPx() + (l - 1) * linePx), Size(size.width, linePx)) }
                swatches.forEach { (l, c) -> drawRect(c, Offset(2.dp.toPx(), 8.dp.toPx() + (l - 0.5f) * linePx - 4.dp.toPx()), Size(6.dp.toPx(), 8.dp.toPx())) }
            }.padding(start = if (swatches.isEmpty()) 6.dp else 10.dp, end = 4.dp, top = 8.dp, bottom = 200.dp), style = style.copy(textAlign = TextAlign.End), softWrap = false
        )
        Box(Modifier.weight(1f).drawBehind {
            val l = f.layout ?: return@drawBehind
            row(f, line)?.let { (y, h) -> drawRect(cs.surfaceContainerHighest, Offset(0f, 8.dp.toPx() + y), Size(size.width, h)) }
            halted?.let { h -> if (h <= l.lineCount) drawRect(cs.tertiaryContainer, Offset(0f, 8.dp.toPx() + l.getLineTop(h - 1)), Size(size.width, l.getLineBottom(h - 1) - l.getLineTop(h - 1))) }
        }.horizontalScroll(hs)) {
            CompositionLocalProvider(LocalViewConfiguration provides timing, LocalTextToolbar provides NoToolbar) { BasicTextField(
                value = f.value, onValueChange = { vm.onField(f, it) }, textStyle = style, cursorBrush = SolidColor(cs.primary), visualTransformation = transform, onTextLayout = { f.layout = it },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                modifier = Modifier.focusRequester(focus).onFocusChanged { f.focused = it.isFocused }.widthIn(min = 1200.dp).padding(start = 8.dp, end = 80.dp, top = 8.dp, bottom = 200.dp).squiggles(f, problems, from, to, colors).onPreviewKeyEvent { k -> shortcut(vm, f, k) }
            ) }
        }
    }
        Popups(vm, f, gutter, line, linePx)
        BulbLayer(vm, f, gutter, line)
    }
    }
}

/** Topo e altura de uma linha tal como foi desenhada. */
private fun row(f: OpenFile, line: Int): Pair<Float, Float>? {
    val l = f.layout ?: return null
    val i = (line - 1).coerceIn(0, l.lineCount - 1)
    return l.getLineTop(i) to l.getLineBottom(i) - l.getLineTop(i)
}

@OptIn(ExperimentalFoundationApi::class)
private val STILL = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}

private class Look(val window: IntSize, val start: Int, val end: Int, val text: String, val layout: TextLayoutResult)

/**
 * Mantém o cursor à vista quando se escreve, se toca noutro sítio ou a janela encolhe (teclado, sugestões, painéis).
 * Quem está a ler outra parte do ficheiro não é puxado para o cursor quando a janela muda.
 */
@Composable
private fun FollowCursor(f: OpenFile, density: Density) {
    LaunchedEffect(f, density) {
        val pad = with(density) { 8.dp.toPx() }
        var old: Look? = null
        snapshotFlow {
            // logo a seguir a escrever, o texto medido ainda é o anterior: espera pelo novo
            val l = f.layout
            val v = f.value
            if (l == null || l.layoutInput.text.text != v.text) null else Look(f.window, v.selection.start, v.selection.end, v.text, l)
        }.filterNotNull().collect { now ->
            val before = old
            old = now
            // com o dedo na seleção, quem desliza o texto é TouchSelection
            if (now.window.height == 0 || before == null || f.jump > 0 || f.held) return@collect
            val moved = before.start != now.start || before.end != now.end || before.text != now.text
            val at = if (before.start != now.start && before.end == now.end) now.start else now.end
            val l = now.layout
            val row = l.getLineForOffset(at)
            val top = (pad + l.getLineTop(row)).toInt()
            val bottom = ceil(pad + l.getLineBottom(row)).toInt()
            val line = bottom - top
            val seen = bottom > f.vertical.value && top < f.vertical.value + before.window.height
            if (!moved && !(f.focused && seen)) return@collect
            val y = Editing.reveal(f.vertical.value, now.window.height, top, bottom, line)
            if (y != f.vertical.value) f.vertical.scrollTo(y)
            if (!moved) return@collect
            val x = (l.getCursorRect(at).left + pad).toInt()
            val width = (now.window.width - with(density) { 56.dp.toPx() }).toInt().coerceAtLeast(1)
            val edge = (line * 1.5f).toInt()
            // se a coluna cabe a partir do início da linha, volta ao início
            val to = if (x + edge < width) 0 else Editing.reveal(f.horizontal.value, width, x, x, edge)
            if (to != f.horizontal.value) f.horizontal.scrollTo(to)
        }
    }
}

private fun paint(t: String, spans: List<Span>, from: Int, to: Int, c: CodeColors, marks: List<Pair<Int, Int>>, cs: ColorScheme): AnnotatedString = buildAnnotatedString {
    append(t)
    for (s in spans) {
        if (s.end <= from) continue
        if (s.start >= to) break
        if (s.end <= t.length) addStyle(SpanStyle(color = c[s.style], fontStyle = if (s.style == Style.COMMENT) FontStyle.Italic else null), s.start, s.end)
    }
    for ((a, b) in marks) if (b > from && a < to && b <= t.length) addStyle(SpanStyle(background = cs.primary.copy(alpha = 0.22f)), a, b)
}

/**
 * Sublinhado ondulado: vermelho nos erros, amarelo nos avisos. É desenhado à parte porque o sublinhado do texto sai sempre
 * com a cor da letra; assim também não se volta a medir o texto quando os problemas mudam.
 */
private fun Modifier.squiggles(f: OpenFile, problems: List<Problem>, from: Int, to: Int, colors: CodeColors) = drawWithCache {
    val l = f.layout
    // os erros ficam por cima: onde coincidem com um aviso, tapam-no
    val waves = if (l == null) emptyList() else listOf(Severity.WARNING, Severity.ERROR).map { s ->
        val path = Path()
        for (p in problems) if (p.severity == s && p.end >= from && p.start <= to)
            for ((a, b) in Editing.underlines(l.layoutInput.text.text, maxOf(p.start, from), minOf(p.end, to))) path.wave(l, a, b)
        colors[s] to path
    }
    val stroke = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    onDrawBehind { for ((c, path) in waves) drawPath(path, c, style = stroke) }
}

private fun Path.wave(l: TextLayoutResult, a: Int, b: Int) {
    val row = l.getLineForOffset(a)
    val bottom = l.getLineBottom(row)
    val h = bottom - l.getLineTop(row)
    val half = h * 0.14f
    if (half <= 0f) return
    // a onda depende só de x, para duas sobrepostas coincidirem
    fun y(x: Float): Float { val k = (x / half) % 2f; return bottom - h * 0.11f + h * 0.06f * (1f - 2f * if (k <= 1f) k else 2f - k) }
    val start = l.getHorizontalPosition(a, true)
    // um parêntese em falta no fim da linha não tem largura: fica com uma onda visível
    val end = maxOf(l.getHorizontalPosition(b, true), start + half * 3)
    moveTo(start, y(start))
    var k = (start / half).toInt() + 1
    while (k * half < end) { lineTo(k * half, y(k * half)); k++ }
    lineTo(end, y(end))
}

/** Sugestões por baixo do cursor (ou por cima, se lá houver mais espaço) e parâmetros da chamada do outro lado. */
@Composable
private fun BoxScope.Popups(vm: IdeViewModel, f: OpenFile, gutter: Int, line: Int, linePx: Float) {
    val info = f.info
    if (f.completions.isEmpty() && info == null || f.window.height == 0) return
    val d = LocalDensity.current
    val pad = with(d) { 8.dp.toPx() }
    val at = f.value.selection.start
    val l = f.layout
    val left = if (l != null && at <= l.layoutInput.text.length) l.getCursorRect(at).left else 0f
    val x = (gutter + pad + left - f.horizontal.value).toInt()
    val row = l?.takeIf { it.lineCount > 0 }?.let { (line - 1).coerceIn(0, it.lineCount - 1) }
    val top = (pad + (if (row != null) l.getLineTop(row) else (line - 1) * linePx) - f.vertical.value).toInt()
    val bottom = (pad + (if (row != null) l.getLineBottom(row) else line * linePx) - f.vertical.value).toInt()
    val below = f.window.height - bottom; val above = top
    val under = below >= above || below > with(d) { 160.dp.toPx() }
    if (f.completions.isNotEmpty()) {
        val width = with(d) { 360.dp.toPx() }.toInt().coerceAtMost(f.window.width - 16)
        val want = with(d) { (40.dp * f.completions.size.coerceAtMost(6) + 2.dp).toPx() }.toInt()
        val height = want.coerceAtMost((if (under) below else above) - 4).coerceAtLeast(with(d) { 44.dp.toPx() }.toInt())
        CompletionList(vm, f, Modifier.offset { IntOffset(x.coerceIn(8, maxOf(8, f.window.width - width - 8)), if (under) bottom + 2 else top - height - 2) }.size(with(d) { width.toDp() }, with(d) { height.toDp() }))
    }
    if (info != null) {
        val h = with(d) { 30.dp.toPx() }.toInt()
        val over = if (f.completions.isEmpty()) top >= h else under
        if (!over || top >= h) ParameterHint(info, Modifier.offset { IntOffset(x.coerceIn(8, maxOf(8, f.window.width / 3)), if (over) top - h else bottom + 2) }.widthIn(max = with(d) { (f.window.width * 0.9f).toDp() }))
    }
}

/** As outras ocorrências do nome onde está o cursor, só na zona visível. */
private fun same(s: String, word: String?, from: Int, to: Int): List<Pair<Int, Int>> {
    if (word == null) return emptyList()
    val out = ArrayList<Pair<Int, Int>>()
    var i = s.indexOf(word, from)
    while (i in 0 until to) {
        val e = i + word.length
        if ((i == 0 || !s[i - 1].isJavaIdentifierPart() || s[i - 1] == '$') && (e >= s.length || !s[e].isJavaIdentifierPart())) out.add(i to e)
        i = s.indexOf(word, e)
    }
    return if (out.size > 1) out else emptyList()
}

/** O par de parênteses encostado ao cursor. */
private fun braces(s: String, at: Int): List<Pair<Int, Int>> {
    fun find(i: Int): Int? {
        val o = s.getOrNull(i) ?: return null
        val k = "([{".indexOf(o); val z = ")]}".indexOf(o)
        if (k < 0 && z < 0) return null
        val c = if (k >= 0) ")]}"[k] else "([{"[z]
        val step = if (k >= 0) 1 else -1
        var d = 0; var j = i
        while (j in s.indices && Math.abs(j - i) < 20_000) { if (s[j] == o) d++ else if (s[j] == c && --d == 0) return j; j += step }
        return null
    }
    for (i in listOf(at - 1, at)) find(i)?.let { return listOf(i to i + 1, it to it + 1) }
    return emptyList()
}

private val COLOR = Regex("Color\\(0x([0-9A-Fa-f]{8})\\)")

/** Posição do parêntese que fecha o que está antes do cursor, quando fica noutra linha. */
private fun matching(s: String, at: Int): Int? {
    val o = s.getOrNull(at - 1) ?: return null
    val c = when (o) { '{' -> '}'; '(' -> ')'; '[' -> ']'; else -> return null }
    var d = 0
    for (i in at - 1 until minOf(s.length, at + 50_000)) { if (s[i] == o) d++ else if (s[i] == c && --d == 0) return if (s.substring(at - 1, i).contains('\n')) i else null }
    return null
}

private fun shortcut(vm: IdeViewModel, f: OpenFile, k: androidx.compose.ui.input.key.KeyEvent): Boolean {
    if (k.type != KeyEventType.KeyDown) return false
    if (f.bulb.key(k.key, f)) return true
    if (f.completions.isNotEmpty() && !k.isCtrlPressed && !k.isAltPressed) when (k.key) {
        Key.DirectionDown -> { f.chosen = (f.chosen + 1) % f.completions.size; return true }
        Key.DirectionUp -> { f.chosen = (f.chosen + f.completions.size - 1) % f.completions.size; return true }
        Key.Enter -> {
            if (vm.enter(f)) return true
            f.completions = emptyList(); return false
        }
        Key.Escape -> { f.completions = emptyList(); return true }
    }
    if (k.key == Key.F2) { vm.nextProblem(f); return true }
    if (k.isAltPressed && k.key == Key.Enter) { f.bulb.show(f); return true }
    if (k.key == Key.Tab) { if (f.completions.isNotEmpty() && !k.isShiftPressed) vm.accept(f, f.completions[f.chosen.coerceIn(f.completions.indices)]) else vm.apply(f) { if (k.isShiftPressed) Editing.outdent(it) else Editing.indent(it) }; return true }
    if (!k.isCtrlPressed) return false
    when (k.key) {
        Key.Z -> vm.step(f, !k.isShiftPressed)
        Key.Y -> vm.step(f, false)
        Key.Slash -> vm.comment(f)
        Key.D -> vm.apply(f, Editing::duplicateLine)
        Key.L -> vm.format(f)
        Key.B -> vm.goToDefinition()
        Key.F -> if (k.isShiftPressed) vm.ask(Panel.SEARCH) else vm.finding = true
        Key.Spacebar -> vm.suggest(f)
        Key.W -> vm.apply(f, Editing::expand)
        Key.Q -> vm.describe()
        Key.R -> vm.build()
        else -> return false
    }
    return true
}

/** Onde fecha o bloco que abre antes do cursor, quando é noutra linha. */
@Composable
fun PairHint(vm: IdeViewModel, f: OpenFile) {
    val cs = MaterialTheme.colorScheme
    val text = f.value.text
    val pair = remember(text, f.value.selection) { matching(text, f.value.selection.start) } ?: return
    Text(tr(R.string.closes_on_line, Editing.lineOf(text, pair)), Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerHigh).clickable { vm.goTo(f.path, pair) }.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
}

/** O problema da linha do cursor e como resolvê-lo, sem sair do editor. */
@Composable
fun LineFixes(vm: IdeViewModel, f: OpenFile) {
    val at = f.value.selection.start
    val line = remember(f.value.text, at) { Editing.lineOf(f.value.text, at) }
    val l = vm.fixesAt(f, line)
    val p = l.firstOrNull()?.first ?: f.problems.filter { it.line == line }.minByOrNull { if (at in it.start..it.end) it.end - it.start else 100_000 } ?: return
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 6.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(vertical = if (l.isEmpty()) 6.dp else 0.dp)) {
        Text(p.message, Modifier.padding(start = 12.dp, end = 12.dp, top = if (l.isEmpty()) 0.dp else 6.dp), style = MaterialTheme.typography.bodySmall, color = LocalCode.current[p.severity], maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (l.isNotEmpty()) FixChips(l, vm::fix)
    }
}

private val SYMBOLS = listOf("{", "}", "(", ")", "\"", ".", ",", "=", ":", "<", ">", "@", "$", "?", "!", "&", "|", "[", "]", "+", "-", "*", "/", "_", ";")

private val XML_SYMBOLS = listOf("<", "/", ">", "\"", "=", ":", "@", "?", "+", "_", "|", "#", ".", "!", "-", "{", "}", "&", ";")

/** Símbolos à mão enquanto o teclado está aberto. Ocupa o lugar da barra de estado. */
@Composable
fun SymbolBar(vm: IdeViewModel, f: OpenFile) {
    Surface(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 6.dp), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f), shadowElevation = 6.dp) {
        Column {
            if (vm.phase == BuildPhase.RUNNING || vm.deploying) LinearProgressIndicator(progress = { vm.progress }, modifier = Modifier.fillMaxWidth().height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.step(f, true) }, enabled = f.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, tr(R.string.undo)) }
                IconButton(onClick = { vm.step(f, false) }, enabled = f.canRedo) { Icon(Icons.AutoMirrored.Filled.Redo, tr(R.string.redo)) }
                LazyRow(Modifier.weight(1f)) {
                    item { SymbolKey("Tab") { vm.apply(f, Editing::indent) } }
                    // num telemóvel não há Ctrl+Espaço
                    if (f.xml) { item { SymbolKey(tr(R.string.suggest)) { vm.suggest(f) } }; item { SymbolKey(tr(R.string.explain)) { vm.describe() } } }
                    items(if (f.xml) XML_SYMBOLS else SYMBOLS) { s -> SymbolKey(s) { vm.insert(f, s) } }
                }
            }
        }
    }
}

@Composable
private fun SymbolKey(s: String, onClick: () -> Unit) {
    Box(Modifier.clickable(onClick = onClick).height(48.dp).widthIn(min = 40.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) { Text(s, fontFamily = FontFamily.Monospace) }
}
