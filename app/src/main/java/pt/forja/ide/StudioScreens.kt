package pt.forja.ide

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Interests
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Troubleshoot
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import pt.forja.core.AppConfig
import pt.forja.core.ColorCode
import pt.forja.core.Editing
import pt.forja.core.Finder
import pt.forja.core.Resources
import pt.forja.core.Severity
import java.util.Locale

private fun icon(t: Tool): ImageVector = when (t) {
    Tool.HOME, Tool.SEARCH -> Icons.Default.Search; Tool.REPLACE -> Icons.Default.FindReplace; Tool.INSPECT -> Icons.Default.Troubleshoot
    Tool.TODO -> Icons.AutoMirrored.Filled.FormatListBulleted; Tool.BOOKMARKS -> Icons.Default.Bookmark; Tool.RESOURCES -> Icons.Default.Category; Tool.VECTOR -> Icons.Default.Interests
    Tool.COLOR -> Icons.Default.Palette; Tool.CONFIG -> Icons.Default.Tune; Tool.APK -> Icons.Default.FolderZip; else -> extraIcon(t)
}

/** Fica por cima do editor; o botão de voltar do sistema regressa ao sítio de onde se veio. */
@Composable
fun StudioOverlay(vm: IdeViewModel) {
    val s = vm.studio
    s.extracting?.let { (name, text) -> ExtractDialog(s, name, text) }
    val t = s.tool ?: return
    val focus = LocalFocusManager.current
    LaunchedEffect(t) { if (t != Tool.SEARCH) focus.clearFocus() }
    BackHandler { s.back() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            if (t != Tool.SEARCH) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { s.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
                Text(t.label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (s.busy || s.extras.busy || s.work.busy) CircularProgressIndicator(Modifier.padding(end = 16.dp).size(20.dp), strokeWidth = 2.dp)
                else if (t == Tool.INSPECT) IconButton(onClick = { s.inspect() }) { Icon(Icons.Default.Refresh, "Inspecionar de novo") }
            }
            when (t) {
                Tool.HOME -> LazyColumn(Modifier.fillMaxSize()) { TOOL_GROUPS.forEach { (g, l) -> item(key = g) { Text(g, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }; items(l, key = { it.name }) { x -> ListItem(headlineContent = { Text(x.label) }, supportingContent = { Text(x.about) }, leadingContent = { Icon(icon(x), null, tint = MaterialTheme.colorScheme.primary) }, colors = clear(), modifier = Modifier.clickable { s.show(x) }) } } }
                Tool.SEARCH -> Everywhere(vm)
                Tool.REPLACE -> ReplacePage(vm)
                Tool.INSPECT -> InspectPage(vm)
                Tool.TODO -> if (s.todos.isEmpty()) Note("Nenhum TODO, FIXME ou HACK no projeto.") else LazyColumn(Modifier.fillMaxSize()) { items(s.todos) { h -> Line(h.preview, "${h.file.substringAfterLast('/')}, linha ${h.line}") { s.hide(); vm.openFile(h.file, h.line) } } }
                Tool.BOOKMARKS -> MarksPage(vm)
                Tool.RESOURCES -> ResourcesPage(vm)
                Tool.VECTOR -> VectorPage(vm)
                Tool.COLOR -> ColorPage(vm)
                Tool.CONFIG -> ConfigPage(vm)
                Tool.APK -> ApkPage(s)
                else -> ExtraPage(vm, t)
            }
        }
    }
}

@Composable private fun clear() = ListItemDefaults.colors(containerColor = Color.Transparent)
@Composable private fun Note(s: String) = Text(s, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
@Composable
internal fun Line(title: String, detail: String, color: Color = MaterialTheme.colorScheme.onSurface, end: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        end?.invoke()
    }
}

// ---- procurar em todo o lado ----

private class Found(val title: String, val detail: String, val kind: String, val go: () -> Unit)

@Composable
private fun Everywhere(vm: IdeViewModel) {
    val s = vm.studio
    var q by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Found>>(emptyList()) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { fr.requestFocus() }
    LaunchedEffect(q) {
        fun file(p: String) = Found(p.substringAfterLast('/'), p.substringBeforeLast('/', ""), "Ficheiro") { vm.openFile(p) }
        val line = Regex(":(\\d{1,6})").matchEntire(q.trim())?.groupValues?.get(1)?.toInt()
        val f = vm.current
        found = when {
            line != null -> if (f == null) emptyList() else listOf(Found("Ir para a linha $line", f.name, "Ação") { vm.openFile(f.path, line.coerceIn(1, f.value.text.count { it == '\n' } + 1)) })
            q.isBlank() -> s.recent.filter { it != f?.path && it in vm.tree }.map { file(it) }.map { Found(it.title, it.detail, "Recente", it.go) }
            else -> {
                delay(80)
                val files = vm.tree
                withContext(Dispatchers.Default) {
                    Finder.rank(actions(vm), q, 8) { it.title } + Finder.rank(files, q, 20) { it.substringAfterLast('/') }.map { file(it) } +
                        Finder.rank(vm.index.symbols(), q, 40) { it.name }.map { y -> Found(y.name, "${y.kind} em ${y.file.substringAfterLast('/')}", "Símbolo") { vm.goTo(y.file, y.pos) } }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { s.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
        OutlinedTextField(value = q, onValueChange = { q = it }, modifier = Modifier.weight(1f).focusRequester(fr), singleLine = true, placeholder = { Text("Ficheiro, símbolo, ação ou :linha") })
    }
    if (found.isEmpty()) Note(if (q.isBlank()) "Os ficheiros que abrires aparecem aqui. Escreve parte do nome ou as iniciais, como MA para MainActivity." else "Sem resultados.")
    LazyColumn(Modifier.fillMaxSize().imePadding()) {
        items(found) { x ->
            Line(x.title, x.detail, end = { Text(x.kind, Modifier.padding(end = 12.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }) { s.hide(); x.go() }
        }
    }
}

private fun actions(vm: IdeViewModel): List<Found> {
    val s = vm.studio; val f = vm.current
    val l = ArrayList<Found>()
    fun add(t: String, d: String = "", go: () -> Unit) { l.add(Found(t, d, "Ação", go)) }
    Tool.entries.filter { it != Tool.HOME && it != Tool.SEARCH }.forEach { t -> add(t.label, t.about) { s.show(t) } }
    add("Compilar e instalar") { vm.build() }; add("Compilar no GitHub") { vm.buildOnline() }; add("Fechar projeto") { vm.close() }
    Mode.entries.zip(listOf("Código", "Dividir", "Design")).forEach { (m, n) -> add("Vista $n") { vm.mode = m } }
    Panel.entries.forEach { p -> add("Painel ${p.label}") { vm.ask(p) } }
    ThemeMode.entries.forEach { t -> add("Tema ${t.label.lowercase()}") { vm.chooseTheme(t) } }
    if (f != null) {
        add("Formatar código", f.name) { vm.format(f) }; add("Importar o que falta", f.name) { vm.fixImports(f) }; add("Ir para a definição") { vm.goToDefinition() }; add("Procurar utilizações") { vm.findUsages() }
        add("Comentar linha") { vm.apply(f, Editing::toggleComment) }; add("Duplicar linha") { vm.apply(f, Editing::duplicateLine) }; add("Apagar linha") { vm.apply(f, Editing::deleteLine) }
        add("Extrair texto para recurso") { s.askExtract() }; add("Pôr ou tirar marcador") { s.toggleMark() }
    }
    return l
}

@Composable
private fun ExtractDialog(s: Studio, suggested: String, text: String) {
    var n by remember(suggested) { mutableStateOf(suggested) }
    AlertDialog(
        onDismissRequest = { s.extracting = null }, title = { Text("Extrair texto para recurso") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Text(text, maxLines = 4, overflow = TextOverflow.Ellipsis); OutlinedTextField(value = n, onValueChange = { n = it }, singleLine = true, label = { Text("Nome em strings.xml") }, isError = !Resources.validName(n)) } },
        confirmButton = { TextButton(onClick = { s.extracting = null; s.extract(n) }, enabled = Resources.validName(n)) { Text("Extrair") } }, dismissButton = { TextButton(onClick = { s.extracting = null }) { Text("Cancelar") } }
    )
}

// ---- substituir, inspecionar, marcadores ----

@Composable
private fun ReplacePage(vm: IdeViewModel) {
    val s = vm.studio
    var q by remember { mutableStateOf("") }
    var w by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf(false) }
    var case by remember { mutableStateOf(true) }
    var hit by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var error by remember { mutableStateOf<String?>(null) }
    val texts = vm.allTexts
    LaunchedEffect(q, w, regex, case, texts) { delay(200); error = null; hit = try { s.countReplace(q, regex, case, w) } catch (e: IllegalArgumentException) { error = e.message; emptyMap() } }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = q, onValueChange = { q = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Procurar") }, isError = error != null, supportingText = error?.let { { Text(it) } })
        OutlinedTextField(value = w, onValueChange = { w = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Substituir por") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = case, onClick = { case = !case }, label = { Text("Aa") }); FilterChip(selected = regex, onClick = { regex = !regex }, label = { Text(".*") })
            Spacer(Modifier.weight(1f))
            Button(onClick = { s.replace(q, regex, case, w) }, enabled = hit.isNotEmpty()) { Text(if (hit.size == 1) "Substituir em 1 ficheiro" else "Substituir em ${hit.size} ficheiros") }
        }
        Text("Nos ficheiros abertos podes anular. Nos outros, a versão anterior fica no Histórico.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f)) { items(hit.keys.sorted()) { p -> Column(Modifier.padding(vertical = 6.dp)) { Text(p.substringAfterLast('/'), style = MaterialTheme.typography.titleSmall); DiffView(texts[p] ?: "", hit[p] ?: "", 0) } } }
    }
}

@Composable
private fun InspectPage(vm: IdeViewModel) {
    val s = vm.studio
    val l = s.problems ?: return
    if (l.isEmpty()) { Note("Nenhum problema encontrado. Esta inspeção não verifica tipos: esses erros aparecem ao compilar."); return }
    val e = l.count { it.severity == Severity.ERROR }
    Text("${if (e == 1) "1 erro" else "$e erros"}, ${if (l.size - e == 1) "1 aviso" else "${l.size - e} avisos"}", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.labelLarge)
    LazyColumn(Modifier.fillMaxSize()) {
        items(l) { p -> Line(p.message, if (vm.allTexts.containsKey(p.file)) "${p.file.substringAfterLast('/')}, linha ${p.line}" else p.file.substringAfterLast('/'), if (p.severity == Severity.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary) { if (vm.allTexts.containsKey(p.file)) { s.hide(); vm.openFile(p.file, p.line) } } }
    }
}

@Composable
private fun MarksPage(vm: IdeViewModel) {
    val s = vm.studio
    if (s.marks.isEmpty()) { Note("Sem marcadores. No editor, abre o menu e escolhe Pôr ou tirar marcador."); return }
    LazyColumn(Modifier.fillMaxSize()) { items(s.marks) { b -> Line(b.text, "${b.file.substringAfterLast('/')}, linha ${vm.allTexts[b.file]?.let { b.locate(it) } ?: b.line}", end = { IconButton(onClick = { s.removeMark(b) }) { Icon(Icons.Default.Delete, "Apagar marcador") } }) { s.openMark(b) } } }
}

/** Linhas que mudam entre duas versões, com contexto. */
@Composable
fun DiffView(old: String, new: String, context: Int = 3) {
    val l by produceState<List<pt.forja.core.Diff.Line>?>(null, old, new) { value = withContext(Dispatchers.Default) { pt.forja.core.Diff.lines(old, new, context) } }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        if (l?.isEmpty() == true) Text("Sem diferenças.", color = cs.onSurfaceVariant)
        l?.take(400)?.forEach { x ->
            val c = when (x.kind) { '+' -> cs.primary; '-' -> cs.error; else -> cs.onSurfaceVariant }
            Text(if (x.kind == '…') "  ⋯ ${x.text}" else "${x.kind} ${x.number.toString().padStart(4)}  ${x.text}", Modifier.background(if (x.kind == '+' || x.kind == '-') c.copy(alpha = 0.12f) else Color.Transparent), color = c, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, softWrap = false)
        }
        if ((l?.size ?: 0) > 400) Text("E mais ${l!!.size - 400} linhas.", color = cs.onSurfaceVariant)
    }
}

// ---- recursos ----

@Composable
private fun ResourcesPage(vm: IdeViewModel) {
    val s = vm.studio
    var tab by remember { mutableIntStateOf(0) }
    var edit by remember { mutableStateOf<Resources.Item?>(null) }
    var adding by remember { mutableStateOf(false) }
    val texts = vm.allTexts
    val type = if (tab == 0) "string" else "color"
    TabRow(tab) { listOf("Textos", "Cores", "Imagens").forEachIndexed { i, n -> Tab(tab == i, { tab = i }, text = { Text(n) }) } }
    if (tab == 2) {
        val l = vm.tree.filter { "src/main/res/drawable" in it || "src/main/res/mipmap" in it }
        LazyColumn(Modifier.fillMaxSize()) {
            item { TextButton(onClick = { s.show(Tool.VECTOR) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Criar a partir de um ícone Material") } }
            items(l) { p -> Line(p.substringAfterLast('/'), p.substringAfter("/res/").substringBefore('/')) { if (texts.containsKey(p)) { s.hide(); vm.openFile(p) } else vm.message = "Não é possível editar este tipo de ficheiro" } }
        }
    } else {
        val l = remember(texts, type) { Resources.list(texts, type) }
        LazyColumn(Modifier.fillMaxSize()) {
            item { TextButton(onClick = { adding = true }, modifier = Modifier.padding(horizontal = 8.dp)) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text(if (tab == 0) "Novo texto" else "Nova cor") } }
            if (l.isEmpty()) item { Note(if (tab == 0) "Ainda não há textos." else "Ainda não há cores em XML. As cores do tema estão em Theme.kt.") }
            items(l) { i ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (tab == 1) ColorCode.parse(i.value)?.let { Swatch(it, Modifier.padding(start = 16.dp).size(32.dp)) }
                    Box(Modifier.weight(1f)) { Line(if (tab == 0) Resources.unescape(i.value) else i.value, "R.$type.${i.name}", end = { IconButton(onClick = { s.remove(i) }) { Icon(Icons.Default.Delete, "Apagar ${i.name}") } }) { edit = i } }
                }
            }
        }
    }
    if (adding || edit != null) {
        val i = edit
        var n by remember(i) { mutableStateOf(i?.name ?: "") }
        var v by remember(i) { mutableStateOf(i?.let { if (tab == 0) Resources.unescape(it.value) else it.value } ?: if (tab == 0) "" else "#474FB8") }
        val c = if (tab == 1) ColorCode.parse(v) else null
        val ok = Resources.validName(n) && (tab == 0 || c != null)
        val close = { adding = false; edit = null }
        AlertDialog(
            onDismissRequest = close, title = { Text(if (i == null) (if (tab == 0) "Novo texto" else "Nova cor") else "R.$type.${i.name}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (i == null) OutlinedTextField(value = n, onValueChange = { n = it }, singleLine = true, label = { Text("Nome") }, supportingText = { Text("Minúsculas, números e _") })
                    if (tab == 0) OutlinedTextField(value = v, onValueChange = { v = it }, label = { Text("Texto") }) else ColorPicker(c ?: 0xFF000000) { v = ColorCode.hex(it) }
                }
            },
            confirmButton = { TextButton(onClick = { s.put(type, n, if (tab == 0) Resources.escape(v) else ColorCode.hex(c!!), i); close() }, enabled = ok) { Text("Guardar") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }
        )
    }
}

// ---- ícones ----

private val STYLES = listOf("Filled" to "Cheio", "Outlined" to "Contorno", "Rounded" to "Redondo", "Sharp" to "Reto")

@Composable
private fun VectorPage(vm: IdeViewModel) {
    val s = vm.studio
    var q by remember { mutableStateOf("") }
    var style by remember { mutableStateOf("Filled") }
    var pick by remember { mutableStateOf<String?>(null) }
    val all by produceState<List<String>?>(null) { value = withContext(Dispatchers.IO) { s.iconNames } }
    val shown = remember(all, q) { all?.let { if (q.isBlank()) it else Finder.rank(it, q, 400) { n -> n } } ?: emptyList() }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(value = q, onValueChange = { q = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Nome em inglês, como home ou cart") })
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { STYLES.forEach { (k, n) -> FilterChip(selected = style == k, onClick = { style = k }, label = { Text(n) }) } }
        Text(if (all == null) "A ler os ícones" else "${shown.size} ícones", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyVerticalGrid(GridCells.Adaptive(76.dp), Modifier.weight(1f)) {
            items(shown, key = { it }) { n ->
                // desenhar um ícone obriga a carregar a classe dele; fora do fio principal a lista não prende
                val v by produceState<ImageVector?>(null, n, style) { value = withContext(Dispatchers.Default) { materialIcon(n, style) } }
                Column(Modifier.clickable { pick = n }.padding(6.dp).height(64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(32.dp)) { v?.let { Icon(it, null, Modifier.fillMaxSize()) } }
                    Text(n, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    pick?.let { n -> val v = remember(n, style) { materialIcon(n, style) }; if (v == null) { LaunchedEffect(n) { pick = null; vm.message = "Este ícone não existe neste estilo" } } else IconDialog(s, n, style, v) { pick = null } }
}

@Composable
private fun IconDialog(s: Studio, name: String, style: String, v: ImageVector, onClose: () -> Unit) {
    var launcher by remember { mutableStateOf(false) }
    var back by remember { mutableLongStateOf(0xFF474FB8) }
    var front by remember { mutableLongStateOf(0xFFFFFFFF) }
    var which by remember { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onClose, title = { Text(if (launcher) "Ícone da app" else name) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!launcher) {
                    Icon(v, name, Modifier.size(96.dp))
                    OutlinedButton(onClick = { onClose(); s.insertIcon(name, style) }, modifier = Modifier.fillMaxWidth()) { Text("Inserir no código") }
                    OutlinedButton(onClick = { onClose(); s.drawable(name, v) }, modifier = Modifier.fillMaxWidth()) { Text("Criar drawable") }
                    OutlinedButton(onClick = { launcher = true }, modifier = Modifier.fillMaxWidth()) { Text("Usar como ícone da app") }
                } else {
                    Box(Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)).background(Color(back.toInt())), contentAlignment = Alignment.Center) { Icon(v, name, Modifier.size(58.dp), tint = Color(front.toInt())) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("Fundo", "Desenho").forEachIndexed { i, t -> FilterChip(selected = which == i, onClick = { which = i }, label = { Text(t) }) } }
                    key(which) { ColorPicker(if (which == 0) back else front, alpha = false) { if (which == 0) back = it else front = it } }
                }
            }
        },
        confirmButton = { if (launcher) TextButton(onClick = { onClose(); s.launcher(v, back, front) }) { Text("Aplicar") } }, dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } }
    )
}

// ---- cor ----

@Composable
private fun Swatch(c: Long, modifier: Modifier) = Box(modifier.clip(RoundedCornerShape(8.dp)).background(Color(c.toInt())).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)))

/** Matiz, saturação, brilho e opacidade. Guarda o matiz à parte, senão perdia-se ao passar pelo cinzento. */
@Composable
internal fun ColorPicker(initial: Long, alpha: Boolean = true, onChange: (Long) -> Unit) {
    var c by remember { mutableLongStateOf(initial) }
    val start = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial.toInt(), it) } }
    var h by remember { mutableFloatStateOf(start[0]) }
    var sat by remember { mutableFloatStateOf(start[1]) }
    var b by remember { mutableFloatStateOf(start[2]) }
    var a by remember { mutableFloatStateOf((initial ushr 24 and 255) / 255f) }
    var hex by remember { mutableStateOf(ColorCode.hex(initial)) }
    fun mix() { c = android.graphics.Color.HSVToColor((a * 255).toInt(), floatArrayOf(h, sat, b)).toLong() and 0xFFFFFFFF; hex = ColorCode.hex(c); onChange(c) }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Swatch(c, Modifier.size(56.dp))
            OutlinedTextField(value = hex, onValueChange = { x ->
                hex = x
                ColorCode.parse(x)?.let { v -> val o = if (alpha) v else v or 0xFF000000; val f = FloatArray(3); android.graphics.Color.colorToHSV(o.toInt(), f); h = f[0]; sat = f[1]; b = f[2]; a = (o ushr 24 and 255) / 255f; c = o; onChange(o) }
            }, singleLine = true, label = { Text("Hexadecimal") }, isError = ColorCode.parse(hex) == null)
        }
        Bar("Matiz", h, 360f) { h = it; mix() }
        Bar("Saturação", sat, 1f) { sat = it; mix() }
        Bar("Brilho", b, 1f) { b = it; mix() }
        if (alpha) Bar("Opacidade", a, 1f) { a = it; mix() }
    }
}
@Composable
private fun Bar(l: String, v: Float, max: Float, on: (Float) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(l, Modifier.width(84.dp), style = MaterialTheme.typography.labelMedium)
    Slider(value = v.coerceIn(0f, max), onValueChange = on, valueRange = 0f..max, modifier = Modifier.weight(1f))
}

@Composable
private fun ColorPage(vm: IdeViewModel) {
    val s = vm.studio
    val old = remember { s.colorAtCursor() }
    var c by remember { mutableLongStateOf(old ?: 0xFF474FB8) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ColorPicker(c) { c = it }
        listOf("branco" to 0xFFFFFFFF, "preto" to 0xFF000000).forEach { (n, t) ->
            val k = ColorCode.contrast(c or 0xFF000000, t)
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color((c or 0xFF000000).toInt())).padding(14.dp)) {
                Text("Texto $n, contraste ${String.format(Locale.ROOT, "%.1f", k)}: " + if (k >= 4.5) "lê-se bem" else if (k >= 3) "só para títulos grandes" else "difícil de ler", color = Color(t.toInt()))
            }
        }
        Button(onClick = { s.applyColor(c) }, modifier = Modifier.fillMaxWidth(), enabled = vm.current != null) { Text(if (old != null) "Mudar a cor na linha do cursor" else "Inserir no cursor") }
    }
}

// ---- estrutura do projeto ----

@Composable
private fun ConfigPage(vm: IdeViewModel) {
    val s = vm.studio
    val gradle = vm.allTexts[AppConfig.GRADLE]
    val c = remember(gradle) { gradle?.let { AppConfig.read(it) } }
    val granted = remember(vm.allTexts[AppConfig.MANIFEST]) { vm.allTexts[AppConfig.MANIFEST]?.let { AppConfig.permissions(it) } ?: emptySet() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (c == null) Text("Não consegui ler ${AppConfig.GRADLE}. Edita-o à mão.", color = MaterialTheme.colorScheme.error) else {
            var id by remember(c) { mutableStateOf(c.applicationId) }
            var min by remember(c) { mutableStateOf("${c.minSdk}") }
            var target by remember(c) { mutableStateOf("${c.targetSdk}") }
            var code by remember(c) { mutableStateOf("${c.versionCode}") }
            var name by remember(c) { mutableStateOf(c.versionName) }
            @Composable fun RowScope.Num(l: String, v: String, on: (String) -> Unit) = OutlinedTextField(value = v, onValueChange = { on(it.filter { x -> x.isDigit() }.take(9)) }, modifier = Modifier.weight(1f), singleLine = true, label = { Text(l) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(value = id, onValueChange = { id = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Identificador da app") })
            if (id != c.applicationId) Text("Com outro identificador, o Android instala-a como uma app nova, ao lado da atual.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Num("API mínima", min) { min = it }; Num("API alvo", target) { target = it } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(value = name, onValueChange = { name = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("Versão") }); Num("Número da versão", code) { code = it } }
            val n = if (min.isEmpty() || target.isEmpty() || code.isEmpty()) null else AppConfig(id.trim(), min.toInt(), target.toInt(), code.toInt(), name.trim())
            Button(onClick = { s.configure(n!!) }, enabled = n != null && n != c) { Text("Guardar") }
        }
        Text("Permissões", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
        (AppConfig.COMMON_PERMISSIONS + granted.filter { g -> AppConfig.COMMON_PERMISSIONS.none { it.first == g } }.map { it to it }).forEach { (k, l) ->
            Row(Modifier.fillMaxWidth().clickable { s.permission(k, k !in granted) }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(l); Text(if (k in AppConfig.RUNTIME) "$k, tens de a pedir no código" else k, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Switch(checked = k in granted, onCheckedChange = { s.permission(k, it) })
            }
        }
    }
}

// ---- APK ----

private fun bytes(n: Long) = if (n >= 1_000_000) String.format(Locale.ROOT, "%.1f MB", n / 1e6) else if (n >= 1000) "${n / 1000} kB" else "$n B"

@Composable
private fun ApkPage(s: Studio) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) s.analyzeUri(u) }
    val open = remember { mutableStateListOf<String>() }
    val r = s.report
    LazyColumn(Modifier.fillMaxSize()) {
        item { TextButton(onClick = { pick.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Abrir outro APK") } }
        if (r == null) { if (!s.busy) item { Note("Compila o projeto para analisares o APK dele, ou abre um que tenhas no telemóvel.") }; return@LazyColumn }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${r.title}: ${bytes(r.apk.size)}", style = MaterialTheme.typography.titleMedium)
                Text("${r.pkg}, versão ${r.version}"); Text(r.sdk)
                Text("${String.format(Locale.ROOT, "%,d", r.apk.methods).replace(',', ' ')} referências a métodos, ${String.format(Locale.ROOT, "%,d", r.apk.classes).replace(',', ' ')} classes")
                Text(if (r.permissions.isEmpty()) "Sem permissões" else "Permissões: " + r.permissions.joinToString { it.substringAfterLast('.') }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val total = r.apk.groups.sumOf { it.packed }.coerceAtLeast(1)
        r.apk.groups.forEach { g ->
            item(key = "g" + g.label) {
                Column(Modifier.fillMaxWidth().clickable { if (g.label in open) open.remove(g.label) else open.add(g.label) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row { Text((if (g.label in open) "▾ " else "▸ ") + g.label, Modifier.weight(1f)); Text("${bytes(g.packed)}, ${g.packed * 100 / total}%") }
                    LinearProgressIndicator(progress = { g.packed.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                }
            }
            if (g.label in open) items(g.entries.take(200)) { e -> Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 16.dp, top = 3.dp, bottom = 3.dp)) { Text(e.name, Modifier.weight(1f), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(bytes(e.packed), style = MaterialTheme.typography.bodySmall) } }
        }
    }
}
