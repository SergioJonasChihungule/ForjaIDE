package pt.forja.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.forja.core.LogEntry
import pt.forja.core.Logs
import pt.forja.core.Style

/** Linhas à vista numa mensagem fechada. */
private const val PEEK = 3

/** Registos da app em desenvolvimento, recebidos diretamente dela, ou o logcat que o Android deixa ver. */
@Composable
fun AppLogPanel(vm: IdeViewModel) {
    var filter by rememberSaveable { mutableStateOf("") }
    var min by rememberSaveable { mutableStateOf('V') }
    var system by rememberSaveable { mutableStateOf(false) }
    var noise by rememberSaveable { mutableStateOf(false) }
    // etiquetas escondidas à mão, uma por linha
    var muted by rememberSaveable { mutableStateOf("") }
    val logcat = remember { mutableStateListOf<String>() }
    if (system) LaunchedEffect(Unit) {
        flow {
            val p = ProcessBuilder("logcat", "-v", "threadtime", "-T", "200").redirectErrorStream(true).start()
            try {
                val rd = p.inputStream.bufferedReader(); val batch = ArrayList<String>()
                // sem bloquear: assim a leitura termina quando o painel é fechado
                while (true) { while (rd.ready() && batch.size < 500) batch.add(rd.readLine() ?: break); if (batch.isNotEmpty()) { emit(batch.toList()); batch.clear() }; delay(250) }
            } finally { p.destroy() }
        }.flowOn(Dispatchers.IO).let { fl -> try { fl.collect { b -> logcat.addAll(b); if (logcat.size > 3000) logcat.removeRange(0, logcat.size - 2500) } } catch (e: java.io.IOException) { logcat.add("E " + tr(R.string.could_not_read_logcat, e.message)) } }
    }
    val source = if (system) logcat else AppLog.lines
    // agrupar milhares de linhas não pode prender o ecrã: corre à parte e salta os estados intermédios
    val entries by key(system) {
        produceState(emptyList<LogEntry>(), source) { snapshotFlow { source.toList() }.conflate().collect { l -> value = withContext(Dispatchers.Default) { Logs.group(l) }; delay(100) } }
    }
    val pkg = if (system) null else vm.appId
    val view = remember(entries, min, filter, noise, muted, pkg) { Logs.view(entries, min, filter.trim(), noise, muted.split('\n').filter { it.isNotEmpty() }.toSet(), pkg) }
    val clip = LocalClipboardManager.current
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            fun n(i: Int) = if (i > 0) " $i" else ""
            listOf('V' to tr(R.string.all_2), 'I' to tr(R.string.info), 'W' to tr(R.string.warnings) + n(view.warnings), 'E' to tr(R.string.errors) + n(view.errors)).forEach { (c, l) -> FilterChip(selected = min == c, onClick = { min = c }, label = { Text(l) }) }
            // à direita: muda a origem, não o nível, e usa-se pouco. Assim as contagens cabem nos ecrãs estreitos
            VerticalDivider(Modifier.height(24.dp))
            FilterChip(selected = system, onClick = { system = !system }, label = { Text(tr(R.string.system)) })
        }
        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterBox(filter, { filter = it }, Modifier.weight(1f))
            IconButton(onClick = { clip.setText(AnnotatedString(view.shown.joinToString("\n") { it.export() })); vm.message = tr(R.string.logs_copied) }, enabled = view.shown.isNotEmpty()) { Icon(Icons.Default.ContentCopy, tr(R.string.copy_the_visible_logs)) }
            IconButton(onClick = { source.clear() }, enabled = source.isNotEmpty()) { Icon(Icons.Default.DeleteSweep, tr(R.string.clear_logs)) }
        }
        val out = listOfNotNull(if (view.noise > 0) tr(R.string.from_android_x, view.noise) else null, if (view.muted > 0) tr(R.string.from_tags_you_hid, view.muted) else null)
        if (out.isNotEmpty() || noise || muted.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (out.isEmpty()) tr(R.string.nothing_hidden) else tr(R.string.hidden) + out.joinToString(tr(R.string.and)), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (out.isEmpty() && muted.isEmpty()) TextButton(onClick = { noise = false }) { Text(tr(R.string.hide_noise)) }
            else TextButton(onClick = { noise = true; muted = "" }) { Text(tr(R.string.show)) }
        }
        HorizontalDivider()
        if (source.isEmpty()) Text(if (system) tr(R.string.no_logs) else tr(R.string.open_the_app_from_forja_to_see), Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else if (entries.isNotEmpty() && view.shown.none { it.kind != LogEntry.Kind.START }) Text(tr(R.string.no_messages_from_your_app_match_these), Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Entries(vm, view.shown, Modifier.weight(1f).fillMaxWidth(), onOnly = { filter = it }, onMute = { muted = if (muted.isEmpty()) it else muted + "\n" + it })
    }
}

/** Campo de filtro baixo, para sobrar espaço às mensagens. */
@Composable
private fun FilterBox(value: String, onChange: (String) -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    BasicTextField(value, onChange, modifier, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurface), cursorBrush = SolidColor(cs.primary)) { field ->
        Row(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Search, null, Modifier.size(18.dp), tint = cs.onSurfaceVariant)
            Box(Modifier.weight(1f).padding(horizontal = 8.dp)) { if (value.isEmpty()) Text(tr(R.string.filter_by_tag_or_text), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis); field() }
            if (value.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, tr(R.string.clear_the_filter), Modifier.size(18.dp)) }
        }
    }
}

/** Mensagens que seguem o fim enquanto o utilizador não subir. */
@Composable
private fun Entries(vm: IdeViewModel, l: List<LogEntry>, modifier: Modifier, onOnly: (String) -> Unit, onMute: (String) -> Unit) {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val open = remember { mutableStateMapOf<String, Boolean>() }
    val atEnd by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.lastOrNull()?.let { it.index >= state.layoutInfo.totalItemsCount - 2 } ?: true } }
    LaunchedEffect(l) { if (atEnd && l.isNotEmpty() && open.isEmpty()) state.scrollToItem(l.size - 1) }
    Box(modifier) {
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 12.dp)) {
            itemsIndexed(l) { i, e ->
                if (e.kind == LogEntry.Kind.START) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(Modifier.weight(1f)); Text(e.text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary); HorizontalDivider(Modifier.weight(1f))
                } else {
                    val b = l.getOrNull(i - 1)
                    // mensagens seguidas com a mesma etiqueta e hora partilham o cabeçalho
                    val joined = b != null && b.kind == e.kind && b.tag == e.tag && b.time == e.time && b.level == e.level && b.count == 1 && e.count == 1 && open[b.id] != true
                    Entry(vm, e, !joined, open[e.id] == true, { if (open.remove(e.id) == null) open[e.id] = true }, onOnly, onMute)
                }
            }
        }
        if (!atEnd) SmallFloatingActionButton(onClick = { scope.launch { if (l.isNotEmpty()) state.scrollToItem(l.size - 1) } }, modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)) { Icon(Icons.Default.KeyboardArrowDown, tr(R.string.go_to_the_end)) }
    }
}

/** Cada etiqueta tem sempre a mesma cor, para se reconhecer ao deslizar. */
@Composable
private fun tagColor(tag: String): Color { val c = LocalCode.current; val l = listOf(Style.FUNCTION, Style.COMPOSABLE, Style.PROPERTY, Style.NUMBER, Style.ANNOTATION, Style.STRING); return c[l[Math.floorMod(tag.hashCode(), l.size)]] }

@Composable
private fun Entry(vm: IdeViewModel, e: LogEntry, header: Boolean, open: Boolean, onToggle: () -> Unit, onOnly: (String) -> Unit, onMute: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    val bad = e.level == 'E' || e.level == 'F'
    val tone = if (bad) cs.error else if (e.level == 'W') cs.secondary else if (e.level == 'I') cs.primary else cs.outline
    val clip = LocalClipboardManager.current
    val target = remember(e) { e.lines.firstNotNullOfOrNull { vm.logTarget(it) } }
    val place = target?.let { "${it.first.substringAfterLast('/')}:${it.second}" }.orEmpty()
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) tr(R.string.close_the_message) else tr(R.string.open_the_message), onClick = onToggle)
        .background(if (bad) cs.error.copy(alpha = 0.08f) else Color.Transparent)
        .drawBehind { drawRect(tone, size = Size(3.dp.toPx(), size.height)) }.padding(start = 12.dp, end = 10.dp, top = if (header) 6.dp else 0.dp, bottom = 2.dp)) {
        if (header) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // o nível também em texto: a cor não chega a toda a gente
            if (bad || e.level == 'W') Text(if (e.kind == LogEntry.Kind.CRASH) tr(R.string.crash) else if (bad) tr(R.string.error) else tr(R.string.warning), style = ty.labelSmall, fontWeight = FontWeight.Bold, color = tone)
            Text(e.tag, Modifier.weight(1f), style = ty.labelMedium, fontWeight = FontWeight.SemiBold, color = tagColor(e.tag), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (e.count > 1) Text("×${e.count}", Modifier.clip(RoundedCornerShape(8.dp)).background(cs.surfaceContainerHighest).padding(horizontal = 6.dp), style = ty.labelSmall, color = cs.onSurface)
            Text(e.time, style = ty.labelSmall, color = cs.onSurfaceVariant)
        }
        // por cima do texto: numa pilha de erros comprida ficariam fora do ecrã
        if (open) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (target != null) AssistChip(onClick = { vm.openFile(target.first, target.second) }, label = { Text(place) })
            if (bad && e.isTrace) AssistChip(onClick = { vm.studio.extras.crash = e.text; vm.studio.show(Tool.CRASH) }, label = { Text(tr(R.string.explain)) })
            AssistChip(onClick = { clip.setText(AnnotatedString(e.export())); vm.message = tr(R.string.message_copied) }, label = { Text(tr(R.string.copy)) })
            if (e.tag.isNotEmpty()) { AssistChip(onClick = { onOnly(e.tag) }, label = { Text(tr(R.string.only_this_tag)) }); AssistChip(onClick = { onMute(e.tag) }, label = { Text(tr(R.string.hide_tag)) }) }
        }
        val own = cs.primary; val dim = cs.onSurfaceVariant
        val text = remember(e, open, own, dim) {
            buildAnnotatedString {
                (if (open) e.lines.take(400) else e.lines.take(PEEK)).forEachIndexed { i, s ->
                    if (i > 0) append('\n')
                    val t = (if (open) s.take(8000) else s.take(400)).replace("\t", "  ")
                    // numa pilha de erros, as linhas do projeto destacam-se das do Android
                    if (s.trimStart().startsWith("at ")) withStyle(if (vm.logTarget(s) != null) SpanStyle(own, fontWeight = FontWeight.Bold) else SpanStyle(dim)) { append(t) } else append(t)
                }
            }
        }
        Text(text, fontFamily = FontFamily.Monospace, style = ty.bodySmall, color = if (bad) cs.error else if (e.level == 'V') cs.onSurfaceVariant else cs.onSurface, maxLines = if (open) Int.MAX_VALUE else PEEK, overflow = TextOverflow.Ellipsis)
        // lado a lado: uma por cima da outra, a zona de toque da ligação tapava "mais linhas"
        if (!open && (target != null || e.lines.size > PEEK)) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (target != null) Text(place, Modifier.clickable { vm.openFile(target.first, target.second) }.padding(top = 10.dp, bottom = 10.dp, end = 12.dp), style = ty.labelLarge, color = cs.primary)
            Spacer(Modifier.weight(1f))
            if (e.lines.size > PEEK) Text(tr(R.string.more_lines_x, e.lines.size - PEEK), style = ty.labelMedium, color = cs.onSurfaceVariant)
        }
    }
}
