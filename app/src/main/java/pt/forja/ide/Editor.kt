package pt.forja.ide

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.filterNotNull
import pt.forja.core.Editing
import pt.forja.core.Highlighter
import pt.forja.core.Severity
import pt.forja.core.Span
import pt.forja.core.Style
import kotlin.math.ceil

private const val MARGIN = 60
private const val MAX_HIGHLIGHT = 300_000

@Composable
fun Editor(vm: IdeViewModel, f: OpenFile, modifier: Modifier = Modifier) {
    Column(modifier) {
        CodeArea(vm, f, Modifier.weight(1f).fillMaxWidth())
        if (f.completions.isEmpty()) LineFixes(vm, f) else Completions(vm, f)
        SymbolBar(vm, f)
    }
}

@Composable
private fun CodeArea(vm: IdeViewModel, f: OpenFile, modifier: Modifier) {
    val vs = f.vertical
    val hs = f.horizontal
    val density = LocalDensity.current
    val colors = LocalCode.current
    val cs = MaterialTheme.colorScheme
    val lineSp = (vm.fontSize * 1.5f).sp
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
    val transform = remember(text, spans, from, to, problems, colors, cs) {
        VisualTransformation { t -> TransformedText(paint(t.text, spans, from, to, colors, problems.filter { it.end <= t.text.length }.map { Triple(it.start, it.end, it.severity == Severity.ERROR) }, cs), OffsetMapping.Identity) }
    }
    val line = remember(text, f.value.selection) { Editing.lineOf(text, f.value.selection.start) }
    val pair = remember(text, f.value.selection) { matching(text, f.value.selection.start) }

    LaunchedEffect(f.jump, height, f.layout != null) {
        val l = f.layout
        if (f.jump > 0 && height > 0 && l != null) { vs.animateScrollTo((l.getLineTop((f.jump - 1).coerceIn(0, l.lineCount - 1)) - height / 3f).toInt().coerceAtLeast(0)); f.jump = 0 }
    }

    FollowCursor(f, density)

    // o Compose tentaria mostrar o campo de texto inteiro e mexia o ecrã sozinho; quem segue o cursor é FollowCursor
    CompositionLocalProvider(LocalBringIntoViewSpec provides STILL) {
    Row(modifier.background(cs.surface).onSizeChanged { f.window = it }.verticalScroll(vs)) {
        val worst = remember(problems) { problems.groupBy { it.line }.mapValues { (_, l) -> l.any { it.severity == Severity.ERROR } } }
        Text(
            buildAnnotatedString {
                for (i in 1..lines) {
                    val c = when (worst[i]) { true -> cs.error; false -> cs.secondary; null -> if (i == line) cs.onSurface else cs.outline }
                    val a = length; append(i.toString()); addStyle(SpanStyle(color = c), a, length)
                    if (i < lines) append('\n')
                }
            },
            Modifier.background(cs.surfaceContainerLow).padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 200.dp), style = style.copy(textAlign = TextAlign.End), softWrap = false
        )
        Box(Modifier.weight(1f).drawBehind {
            val l = f.layout ?: return@drawBehind
            val i = (line - 1).coerceAtMost(l.lineCount - 1)
            drawRect(cs.surfaceContainer, Offset(0f, 8.dp.toPx() + l.getLineTop(i)), Size(size.width, l.getLineBottom(i) - l.getLineTop(i)))
        }.horizontalScroll(hs)) {
            BasicTextField(
                value = f.value, onValueChange = { vm.onEdit(f, it) }, textStyle = style, cursorBrush = SolidColor(cs.primary), visualTransformation = transform, onTextLayout = { f.layout = it },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                modifier = Modifier.onFocusChanged { f.focused = it.isFocused }.widthIn(min = 1200.dp).padding(start = 8.dp, end = 80.dp, top = 8.dp, bottom = 200.dp).onPreviewKeyEvent { k -> shortcut(vm, f, k) }
            )
        }
    }
    }
    if (pair != null) Text("Fecha na linha ${Editing.lineOf(text, pair)}", Modifier.fillMaxWidth().background(cs.surfaceContainerLow).clickable { vm.goTo(f.path, pair) }.padding(horizontal = 12.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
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
            if (now.window.height == 0 || before == null || f.jump > 0) return@collect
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

private fun paint(t: String, spans: List<Span>, from: Int, to: Int, c: CodeColors, problems: List<Triple<Int, Int, Boolean>>, cs: ColorScheme): AnnotatedString = buildAnnotatedString {
    append(t)
    for (s in spans) {
        if (s.end <= from) continue
        if (s.start >= to) break
        if (s.end <= t.length) addStyle(SpanStyle(color = c[s.style], fontStyle = if (s.style == Style.COMMENT) FontStyle.Italic else null), s.start, s.end)
    }
    for ((a, b, e) in problems) if (b > from && a < to && a < b) addStyle(SpanStyle(textDecoration = TextDecoration.Underline, background = (if (e) cs.error else cs.secondary).copy(alpha = 0.18f)), a, b)
}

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
    if (k.key == Key.Tab) { if (f.completions.isNotEmpty() && !k.isShiftPressed) vm.accept(f, f.completions[0]) else vm.apply(f) { if (k.isShiftPressed) Editing.outdent(it) else Editing.indent(it) }; return true }
    if (k.isAltPressed && k.key == Key.Enter) { vm.fixesAt(f, Editing.lineOf(f.value.text, f.value.selection.start)).firstOrNull()?.let { (p, x) -> vm.fix(p, x) }; return true }
    if (!k.isCtrlPressed) return false
    when (k.key) {
        Key.Z -> vm.step(f, !k.isShiftPressed)
        Key.Y -> vm.step(f, false)
        Key.Slash -> vm.apply(f, Editing::toggleComment)
        Key.D -> vm.apply(f, Editing::duplicateLine)
        Key.L -> vm.format(f)
        Key.B -> vm.goToDefinition()
        Key.F -> vm.panel = Panel.SEARCH
        Key.R -> vm.build()
        else -> return false
    }
    return true
}

/** O problema da linha do cursor e como resolvê-lo, sem sair do editor. */
@Composable
private fun LineFixes(vm: IdeViewModel, f: OpenFile) {
    val line = remember(f.value.text, f.value.selection) { Editing.lineOf(f.value.text, f.value.selection.start) }
    val l = vm.fixesAt(f, line)
    if (l.isEmpty()) return
    val p = l[0].first
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(top = 6.dp)) {
        Text(p.message, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall, color = if (p.severity == Severity.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        FixChips(l, vm::fix)
    }
}

@Composable
private fun Completions(vm: IdeViewModel, f: OpenFile) {
    LazyRow(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        items(f.completions) { c ->
            Column(Modifier.clickable { vm.accept(f, c) }.heightIn(min = 48.dp).widthIn(max = 220.dp).padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.Center) {
                Text(c.label, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                if (c.detail.isNotEmpty()) Text(c.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private val SYMBOLS = listOf("{", "}", "(", ")", "\"", ".", ",", "=", ":", "<", ">", "@", "$", "?", "!", "&", "|", "[", "]", "+", "-", "*", "/", "_", ";")

@Composable
private fun SymbolBar(vm: IdeViewModel, f: OpenFile) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.step(f, true) }, enabled = f.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Anular") }
        IconButton(onClick = { vm.step(f, false) }, enabled = f.canRedo) { Icon(Icons.AutoMirrored.Filled.Redo, "Refazer") }
        LazyRow(Modifier.weight(1f)) {
            item { SymbolKey("Tab") { vm.apply(f, Editing::indent) } }
            items(SYMBOLS) { s -> SymbolKey(s) { vm.insert(f, s) } }
        }
    }
}

@Composable
private fun SymbolKey(s: String, onClick: () -> Unit) {
    Box(Modifier.clickable(onClick = onClick).height(48.dp).widthIn(min = 40.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) { Text(s, fontFamily = FontFamily.Monospace) }
}
