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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import pt.forja.core.GitCommand
import pt.forja.core.PipeLink
import pt.forja.core.ShellSession
import pt.forja.core.TermBuffer
import pt.forja.core.TermRun
import java.io.File
import java.io.IOException

/** O ecrã de um programa que ocupa o terminal inteiro, tal como estava quando se desenhou. */
class TermShot(val lines: List<List<TermRun>>, val row: Int, val col: Int, val appKeys: Boolean)

/** Estado do terminal. A shell só arranca quando é precisa. [builtin] trata os comandos `forja`. */
class Terminal(private val scope: CoroutineScope, private val home: File, private val bin: File, private val tmp: File, private val builtin: (String) -> Unit, private val git: suspend (List<String>, File) -> Int) {
    private val buffer = TermBuffer { key(it) }
    private var shell: ShellSession? = null
    private var painting = false
    var lines by mutableStateOf<List<List<TermRun>>>(emptyList()); private set
    /** Diferente de null enquanto um programa como o `vi` ou o `top` ocupa o ecrã: as teclas vão diretamente para ele. */
    var screen by mutableStateOf<TermShot?>(null); private set
    var busy by mutableStateOf(false)
    private var cols = 80; private var rows = 24
    private var job: Job? = null
    var dir by mutableStateOf(home); private set
    val history = ArrayList<String>()

    val place: String get() = dir.path.let { if (it == home.path) "~" else if (it.startsWith(home.path + "/")) "~" + it.removePrefix(home.path) else it }

    /** Pode ser chamado de qualquer thread. Vários textos seguidos dão uma só atualização do ecrã. */
    fun print(s: String) {
        synchronized(buffer) { buffer.feed(s); if (painting) return; painting = true }
        paint()
    }
    private fun paint() = scope.launch {
        synchronized(buffer) {
            painting = false; lines = buffer.lines()
            screen = buffer.screen?.let { TermShot(it.lines(), it.row, if (it.cursor) it.col else -1, it.appKeys) }
        }
    }
    /** Quantas letras e linhas cabem. Os programas são avisados e voltam a desenhar-se. */
    fun resize(c: Int, r: Int) {
        if (c < 2 || r < 2 || c == cols && r == rows) return
        cols = c; rows = r; synchronized(buffer) { buffer.resize(c, r) }
        shell?.resize(c, r); if (screen != null) paint()
    }
    /** Teclas para o programa que está a correr, tal como são: sem eco e sem mudança de linha. */
    fun key(s: String) { shell?.let { if (it.tty) it.type(s) } }

    private fun session(): ShellSession? {
        shell?.let { return it }
        home.mkdirs(); tmp.mkdirs()
        val env = mapOf("PATH" to bin.path + ":" + (System.getenv("PATH") ?: "/system/bin"), "HOME" to home.path, "TMPDIR" to tmp.path, "TERM" to if (Pty.available) "xterm-256color" else "dumb")
        return try {
            val at = if (dir.isDirectory) dir else home
            val link = try { if (Pty.available) PtyLink(SH, at, env, cols, rows) else null } catch (_: IOException) { null } ?: PipeLink(SH, at, env)
            fun over() { synchronized(buffer) { buffer.finish() }; paint() }
            ShellSession(SH, at, env, ::print, { c, d -> over(); scope.launch { dir = File(d); if (busy) ended?.let { ended = null; it(c) }; busy = false } }, { over(); scope.launch { shell = null; busy = false; ended = null } }, link).also { shell = it }
        } catch (e: IOException) { print(tr(R.string.could_not_open_the_shell, e.message)); null }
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
            GitCommand.parse(c) != null -> run(GitCommand.parse(c)!!)
            else -> { busy = true; val sh = session(); if (sh == null) busy = false else sh.run(c) }
        }
    }
    /** Vários `git` na mesma linha: com `&&`, o seguinte só corre se o anterior correu bem. */
    private fun run(l: List<Pair<List<String>, Boolean>>) {
        busy = true
        job = scope.launch {
            try { var code = 0; for ((args, and) in l) if (!and || code == 0) code = git(args, dir) }
            finally { busy = false; job = null }
        }
    }
    /** Corre um programa e avisa quando acaba. O que estiver a correr é parado primeiro. */
    suspend fun launch(label: String, command: String, onEnd: (Int) -> Unit) {
        for (i in 1..50) { if (!busy) break; when (i) { 1 -> shell?.interrupt(); 15 -> shell?.interrupt("TERM"); 30 -> shell?.interrupt("KILL") }; kotlinx.coroutines.delay(100) }
        if (busy) throw IOException(tr(R.string.a_program_in_the_terminal_did_not))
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
    fun interrupt() { val j = job; if (j != null) { print("^C\n"); j.cancel() } else shell?.interrupt() }
    private companion object { const val SH = "/system/bin/sh" }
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
    val ruler = rememberTextMeasurer()
    val letter = remember(style, ruler) { ruler.measure("M".repeat(20), style).size }
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
        val shot = t.screen
        if (shot != null && !readOnly) { ScreenView(t, shot, style, palette, letter, Modifier.weight(1f)); return@Column }
        // o SelectionContainer não passa o weight à coluna; tem de ser a Box a recebê-lo
        Box(Modifier.weight(1f).fillMaxWidth().fits(t, letter, readOnly)) {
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
            KeyRow("CTRL+C" to { if (t.busy) stop() else put("") }, "~" to { insert("~") }, "$" to { insert("$") }, "CTRL+D" to { if (t.busy) t.key("\u0004") }, "←" to { put(v.text, at - 1) }, "↓" to { recall(-1) }, "→" to { put(v.text, at + 1) })
        }
    }
}

/** Diz ao terminal quantas letras e linhas cabem aqui. */
@Composable
private fun Modifier.fits(t: Terminal, letter: IntSize, off: Boolean = false): Modifier {
    val side = with(LocalDensity.current) { 24.dp.toPx() }
    return if (off) this else onSizeChanged { t.resize(((it.width - side) * 20 / letter.width).toInt(), it.height / letter.height) }
}

private const val ESC = "\u001B"
/** O que um terminal envia pelas teclas que não são letras. */
private fun special(k: Key, app: Boolean): String? = when (k) {
    Key.DirectionUp -> if (app) "${ESC}OA" else "$ESC[A"; Key.DirectionDown -> if (app) "${ESC}OB" else "$ESC[B"; Key.DirectionRight -> if (app) "${ESC}OC" else "$ESC[C"; Key.DirectionLeft -> if (app) "${ESC}OD" else "$ESC[D"
    Key.MoveHome -> if (app) "${ESC}OH" else "$ESC[H"; Key.MoveEnd -> if (app) "${ESC}OF" else "$ESC[F"; Key.PageUp -> "$ESC[5~"; Key.PageDown -> "$ESC[6~"
    Key.Escape -> ESC; Key.Tab -> "\t"; Key.Enter, Key.NumPadEnter -> "\r"; Key.Backspace -> "\u007F"; Key.Delete -> "$ESC[3~"
    else -> null
}
/** Campo sempre com um espaço: assim nota-se quando o teclado do ecrã apaga. */
private val EMPTY = TextFieldValue(" ", TextRange(1))

/** Um programa de ecrã inteiro. Cada tecla vai logo para ele; tocar no ecrã abre o teclado. */
@Composable
private fun ScreenView(t: Terminal, shot: TermShot, style: TextStyle, palette: List<Color>, letter: IntSize, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val paper = MaterialTheme.colorScheme.surfaceContainerLowest; val ink = MaterialTheme.colorScheme.onSurface
    var ctrl by remember { mutableStateOf(false) }
    val app by rememberUpdatedState(shot.appKeys)
    fun send(s: String) { t.key(if (ctrl && s.length == 1 && s[0].uppercaseChar() in '@'..'_') (s[0].uppercaseChar().code and 0x1F).toChar().toString() else s); ctrl = false }
    fun press(k: Key) { special(k, app)?.let { t.key(it) }; ctrl = false }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val row = with(LocalDensity.current) { letter.height.toDp() }
    Column(modifier) {
        Column(Modifier.weight(1f).fillMaxWidth().clipToBounds().fits(t, letter).clickable(interactionSource = null, indication = null) { focus.requestFocus(); keyboard?.show() }.padding(horizontal = 12.dp)) {
            shot.lines.forEachIndexed { y, l ->
                Text(
                    buildAnnotatedString {
                        l.forEach { r ->
                            val a = length; append(r.text)
                            val front = palette.getOrElse(r.color) { ink }; val back = palette.getOrNull(r.back)
                            addStyle(if (r.inverse) SpanStyle(color = back ?: paper, background = front) else SpanStyle(color = front, background = back ?: Color.Unspecified, fontWeight = if (r.bold) FontWeight.Bold else null), a, length)
                        }
                        if (y == shot.row && shot.col in 0 until length) addStyle(SpanStyle(color = paper, background = ink), shot.col, shot.col + 1)
                    },
                    Modifier.height(row), style = style, softWrap = false, maxLines = 1
                )
            }
        }
        BasicTextField(
            value = EMPTY, onValueChange = { n ->
                val s = if (n.text.startsWith(" ") && n.text != " ") n.text.substring(1) else if (n.text == " ") "" else n.text
                if (n.text.isEmpty()) send("\u007F") else if (s.isNotEmpty()) send(s.replace('\n', '\r'))
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 32.dp).wrapContentHeight().focusRequester(focus).onPreviewKeyEvent { k ->
                if (k.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val c = k.utf16CodePoint
                val s = special(k.key, app) ?: if (k.isCtrlPressed && k.key.nativeKeyCode in android.view.KeyEvent.KEYCODE_A..android.view.KeyEvent.KEYCODE_Z) (k.key.nativeKeyCode - android.view.KeyEvent.KEYCODE_A + 1).toChar().toString() else if (c >= 32 && !k.isCtrlPressed) { send(String(Character.toChars(c))); return@onPreviewKeyEvent true } else return@onPreviewKeyEvent false
                t.key(s); true
            },
            textStyle = style, cursorBrush = SolidColor(Color.Transparent),
            // como numa palavra-passe, o teclado não junta nem corrige palavras: cada letra chega logo
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
            decorationBox = { inner -> Box { Text(if (ctrl) tr(R.string.ctrl_and_the_next_letter) else tr(R.string.keys_go_to_the_program), style = MaterialTheme.typography.labelSmall, color = if (ctrl) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant); inner() } }
        )
        KeyRow("ESC" to { press(Key.Escape) }, ":" to { send(":") }, "/" to { send("/") }, "HOME" to { press(Key.MoveHome) }, "↑" to { press(Key.DirectionUp) }, "END" to { press(Key.MoveEnd) }, "PGUP" to { press(Key.PageUp) })
        KeyRow("TAB" to { press(Key.Tab) }, "CTRL" to { ctrl = !ctrl }, "CTRL+C" to { send("\u0003") }, "←" to { press(Key.DirectionLeft) }, "↓" to { press(Key.DirectionDown) }, "→" to { press(Key.DirectionRight) }, "PGDN" to { press(Key.PageDown) })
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
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.back)) }; Text(tr(R.string.terminal), style = MaterialTheme.typography.titleLarge) }
        TerminalView(vm.terminal, vm.fontSize, Modifier.weight(1f).fillMaxWidth(), onStop = vm.terminalStop)
    }
}
