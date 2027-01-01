package pt.forja.ide

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import pt.forja.core.Editing
import pt.forja.core.Problem
import pt.forja.core.Project
import pt.forja.core.Severity
import pt.forja.core.Templates
import java.text.DateFormat
import java.util.Date

@Composable
fun Root(vm: IdeViewModel) {
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) { vm.message?.let { vm.message = null; launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(it) } } }
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        if (vm.setup) SetupScreen(vm) else if (vm.project == null) ProjectsScreen(vm) else IdeScreen(vm)
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
    }
    vm.crash?.let { t ->
        AlertDialog(
            onDismissRequest = { vm.dismissCrash() }, title = { Text("A Forja fechou inesperadamente") },
            text = { Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) { Text("O teu código foi guardado automaticamente. Detalhes do erro:"); Text(t, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } },
            confirmButton = { TextButton(onClick = { vm.dismissCrash() }) { Text("Continuar") } }
        )
    }
    if (vm.askToken) TokenDialog(vm)
    vm.askOverwrite?.let { r ->
        AlertDialog(
            onDismissRequest = { vm.askOverwrite = null }, title = { Text("O repositório tem outro conteúdo") },
            text = { Text("$r tem alterações que não foram feitas aqui. Continuar substitui os ficheiros pelos deste projeto num commit novo. O conteúdo atual fica no histórico do Git.") },
            confirmButton = { TextButton(onClick = { vm.askOverwrite = null; vm.buildOnline(force = true) }) { Text("Substituir") } }, dismissButton = { TextButton(onClick = { vm.askOverwrite = null }) { Text("Cancelar") } }
        )
    }
}

// ---- lista de projetos ----

@Composable
private fun ProjectsScreen(vm: IdeViewModel) {
    var creating by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var terminal by remember { mutableStateOf(false) }
    if (terminal) { BackHandler { terminal = false }; TerminalScreen(vm) { terminal = false }; return }
    var deleting by remember { mutableStateOf<Project?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) vm.importProject(u) }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Projetos", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            IconButton(onClick = { terminal = true }) { Icon(Icons.Default.Terminal, "Terminal") }
            IconButton(onClick = { settings = true }) { Icon(Icons.Default.Settings, "Definições") }
        }
        Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { creating = true }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Novo projeto") }
            OutlinedButton(onClick = { pick.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }) { Icon(Icons.Default.FileDownload, null); Spacer(Modifier.width(8.dp)); Text("Importar ZIP") }
        }
        if (!vm.toolsReady) TextButton(onClick = { vm.openSetup() }) { Text("Instalar as ferramentas para compilar neste telemóvel") }
        if (vm.projects.isEmpty()) Text("Ainda não tens projetos. Cria um a partir de um modelo ou importa um ZIP do Android Studio.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.fillMaxSize()) {
            items(vm.projects, key = { it.root.path }) { p ->
                ListItem(
                    headlineContent = { Text(p.name) }, supportingContent = { Text("Aberto em " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(p.root.lastModified()))) },
                    trailingContent = { IconButton(onClick = { deleting = p }) { Icon(Icons.Default.Delete, "Apagar ${p.name}") } }, modifier = Modifier.clickable { vm.open(p) }
                )
                HorizontalDivider()
            }
        }
    }
    if (creating) NewProjectDialog({ creating = false }) { n, k, t -> creating = false; vm.createProject(n, k, t) }
    if (settings) SettingsDialog(vm) { settings = false }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null }, title = { Text("Apagar ${p.name}?") }, text = { Text("Os ficheiros são apagados deste telemóvel e não podem ser recuperados aqui. Um repositório no GitHub não é afetado.") },
            confirmButton = { TextButton(onClick = { deleting = null; vm.deleteProject(p) }) { Text("Apagar projeto") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun NewProjectDialog(onClose: () -> Unit, onCreate: (String, String, String) -> Unit) {
    var name by remember { mutableStateOf("Minha app") }
    var pkg by remember { mutableStateOf("com.exemplo.minhaapp") }
    var edited by remember { mutableStateOf(false) }
    var template by remember { mutableStateOf(Templates.ALL[0].id) }
    AlertDialog(
        onDismissRequest = onClose, title = { Text("Novo projeto") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it; if (!edited) pkg = "com.exemplo." + (java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFD).lowercase().filter { c -> c in 'a'..'z' || c in '0'..'9' }.trimStart { c -> c.isDigit() }.ifEmpty { "app" }) }, label = { Text("Nome") }, singleLine = true)
                OutlinedTextField(value = pkg, onValueChange = { pkg = it; edited = true }, label = { Text("Pacote") }, singleLine = true)
                Templates.ALL.forEach { t ->
                    Row(Modifier.fillMaxWidth().clickable { template = t.id }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = template == t.id, onClick = { template = t.id })
                        Column { Text(t.title); Text(t.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(name.trim(), pkg.trim(), template) }, enabled = name.isNotBlank()) { Text("Criar") } }, dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } }
    )
}

@Composable
private fun SettingsDialog(vm: IdeViewModel, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose, title = { Text("Definições") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Tema", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { ThemeMode.entries.forEach { t -> FilterChip(selected = vm.theme == t, onClick = { vm.chooseTheme(t) }, label = { Text(t.label) }) } }
                Text("Letra do editor: ${vm.fontSize}", style = MaterialTheme.typography.titleSmall)
                Slider(value = vm.fontSize.toFloat(), onValueChange = { vm.chooseFont(it.toInt()) }, valueRange = 9f..24f)
                Text("Projetos", style = MaterialTheme.typography.titleSmall)
                val ask = rememberStorageRequest { vm.storageAnswered() }
                Text(if (vm.storage) "Os projetos novos ficam na pasta ForjaProjetos da memória do telemóvel." else "Os projetos ficam dentro da app e são apagados se a desinstalares.")
                if (!vm.fullStorage) {
                    TextButton(onClick = { ask() }) { Text("Dar acesso a todos os ficheiros") }
                }
                Text("GitHub", style = MaterialTheme.typography.titleSmall)
                Text(if (vm.store.login.isEmpty()) "Sem ligação. Só é preciso para compilar no GitHub." else "Ligado como ${vm.store.login}")
                Row { TextButton(onClick = { onClose(); vm.askToken = true }) { Text(if (vm.store.login.isEmpty()) "Ligar" else "Mudar token") }; if (vm.store.login.isNotEmpty()) TextButton(onClick = { vm.disconnect(); onClose() }) { Text("Desligar") } }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Fechar") } }
    )
}

@Composable
private fun TokenDialog(vm: IdeViewModel) {
    var t by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = { vm.askToken = false }, title = { Text("Ligar ao GitHub") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Isto é opcional: o botão de compilar já funciona sem GitHub. Aqui o APK é compilado pelo GitHub Actions, num repositório privado teu. Precisas de um token clássico com as permissões repo e workflow.")
                TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/tokens/new?scopes=repo,workflow&description=Forja"))) }) { Text("Criar token no GitHub") }
                OutlinedTextField(value = t, onValueChange = { t = it }, label = { Text("Token") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Text("Fica cifrado neste telemóvel e só é enviado para o GitHub. Compilar em repositórios privados gasta os minutos de Actions da tua conta.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { vm.connect(t) }, enabled = t.isNotBlank()) { Text("Ligar") } }, dismissButton = { TextButton(onClick = { vm.askToken = false }) { Text("Cancelar") } }
    )
}

// ---- ambiente de trabalho ----

@Composable
private fun IdeScreen(vm: IdeViewModel) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        BackHandler { if (drawer.isOpen) scope.launch { drawer.close() } else if (vm.panel != null) vm.panel = null else if (vm.mode == Mode.DESIGN) vm.mode = Mode.CODE else vm.close() }
        if (wide) Row(Modifier.fillMaxSize()) {
            FileTree(vm, Modifier.width(260.dp).fillMaxHeight()) {}
            VerticalDivider()
            Work(vm, true, Modifier.weight(1f)) {}
        } else ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = drawer.isOpen, drawerContent = { ModalDrawerSheet(windowInsets = WindowInsets(0, 0, 0, 0)) { FileTree(vm, Modifier.fillMaxSize()) { scope.launch { drawer.close() } } } }) {
            Work(vm, false, Modifier.fillMaxSize()) { scope.launch { drawer.open() } }
        }
    }
}

@Composable
private fun Work(vm: IdeViewModel, wide: Boolean, modifier: Modifier, openTree: () -> Unit) {
    var renaming by remember { mutableStateOf<String?>(null) }
    var surrounding by remember { mutableStateOf(false) }
    var line by remember { mutableStateOf(false) }
    LaunchedEffect(vm.current) { vm.refreshStructure() }
    Column(modifier) {
        Bar(vm, wide, openTree, { renaming = vm.word() }, { surrounding = true }, { line = true })
        Tabs(vm)
        Box(Modifier.weight(1f)) {
            val f = vm.current
            val isKt = f?.path?.endsWith(".kt") == true
            val editor: @Composable (Modifier) -> Unit = { m -> if (f == null) Box(m, contentAlignment = Alignment.Center) { Text("Abre um ficheiro na árvore do projeto.") } else key(f) { Editor(vm, f, m) } }
            when {
                vm.mode == Mode.DESIGN -> PreviewPane(vm, Modifier.fillMaxSize())
                vm.mode == Mode.SPLIT && isKt && wide -> Row(Modifier.fillMaxSize()) { editor(Modifier.weight(1.3f).fillMaxHeight()); VerticalDivider(); PreviewPane(vm, Modifier.weight(1f).fillMaxHeight()) }
                vm.mode == Mode.SPLIT && isKt -> Column(Modifier.fillMaxSize()) { PreviewPane(vm, Modifier.weight(1f).fillMaxWidth()); HorizontalDivider(); editor(Modifier.weight(1f).fillMaxWidth()) }
                else -> editor(Modifier.fillMaxSize())
            }
        }
        Panels(vm)
    }
    vm.current?.let { f -> if (surrounding) SurroundDialog(vm, f) { surrounding = false } }
    if (line) NameDialog("Ir para a linha", "", "Ir", { line = false }, "Número") { n -> n.toIntOrNull()?.let { vm.goToLine(it) } }
    vm.quickInfo?.let { t -> AlertDialog(onDismissRequest = { vm.quickInfo = null }, title = { Text("Informação") }, text = { Text(t, Modifier.verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace) }, confirmButton = { TextButton(onClick = { vm.quickInfo = null }) { Text("Fechar") } }) }
    renaming?.let { old -> NameDialog("Mudar o nome de $old em todo o projeto", old, "Mudar nome", { renaming = null }) { vm.rename(old, it) } }
}

@Composable
private fun Bar(vm: IdeViewModel, wide: Boolean, openTree: () -> Unit, onRename: () -> Unit, onSurround: () -> Unit, onLine: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val p = vm.project ?: return
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u: Uri? -> if (u != null) vm.exportProject(p, u) }
    val f = vm.current
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer), verticalAlignment = Alignment.CenterVertically) {
        if (wide) IconButton(onClick = { vm.close() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar aos projetos") } else IconButton(onClick = openTree) { Icon(Icons.Default.Menu, "Ficheiros") }
        SingleChoiceSegmentedButtonRow(Modifier.weight(1f).widthIn(max = 360.dp)) {
            listOf(Mode.CODE to "Código", Mode.SPLIT to "Dividir", Mode.DESIGN to "Design").forEachIndexed { i, (m, l) ->
                SegmentedButton(selected = vm.mode == m, onClick = { vm.mode = m }, shape = SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text(l, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
            }
        }
        IconButton(onClick = { vm.build() }, enabled = vm.phase != BuildPhase.RUNNING) { if (vm.phase == BuildPhase.RUNNING) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Default.PlayArrow, "Compilar e instalar", tint = MaterialTheme.colorScheme.primary) }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Mais ações") }
            DropdownMenu(menu, { menu = false }) {
                @Composable fun It(l: String, on: Boolean = true, go: () -> Unit) = DropdownMenuItem(text = { Text(l) }, onClick = { menu = false; go() }, enabled = on)
                if (f != null) {
                    It("Formatar código") { vm.format(f) }
                    It("Importar o que falta") { vm.fixImports(f) }
                    It("Organizar imports", f.path.endsWith(".kt")) { vm.apply(f) { e -> val t = Editing.optimizeImports(e.text); e.copy(text = t, start = (e.start + t.length - e.text.length).coerceIn(0, t.length), end = (e.start + t.length - e.text.length).coerceIn(0, t.length)) } }
                    It("Problema seguinte", f.problems.isNotEmpty()) { vm.nextProblem(f) }
                    HorizontalDivider()
                    It("Procurar no ficheiro") { vm.finding = true }
                    It("Ir para a linha") { onLine() }
                    It("Ir para a definição") { vm.goToDefinition() }
                    It("Procurar utilizações") { vm.findUsages() }
                    It("Ver tipo e assinatura") { vm.describe() }
                    HorizontalDivider()
                    It("Envolver com…") { onSurround() }
                    It("Extrair para variável", f.value.selection.start != f.value.selection.end) { vm.apply(f, Editing::extractVariable) }
                    It("Alargar a seleção") { vm.apply(f, Editing::expand) }
                    It("Mudar nome", vm.word() != null) { onRename() }
                    HorizontalDivider()
                    It("Comentar linha") { vm.apply(f, Editing::toggleComment) }
                    It("Duplicar linha") { vm.apply(f, Editing::duplicateLine) }
                    It("Apagar linha") { vm.apply(f, Editing::deleteLine) }
                    It("Mover linha para cima") { vm.apply(f) { Editing.moveLine(it, true) } }
                    It("Mover linha para baixo") { vm.apply(f) { Editing.moveLine(it, false) } }
                    HorizontalDivider()
                }
                It("Compilar no GitHub", vm.phase != BuildPhase.RUNNING) { vm.buildOnline() }
                It("Exportar ZIP") { export.launch(p.name + ".zip") }
                It("Fechar projeto") { vm.close() }
            }
        }
    }
}

@Composable
private fun Tabs(vm: IdeViewModel) {
    if (vm.tabs.isEmpty()) return
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).horizontalScroll(rememberScrollState())) {
        vm.tabs.forEach { f ->
            val on = f == vm.current
            Row(Modifier.background(if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLow).clickable { vm.openFile(f.path) }.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(f.name + if (f.dirty) " •" else "", style = MaterialTheme.typography.bodyMedium, color = if (f.problems.any { it.severity == Severity.ERROR }) MaterialTheme.colorScheme.error else if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = { vm.closeTab(f) }) { Icon(Icons.Default.Close, "Fechar ${f.name}", Modifier.size(16.dp)) }
            }
        }
    }
}

private class Entry(val path: String, val name: String, val depth: Int, val dir: Boolean)

@Composable
private fun FileTree(vm: IdeViewModel, modifier: Modifier, onOpen: () -> Unit) {
    val open = remember(vm.project) { mutableStateListOf("app", "app/src", "app/src/main") }
    var target by remember { mutableStateOf<Entry?>(null) }
    var action by remember { mutableStateOf<String?>(null) }
    // abre as pastas até ao ficheiro atual
    LaunchedEffect(vm.current) { var p = vm.current?.path?.substringBeforeLast('/', "") ?: ""; while (p.isNotEmpty()) { if (p !in open) open.add(p); p = p.substringBeforeLast('/', "") } }
    val rows = remember(vm.tree, open.toList()) {
        val out = ArrayList<Entry>()
        fun add(prefix: String, depth: Int) {
            val kids = vm.tree.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
            kids.filter { '/' in it }.map { it.substringBefore('/') }.distinct().sorted().forEach { d -> out.add(Entry(prefix + d, d, depth, true)); if (prefix + d in open) add("$prefix$d/", depth + 1) }
            kids.filter { '/' !in it }.sorted().forEach { out.add(Entry(prefix + it, it, depth, false)) }
        }
        add("", 0); out
    }
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(vm.project?.name ?: "", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = { target = Entry(vm.current?.path?.substringBeforeLast('/', "") ?: "", "", 0, true); action = "file" }) { Icon(Icons.Default.Add, "Novo ficheiro") }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(rows, key = { it.path }) { e ->
                Box {
                    Row(
                        Modifier.fillMaxWidth().background(if (e.path == vm.current?.path) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)
                            .combinedClickable(onLongClick = { target = e; action = null }) { if (!e.dir) { vm.openFile(e.path); onOpen() } else if (e.path in open) open.remove(e.path) else open.add(e.path) }
                            .padding(start = (12 + e.depth * 14).dp, end = 8.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(if (e.dir) (if (e.path in open) "▾ " else "▸ ") else "   ", color = MaterialTheme.colorScheme.outline, fontFamily = FontFamily.Monospace)
                        Text(e.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (e.name.endsWith(".kt")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                    DropdownMenu(target?.path == e.path && action == null, { target = null }) {
                        if (e.dir) { DropdownMenuItem(text = { Text("Novo ficheiro") }, onClick = { action = "file" }); DropdownMenuItem(text = { Text("Nova pasta") }, onClick = { action = "dir" }) }
                        DropdownMenuItem(text = { Text("Mudar nome") }, onClick = { action = "rename" })
                        DropdownMenuItem(text = { Text("Apagar") }, onClick = { action = "delete" })
                    }
                }
            }
        }
        Text("Toque longo para mais ações", Modifier.padding(12.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val t = target
    val done = { target = null; action = null }
    if (t != null) when (action) {
        "file" -> NameDialog("Novo ficheiro em ${t.path.ifEmpty { "/" }.substringAfterLast('/')}", "NovoScreen.kt", "Criar", done) { vm.createFile(t.path, it, false) }
        "dir" -> NameDialog("Nova pasta", "", "Criar", done) { vm.createFile(t.path, it, true) }
        "rename" -> NameDialog("Mudar nome", t.name, "Mudar nome", done) { vm.renameFile(t.path, it) }
        "delete" -> AlertDialog(
            onDismissRequest = done, title = { Text("Apagar ${t.name}?") }, text = { Text(if (t.dir) "A pasta e todos os ficheiros lá dentro são apagados." else "O ficheiro é apagado do projeto.") },
            confirmButton = { TextButton(onClick = { vm.deleteFile(t.path); done() }) { Text("Apagar") } }, dismissButton = { TextButton(onClick = done) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun NameDialog(title: String, initial: String, confirm: String, onClose: () -> Unit, label: String = "Nome", onOk: (String) -> Unit) {
    var s by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onClose, title = { Text(title) }, text = { OutlinedTextField(value = s, onValueChange = { s = it }, singleLine = true, label = { Text(label) }) },
        confirmButton = { TextButton(onClick = { onOk(s.trim()); onClose() }, enabled = s.isNotBlank()) { Text(confirm) } }, dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } }
    )
}

// ---- painéis inferiores ----

@Composable
private fun Panels(vm: IdeViewModel) {
    val problems = vm.tabs.flatMap { it.problems } + vm.otherProblems
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
        vm.panel?.let { p ->
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) { Text(p.label, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleSmall); IconButton(onClick = { vm.panel = null }) { Icon(Icons.Default.ExpandMore, "Fechar painel") } }
            Box(Modifier.fillMaxWidth().height(240.dp)) {
                when (p) {
                    Panel.PROBLEMS -> Column { Text(vm.analyzer.state.label, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant); ProblemList(vm, problems.sortedBy { it.severity }, "Sem problemas.") }
                    Panel.SEARCH -> SearchPanel(vm)
                    Panel.STRUCTURE -> LazyColumn { items(vm.structure) { s -> Column(Modifier.fillMaxWidth().clickable { vm.goTo(s.file, s.pos) }.padding(start = (12 + s.depth * 16).dp, top = 6.dp, bottom = 6.dp, end = 12.dp)) { Text(s.name, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium); Text("${s.kind} ${s.detail}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) } } }
                    Panel.BUILD -> BuildPanel(vm)
                    Panel.TERMINAL -> TerminalView(vm.terminal, vm.fontSize, Modifier.fillMaxSize(), onStop = vm.terminalStop)
                    Panel.LOGCAT -> LogcatPanel()
                    Panel.HISTORY -> HistoryPanel(vm)
                }
            }
        }
        // com o teclado aberto, as linhas de código precisam mais deste espaço
        if (!WindowInsets.isImeVisible) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Panel.entries.forEach { p ->
                TextButton(onClick = { vm.panel = if (vm.panel == p) null else p }) {
                    val n = if (p == Panel.PROBLEMS && problems.isNotEmpty()) " ${problems.size}" else ""
                    Text(p.label + n, style = MaterialTheme.typography.labelMedium, color = if (vm.panel == p) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ProblemList(vm: IdeViewModel, l: List<Problem>, empty: String) {
    if (l.isEmpty()) { Text(empty, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    LazyColumn {
        items(l) { p ->
            Row(Modifier.fillMaxWidth().clickable(enabled = p.file.isNotEmpty()) { vm.openFile(p.file, p.line) }.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.message, style = MaterialTheme.typography.bodyMedium, color = if (p.severity == Severity.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
                    if (p.file.isNotEmpty()) Text("${p.file.substringAfterLast('/')}, linha ${p.line}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val f = vm.tabs.firstOrNull { it.path == p.file }
                val x = if (f == null) null else vm.fixesOf(p).firstOrNull()
                if (f != null && x != null) TextButton(onClick = { vm.applyFix(f, x) }, modifier = Modifier.widthIn(max = 150.dp)) { Text(if (x.title.startsWith("Importar ")) "Importar" else x.title, maxLines = 2) }
            }
        }
    }
}

@Composable
private fun SearchPanel(vm: IdeViewModel) {
    var q by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf(false) }
    var case by remember { mutableStateOf(false) }
    LaunchedEffect(q, regex, case) { if (q.isNotEmpty()) { kotlinx.coroutines.delay(200); vm.search(q, regex, case) } }
    Column {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = q, onValueChange = { q = it }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text("Procurar no projeto") })
            FilterChip(selected = case, onClick = { case = !case }, label = { Text("Aa") }); FilterChip(selected = regex, onClick = { regex = !regex }, label = { Text(".*") })
        }
        LazyColumn { items(vm.hits) { h -> Column(Modifier.fillMaxWidth().clickable { vm.goTo(h.file, h.start) }.padding(horizontal = 12.dp, vertical = 5.dp)) { Text(h.preview, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("${h.file.substringAfterLast('/')}, linha ${h.line}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
    }
}

@Composable
private fun BuildPanel(vm: IdeViewModel) {
    // com o ecrã desligado o Android pode parar o compilador a meio
    val view = LocalView.current
    DisposableEffect(vm.phase) { view.keepScreenOn = vm.phase == BuildPhase.RUNNING; onDispose { view.keepScreenOn = false } }
    val ctx = LocalContext.current
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(vm.buildStatus.ifEmpty { "O botão de compilar gera o APK neste telemóvel, sem Internet, e abre o instalador." }, Modifier.weight(1f), color = if (vm.phase == BuildPhase.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            when (vm.phase) { BuildPhase.RUNNING -> TextButton(onClick = { vm.cancelBuild() }) { Text("Parar") }; BuildPhase.OK -> TextButton(onClick = { vm.install() }) { Text("Instalar") }; else -> TextButton(onClick = { vm.build() }) { Text("Compilar") } }
        }
        val r = vm.result
        if (r != null && r.url.isNotEmpty()) TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url))) }) { Text("Ver no GitHub") }
        if (r == null || r.success) LazyColumn { items(vm.steps) { s -> Text((when { s.conclusion == "success" -> "✓ "; s.conclusion == "failure" -> "✗ "; s.status == "in_progress" -> "… "; else -> "   " }) + s.name, Modifier.padding(vertical = 2.dp), style = MaterialTheme.typography.bodySmall) } }
        else {
            var log by remember(r) { mutableStateOf(r.problems.isEmpty()) }
            TextButton(onClick = { log = !log }) { Text(if (log) "Ver erros" else "Ver registo completo") }
            if (!log) ProblemList(vm, r.problems, "Nenhum erro reconhecido no registo.") else { val l = remember(r) { r.log.lines().takeLast(1500) }; LazyColumn { items(l) { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } }
        }
    }
}

@Composable
private fun LogcatPanel() {
    val lines = remember { mutableStateListOf<String>() }
    var filter by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        flow {
            val p = ProcessBuilder("logcat", "-v", "brief", "-T", "200").redirectErrorStream(true).start()
            try {
                val rd = p.inputStream.bufferedReader()
                val batch = ArrayList<String>()
                // sem bloquear: assim a leitura termina quando o painel é fechado
                while (true) {
                    while (rd.ready() && batch.size < 500) batch.add(rd.readLine() ?: break)
                    if (batch.isNotEmpty()) { emit(batch.toList()); batch.clear() }
                    kotlinx.coroutines.delay(250)
                }
            } finally { p.destroy() }
        }.flowOn(Dispatchers.IO).let { fl -> try { fl.collect { b -> lines.addAll(b); if (lines.size > 3000) lines.removeRange(0, lines.size - 2500) } } catch (e: java.io.IOException) { error = "Não foi possível ler o logcat: ${e.message}" } }
    }
    val shown = lines.filter { filter.isBlank() || it.contains(filter, true) }
    Column {
        OutlinedTextField(value = filter, onValueChange = { filter = it }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), singleLine = true, placeholder = { Text("Filtrar por etiqueta ou texto") })
        error?.let { Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
        LazyColumn(reverseLayout = true, modifier = Modifier.fillMaxSize()) {
            items(shown.asReversed()) { l -> Text(l, Modifier.padding(horizontal = 12.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = when (l.firstOrNull()) { 'E', 'F' -> MaterialTheme.colorScheme.error; 'W' -> MaterialTheme.colorScheme.secondary; else -> MaterialTheme.colorScheme.onSurface }) }
        }
    }
}

@Composable
private fun HistoryPanel(vm: IdeViewModel) {
    val f = vm.current ?: return
    val l = remember(f, f.dirty) { vm.project?.history(f.path) ?: emptyList() }
    if (l.isEmpty()) { Text("As versões anteriores de ${f.name} aparecem aqui à medida que editas.", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    LazyColumn { items(l) { s -> Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) { Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(s.time)), Modifier.weight(1f)); TextButton(onClick = { vm.restore(f, s.file) }) { Text("Repor") } } } }
}
