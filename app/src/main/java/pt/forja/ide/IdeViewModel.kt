package pt.forja.ide

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntSize
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.forja.core.BuildResult
import pt.forja.core.BuildStep
import pt.forja.core.Completion
import pt.forja.core.Edit
import pt.forja.core.Editing
import pt.forja.core.Fix
import pt.forja.core.Fixer
import pt.forja.core.GitHub
import pt.forja.core.Hit
import pt.forja.core.Json
import pt.forja.core.Kind
import pt.forja.core.Problem
import pt.forja.core.Project
import pt.forja.core.ProjectIndex
import pt.forja.core.RemoteChanged
import pt.forja.core.Severity
import pt.forja.core.Symbol
import pt.forja.core.Templates
import java.io.File

class OpenFile(val path: String, text: String) {
    var value by mutableStateOf(TextFieldValue(text))
    var dirty by mutableStateOf(false)
    var problems by mutableStateOf<List<Problem>>(emptyList())
    var completions by mutableStateOf<List<Completion>>(emptyList())
    /** Linha para onde o editor deve deslocar-se; volta a 0 depois de o fazer. */
    var jump by mutableIntStateOf(0)
    /** Ficam aqui para não se perderem ao mudar de separador. */
    val vertical = ScrollState(0)
    val horizontal = ScrollState(0)
    var window by mutableStateOf(IntSize.Zero)
    /** Texto tal como foi desenhado. As posições das linhas vêm sempre daqui: com a letra do sistema aumentada, `sp` não é proporcional. */
    var layout by mutableStateOf<TextLayoutResult?>(null)
    var focused = false
    private val undo = ArrayDeque<Edit>()
    private val redo = ArrayDeque<Edit>()
    private var lastPush = 0L
    var canUndo by mutableStateOf(false)
    var canRedo by mutableStateOf(false)
    val edit get() = Edit(value.text, value.selection.start, value.selection.end)
    val name get() = path.substringAfterLast('/')

    fun push(before: Edit, force: Boolean) {
        val now = System.currentTimeMillis()
        if (force || now - lastPush > 700 || undo.isEmpty()) { undo.addLast(before); if (undo.size > 200) undo.removeFirst() }
        lastPush = now
        redo.clear(); flags()
    }
    fun step(back: Boolean): Edit? {
        val from = if (back) undo else redo
        val e = from.removeLastOrNull() ?: return null
        (if (back) redo else undo).addLast(edit)
        lastPush = 0; flags()
        return e
    }
    private fun flags() { canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty() }
}

enum class Mode { CODE, SPLIT, DESIGN }
enum class Panel(val label: String) { PROBLEMS("Problemas"), SEARCH("Pesquisa"), STRUCTURE("Estrutura"), BUILD("Compilação"), TERMINAL("Terminal"), LOGCAT("Logcat"), HISTORY("Histórico") }
enum class BuildPhase { IDLE, RUNNING, OK, FAILED }

class IdeViewModel(private val app: Application) : AndroidViewModel(app) {
    val store = Store(app)
    private val inner = File(app.filesDir, "projetos").apply { mkdirs() }
    private val shared = File(Environment.getExternalStorageDirectory(), "ForjaProjetos")
    var storage by mutableStateOf(Storage.usable(app)); private set
    var fullStorage by mutableStateOf(Storage.full(app)); private set
    /** Os projetos novos ficam na memória partilhada quando há permissão; os antigos continuam onde estavam. */
    private val dir get() = if (storage && (shared.isDirectory || shared.mkdirs())) shared else inner
    var theme by mutableStateOf(store.theme); private set
    var fontSize by mutableIntStateOf(store.fontSize); private set

    var projects by mutableStateOf<List<Project>>(emptyList()); private set
    var project by mutableStateOf<Project?>(null); private set
    var tree by mutableStateOf<List<String>>(emptyList()); private set
    val tabs = mutableStateListOf<OpenFile>()
    var current by mutableStateOf<OpenFile?>(null)
    var mode by mutableStateOf(Mode.CODE)
    var panel by mutableStateOf<Panel?>(null)
    var message by mutableStateOf<String?>(null)
    var crash by mutableStateOf<String?>(null); private set

    val index = ProjectIndex()
    private val fixer = Fixer(index)
    val preview = PreviewEngine(viewModelScope) { message = it }
    private var texts: Map<String, String> by mutableStateOf(emptyMap())
    /** Texto atual de todos os ficheiros, incluindo o que ainda não foi guardado. */
    val allTexts get() = texts
    val studio = Studio(this, app, viewModelScope)
    private var analysis: Job? = null
    private var saving: Job? = null

    var hits by mutableStateOf<List<Hit>>(emptyList()); private set
    var structure by mutableStateOf<List<Symbol>>(emptyList()); private set

    // ---- ferramentas e terminal ----

    val tools = Tools(app)
    var toolsReady by mutableStateOf(tools.installed() != null); private set
    var installing by mutableStateOf(false); private set
    var setup by mutableStateOf(!toolsReady && !store.setupSeen); private set
    val terminal = Terminal(viewModelScope, File(app.filesDir, "projetos"), tools.bin, File(app.cacheDir, "tmp"), ::forjaCommand)
    val terminalStop: () -> Unit = { if (installing) stopInstall() else if (phase == BuildPhase.RUNNING) cancelBuild() else terminal.interrupt() }

    var setupPage by mutableIntStateOf(0)
    fun storageAnswered() { storage = Storage.usable(app); fullStorage = Storage.full(app); refreshProjects() }
    fun leaveSetup() { store.setupSeen = true; setup = false }
    fun openSetup() { setupPage = 2; setup = true }
    fun stopInstall() { tools.cancelled = true }
    fun installTools() {
        if (installing) return
        installing = true; terminal.busy = true
        if (setup) setupPage = 3
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { tools.install(terminal::print) }
                toolsReady = true
            } catch (e: CancellationException) { throw e } catch (e: Exception) { terminal.print("\u001B[31m${e.message ?: e}\u001B[0m\n") }
            installing = false; terminal.busy = false
        }
    }
    private fun forjaCommand(c: String) {
        when (c) {
            "instalar" -> installTools()
            "compilar" -> if (project == null) terminal.print("Abre primeiro um projeto.\n") else if (!toolsReady) terminal.print("Faltam as ferramentas. Escreve: forja instalar\n") else { build(true); panel = Panel.TERMINAL }
            else -> terminal.print("forja instalar   descarrega o compilador\nforja compilar   gera e instala o APK do projeto aberto\nclear            limpa o ecrã\n\nTambém há java, kotlinc, aapt2, d8 e os comandos do Android (ls, cp, grep, unzip...).\n")
        }
    }

    init {
        if (toolsReady) viewModelScope.launch(Dispatchers.IO) { try { tools.refresh() } catch (_: java.io.IOException) { } }
        refreshProjects()
        val f = ForjaApp.crashFile(app)
        if (f.exists()) { crash = f.readText(); f.delete() }
    }

    fun dismissCrash() { crash = null }
    fun chooseTheme(t: ThemeMode) { theme = t; store.theme = t }
    fun chooseFont(s: Int) { fontSize = s.coerceIn(9, 24); store.fontSize = fontSize }

    private fun io(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message ?: e.javaClass.simpleName }
    }

    // ---- projetos ----

    private fun refreshProjects() { projects = listOf(dir, inner).distinct().flatMap { it.listFiles().orEmpty().toList() }.filter { it.isDirectory && !it.name.endsWith("~") }.sortedByDescending { it.lastModified() }.map { Project(it) } }

    fun createProject(name: String, pkg: String, template: String) = io {
        val p = withContext(Dispatchers.IO) { Templates.create(dir, name, pkg, template) }
        refreshProjects(); open(p)
    }
    fun importProject(uri: Uri) = io {
        val p = withContext(Dispatchers.IO) {
            val name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.removeSuffix(".zip") ?: "Importado"
            app.contentResolver.openInputStream(uri)?.use { Project.importZip(it, dir, name) } ?: error("Não foi possível abrir o ficheiro")
        }
        refreshProjects(); open(p)
    }
    fun exportProject(p: Project, uri: Uri) = io {
        if (p.root == project?.root) saveNow()
        withContext(Dispatchers.IO) { app.contentResolver.openOutputStream(uri, "wt")?.use { p.exportZip(it) } ?: error("Não foi possível escrever o ficheiro") }
        message = "Projeto exportado"
    }
    fun deleteProject(p: Project) = io { withContext(Dispatchers.IO) { p.root.deleteRecursively() }; refreshProjects() }

    fun open(p: Project) {
        project = p; tabs.clear(); current = null; mode = Mode.CODE; panel = null; hits = emptyList()
        phase = BuildPhase.IDLE; finish(null); steps = emptyList(); buildStatus = ""
        terminal.open(p.root)
        studio.opened()
        p.root.setLastModified(System.currentTimeMillis())
        io {
            loadTexts()
            val main = tree.firstOrNull { it.endsWith("MainActivity.kt") } ?: tree.firstOrNull { it.endsWith(".kt") }
            if (main != null) openFile(main)
            analyze(0)
            link()?.pending?.let { sha -> panel = Panel.BUILD; watch(sha) }
        }
    }
    fun close() {
        saveAll(); offline?.cancel(); offline = null; buildJob?.cancel(); github?.cancelled = true
        project = null; tabs.clear(); current = null; preview.clear(); refreshProjects()
    }

    private suspend fun loadTexts() {
        val p = project ?: return
        val (t, all) = withContext(Dispatchers.IO) { p.texts() to p.all().map { p.rel(it) } }
        texts = t; tree = all
    }

    // ---- ficheiros ----

    fun openFile(path: String, line: Int = 0) {
        val p = project ?: return
        val f = tabs.firstOrNull { it.path == path } ?: run {
            if (!Project.isText(path.substringAfterLast('/'))) { message = "Não é possível editar este tipo de ficheiro"; return }
            val t = try { p.read(path).replace("\r\n", "\n") } catch (e: Exception) { message = "Não foi possível abrir $path"; return }
            OpenFile(path, t).also { tabs.add(it) }
        }
        current = f; studio.visited(path)
        if (line > 0) goTo(f, Editing.offsetOfLine(f.value.text, line))
        analyze(0)
    }
    fun goTo(path: String, offset: Int) { openFile(path); tabs.firstOrNull { it.path == path }?.let { goTo(it, offset) } }
    private fun goTo(f: OpenFile, offset: Int) {
        val o = offset.coerceIn(0, f.value.text.length)
        f.value = f.value.copy(selection = TextRange(o)); f.completions = emptyList()
        f.jump = Editing.lineOf(f.value.text, o)
        if (mode == Mode.DESIGN) mode = Mode.CODE
    }
    fun closeTab(f: OpenFile) {
        save(f)
        val i = tabs.indexOf(f); tabs.remove(f)
        if (current == f) current = tabs.getOrNull(minOf(i, tabs.size - 1))
    }
    fun createFile(folder: String, name: String, isDir: Boolean) = io {
        val path = if (folder.isEmpty()) name else "$folder/$name"
        withContext(Dispatchers.IO) { project!!.create(path, isDir) }
        loadTexts(); if (!isDir) openFile(path) else message = "Pasta criada. Fica visível quando tiver ficheiros."
    }
    fun renameFile(path: String, name: String) = io {
        saveNow()
        withContext(Dispatchers.IO) { project!!.rename(path, name) }
        tabs.filter { it.path == path || it.path.startsWith("$path/") }.forEach { closeQuiet(it) }
        loadTexts(); analyze(0)
    }
    fun deleteFile(path: String) = io {
        withContext(Dispatchers.IO) { project!!.delete(path) }
        tabs.filter { it.path == path || it.path.startsWith("$path/") }.forEach { closeQuiet(it) }
        loadTexts(); analyze(0)
    }
    private fun closeQuiet(f: OpenFile) { tabs.remove(f); if (current == f) current = tabs.lastOrNull() }

    // ---- edição ----

    fun onEdit(f: OpenFile, v: TextFieldValue) {
        val old = f.edit
        if (v.text == old.text) { if (v.selection != f.value.selection) f.completions = emptyList(); f.value = v; return }
        val new = Edit(v.text, v.selection.start, v.selection.end)
        val e = Editing.onType(old, new)
        f.push(old, force = e.text.getOrNull(e.start - 1)?.isWhitespace() == true)
        f.value = if (e == new) v else TextFieldValue(e.text, TextRange(e.start, e.end))
        changed(f, complete = v.text.length > old.text.length)
    }
    fun apply(f: OpenFile, op: (Edit) -> Edit) = replace(f, op(f.edit))
    private fun replace(f: OpenFile, e: Edit) {
        if (e.text != f.value.text) f.push(f.edit, true)
        f.value = TextFieldValue(e.text, TextRange(e.start.coerceIn(0, e.text.length), e.end.coerceIn(0, e.text.length)))
        changed(f, false)
    }
    fun insert(f: OpenFile, s: String) {
        val v = f.value
        val a = v.selection.min
        onEdit(f, TextFieldValue(v.text.replaceRange(a, v.selection.max, s), TextRange(a + s.length)))
    }
    fun step(f: OpenFile, back: Boolean) {
        val e = f.step(back) ?: return
        f.value = TextFieldValue(e.text, TextRange(e.start, e.end)); changed(f, false)
    }
    fun accept(f: OpenFile, c: Completion) = replace(f, index.apply(f.value.text, f.value.selection.start, c))
    fun format(f: OpenFile) {
        if (!f.path.endsWith(".kt") && !f.path.endsWith(".kts")) { message = "Só é possível formatar Kotlin"; return }
        apply(f) { val t = Editing.format(it.text); Edit(t, Editing.offsetOfLine(t, Editing.lineOf(it.text, it.start))) }
    }
    fun fixImports(f: OpenFile) {
        val fixes = f.problems.mapNotNull { it.importFix }.distinct()
        if (fixes.isEmpty()) { message = "Não há imports em falta"; return }
        apply(f) { e -> val t = fixes.fold(e.text) { s, i -> Editing.addImport(s, i) }; Edit(t, e.start + t.length - e.text.length) }
    }

    // ---- correções ----

    /** Correções para a linha do cursor: primeiro as do editor, depois as da última compilação. */
    fun fixesAt(f: OpenFile, line: Int): List<Pair<Problem, Fix>> = (f.problems + buildProblems.filter { it.file == f.path }).filter { it.line == line }.flatMap { p -> p.fixes.map { p to it } }.distinctBy { it.second.label }

    fun fix(p: Problem, x: Fix) {
        if (tabs.none { it.path == p.file }) openFile(p.file)
        val f = tabs.firstOrNull { it.path == p.file } ?: return
        val e = f.edit
        // se o texto mudou desde a última análise, a correção é calculada de novo em vez de acertar no sítio errado
        val now = if (x.on == e.text) x else (if (p.kind == Kind.BUILD) buildProblems else index.problems(p.file, e.text)).filter { it.file == p.file && it.kind == p.kind && it.message == p.message }.flatMap { fixer.fixes(it, e.text) }.firstOrNull { it.label == x.label }
        if (now == null) { message = "O código mudou e esta correção já não se aplica"; return }
        if (p.kind == Kind.BUILD) buildProblems = buildProblems.filterNot { it.file == p.file && it.message == p.message && (it.line == p.line || now.changes.isEmpty()) }
        replace(f, now.apply(e))
    }

    /** Aplica as correções seguras de todos os ficheiros abertos. */
    fun fixAll() = io {
        val n = tabs.sumOf { f -> f.problems.count { p -> p.fixes.any { it.auto } } }
        for (f in tabs.toList()) {
            val e = f.edit
            val r = withContext(Dispatchers.Default) { fixer.fixAll(f.path, e) }
            if (f.value.text == e.text && r.text != e.text) replace(f, r)
        }
        message = (if (n == 1) "1 problema corrigido" else "$n problemas corrigidos") + ". Podes anular."
    }

    /** O mesmo para os erros da compilação, abrindo os ficheiros que for preciso. */
    fun fixAllBuild() = io {
        val before = buildProblems.size
        for ((path, l) in buildProblems.filter { p -> p.fixes.any { it.auto } }.groupBy { it.file }) {
            if (tabs.none { it.path == path }) openFile(path)
            val f = tabs.firstOrNull { it.path == path } ?: continue
            if (l.any { p -> p.fixes.any { it.on != f.value.text } }) continue
            val all = buildProblems.filter { it.file == path }
            val (e, left) = fixer.fixAll(all, f.edit)
            replace(f, e)
            buildProblems = buildProblems.filter { it.file != path } + left
        }
        val n = before - buildProblems.size
        message = (if (n == 1) "1 erro corrigido" else "$n erros corrigidos") + ". Compila de novo para confirmar."
    }

    private fun changed(f: OpenFile, complete: Boolean) {
        f.dirty = true
        texts[f.path]?.let { old -> if (buildProblems.any { it.file == f.path }) buildProblems = buildProblems.filter { it.file != f.path } + Fixer.rebase(buildProblems.filter { it.file == f.path }, old, f.value.text) }
        texts = texts + (f.path to f.value.text)
        if (!complete) f.completions = emptyList() else {
            val v = f.value
            viewModelScope.launch {
                val c = withContext(Dispatchers.Default) { index.complete(f.path, v.text, v.selection.start) }
                if (f.value.text == v.text && f.value.selection == v.selection) f.completions = c
            }
        }
        analyze(350)
        saving?.cancel()
        saving = viewModelScope.launch { delay(1200); saveNow() }
    }

    private fun analyze(wait: Long) {
        analysis?.cancel()
        analysis = viewModelScope.launch {
            delay(wait)
            val t = texts
            val open = tabs.toList()
            val p = project ?: return@launch
            val found = withContext(Dispatchers.Default) { index.update(t); open.map { f -> t[f.path]?.let { fixer.fill(index.problems(f.path, it), it) } ?: emptyList() } }
            open.forEachIndexed { i, f -> if (t[f.path] == f.value.text) f.problems = found[i] }
            val built = buildProblems
            if (built.isNotEmpty()) {
                val l = withContext(Dispatchers.Default) { built.map { p -> p.with(t[p.file]?.let { fixer.fixes(p, it) } ?: emptyList()) } }
                if (buildProblems === built) buildProblems = l
            }
            structure = current?.let { index.outline(it.path) } ?: emptyList()
            val (s, c) = withContext(Dispatchers.IO) { p.strings() to p.colors() }
            preview.load(index.files(), s, c, current?.path)
        }
    }
    fun refreshStructure() { structure = current?.let { index.outline(it.path) } ?: emptyList() }

    fun saveAll() { val p = project ?: return; tabs.filter { it.dirty }.forEach { write(p, it) } }
    private fun save(f: OpenFile) { project?.let { if (f.dirty) write(it, f) } }
    private fun write(p: Project, f: OpenFile) {
        try { p.write(f.path, f.value.text); f.dirty = false } catch (e: Exception) { message = "Não foi possível guardar ${f.name}: ${e.message}" }
    }
    private suspend fun saveNow() {
        val p = project ?: return
        for (f in tabs.filter { it.dirty }) {
            val t = f.value.text
            withContext(Dispatchers.IO) { p.write(f.path, t) }
            if (f.value.text == t) f.dirty = false
        }
    }
    fun restore(f: OpenFile, s: File) = io { val t = withContext(Dispatchers.IO) { s.readText() }; replace(f, Edit(t, 0)); message = "Versão reposta. Podes anular." }

    // ---- navegação e refactoring ----

    fun search(q: String, regex: Boolean, case: Boolean) = io { val t = texts; hits = withContext(Dispatchers.Default) { index.search(t, q, regex, case) } }
    fun word(): String? = current?.let { f -> index.wordAt(f.value.text, f.value.selection.start)?.let { (a, b) -> f.value.text.substring(a, b) } }
    /** Altera ficheiros de uma só vez. Nos abertos dá para anular; nos outros, a versão anterior fica no histórico. */
    suspend fun rewrite(files: Map<String, String>) {
        val p = project ?: return
        saveNow()
        var new = false
        for ((path, t) in files) {
            if (texts[path] == t) continue
            val f = tabs.firstOrNull { it.path == path }
            if (path !in texts) new = true
            if (f != null) replace(f, Edit(t, minOf(f.value.selection.start, t.length))) else { withContext(Dispatchers.IO) { p.write(path, t) }; texts = texts + (path to t) }
        }
        if (new) { saveNow(); loadTexts() }
        analyze(0)
    }
    fun goToDefinition() {
        val w = word() ?: return
        val d = index.definitions(w).firstOrNull()
        if (d == null) message = "Sem definição de '$w' no projeto" else goTo(d.file, d.pos)
    }
    fun findUsages() { val w = word() ?: return; hits = index.usages(texts, w); panel = Panel.SEARCH }
    fun rename(old: String, new: String) = io {
        val r = withContext(Dispatchers.Default) { index.rename(texts, old, new) }
        val p = project ?: return@io
        for ((path, t) in r) {
            val f = tabs.firstOrNull { it.path == path }
            if (f != null) replace(f, Edit(t, minOf(f.value.selection.start, t.length))) else withContext(Dispatchers.IO) { p.write(path, t) }
        }
        texts = texts + r; analyze(0)
        message = "'$old' passou a '$new' em ${r.size} ${if (r.size == 1) "ficheiro" else "ficheiros"}"
    }

    // ---- compilação ----

    var phase by mutableStateOf(BuildPhase.IDLE); private set
    var buildStatus by mutableStateOf(""); private set
    var steps by mutableStateOf<List<BuildStep>>(emptyList()); private set
    var result by mutableStateOf<BuildResult?>(null); private set
    /** Erros da última compilação. Acompanham as edições, para as correções continuarem a acertar na linha certa. */
    var buildProblems by mutableStateOf<List<Problem>>(emptyList()); private set
    private fun finish(r: BuildResult?) { result = r; buildProblems = r?.problems ?: emptyList(); if (buildProblems.isNotEmpty()) analyze(0) }
    var askToken by mutableStateOf(false)
    var askOverwrite by mutableStateOf<String?>(null)
    private var buildJob: Job? = null
    private var github: GitHub? = null

    private class Link(val repo: String, val sha: String?, val pending: String?)
    private fun linkFile() = project?.let { File(it.root, ".forja/github.json") }
    private fun link(): Link? = try {
        val m = Json.parse(linkFile()!!.readText()) as Map<*, *>
        Link(m["repo"] as String, m["sha"] as? String, m["pending"] as? String)
    } catch (_: Exception) { null }
    private fun saveLink(l: Link) { linkFile()?.let { it.parentFile?.mkdirs(); it.writeText(Json.write(mapOf("repo" to l.repo, "sha" to l.sha, "pending" to l.pending))) } }

    fun connect(token: String) = io {
        val login = withContext(Dispatchers.IO) { GitHub(token.trim()).login() }
        store.token = token.trim(); store.login = login
        askToken = false; message = "Ligado como $login"
    }
    fun disconnect() { store.token = null; store.login = ""; message = "Token apagado deste telemóvel" }

    private var offline: OfflineBuilder? = null

    /** Compila neste telemóvel, sem rede. */
    fun build(echo: Boolean = false) {
        if (phase == BuildPhase.RUNNING) return
        val p = project ?: return
        if (!toolsReady) { openSetup(); return }
        if (echo) terminal.busy = true
        panel = Panel.BUILD
        phase = BuildPhase.RUNNING; finish(null); steps = emptyList(); buildStatus = "A arrancar o compilador"
        val b = OfflineBuilder(app).also { offline = it }
        val t0 = System.currentTimeMillis()
        buildJob = viewModelScope.launch {
            try {
                saveNow()
                val out = File(app.cacheDir, "apk/${p.name}/app-debug.apk")
                val r = withContext(Dispatchers.IO) { b.build(p.root, out) { s -> viewModelScope.launch { if (offline === b && phase == BuildPhase.RUNNING) localStep(s) }; if (echo) terminal.print("  $s\n") } }
                val secs = (System.currentTimeMillis() - t0) / 1000
                finish(r); phase = if (r.success) BuildPhase.OK else BuildPhase.FAILED
                steps = steps.map { BuildStep(it.name, "completed", if (r.success || it !== steps.last()) "success" else "failure") }
                buildStatus = if (r.success) "APK pronto em $secs s" else "A compilação falhou"
                if (echo) terminal.print((if (r.success) "" else r.log.trimEnd() + "\n") + "\u001B[${if (r.success) 32 else 31}m$buildStatus\u001B[0m\n")
                if (r.success) install()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (offline === b) failed(e); if (echo) terminal.print("\u001B[31m${e.message}\u001B[0m\n") } finally { if (echo) terminal.busy = false }
        }
    }
    private fun localStep(s: String) {
        buildStatus = s
        if (s in LOCAL_STEPS) steps = steps.map { BuildStep(it.name, "completed", "success") } + BuildStep(s, "in_progress", null)
    }

    fun buildOnline(force: Boolean = false) {
        if (phase == BuildPhase.RUNNING) return
        val p = project ?: return
        val token = store.token
        if (token == null || store.login.isEmpty()) { askToken = true; return }
        panel = Panel.BUILD
        val errors = tabs.flatMap { it.problems }.count { it.severity == Severity.ERROR }
        phase = BuildPhase.RUNNING; finish(null); steps = emptyList()
        buildStatus = if (errors > 0) "A enviar, apesar de $errors erros no editor" else "A preparar o envio"
        offline = null
        val g = GitHub(token).also { github = it }
        buildJob = viewModelScope.launch {
            try {
                saveNow()
                val old = link()
                val repo = old?.repo ?: ("forja-" + p.name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "app" })
                val (sha, _) = withContext(Dispatchers.IO) {
                    g.push(store.login, repo, p.payload(), "Compilação a partir da Forja", old?.sha, force) { s -> viewModelScope.launch { buildStatus = s } }
                }
                saveLink(Link(repo, sha, sha))
                await(g, repo, sha)
            } catch (e: RemoteChanged) { phase = BuildPhase.IDLE; askOverwrite = e.repo } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) }
        }
    }
    private fun watch(sha: String) {
        val g = GitHub(store.token ?: return).also { github = it }
        val l = link() ?: return
        phase = BuildPhase.RUNNING; buildStatus = "A retomar a compilação anterior"
        buildJob = viewModelScope.launch { try { await(g, l.repo, sha) } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) } }
    }
    private suspend fun await(g: GitHub, repo: String, sha: String) {
        buildStatus = "À espera do GitHub Actions"
        val out = File(app.cacheDir, "apk/${project?.name}")
        val r = withContext(Dispatchers.IO) { g.await(store.login, repo, sha, out) { s -> viewModelScope.launch { if (phase == BuildPhase.RUNNING) { steps = s; buildStatus = s.firstOrNull { it.status == "in_progress" }?.name ?: buildStatus } } } }
        saveLink(Link(repo, sha, null))
        finish(r); phase = if (r.success) BuildPhase.OK else BuildPhase.FAILED
        buildStatus = if (r.success) "APK pronto" else "A compilação falhou"
        if (r.success) install()
    }
    private fun failed(e: Exception) { phase = BuildPhase.FAILED; buildStatus = e.message ?: "Erro desconhecido" }
    fun cancelBuild() {
        offline?.let { b ->
            offline = null; b.cancel(); buildJob?.cancel()
            phase = BuildPhase.IDLE; steps = emptyList(); buildStatus = "Compilação parada"
            return
        }
        github?.cancelled = true; buildJob?.cancel()
        link()?.let { saveLink(Link(it.repo, it.sha, null)) }
        phase = BuildPhase.IDLE; buildStatus = "Deixaste de seguir a compilação. No GitHub pode continuar até ao fim."
    }
    private companion object { val LOCAL_STEPS = setOf("Recursos", "Kotlin", "Java", "DEX", "APK", "Assinatura") }

    fun install() {
        val f = result?.apk ?: return
        try {
            val uri = FileProvider.getUriForFile(app, app.packageName + ".files", f)
            app.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { message = "Não foi possível abrir o instalador: ${e.message}" }
    }
}
