package pt.forja.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import pt.forja.core.ShellSession
import pt.forja.core.TermBuffer
import pt.forja.core.TermRun
import java.io.File
import java.io.IOException

/** Estado do terminal. A shell só arranca quando é precisa. [builtin] trata os comandos `forja`. */
class Terminal(private val scope: CoroutineScope, private val home: File, private val bin: File, private val tmp: File, private val builtin: (String) -> Unit) {
    private val buffer = TermBuffer()
    private var shell: ShellSession? = null
    private var painting = false
    var lines by mutableStateOf<List<List<TermRun>>>(emptyList()); private set
    var busy by mutableStateOf(false)
    var dir by mutableStateOf(home); private set
    val history = ArrayList<String>()

    val place: String get() = dir.path.let { if (it == home.path) "~" else if (it.startsWith(home.path + "/")) "~" + it.removePrefix(home.path) else it }

    /** Pode ser chamado de qualquer thread. Vários textos seguidos dão uma só atualização do ecrã. */
    fun print(s: String) {
        synchronized(buffer) { buffer.feed(s); if (painting) return; painting = true }
        scope.launch { lines = synchronized(buffer) { painting = false; buffer.lines() } }
    }

    private fun session(): ShellSession? {
        shell?.let { return it }
        home.mkdirs(); tmp.mkdirs()
        val env = mapOf("PATH" to bin.path + ":" + (System.getenv("PATH") ?: "/system/bin"), "HOME" to home.path, "TMPDIR" to tmp.path, "TERM" to "dumb")
        return try {
            ShellSession("/system/bin/sh", if (dir.isDirectory) dir else home, env, ::print, { c, d -> scope.launch { dir = File(d); if (busy) ended?.let { ended = null; it(c) }; busy = false } }, { scope.launch { shell = null; busy = false; ended = null } }).also { shell = it }
        } catch (e: IOException) { print("Não foi possível abrir a shell: ${e.message}\n"); null }
    }

    fun open(d: File) { if (!busy && shell == null) dir = d else if (!busy && dir != d) shell?.run("cd '" + d.path.replace("'", "'\\''") + "'") }

    fun submit(s: String) {
        if (busy) { print(s + "\n"); shell?.type(s + "\n"); return }
        print("\u001B[32m$place $\u001B[0m $s\n")
        val c = s.trim()
        if (c.isEmpty()) return
        history.remove(c); history.add(c)
        when {
            c == "clear" -> { synchronized(buffer) { buffer.clear() }; lines = emptyList() }
            c == "forja" || c.startsWith("forja ") -> builtin(c.removePrefix("forja").trim())
            else -> { busy = true; val sh = session(); if (sh == null) busy = false else sh.run(c) }
        }
    }
    /** Corre um programa e avisa quando acaba. O que estiver a correr é parado primeiro. */
    suspend fun launch(label: String, command: String, onEnd: (Int) -> Unit) {
        for (i in 1..50) { if (!busy) break; when (i) { 1 -> shell?.interrupt(); 15 -> shell?.interrupt("TERM"); 30 -> shell?.interrupt("KILL") }; kotlinx.coroutines.delay(100) }
        if (busy) throw IOException("Há um programa no terminal que não parou. Usa CTRL+C e tenta de novo.")
        print("\u001B[32m▶ $label\u001B[0m\n")
        val sh = session() ?: return
        busy = true; ended = onEnd; sh.run(command)
    }
    private var ended: ((Int) -> Unit)? = null

    /** Completa o caminho no fim de [s] até onde for inequívoco. */
    fun completePath(s: String): String {
        val word = s.substringAfterLast(' ')
        val folder = word.substringBeforeLast('/', "")
        val base = when { word.startsWith("/") -> File(folder.ifEmpty { "/" }); folder == "~" || folder.startsWith("~/") -> File(home, folder.drop(1)); else -> File(dir, folder) }
        val start = word.substringAfterLast('/')
        val hits = base.listFiles().orEmpty().filter { it.name.startsWith(start) && (start.startsWith(".") || !it.name.startsWith(".")) }.sortedBy { it.name }
        if (hits.isEmpty()) return s
        if (hits.size > 1) print(hits.joinToString("  ") { it.name + if (it.isDirectory) "/" else "" } + "\n")
        val common = hits.map { it.name }.reduce { a, b -> a.commonPrefixWith(b) }
        return s + common.removePrefix(start) + if (hits.size == 1) (if (hits[0].isDirectory) "/" else " ") else ""
    }
    fun interrupt() { shell?.interrupt() }
    fun close() { shell?.close(); shell = null }
}

@Composable
private fun ansi(c: Int): Color = when (c) { 1 -> MaterialTheme.colorScheme.error; 2 -> MaterialTheme.colorScheme.primary; 3 -> MaterialTheme.colorScheme.secondary; 0 -> MaterialTheme.colorScheme.outline; in 4..6 -> LocalCode.current[pt.forja.core.Style.FUNCTION]; else -> MaterialTheme.colorScheme.onSurface }

@Composable
fun TerminalView(t: Terminal, size: Int, modifier: Modifier = Modifier, readOnly: Boolean = false, onStop: (() -> Unit)? = null) {
    val state = rememberLazyListState()
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = size.sp, color = MaterialTheme.colorScheme.onSurface)
    val palette = (0..7).map { ansi(it) }
    LaunchedEffect(t.lines) { if (t.lines.isNotEmpty()) state.scrollToItem(t.lines.size - 1) }
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
        // o SelectionContainer não passa o weight à coluna; tem de ser a Box a recebê-lo
        Box(Modifier.weight(1f).fillMaxWidth()) {
            SelectionContainer(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), state = state) {
                    items(t.lines) { l ->
                        Text(buildAnnotatedString { l.forEach { r -> val a = length; append(r.text); addStyle(SpanStyle(color = palette.getOrElse(r.color) { Color.Unspecified }, fontWeight = if (r.bold) FontWeight.Bold else null), a, length) } }, style = style)
                    }
                }
            }
        }
        if (!readOnly) {
            var v by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
            var back by remember { mutableIntStateOf(0) }
            fun put(x: String, at: Int = x.length) { v = TextFieldValue(x, TextRange(at.coerceIn(0, x.length))) }
            fun recall(d: Int) { back = (back + d).coerceIn(0, t.history.size); put(if (back == 0) "" else t.history[t.history.size - back]) }
            fun insert(x: String) { val p = v.selection.min; put(v.text.replaceRange(p, v.selection.max, x), p + x.length) }
            val send = { t.submit(v.text); put(""); back = 0 }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (t.busy) "> " else t.place.substringAfterLast('/') + " $ ", style = style.copy(color = MaterialTheme.colorScheme.primary), maxLines = 1)
                BasicTextField(
                    value = v, onValueChange = { v = it }, modifier = Modifier.weight(1f).heightIn(min = 40.dp).wrapContentHeight(), textStyle = style, singleLine = true, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() })
                )
            }
            val stop = { onStop?.invoke() ?: t.interrupt() }
            val at = v.selection.start
            KeyRow("TAB" to { val c = t.completePath(v.text.substring(0, at)); put(c + v.text.substring(at), c.length) }, "/" to { insert("/") }, "-" to { insert("-") }, "|" to { insert("|") }, "HOME" to { put(v.text, 0) }, "↑" to { recall(1) }, "END" to { put(v.text) })
            KeyRow("CTRL+C" to { if (t.busy) stop() else put("") }, "~" to { insert("~") }, "$" to { insert("$") }, "*" to { insert("*") }, "←" to { put(v.text, at - 1) }, "↓" to { recall(-1) }, "→" to { put(v.text, at + 1) })
        }
    }
}

@Composable
private fun KeyRow(vararg keys: Pair<String, () -> Unit>) {
    Row(Modifier.fillMaxWidth()) {
        keys.forEach { (k, f) -> Box(Modifier.weight(1f).clickable(onClick = f).height(44.dp), contentAlignment = Alignment.Center) { Text(k, style = MaterialTheme.typography.labelMedium, maxLines = 1) } }
    }
}

@Composable
fun TerminalScreen(vm: IdeViewModel, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }; Text("Terminal", style = MaterialTheme.typography.titleLarge) }
        TerminalView(vm.terminal, vm.fontSize, Modifier.weight(1f).fillMaxWidth(), onStop = vm.terminalStop)
    }
}
