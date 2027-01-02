package pt.forja.ide

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ManageSearch
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.AppSettingsAlt
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SmartDisplay
import androidx.compose.material3.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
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
            onDismissRequest = { vm.dismissCrash() }, title = { Text(tr(R.string.forja_closed_unexpectedly)) },
            text = { Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) { Text(tr(R.string.your_code_was_saved_automatically_error_deta)); Text(t, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } },
            confirmButton = { TextButton(onClick = { vm.dismissCrash() }) { Text(tr(R.string.continue_label)) } }
        )
    }
    LaunchedEffect(DebugLink.stops) { if (vm.project != null) vm.stopped() }
    AppLog.crash?.let { t ->
        if (vm.project != null) AlertDialog(
            onDismissRequest = { AppLog.crash = null }, title = { Text(tr(R.string.your_app_stopped)) },
            text = { Text(t.lines().take(2).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { AppLog.crash = null; vm.panel = Panel.LOGCAT; t.lines().any { it.trim().startsWith("at ") && vm.openFromLog(it) } }) { Text(tr(R.string.view_in_code)) } }, dismissButton = { Row { TextButton(onClick = { AppLog.crash = null }) { Text(tr(R.string.close)) }; TextButton(onClick = { AppLog.crash = null; vm.studio.extras.crash = t; vm.studio.show(Tool.CRASH) }) { Text(tr(R.string.explain)) } } }
        )
    }
    if (vm.askToken) TokenDialog(vm)
    vm.askOverwrite?.let { r ->
        AlertDialog(
            onDismissRequest = { vm.askOverwrite = null }, title = { Text(tr(R.string.the_repository_has_different_content)) },
            text = { Text(tr(R.string.has_changes_that_were_not_made_here, r)) },
            confirmButton = { TextButton(onClick = { vm.askOverwrite = null; vm.buildOnline(force = true) }) { Text(tr(R.string.replace)) } }, dismissButton = { TextButton(onClick = { vm.askOverwrite = null }) { Text(tr(R.string.cancel)) } }
        )
    }
}

// ---- lista de projetos ----

@Composable
private fun ProjectsScreen(vm: IdeViewModel) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var terminal by remember { mutableStateOf(false) }
    if (terminal) { BackHandler { terminal = false }; TerminalScreen(vm) { terminal = false }; return }
    if (creating) { NewProjectScreen({ creating = false }) { n, k, t -> creating = false; vm.createProject(n, k, t) }; return }
    var deleting by remember { mutableStateOf<Project?>(null) }
    var cloning by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) vm.importProject(u) }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr(R.string.projects), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            IconButton(onClick = { terminal = true }) { Icon(Icons.Default.Terminal, tr(R.string.terminal)) }
            IconButton(onClick = { settings = true }) { Icon(Icons.Default.Settings, tr(R.string.settings)) }
        }
        Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { creating = true }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text(tr(R.string.new_project)) }
            OutlinedButton(onClick = { pick.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }) { Icon(Icons.Default.FileDownload, null); Spacer(Modifier.width(8.dp)); Text(tr(R.string.import_zip)) }
        }
        Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = { cloning = true }, enabled = vm.cloning == null) { Text(tr(R.string.clone_from_github)) }; vm.cloning?.let { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Text(it, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall) } }
        if (!vm.toolsReady) TextButton(onClick = { vm.openSetup() }) { Text(tr(R.string.install_the_tools_to_build_on_this)) }
        if (vm.projects.isEmpty()) Text(tr(R.string.you_have_no_projects_yet_create_one), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.fillMaxSize()) {
            items(vm.projects, key = { it.root.path }) { p ->
                ListItem(
                    headlineContent = { Text(p.name) }, supportingContent = { Text(tr(R.string.opened_on) + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(p.root.lastModified()))) },
                    trailingContent = { IconButton(onClick = { deleting = p }) { Icon(Icons.Default.Delete, tr(R.string.delete_x_2, p.name)) } }, modifier = Modifier.clickable { vm.open(p) }
                )
                HorizontalDivider()
            }
        }
    }
    if (settings) SettingsDialog(vm) { settings = false }
    if (cloning) {
        var u by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { cloning = false }, title = { Text(tr(R.string.clone_repository)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(value = u, onValueChange = { u = it }, singleLine = true, label = { Text(tr(R.string.address_or_owner_name)) }); Text(if (vm.store.login.isEmpty()) tr(R.string.for_private_repositories_connect_github_in_s) else tr(R.string.with_your_github_connection_it_works_with), style = MaterialTheme.typography.bodySmall) } },
            confirmButton = { TextButton(onClick = { cloning = false; vm.clone(u) }, enabled = '/' in u) { Text(tr(R.string.clone)) } }, dismissButton = { TextButton(onClick = { cloning = false }) { Text(tr(R.string.cancel)) } }
        )
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null }, title = { Text(tr(R.string.delete_x, p.name)) }, text = { Text(tr(R.string.the_files_are_deleted_from_this_phone)) },
            confirmButton = { TextButton(onClick = { deleting = null; vm.deleteProject(p) }) { Text(tr(R.string.delete_project)) } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr(R.string.cancel)) } }
        )
    }
}

@Composable
private fun SettingsDialog(vm: IdeViewModel, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text(tr(R.string.settings)) }, text = { SettingsContent(vm, Modifier.verticalScroll(rememberScrollState()), onClose) }, confirmButton = { TextButton(onClick = onClose) { Text(tr(R.string.close)) } })
}

/** As definições da Forja, na janela da lista de projetos e no menu lateral. [leave] fecha a janela antes de abrir outra. */
@Composable
internal fun SettingsContent(vm: IdeViewModel, modifier: Modifier, leave: () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr(R.string.theme), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { ThemeMode.entries.forEach { t -> FilterChip(selected = vm.theme == t, onClick = { vm.chooseTheme(t) }, label = { Text(t.label) }) } }
        Text(tr(R.string.editor_font_size, vm.fontSize), style = MaterialTheme.typography.titleSmall)
        Slider(value = vm.fontSize.toFloat(), onValueChange = { vm.chooseFont(it.toInt()) }, valueRange = 9f..24f)
        Text(tr(R.string.projects), style = MaterialTheme.typography.titleSmall)
        val ask = rememberStorageRequest { vm.storageAnswered() }
        Text(if (vm.storage) tr(R.string.new_projects_go_to_the_forjaprojetos_folder) else tr(R.string.projects_are_kept_inside_the_app_and))
        if (!vm.fullStorage) {
            TextButton(onClick = { ask() }) { Text(tr(R.string.allow_access_to_all_files)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) { var on by remember { mutableStateOf(vm.store.openAfter) }; Text(tr(R.string.open_the_app_after_installing), Modifier.weight(1f)); Switch(on, { on = it; vm.store.openAfter = it }) }
        Text("Gradle", style = MaterialTheme.typography.titleSmall)
        if (!vm.gradleReady) {
            Text(tr(R.string.gradle_about, vm.gradle.downloadSize / 1_000_000))
            TextButton(onClick = { leave(); vm.installGradle() }, enabled = !vm.installing) { Text(tr(R.string.install_gradle)) }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(tr(R.string.build_with_gradle), Modifier.weight(1f)); Switch(vm.useGradle, { vm.chooseGradle(it) }) }
            Text(tr(if (vm.useGradle) R.string.gradle_on else R.string.gradle_off), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { vm.removeGradle() }, enabled = !vm.installing && vm.phase != BuildPhase.RUNNING) { Text(tr(R.string.remove_gradle)) }
        }
        Text("GitHub", style = MaterialTheme.typography.titleSmall)
        // o nome está guardado fora do estado do Compose: lê-se outra vez quando a ligação muda
        val login = remember(vm.askToken, vm.message) { vm.store.login }
        Text(if (login.isEmpty()) tr(R.string.not_connected_only_needed_to_build_on) else tr(R.string.connected_as_x, login))
        Row { TextButton(onClick = { leave(); vm.askToken = true }) { Text(if (login.isEmpty()) tr(R.string.connect) else tr(R.string.change_token)) }; if (login.isNotEmpty()) TextButton(onClick = { vm.disconnect(); leave() }) { Text(tr(R.string.disconnect)) } }
    }
}

@Composable
private fun TokenDialog(vm: IdeViewModel) {
    var t by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = { vm.closeToken() }, title = { Text(tr(R.string.connect_to_github)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr(R.string.this_is_optional_the_build_button_already))
                // substitui o que lá estiver: colar à mão juntava o novo ao antigo
                OutlinedButton(onClick = { clip.getText()?.let { t = it.text.trim(); vm.connectError = null } }, enabled = !vm.connecting) { Text(tr(R.string.paste_token)) }
                TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/tokens/new?scopes=repo,workflow&description=Forja"))) }) { Text(tr(R.string.create_token_on_github)) }
                OutlinedTextField(
                    value = t, onValueChange = { t = it; vm.connectError = null }, label = { Text("Token") }, singleLine = !visible, enabled = !vm.connecting,
                    trailingIcon = { TextButton(onClick = { visible = !visible }) { Text(if (visible) tr(R.string.hide) else tr(R.string.show_2)) } },
                    isError = vm.connectError != null, supportingText = (vm.connectError ?: if (t.isEmpty()) null else tr(R.string.characters_x, t.length)).let { e -> if (e == null) null else { { Text(e) } } },
                    visualTransformation = if (visible) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (t.isNotBlank()) vm.connect(t) })
                )
                if (vm.connecting) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(tr(R.string.it_is_encrypted_on_this_phone_and), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { vm.connect(t) }, enabled = t.isNotBlank() && !vm.connecting) { Text(if (vm.connecting) tr(R.string.connecting_2) else tr(R.string.connect)) } }, dismissButton = { TextButton(onClick = { vm.closeToken() }) { Text(tr(R.string.cancel)) } }
    )
}

// ---- ambiente de trabalho ----

@Composable
private fun IdeScreen(vm: IdeViewModel) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val screen = LocalContext.current as? android.app.Activity
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        // sem nada para recolher, sai da Forja e deixa o projeto aberto: para o fechar há um botão no menu
        BackHandler { if (drawer.isOpen) scope.launch { drawer.close() } else if (vm.panel != null) vm.panel = null else if (vm.mode == Mode.DESIGN) vm.mode = Mode.CODE else screen?.moveTaskToBack(true) }
        if (wide) Row(Modifier.fillMaxSize()) {
            SidePanel(vm, true, Modifier.width(if (vm.side == Side.FILES) 300.dp else 360.dp).fillMaxHeight()) {}
            VerticalDivider()
            Work(vm, true, Modifier.weight(1f)) {}
        } else ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = drawer.isOpen, drawerContent = { ModalDrawerSheet(windowInsets = WindowInsets(0, 0, 0, 0)) { SidePanel(vm, drawer.isOpen, Modifier.fillMaxSize()) { scope.launch { drawer.close() } } } }) {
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
        Box {
            Bar(vm, wide, openTree, { renaming = vm.word() }, { surrounding = true }, { line = true })
            // no espaço livre por baixo dos ícones: aparece e some sem mexer no editor
            BuildWave(vm, Modifier.align(Alignment.BottomCenter))
        }
        Tabs(vm)
        val f = vm.current
        val isKt = f?.path?.endsWith(".kt") == true
        // por cima do código flutua; a pré-visualização fica inteira, com a barra por baixo
        val floats = vm.mode != Mode.DESIGN && !(vm.mode == Mode.SPLIT && isKt && wide)
        LaunchedEffect(floats) { if (!floats) vm.cover = 0 }
        Column(Modifier.weight(1f).onSizeChanged { sheet.area = it.height }) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val editor: @Composable (Modifier) -> Unit = { m -> if (f == null) Box(m, contentAlignment = Alignment.Center) { Text(tr(R.string.open_a_file_in_the_project_tree)) } else key(f) { Editor(vm, f, m) } }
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
    if (line) NameDialog(tr(R.string.go_to_line), "", tr(R.string.go), { line = false }, tr(R.string.number)) { n -> n.toIntOrNull()?.let { vm.goToLine(it) } }
    vm.quickInfo?.let { t -> AlertDialog(onDismissRequest = { vm.quickInfo = null }, title = { Text(tr(R.string.information)) }, text = { Text(t, Modifier.verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace) }, confirmButton = { TextButton(onClick = { vm.quickInfo = null }) { Text(tr(R.string.close)) } }) }
    renaming?.let { old -> NameDialog(tr(R.string.rename_across_the_project, old), old, tr(R.string.rename), { renaming = null }) { vm.rename(old, it) } }
}

@Composable
private fun Bar(vm: IdeViewModel, wide: Boolean, openTree: () -> Unit, onRename: () -> Unit, onSurround: () -> Unit, onLine: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var arguments by remember { mutableStateOf(false) }
    if (arguments) ArgumentsDialog(vm) { arguments = false }
    val p = vm.project ?: return
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u: Uri? -> if (u != null) vm.exportProject(p, u) }
    val f = vm.current
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        val each = if (wide) Modifier else Modifier.weight(1f)
        @Composable fun Act(icon: ImageVector, label: String, on: Boolean = true, tint: Color = colors.onSurface, go: () -> Unit) =
            IconButton(onClick = go, modifier = each, enabled = on) { Icon(icon, label, tint = if (on) tint else colors.onSurface.copy(alpha = 0.38f)) }
        if (wide) Act(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.back_to_projects)) { vm.close() } else Act(Icons.Default.Menu, tr(R.string.files)) { openTree() }
        if (wide) Text(p.name, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val busy = vm.phase == BuildPhase.RUNNING || vm.deploying
        Act(if (busy) Icons.Default.Stop else Icons.Outlined.PlayArrow, if (busy) tr(R.string.stop_the_build) else if (vm.console) tr(R.string.build_and_run) else tr(R.string.build_and_install), !vm.deploying, if (busy) colors.error else LocalCode.current.play) { if (vm.phase == BuildPhase.RUNNING) vm.cancelBuild() else vm.build() }
        // as três vistas, cada uma a um toque; um programa de consola não tem ecrã para mostrar
        if (!vm.console) listOf(Triple(Mode.DESIGN, Icons.Default.Palette, tr(R.string.design)), Triple(Mode.SPLIT, Icons.Outlined.SmartDisplay, tr(R.string.split)), Triple(Mode.CODE, Icons.Outlined.EditNote, tr(R.string.code))).forEach { (m, icon, label) ->
            val on = vm.mode == m
            IconButton(onClick = { vm.mode = m }, modifier = each.semantics { selected = on }) { Icon(icon, label, tint = if (on) colors.primary else colors.onSurface) }
        }
        Act(Icons.Default.Search, tr(R.string.find_in_file), f != null) { vm.finding = !vm.finding; if (vm.mode == Mode.DESIGN) vm.mode = Mode.CODE }
        Act(Icons.Default.Sync, tr(R.string.sync_project)) { vm.sync() }
        Act(Icons.Outlined.AppSettingsAlt, tr(R.string.tools)) { vm.studio.show(Tool.HOME) }
        Box(each, contentAlignment = Alignment.Center) {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, tr(R.string.more_actions)) }
            DropdownMenu(menu, { menu = false }) {
                @Composable fun It(l: String, on: Boolean = true, go: () -> Unit) = DropdownMenuItem(text = { Text(l) }, onClick = { menu = false; go() }, enabled = on)
                if (!vm.console) It(tr(R.string.open_the_app)) { vm.launchApp() }
                if (vm.console) It(tr(R.string.program_arguments)) { arguments = true }
                HorizontalDivider()
                if (f != null) {
                    It(tr(R.string.undo), f.canUndo) { vm.step(f, true) }
                    It(tr(R.string.redo), f.canRedo) { vm.step(f, false) }
                    HorizontalDivider()
                    It(tr(R.string.format_code)) { vm.format(f) }
                    It(tr(R.string.import_what_is_missing)) { vm.fixImports(f) }
                    It(tr(R.string.organize_imports), f.path.endsWith(".kt")) { vm.apply(f) { e -> val t = Editing.optimizeImports(e.text); e.copy(text = t, start = (e.start + t.length - e.text.length).coerceIn(0, t.length), end = (e.start + t.length - e.text.length).coerceIn(0, t.length)) } }
                    It(tr(R.string.next_problem), f.problems.isNotEmpty()) { vm.nextProblem(f) }
                    HorizontalDivider()
                    It(tr(R.string.find_in_file)) { vm.finding = true }
                    It(tr(R.string.go_to_line)) { onLine() }
                    It(tr(R.string.go_to_definition)) { vm.goToDefinition() }
                    It(tr(R.string.find_usages)) { vm.findUsages() }
                    It(if (f.xml) tr(R.string.explain_this_attribute) else tr(R.string.see_documentation)) { vm.describe() }
                    HorizontalDivider()
                    It(tr(R.string.surround_with_2)) { onSurround() }
                    It(tr(R.string.extract_to_variable), f.value.selection.start != f.value.selection.end) { vm.apply(f, Editing::extractVariable) }
                    It(tr(R.string.expand_selection)) { vm.apply(f, Editing::expand) }
                    It(tr(R.string.rename), vm.word() != null) { onRename() }
                    HorizontalDivider()
                    It(tr(R.string.extract_text_to_resource), f.path.endsWith(".kt")) { vm.studio.askExtract() }
                    It(tr(R.string.pick_color)) { vm.studio.show(Tool.COLOR) }
                    It(tr(R.string.add_or_remove_bookmark)) { vm.studio.toggleMark() }
                    HorizontalDivider()
                    It(tr(R.string.comment_line)) { vm.comment(f) }
                    It(tr(R.string.duplicate_line)) { vm.apply(f, Editing::duplicateLine) }
                    It(tr(R.string.delete_line)) { vm.apply(f, Editing::deleteLine) }
                    It(tr(R.string.move_line_up)) { vm.apply(f) { Editing.moveLine(it, true) } }
                    It(tr(R.string.move_line_down)) { vm.apply(f) { Editing.moveLine(it, false) } }
                    HorizontalDivider()
                }
                if (!vm.console) It(tr(R.string.app_info_on_the_phone)) { vm.appDetails() }
                if (!vm.console) It(tr(R.string.uninstall_the_app)) { vm.uninstallApp() }
                if (!vm.console) It(tr(R.string.build_on_github), vm.phase != BuildPhase.RUNNING) { vm.buildOnline() }
                It(tr(R.string.export_zip)) { export.launch(p.name + ".zip") }
                It(tr(R.string.close_project)) { vm.close() }
            }
        }
    }
}

/** Os ficheiros abertos. Tocar escolhe; tocar no que já está escolhido, ou segurar, mostra como fechar. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tabs(vm: IdeViewModel) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            vm.tabs.forEach { f ->
                key(f) {
                    val on = f == vm.current
                    var menu by remember { mutableStateOf(false) }
                    val show = remember { BringIntoViewRequester() }
                    LaunchedEffect(on) { if (on) show.bringIntoView() }
                    val color = if (f.problems.any { it.severity == Severity.ERROR }) cs.error else if (on) cs.primary else cs.onSurfaceVariant
                    Box(Modifier.bringIntoViewRequester(show)) {
                        Column(Modifier.width(IntrinsicSize.Max).combinedClickable(onClickLabel = if (on) tr(R.string.tab_options) else tr(R.string.open), onLongClick = { menu = true }) { if (on) menu = true else vm.openFile(f.path) }.semantics { selected = on }) {
                            Row(Modifier.height(45.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(fileLook(f.name, f.path).first, null, Modifier.size(20.dp), tint = color)
                                Text(f.name + if (f.dirty) " •" else "", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, color = color)
                            }
                            Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(3.dp).background(if (on) color else Color.Transparent, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                        }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text(tr(R.string.close)) }, onClick = { menu = false; vm.closeTab(f) })
                            DropdownMenuItem(text = { Text(tr(R.string.close_others)) }, onClick = { menu = false; vm.closeOthers(f) }, enabled = vm.tabs.size > 1)
                            DropdownMenuItem(text = { Text(tr(R.string.close_all)) }, onClick = { menu = false; vm.closeTabs() })
                        }
                    }
                }
            }
        }
        IconButton(onClick = { vm.studio.show(Tool.SEARCH) }) { Icon(Icons.AutoMirrored.Filled.ManageSearch, tr(R.string.search_everywhere), tint = cs.onSurfaceVariant) }
    }
}

@Composable
internal fun NameDialog(title: String, initial: String, confirm: String, onClose: () -> Unit, label: String = tr(R.string.name), onOk: (String) -> Unit) {
    var s by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onClose, title = { Text(title) }, text = { OutlinedTextField(value = s, onValueChange = { s = it }, singleLine = true, label = { Text(label) }) },
        confirmButton = { TextButton(onClick = { onOk(s.trim()); onClose() }, enabled = s.isNotBlank()) { Text(confirm) } }, dismissButton = { TextButton(onClick = onClose) { Text(tr(R.string.cancel)) } }
    )
}

/** O que chega ao `args` do programa de consola, separado à medida que se escreve. */
@Composable
private fun ArgumentsDialog(vm: IdeViewModel, onClose: () -> Unit) {
    var s by rememberSaveable { mutableStateOf(vm.arguments) }
    val list = remember(s) { try { Result.success(pt.forja.core.Console.split(s)) } catch (e: IllegalArgumentException) { Result.failure(e) } }
    val error = list.exceptionOrNull()?.message
    val code = vm.mainFile()?.let { vm.allTexts[it] }
    AlertDialog(
        onDismissRequest = onClose, title = { Text(tr(R.string.program_arguments)) },
        // como em NewDialog: senão o teclado tapava os botões em ecrãs pequenos
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false), modifier = Modifier.safeDrawingPadding().padding(horizontal = 24.dp, vertical = 8.dp),
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = s, onValueChange = { s = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr(R.string.separated_by_spaces)) }, isError = error != null, supportingText = { Text(error ?: tr(R.string.use_quotes_if_an_argument_has_spaces)) },
                    keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None, autoCorrectEnabled = false)
                )
                list.getOrNull()?.forEachIndexed { i, x -> Text("args[$i] = \"$x\"", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium) }
                if (code != null && !pt.forja.core.Console.takesArgs(code)) {
                    Text(tr(R.string.this_main_does_not_take_arguments), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { vm.addArgs() }) { Text(tr(R.string.add_args_to_main)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.arguments = s; onClose(); vm.build() }, enabled = error == null && vm.phase != BuildPhase.RUNNING) { Text(tr(R.string.run)) } },
        dismissButton = { Row { TextButton(onClick = onClose) { Text(tr(R.string.cancel)) }; TextButton(onClick = { vm.arguments = s; onClose() }, enabled = error == null) { Text(tr(R.string.save)) } } }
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
                    Panel.PROBLEMS -> Column { Text(vm.analyzer.state.label, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant); if (fixable(problems)) TextButton(onClick = { vm.fixAll() }) { Text(tr(R.string.fix_all)) }; ProblemList(vm, problems.sortedBy { it.severity }, tr(R.string.no_problems)) }
                    Panel.SEARCH -> SearchPanel(vm)
                    Panel.STRUCTURE -> LazyColumn { items(vm.structure) { s -> Column(Modifier.fillMaxWidth().clickable { vm.goTo(s.file, s.pos) }.padding(start = (12 + s.depth * 16).dp, top = 6.dp, bottom = 6.dp, end = 12.dp)) { Text(s.name, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium); Text("${s.kind} ${s.detail}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) } } }
                    Panel.BUILD -> BuildPanel(vm)
                    Panel.TERMINAL -> TerminalView(vm.terminal, vm.fontSize, Modifier.fillMaxSize(), onStop = vm.terminalStop)
                    Panel.LOGCAT -> AppLogPanel(vm)
                    Panel.DEBUG -> DebugPanel(vm)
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
                    Text(p.message, style = MaterialTheme.typography.bodyMedium, color = LocalCode.current[p.severity])
                    if (p.file.isNotEmpty()) Text(tr(R.string.line_x_2, p.file.substringAfterLast('/'), p.line), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            OutlinedTextField(value = q, onValueChange = { q = it }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text(tr(R.string.search_in_project)) })
            FilterChip(selected = case, onClick = { case = !case }, label = { Text("Aa") }); FilterChip(selected = regex, onClick = { regex = !regex }, label = { Text(".*") })
        }
        LazyColumn { items(vm.hits) { h -> Column(Modifier.fillMaxWidth().clickable { vm.goTo(h.file, h.start) }.padding(horizontal = 12.dp, vertical = 5.dp)) { Text(h.preview, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(tr(R.string.line_x_2, h.file.substringAfterLast('/'), h.line), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
    }
}

@Composable
private fun HistoryPanel(vm: IdeViewModel) {
    val f = vm.current ?: return
    val l = remember(f, f.dirty) { vm.project?.history(f.path) ?: emptyList() }
    if (l.isEmpty()) { Text(tr(R.string.earlier_versions_of_appear_here_as_you, f.name), Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    var seen by remember(f) { mutableStateOf<java.io.File?>(null) }
    LazyColumn {
        items(l) { s ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(s.time)), Modifier.weight(1f))
                    TextButton(onClick = { seen = if (seen == s.file) null else s.file }) { Text(if (seen == s.file) tr(R.string.close) else tr(R.string.compare)) }
                    TextButton(onClick = { vm.restore(f, s.file) }) { Text(tr(R.string.restore)) }
                }
                if (seen == s.file) { val old = remember(s.file) { try { s.file.readText() } catch (_: java.io.IOException) { "" } }; DiffView(old, f.value.text) }
            }
        }
    }
}
