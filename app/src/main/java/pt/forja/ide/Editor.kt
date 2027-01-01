package pt.forja.ide

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pt.forja.core.Editing
import pt.forja.core.Highlighter
import pt.forja.core.Severity
import pt.forja.core.Span
import pt.forja.core.Style

private const val MARGIN = 60
private const val MAX_HIGHLIGHT = 300_000

@Composable
fun Editor(vm: IdeViewModel, f: OpenFile, modifier: Modifier = Modifier) {
    Column(modifier) {
        CodeArea(vm, f, Modifier.weight(1f).fillMaxWidth())
        Completions(vm, f)
        SymbolBar(vm, f)
    }
}

@Composable
private fun CodeArea(vm: IdeViewModel, f: OpenFile, modifier: Modifier) {
    val vs = remember(f) { ScrollState(0) }
    val hs = remember(f) { ScrollState(0) }
    val density = LocalDensity.current
    val colors = LocalCode.current
    val cs = MaterialTheme.colorScheme
    val lineSp = (vm.fontSize * 1.5f).sp
    val linePx = with(density) { lineSp.toPx() }
    var height by remember { mutableIntStateOf(0) }
    val text = f.value.text
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = vm.fontSize.sp, lineHeight = lineSp, color = cs.onSurface)
    val lines = remember(text) { text.count { it == '\n' } + 1 }
    val spans = remember(text, f.path) { if (text.length > MAX_HIGHLIGHT) emptyList() else Highlighter.highlight(f.path, text) }
    val starts = remember(text) { IntArray(lines).also { a -> var k = 1; text.forEachIndexed { i, c -> if (c == '\n') a[k++] = i + 1 } } }
    // Só se colorem as linhas perto do ecrã: milhares de spans tornariam a escrita lenta
    val first by remember(f, linePx) { derivedStateOf { (vs.value / linePx).toInt() / 30 * 30 } }
    val shown = (height / linePx).toInt() + 30
    val from = starts[(first - MARGIN).coerceIn(0, lines - 1)]
    val to = (first + shown + MARGIN).let { if (it < lines) starts[it] else text.length }
    val problems = f.problems
    val transform = remember(text, spans, from, to, problems, colors, cs) {
        VisualTransformation { t -> TransformedText(paint(t.text, spans, from, to, colors, problems.filter { it.end <= t.text.length }.map { Triple(it.start, it.end, it.severity == Severity.ERROR) }, cs), OffsetMapping.Identity) }
    }
    val line = remember(text, f.value.selection) { Editing.lineOf(text, f.value.selection.start) }
    val pair = remember(text, f.value.selection) { matching(text, f.value.selection.start) }

    LaunchedEffect(f.jump, height) {
        if (f.jump > 0 && height > 0) { vs.animateScrollTo(((f.jump - 1) * linePx - height / 3f).toInt().coerceAtLeast(0)); f.jump = 0 }
    }

    Row(modifier.background(cs.surface).onSizeChanged { height = it.height }.verticalScroll(vs)) {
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
        Box(Modifier.weight(1f).drawBehind { drawRect(cs.surfaceContainer, Offset(0f, 8.dp.toPx() + (line - 1) * linePx), Size(size.width, linePx)) }.horizontalScroll(hs)) {
            BasicTextField(
                value = f.value, onValueChange = { vm.onEdit(f, it) }, textStyle = style, cursorBrush = SolidColor(cs.primary), visualTransformation = transform,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                modifier = Modifier.widthIn(min = 1200.dp).padding(start = 8.dp, end = 80.dp, top = 8.dp, bottom = 200.dp).onPreviewKeyEvent { k -> shortcut(vm, f, k) }
            )
        }
    }
    if (pair != null) Text("Fecha na linha ${Editing.lineOf(text, pair)}", Modifier.fillMaxWidth().background(cs.surfaceContainerLow).clickable { vm.goTo(f.path, pair) }.padding(horizontal = 12.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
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

@Composable
private fun Completions(vm: IdeViewModel, f: OpenFile) {
    if (f.completions.isEmpty()) return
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
