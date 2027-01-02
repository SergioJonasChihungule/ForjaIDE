package pt.forja.ide

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import pt.forja.core.Doc
import pt.forja.core.DocBlock
import pt.forja.core.Docs
import pt.forja.core.Highlighter

/** A documentação de [name]. Só vale para o texto e o cursor com que foi pedida. [waiting]: ainda pode chegar mais. */
internal class DocShown(private val text: String, private val at: TextRange, val name: String, val info: DocInfo?, val waiting: Boolean) {
    fun fits(f: OpenFile) = f.value.selection == at && f.value.text == text
}

/**
 * O cartão que aparece ao tocar no nome de uma função, do lado da linha onde há mais espaço. Não tira o foco ao editor: quem tocou
 * para escrever continua a escrever, e a primeira tecla fecha-o.
 */
@Composable
internal fun BoxScope.DocLayer(vm: IdeViewModel, f: OpenFile, gutter: Int, line: Int) {
    val s = f.doc ?: return
    val l = f.layout ?: return
    if (!s.fits(f) || f.window.height == 0 || line > l.lineCount) return
    var full by remember(f) { mutableStateOf(false) }
    fun close() { f.doc = null }
    BackHandler { close() }
    val d = LocalDensity.current
    val pad = with(d) { 8.dp.toPx() }
    val top = (pad + l.getLineTop(line - 1) - f.vertical.value).toInt()
    val bottom = (pad + l.getLineBottom(line - 1) - f.vertical.value).toInt()
    if (bottom <= 0 || top >= f.window.height) return
    val gap = with(d) { 4.dp.toPx() }.toInt()
    val least = with(d) { 96.dp.toPx() }.toInt(); val most = with(d) { 280.dp.toPx() }.toInt()
    val below = f.window.height - bottom - 2 * gap; val above = top - 2 * gap
    val under = below >= minOf(above, most)
    // com pouco espaço dos dois lados tapa a linha, mas nunca sai da janela
    val space = maxOf(if (under) below else above, least).coerceAtMost(minOf(most, maxOf(1, f.window.height - 2 * gap)))
    val y = (if (under) bottom + gap else top - gap - space).coerceIn(0, maxOf(0, f.window.height - space))
    val width = (f.window.width - 2 * gap).coerceIn(1, with(d) { 460.dp.toPx() }.toInt().coerceAtLeast(1))
    val x = l.getCursorRect(f.value.selection.start.coerceIn(0, l.layoutInput.text.length)).left + gutter + pad - f.horizontal.value
    val left = (x - width / 3f).toInt().coerceIn(gap, maxOf(gap, f.window.width - width - gap))
    Box(Modifier.offset { IntOffset(left, y) }.size(with(d) { width.toDp() }, with(d) { space.toDp() }), contentAlignment = if (under) Alignment.TopStart else Alignment.BottomStart) {
        // o toque não pode passar para o código que está por baixo
        Surface(
            Modifier.fillMaxWidth().shadow(6.dp, RoundedCornerShape(12.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)).pointerInput(Unit) { },
            shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Row {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 12.dp, top = 10.dp, bottom = 10.dp)) { Content(vm, s, ::close) }
                Column {
                    IconButton(onClick = ::close, Modifier.size(40.dp)) { Icon(Icons.Default.Close, tr(R.string.close_documentation), Modifier.size(18.dp)) }
                    if (s.info?.doc != null) IconButton(onClick = { full = true }, Modifier.size(40.dp)) { Icon(Icons.Default.OpenInFull, tr(R.string.open_documentation), Modifier.size(16.dp)) }
                }
            }
        }
    }
    if (full) Dialog(onDismissRequest = { full = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(12.dp), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    IconButton(onClick = { full = false }) { Icon(Icons.Default.Close, tr(R.string.close)) }
                }
                SelectionContainer(Modifier.weight(1f)) { Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) { Content(vm, s) { full = false; close() } } }
            }
        }
    }
}

@Composable
private fun Content(vm: IdeViewModel, s: DocShown, close: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val i = s.info
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (i == null || i.head.isEmpty()) AnnotatedString(s.name) else code(i.head), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        if (i != null) {
            if (i.owner.isNotEmpty() && i.owner != "<root>") Text(i.owner, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            val d = i.doc
            if (d != null) { HorizontalDivider(color = cs.outlineVariant); Body(d) }
            else if (i.trouble != null) {
                Text(tr(i.trouble.text, s.name), style = MaterialTheme.typography.bodySmall, color = cs.error)
                val ctx = LocalContext.current
                if (i.trouble == DocTrouble.OLD_ENGINE) TextButton(onClick = { close(); vm.renewEngine { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Tools.APKS))) } }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text(tr(R.string.install_the_github_version)) }
            }
            else if (!s.waiting && i.function) Text(tr(if (i.file != null) R.string.no_documentation_here else R.string.no_documentation), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        if (s.waiting) { Text(tr(R.string.looking_for_documentation), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (i?.file != null) TextButton(onClick = { close(); vm.goTo(i.file, i.pos) }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text(tr(R.string.go_to_definition)) }
    }
}

@Composable
private fun Body(d: Doc) {
    val cs = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    @Composable fun head(t: Int) = Text(tr(t), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge, color = cs.primary)
    @Composable fun pairs(l: List<Pair<String, String>>) = l.forEach { (n, t) -> Text(buildAnnotatedString { withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)) { append(n) }; append("  "); append(rich(t)) }, style = small) }
    d.deprecated?.let { Text(buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(tr(R.string.doc_deprecated)) }; append(". "); append(rich(it)) }, style = small, color = cs.error) }
    d.about.forEach { b ->
        when (b.kind) {
            DocBlock.Kind.TEXT -> Text(rich(b.text), style = small)
            DocBlock.Kind.HEAD -> Text(rich(b.text), style = MaterialTheme.typography.titleSmall)
            DocBlock.Kind.ITEM -> Row { Text("•  ", style = small); Text(rich(b.text), style = small) }
            DocBlock.Kind.CODE -> Text(code(b.text), Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(cs.surface).horizontalScroll(rememberScrollState()).padding(8.dp), fontFamily = FontFamily.Monospace, style = small, softWrap = false)
        }
    }
    if (d.params.isNotEmpty()) { head(R.string.doc_parameters); pairs(d.params) }
    d.returns?.let { head(R.string.doc_returns); Text(rich(it), style = small) }
    if (d.throws.isNotEmpty()) { head(R.string.doc_throws); pairs(d.throws) }
    if (d.see.isNotEmpty()) { head(R.string.doc_see); d.see.forEach { Text(rich(it), style = small) } }
}

@Composable
private fun rich(t: String): AnnotatedString {
    val cs = MaterialTheme.colorScheme
    return remember(t, cs) {
        buildAnnotatedString {
            for (r in Docs.inline(t)) {
                val link = r.link
                when {
                    link != null -> withLink(LinkAnnotation.Url(link, TextLinkStyles(SpanStyle(color = cs.primary, textDecoration = TextDecoration.Underline)))) { append(r.text) }
                    r.code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = cs.surfaceContainerLowest)) { append(r.text) }
                    r.bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(r.text) }
                    r.italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(r.text) }
                    else -> append(r.text)
                }
            }
        }
    }
}

/** Código com as cores do editor. */
@Composable
private fun code(t: String): AnnotatedString {
    val colors = LocalCode.current
    return remember(t, colors) { buildAnnotatedString { append(t); Highlighter.highlight("a.kt", t).forEach { if (it.end <= t.length) addStyle(SpanStyle(color = colors[it.style]), it.start, it.end) } } }
}
