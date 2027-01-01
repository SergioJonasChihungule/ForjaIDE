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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Splitscreen
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import pt.forja.core.Editing
import pt.forja.core.Fix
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
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = if (vm.project != null) 72.dp else 0.dp))
    }
    vm.crash?.let { t ->
        AlertDialog(
            onDismissRequest = { vm.dismissCrash() }, title = { Text("A Forja fechou inesperadamente") },
            text = { Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) { Text("O teu código foi guardado automaticamente. Detalhes do erro:"); Text(t, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } },
            confirmButton = { TextButton(onClick = { vm.dismissCrash() }) { Text("Continuar") } }
        )
    }
    AppLog.crash?.let { t ->
        if (vm.project != null) AlertDialog(
            onDismissRequest = { AppLog.crash = null }, title = { Text("A tua app parou") },
            text = { Text(t.lines().take(2).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { AppLog.crash = null; vm.panel = Panel.LOGCAT; t.lines().any { it.trim().startsWith("at ") && vm.openFromLog(it) } }) { Text("Ver no código") } }, dismissButton = { Row { TextButton(onClick = { AppLog.crash = null }) { Text("Fechar") }; TextButton(onClick = { AppLog.crash = null; vm.studio.extras.crash = t; vm.studio.show(Tool.CRASH) }) { Text("Explicar") } } }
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
                Row(verticalAlignment = Alignment.CenterVertically) { var on by remember { mutableStateOf(vm.store.openAfter) }; Text("Abrir a app depois de instalar", Modifier.weight(1f)); Switch(on, { on = it; vm.store.openAfter = it }) }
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
        StudioOverlay(vm)
    }
}

@Composable
private fun Work(vm: IdeViewModel, wide: Boolean, modifier: Modifier, openTree: () -> Unit) {
    var renaming by remember { mutableStateOf<String?>(null) }
    var surrounding by remember { mutableStateOf(false) }
    var line by remember { mutableStateOf(false) }
    LaunchedEffect(vm.current) { vm.refreshStructure() }
    val sheet = rememberSheet(vm)
    val ime = WindowInsets.isImeVisible
    // guarda filtros e comandos a meio enquanto a folha está escondida
    val saved = rememberSaveableStateHolder()
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(vm.asked) { if (vm.asked > 0) keyboard?.hide() }
    // com o ecrã desligado o Android pode parar o compilador a meio
    val view = LocalView.current
    DisposableEffect(vm.phase) { view.keepScreenOn = vm.phase == BuildPhase.RUNNING; onDispose { view.keepScreenOn = false } }
    Column(modifier) {
        Bar(vm, wide, openTree, { renaming = vm.word() }, { surrounding = true }, { line = true })
        Tabs(vm)
        val f = vm.current
        val isKt = f?.path?.endsWith(".kt") == true
        // por cima do código flutua; a pré-visualização fica inteira, com a barra por baixo
        val floats = vm.mode != Mode.DESIGN && !(vm.mode == Mode.SPLIT && isKt && wide)
        LaunchedEffect(floats) { if (!floats) vm.cover = 0 }
        Column(Modifier.weight(1f).onSizeChanged { sheet.area = it.height }) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val editor: @Composable (Modifier) -> Unit = { m -> if (f == null) Box(m, contentAlignment = Alignment.Center) { Text("Abre um ficheiro na árvore do projeto.") } else key(f) { Editor(vm, f, m) } }
            when {
                vm.mode == Mode.DESIGN -> PreviewPane(vm, Modifier.fillMaxSize())
                vm.mode == Mode.SPLIT && isKt && wide -> Row(Modifier.fillMaxSize()) { editor(Modifier.weight(1.3f).fillMaxHeight()); VerticalDivider(); PreviewPane(vm, Modifier.weight(1f).fillMaxHeight()) }
                vm.mode == Mode.SPLIT && isKt -> Column(Modifier.fillMaxSize()) { PreviewPane(vm, Modifier.weight(1f).fillMaxWidth()); HorizontalDivider(); editor(Modifier.weight(1f).fillMaxWidth()) }
                else -> editor(Modifier.fillMaxSize())
            }
            if (floats) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { vm.cover = it.height }, horizontalAlignment = Alignment.CenterHorizontally) { Bottom(vm, f, sheet, ime) }
        }
        if (!floats) Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) { Bottom(vm, null, sheet, ime) }
        // a escrever código, o teclado fica com o espaço da folha; ela volta quando ele fechar
        if (!ime || sheet.focused) Panels(vm, sheet, ime, saved)
        }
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
        val each = if (wide) Modifier else Modifier.weight(1f)
        if (wide) IconButton(onClick = { vm.close() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar aos projetos") } else IconButton(onClick = openTree, modifier = each) { Icon(Icons.Default.Menu, "Ficheiros") }
        if (wide) Text(p.name, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val busy = vm.phase == BuildPhase.RUNNING || vm.deploying
        IconButton(onClick = { if (vm.phase == BuildPhase.RUNNING) vm.cancelBuild() else vm.build() }, modifier = each, enabled = !vm.deploying) { if (busy) Icon(Icons.Default.Stop, "Parar a compilação", tint = MaterialTheme.colorScheme.error) else Icon(Icons.Default.PlayArrow, "Compilar e instalar", tint = MaterialTheme.colorScheme.primary) }
        Box(each, contentAlignment = Alignment.Center) {
            var views by remember { mutableStateOf(false) }
            IconButton(onClick = { views = true }) { Icon(when (vm.mode) { Mode.CODE -> Icons.Default.SmartDisplay; Mode.SPLIT -> Icons.Default.Splitscreen; Mode.DESIGN -> Icons.Default.Smartphone }, "Vista") }
            DropdownMenu(views, { views = false }) { listOf(Mode.CODE to "Código", Mode.SPLIT to "Dividir", Mode.DESIGN to "Design").forEach { (m, l) -> DropdownMenuItem(text = { Text(l, color = if (vm.mode == m) MaterialTheme.colorScheme.primary else Color.Unspecified) }, onClick = { views = false; vm.mode = m }) } }
        }
        IconButton(onClick = { vm.finding = !vm.finding; if (vm.mode == Mode.DESIGN) vm.mode = Mode.CODE }, modifier = each, enabled = f != null) { Icon(Icons.Default.Search, "Procurar no ficheiro") }
        IconButton(onClick = { vm.sync() }, modifier = each) { Icon(Icons.Default.Sync, "Sincronizar o projeto") }
        IconButton(onClick = { vm.launchApp() }, modifier = each) { Icon(Icons.AutoMirrored.Filled.OpenInNew, "Abrir a app") }
        Box(each, contentAlignment = Alignment.Center) {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Mais ações") }
            DropdownMenu(menu, { menu = false }) {
                @Composable fun It(l: String, on: Boolean = true, go: () -> Unit) = DropdownMenuItem(text = { Text(l) }, onClick = { menu = false; go() }, enabled = on)
                It("Ferramentas") { vm.studio.show(Tool.HOME) }
                HorizontalDivider()
                if (f != null) {
                    It("Anular", f.canUndo) { vm.step(f, true) }
                    It("Refazer", f.canRedo) { vm.step(f, false) }
                    HorizontalDivider()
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
                    It("Extrair texto para recurso", f.path.endsWith(".kt")) { vm.studio.askExtract() }
                    It("Escolher cor") { vm.studio.show(Tool.COLOR) }
                    It("Pôr ou tirar marcador") { vm.studio.toggleMark() }
                    HorizontalDivider()
                    It("Comentar linha") { vm.apply(f, Editing::toggleComment) }
                    It("Duplicar linha") { vm.apply(f, Editing::duplicateLine) }
                    It("Apagar linha") { vm.apply(f, Editing::deleteLine) }
                    It("Mover linha para cima") { vm.apply(f) { Editing.moveLine(it, true) } }
                    It("Mover linha para baixo") { vm.apply(f) { Editing.moveLine(it, false) } }
                    HorizontalDivider()
                }
                It("Informações da app no telemóvel") { vm.appDetails() }
                It("Desinstalar a app") { vm.uninstallApp() }
                It("Compilar no GitHub", vm.phase != BuildPhase.RUNNING) { vm.buildOnline() }
                It("Exportar ZIP") { export.launch(p.name + ".zip") }
                It("Fechar projeto") { vm.close() }
            }
        }
    }
}

@Composable
private fun Tabs(vm: IdeViewModel) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow), verticalAlignment = Alignment.CenterVertically) {
    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
        vm.tabs.forEach { f ->
            val on = f == vm.current
            Row(Modifier.background(if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLow).clickable { vm.openFile(f.path) }.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(f.name + if (f.dirty) " •" else "", style = MaterialTheme.typography.bodyMedium, color = if (f.problems.any { it.severity == Severity.ERROR }) MaterialTheme.colorScheme.error else if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = { vm.closeTab(f) }) { Icon(Icons.Default.Close, "Fechar ${f.name}", Modifier.size(16.dp)) }
            }
        }
    }
    IconButton(onClick = { vm.studio.show(Tool.SEARCH) }) { Icon(Icons.Default.Search, "Procurar em todo o lado") }
    }
}

private class Entry(val path: String, val name: String, val depth: Int, val dir: Boolean)

@Composable
private fun FileTree(vm: IdeViewModel, modifier: Modifier, onOpen: () -> Unit) {
    val open = remember(vm.project) { mutableStateListOf("app", "app/src", "app/src/main") }
    var target by remember { mutableStateOf<Entry?>(null) }
    var action by remember { mutableStateOf<String?>(null) }
    /** Pasta onde se carregou no "+"; vazio é a raiz do projeto. */
    var creating by remember(vm.project) { mutableStateOf<String?>(null) }
    fun reveal(path: String) { var p = path; while (p.isNotEmpty()) { if (p !in open) open.add(p); p = p.substringBeforeLast('/', "") } }
    // abre as pastas até ao ficheiro atual
    LaunchedEffect(vm.current) { reveal(vm.current?.path?.substringBeforeLast('/', "") ?: "") }
    val rows = remember(vm.tree, vm.folders, open.toList()) {
        val out = ArrayList<Entry>()
        fun add(prefix: String, depth: Int) {
            fun kids(l: List<String>) = l.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.filter { '/' !in it }.sorted()
            kids(vm.folders).forEach { d -> out.add(Entry(prefix + d, d, depth, true)); if (prefix + d in open) add("$prefix$d/", depth + 1) }
            kids(vm.tree).forEach { out.add(Entry(prefix + it, it, depth, false)) }
        }
        add("", 0); out
    }
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(vm.project?.name ?: "", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = { creating = "" }) { Icon(Icons.Default.Add, "Criar no projeto") }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(rows, key = { it.path }) { e ->
                Box {
                    Row(
                        Modifier.fillMaxWidth().background(if (e.path == vm.current?.path) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)
                            .combinedClickable(onLongClick = { target = e; action = null }) { if (!e.dir) { vm.openFile(e.path); onOpen() } else if (e.path in open) open.remove(e.path) else open.add(e.path) }
                            .padding(start = (12 + e.depth * 14).dp, end = if (e.dir) 2.dp else 8.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(if (e.dir) (if (e.path in open) "▾ " else "▸ ") else "   ", color = MaterialTheme.colorScheme.outline, fontFamily = FontFamily.Monospace)
                        Text(e.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (e.name.endsWith(".kt")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        // um IconButton obrigava a linha a ter 48 dp e a árvore ficava aos saltos
                        if (e.dir) Box(Modifier.size(46.dp, 40.dp).clip(CircleShape).clickable { creating = e.path }, contentAlignment = Alignment.Center) { Icon(Icons.Default.Add, "Criar em ${e.name}", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    DropdownMenu(target?.path == e.path && action == null, { target = null }) {
                        if (e.dir) DropdownMenuItem(text = { Text("Criar ficheiro ou pasta") }, onClick = { target = null; creating = e.path })
                        DropdownMenuItem(text = { Text("Mudar nome") }, onClick = { action = "rename" })
                        DropdownMenuItem(text = { Text("Apagar") }, onClick = { action = "delete" })
                    }
                }
            }
        }
        Text("Toque longo para mais ações", Modifier.padding(12.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    creating?.let { NewDialog(vm, it, onFolder = { reveal(it) }, onFile = onOpen) { creating = null } }
    val t = target
    val done = { target = null; action = null }
    if (t != null) when (action) {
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

/** O que fica no fundo do editor: os símbolos com o teclado aberto, a barra de estado sem ele. */
@Composable
private fun Bottom(vm: IdeViewModel, f: OpenFile?, sheet: Sheet, ime: Boolean) {
    val density = LocalDensity.current
    val room by remember(density) { derivedStateOf { sheet.area - sheet.px > with(density) { 220.dp.toPx() } } }
    if (f != null && (if (ime) !sheet.focused else room)) { PairHint(vm, f); LineFixes(vm, f) }
    if (!ime) StatusPill(vm, sheet) else if (f != null && f.focused && !sheet.focused) SymbolBar(vm, f)
}

@Composable
private fun Panels(vm: IdeViewModel, sheet: Sheet, ime: Boolean, saved: SaveableStateHolder) {
    val visible by remember { derivedStateOf { sheet.px > 0f } }
    DisposableEffect(sheet) { onDispose { sheet.focused = false } }
    if (!visible && vm.panel == null) return
    val problems = allProblems(vm)
    Column(Modifier.fillMaxWidth().sheetHeight(sheet, ime).background(MaterialTheme.colorScheme.surfaceContainer).onFocusChanged { sheet.focused = it.hasFocus }) {
        Row(Modifier.fillMaxWidth().dragsSheet(vm, sheet).horizontalScroll(rememberScrollState())) {
            Panel.entries.forEach { p ->
                val on = vm.tab == p
                Column(Modifier.width(IntrinsicSize.Max).clickable { vm.panel = p }) {
                    val n = if (p == Panel.PROBLEMS && problems.isNotEmpty()) " ${problems.size}" else ""
                    Text(p.label + n, Modifier.padding(horizontal = 14.dp, vertical = 13.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(Modifier.fillMaxWidth().height(3.dp).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent))
                }
            }
        }
        HorizontalDivider()
        val p = vm.tab
        saved.SaveableStateProvider(p) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when (p) {
                    Panel.PROBLEMS -> Column { Text(vm.analyzer.state.label, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant); if (fixable(problems)) TextButton(onClick = { vm.fixAll() }) { Text("Corrigir tudo") }; ProblemList(vm, problems.sortedBy { it.severity }, "Sem problemas.") }
                    Panel.SEARCH -> SearchPanel(vm)
                    Panel.STRUCTURE -> LazyColumn { items(vm.structure) { s -> Column(Modifier.fillMaxWidth().clickable { vm.goTo(s.file, s.pos) }.padding(start = (12 + s.depth * 16).dp, top = 6.dp, bottom = 6.dp, end = 12.dp)) { Text(s.name, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium); Text("${s.kind} ${s.detail}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) } } }
                    Panel.BUILD -> BuildPanel(vm)
                    Panel.TERMINAL -> TerminalView(vm.terminal, vm.fontSize, Modifier.fillMaxSize(), onStop = vm.terminalStop)
                    Panel.LOGCAT -> AppLogPanel(vm)
                    Panel.IDE -> { val t = remember(vm.analyzer.state) { vm.ideLog() }; SelectionContainer(Modifier.verticalScroll(rememberScrollState())) { Text(vm.analyzer.state.label + "\n\n" + t, Modifier.padding(12.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } }
                    Panel.HISTORY -> HistoryPanel(vm)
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
            Column(Modifier.fillMaxWidth().clickable(enabled = p.file.isNotEmpty()) { vm.openFile(p.file, p.line) }.padding(vertical = 4.dp)) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    Text(p.message, style = MaterialTheme.typography.bodyMedium, color = if (p.severity == Severity.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
                    if (p.file.isNotEmpty()) Text("${p.file.substringAfterLast('/')}, linha ${p.line}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (p.fixes.isNotEmpty()) FixChips(p.fixes.map { p to it }, vm::fix)
            }
        }
    }
}

private fun fixable(l: List<Problem>) = l.any { p -> p.fixes.any { it.auto } }

/** Uma correção por botão; tocar aplica-a. */
@Composable
fun FixChips(l: List<Pair<Problem, Fix>>, onFix: (Problem, Fix) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        l.forEach { (p, x) -> AssistChip(onClick = { onFix(p, x) }, label = { Text(x.label, maxLines = 1) }, leadingIcon = { Icon(Icons.Default.Lightbulb, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }) }
    }
}

@Composable
private fun SearchPanel(vm: IdeViewModel) {
    var q by rememberSaveable { mutableStateOf("") }
    var regex by rememberSaveable { mutableStateOf(false) }
    var case by rememberSaveable { mutableStateOf(false) }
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
private fun HistoryPanel(vm: IdeViewModel) {
    val f = vm.current ?: return
    val l = remember(f, f.dirty) { vm.project?.history(f.path) ?: emptyList() }
    if (l.isEmpty()) { Text("As versões anteriores de ${f.name} aparecem aqui à medida que editas.", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    var seen by remember(f) { mutableStateOf<java.io.File?>(null) }
    LazyColumn {
        items(l) { s ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(s.time)), Modifier.weight(1f))
                    TextButton(onClick = { seen = if (seen == s.file) null else s.file }) { Text(if (seen == s.file) "Fechar" else "Comparar") }
                    TextButton(onClick = { vm.restore(f, s.file) }) { Text("Repor") }
                }
                if (seen == s.file) { val old = remember(s.file) { try { s.file.readText() } catch (_: java.io.IOException) { "" } }; DiffView(old, f.value.text) }
            }
        }
    }
}
