package pt.forja.ide

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pt.forja.core.AppConfig
import pt.forja.core.BuildNotice
import pt.forja.core.BuildResult
import pt.forja.core.BuildStep
import pt.forja.core.CallSite
import pt.forja.core.Completion
import pt.forja.core.Edit
import pt.forja.core.Console
import pt.forja.core.Editing
import pt.forja.core.Fix
import pt.forja.core.Fixer
import pt.forja.core.GitHub
import pt.forja.core.Hit
import pt.forja.core.Intention
import pt.forja.core.Json
import pt.forja.core.Kind
import pt.forja.core.Libraries
import pt.forja.core.NewFile
import pt.forja.core.Problem
import pt.forja.core.Project
import pt.forja.core.ProjectIndex
import pt.forja.core.RemoteChanged
import pt.forja.core.Session
import pt.forja.core.Severity
import pt.forja.core.Symbol
import pt.forja.core.Templates
import pt.forja.core.Variant
import pt.forja.core.Variants
import pt.forja.core.XmlAssist
import pt.forja.core.XmlCatalog
import pt.forja.core.XmlFormat
import pt.forja.core.XmlText
import java.io.File

/** Sugestões do compilador para [word], com o texto que a rodeia. */
class Ranked(val before: String, val after: String, val word: String, val list: List<Completion>)

class OpenFile(val path: String, text: String) {
    val xml = path.endsWith(".xml")
    var value by mutableStateOf(TextFieldValue(text))
    var dirty by mutableStateOf(false)
    var problems by mutableStateOf<List<Problem>>(emptyList())
    var completions by mutableStateOf<List<Completion>>(emptyList())
    /** A última lista do compilador e a palavra para que foi pedida: enquanto se continua a mesma palavra, só se estreita. */
    var complete: Ranked? = null
    /** A linha realçada, que é a que Enter aceita; -1 quando Enter só muda de linha. */
    var chosen by mutableIntStateOf(0)
    /** A linha foi escolhida com as setas: uma lista nova não a muda. */
    internal var moved = false
    /** Onde começa a palavra da lista, e se entretanto se escreveu mais: [chosen] volta então a ser calculado no Enter. */
    internal var listed = -1
    internal var stale = false
    fun move(by: Int) { chosen = (maxOf(chosen, if (by < 0) 0 else -1) + by + completions.size) % completions.size; moved = true; stale = false }
    var info by mutableStateOf<CursorInfo?>(null)
    /** A documentação à vista. */
    internal var doc by mutableStateOf<DocShown?>(null)
    /** Onde se pediram os parâmetros em falta, para a resposta do compilador saber se ainda interessam. */
    internal var wanted = -1
    val bulb = Bulb()
    /** Resultado do compilador, com as posições ajustadas enquanto se escreve, e da análise rápida. */
    private var remote: List<Problem> = emptyList()
    private var local: List<Problem> = emptyList()
    private var fresh = false

    fun fromCompiler(l: List<Problem>) { remote = l; fresh = true; merge(true) }
    fun fromText(l: List<Problem>, compiler: Boolean) { local = l; merge(compiler) }
    fun forgetCompiler() { remote = emptyList(); fresh = false }
    private fun merge(compiler: Boolean) {
        problems = if (!compiler) local else {
            // sem importFix são parênteses e strings por fechar: aparecem já, antes da resposta do compilador
            val syntax = local.filter { it.severity == Severity.ERROR && it.kind != Kind.IMPORT }
            val unused = local.filter { it.kind == Kind.UNUSED }
            // nos erros de sintaxe, a análise rápida traz correções já provadas: têm prioridade sobre os do compilador
            val rest = if (syntax.isEmpty()) remote else remote.filter { it.name != "SYNTAX" }
            (rest + unused + syntax.filter { !fresh || it.fixes.isNotEmpty() || rest.none { r -> r.line == it.line } }).sortedBy { it.start }
        }
    }
    /** Desloca os problemas conhecidos quando o texto muda, para não piscarem nem ficarem no sítio errado. */
    fun shift(old: String, new: String) {
        fresh = false
        if (remote.isEmpty()) return
        val max = minOf(old.length, new.length)
        var a = 0; while (a < max && old[a] == new[a]) a++
        var z = 0; while (z < max - a && old[old.length - 1 - z] == new[new.length - 1 - z]) z++
        val end = old.length - z; val d = new.length - old.length
        // as correções têm posições antigas: só voltam com a próxima análise
        remote = remote.mapNotNull { p ->
            if (p.end <= a) p.with(emptyList()) else if (p.start >= end) Problem(p.file, p.start + d, p.end + d, Editing.lineOf(new, p.start + d), p.message, p.severity, kind = p.kind, name = p.name) else null
        }
        problems = remote
    }
    /** Linha para onde o editor deve deslocar-se; volta a 0 depois de o fazer. */
    var jump by mutableIntStateOf(0)
    /** Ficam aqui para não se perderem ao mudar de separador. */
    val vertical = ScrollState(0)
    val horizontal = ScrollState(0)
    var window by mutableStateOf(IntSize.Zero)
    /** Texto tal como foi desenhado. As posições das linhas vêm sempre daqui: com a letra do sistema aumentada, `sp` não é proporcional. */
    var layout by mutableStateOf<TextLayoutResult?>(null)
    var focused by mutableStateOf(false)
    /** O dedo está a arrastar a seleção ou o cursor. */
    var held by mutableStateOf(false)
    internal var touch: TouchSelection? = null
    /** O que o campo de texto julga ter, enquanto não recebe o que foi mudado ao escrever: ver [Editing.rebase]. */
    internal var sent: Edit? = null
    /** A seleção que o teclado acabou de apagar, e quando: ver [Editing.wrapLate]. */
    internal var cut: Pair<Edit, Long>? = null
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
private val SOURCE_LINE = Regex("([\\w/.\\-]+\\.(?:kt|java|xml)):(\\d+)")
enum class Panel(private val text: Int) { BUILD(R.string.build_output), LOGCAT(R.string.app_logs), PROBLEMS(R.string.problems), DEBUG(R.string.debug), SEARCH(R.string.search_results), STRUCTURE(R.string.structure), TERMINAL(R.string.terminal), HISTORY(R.string.history), IDE(R.string.ide_logs); val label: String get() = tr(text) }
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
    /** Inclui as pastas vazias, que não se veem em [tree]. */
    var folders by mutableStateOf<List<String>>(emptyList()); private set
    val tabs = mutableStateListOf<OpenFile>()
    var current by mutableStateOf<OpenFile?>(null)
    var mode by mutableStateOf(Mode.CODE)
    private var shown by mutableStateOf<Panel?>(null)
    /** O painel aberto; null com a folha de baixo fechada. */
    var panel: Panel? get() = shown; set(p) { shown = p; if (p != null) tab = p }
    /** O separador que aparece quando a folha abrir. */
    var tab by mutableStateOf(Panel.BUILD); private set
    /** Altura em dp com que a folha abre: a última em que foi deixada. */
    var sheetHeight by mutableFloatStateOf(260f)
    /** Conta os pedidos para mostrar um painel já: o teclado do editor sai da frente. */
    var asked by mutableIntStateOf(0); private set
    fun ask(p: Panel) { panel = p; asked++ }
    /** Escolhe o separador sem abrir a folha: o estado já se vê na barra. */
    private fun select(p: Panel) { if (panel != null) panel = p else tab = p }
    /** Altura em píxeis do que flutua sobre o fundo do editor. */
    var cover by mutableIntStateOf(0)
    var message by mutableStateOf<String?>(null)
    var crash by mutableStateOf<String?>(null); private set

    val index = ProjectIndex()
    private val fixer = Fixer(index)
    val preview = PreviewEngine(viewModelScope) { message = it }
    private var texts: Map<String, String> by mutableStateOf(emptyMap())
    /** Texto atual de todos os ficheiros, incluindo o que ainda não foi guardado. */
    val allTexts get() = texts
    val studio = Studio(this, app, viewModelScope)
    private var resources = ""
    /** Problemas em ficheiros que não estão abertos. */
    var otherProblems by mutableStateOf<List<Problem>>(emptyList()); private set
    private var analysis: Job? = null
    private var saving: Job? = null

    var hits by mutableStateOf<List<Hit>>(emptyList()); private set
    var structure by mutableStateOf<List<Symbol>>(emptyList()); private set

    // ---- ferramentas e terminal ----

    val tools = Tools(app)
    val analyzer = Analyzer(app, viewModelScope, tools)
    var toolsReady by mutableStateOf(tools.installed() != null); private set
    var installing by mutableStateOf(false); private set
    var setup by mutableStateOf(!toolsReady && !store.setupSeen); private set
    val terminal = Terminal(viewModelScope, File(app.filesDir, "projetos"), tools.bin, File(app.cacheDir, "tmp"), ::forjaCommand, ::gitCommand)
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
                if (project != null) startAnalyzer()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { terminal.print("\u001B[31m${e.message ?: e}\u001B[0m\n") }
            installing = false; terminal.busy = false
        }
    }
    // ---- Gradle ----

    val gradle = GradleTool(app, tools)
    var gradleReady by mutableStateOf(gradle.installed); private set
    var useGradle by mutableStateOf(store.useGradle && gradle.installed); private set
    fun chooseGradle(on: Boolean) { useGradle = on; store.useGradle = on }
    /** Descarrega o Gradle e passa a compilar com ele. O progresso aparece no terminal. */
    fun installGradle() {
        if (installing) return
        if (!toolsReady) { openSetup(); return }
        installing = true; terminal.busy = true; ask(Panel.TERMINAL)
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { gradle.install(project?.root, terminal::print) }; gradleReady = true; chooseGradle(true) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { terminal.print("\u001B[31m${e.message ?: e}\u001B[0m\n") }
            installing = false; terminal.busy = false
        }
    }
    fun removeGradle() { chooseGradle(false); gradleReady = false; io { withContext(Dispatchers.IO) { gradle.remove() } } }
    /** O mesmo botão, com o Gradle do projeto. Não há registos, pontos de paragem nem troca rápida de código: isso é do compilador da Forja. */
    private fun buildWithGradle(p: Project, echo: Boolean) {
        if (echo) terminal.busy = true
        analyzer.stop(); select(Panel.BUILD)
        phase = BuildPhase.RUNNING; finish(null); steps = emptyList(); buildStatus = tr(R.string.starting_gradle)
        output.clear(); executed = 0; reused = 0
        val chosen = variant; val task = ":app:assemble" + (chosen?.name ?: "debug").replaceFirstChar { it.uppercase() }
        say(tr(R.string.executing_tasks_x, task)); say("")
        offline = null; usingGradle = true
        val t0 = System.currentTimeMillis()
        buildJob = viewModelScope.launch {
            try {
                saveNow()
                val path = chosen?.trial ?: Variants.APK
                val out = withContext(Dispatchers.IO) { p.output(path).also { it.delete() } }
                val r = withContext(Dispatchers.IO) { gradle.build(p.root, task, out) { l -> viewModelScope.launch { if (phase == BuildPhase.RUNNING) gradleLine(l) }; if (echo) terminal.print("$l\n") } }
                val secs = (System.currentTimeMillis() - t0) / 1000
                finish(r); phase = if (r.success) BuildPhase.OK else BuildPhase.FAILED
                steps = steps.map { BuildStep(it.name, "completed", if (r.success || it !== steps.last()) "success" else "failure") }
                buildStatus = if (r.success) tr(R.string.apk_ready_in_s, secs) else tr(R.string.build_failed)
                if (!r.success && !echo) panel = Panel.BUILD
                if (r.success && r.apk != null) { say("APK: ${p.name}/$path"); install() } else if (!r.success) tellFailed()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (usingGradle) { failed(e); say("ERRO: ${e.message}") } } finally { usingGradle = false; if (echo) terminal.busy = false; if (active) startAnalyzer() }
        }
    }
    private var usingGradle = false
    private fun gradleLine(l: String) {
        say(l)
        val m = GRADLE_TASK.find(l) ?: return
        if (m.groupValues[2].isEmpty()) executed++ else { reused++; return }
        buildStatus = m.groupValues[1]
        steps = steps.map { BuildStep(it.name, "completed", "success") } + BuildStep(m.groupValues[1], "in_progress", null)
    }

    /** `git` no terminal. O que está por guardar no editor vai primeiro para o disco, e o que o Git mudar volta ao editor. */
    private suspend fun gitCommand(args: List<String>, dir: File): Int {
        saveAll()
        val code = kotlinx.coroutines.runInterruptible(Dispatchers.IO) { pt.forja.core.GitCommand(dir, store.gitName, store.gitEmail, store.token, store.gitRebase, terminal::print).run(args) }
        val p = project
        if (p != null && pt.forja.core.GitCommand.changes(args) && (dir.path + "/").startsWith(p.root.path + "/")) sync(false)
        return code
    }
    private fun forjaCommand(c: String) {
        val p = project
        if (c.startsWith("correr ") && p != null && toolsReady && console) {
            val a = c.removePrefix("correr ").trim()
            try { Console.split(a); runConsole(p, a) } catch (e: IllegalArgumentException) { terminal.print("${e.message}\n") }
            return
        }
        when (c.substringBefore(' ')) {
            "instalar" -> installTools()
            "gradle" -> if (gradleReady) terminal.print(tr(R.string.gradle_is_installed_type)) else { terminal.busy = false; installGradle() }
            "compilar", "correr" -> if (project == null) terminal.print(tr(R.string.open_a_project_first)) else if (!toolsReady) terminal.print(tr(R.string.the_tools_are_missing_type_forja_instalar)) else { build(true); select(Panel.TERMINAL) }
            else -> terminal.print(tr(R.string.forja_instalar_downloads_the_compiler_forja))
        }
    }

    init {
        pt.forja.core.Git.home(File(app.filesDir, "git").apply { mkdirs() })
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
            val name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.removeSuffix(".zip") ?: tr(R.string.imported)
            app.contentResolver.openInputStream(uri)?.use { Project.importZip(it, dir, name) } ?: error(tr(R.string.could_not_open_the_file))
        }
        refreshProjects(); open(p)
    }
    /** O que se está a passar ao clonar; nulo quando não está a acontecer. */
    var cloning by mutableStateOf<String?>(null); private set
    fun clone(url: String) {
        if (cloning != null) return
        cloning = tr(R.string.connecting)
        io {
            try {
                val p = withContext(Dispatchers.IO) {
                    val to = Project.unique(dir, url.trim().trimEnd('/').substringAfterLast('/').removeSuffix(".git"))
                    pt.forja.core.Git.clone(url, to, store.token) { s -> viewModelScope.launch { if (cloning != null) cloning = s } }
                    Project(to)
                }
                refreshProjects(); open(p)
            } finally { cloning = null }
        }
    }
    fun exportProject(p: Project, uri: Uri) = io {
        if (p.root == project?.root) saveNow()
        withContext(Dispatchers.IO) { app.contentResolver.openOutputStream(uri, "wt")?.use { p.exportZip(it) } ?: error(tr(R.string.could_not_write_the_file)) }
        message = tr(R.string.project_exported)
    }
    fun deleteProject(p: Project) = io { withContext(Dispatchers.IO) { p.root.deleteRecursively() }; if (store.lastProject == p.root.path) store.lastProject = null; refreshProjects() }

    fun open(p: Project) {
        store.lastProject = p.root.path
        output.clear(); AppLog.lines.clear(); AppLog.open = true; AppLog.expected = p.applicationId()
        forget(); restored = false; project = p; wanted = Variants.chosen(p.root); tabs.clear(); current = null; mode = Mode.CODE; panel = null; hits = emptyList()
        phase = BuildPhase.IDLE; finish(null); steps = emptyList(); buildStatus = ""
        terminal.open(p.root); otherProblems = emptyList()
        studio.opened(); breakpoints.opened()
        startAnalyzer()
        p.root.setLastModified(System.currentTimeMillis())
        io {
            loadTexts()
            val main = tree.firstOrNull { it.endsWith("MainActivity.kt") } ?: tree.firstOrNull { it.endsWith(".kt") }
            val back = withContext(Dispatchers.IO) { Session.read(p.root).mapNotNull { t -> if (!Project.isText(t.path.substringAfterLast('/'))) null else try { t to p.read(t.path).replace("\r\n", "\n") } catch (_: Exception) { null } } }
            if (project !== p) return@io
            // um toque na árvore enquanto se lia o disco ganha ao que estava aberto da última vez
            val chosen = current
            for ((t, text) in back) if (tabs.none { it.path == t.path }) tabs.add(OpenFile(t.path, text).also { f -> f.value = f.value.copy(selection = TextRange(t.at.coerceIn(0, text.length))); f.jump = Editing.lineOf(text, f.value.selection.start) })
            restored = true
            if (chosen == null) ((back.firstOrNull { it.first.active } ?: back.firstOrNull())?.first?.path ?: main)?.let { openFile(it) }
            analyze(0)
            link()?.pending?.let { sha -> select(Panel.BUILD); watch(sha) }
        }
    }
    /** Fecha o projeto de vez: da próxima vez, a Forja abre na lista. */
    fun close() {
        store.lastProject = null
        analyzer.stop(); saveAll(); keepTabs(); offline?.cancel(); offline = null; buildJob?.cancel(); github?.cancelled = true
        AppLog.open = false; DebugLink.release(); forget()
        project = null; tabs.clear(); current = null; preview.clear(); refreshProjects()
    }

    private suspend fun loadTexts() {
        val p = project ?: return
        val (t, all, dirs) = withContext(Dispatchers.IO) { Triple(p.texts(), p.all().map { p.rel(it) }, p.folders()) }
        // entretanto pode ter-se editado: o que está aberto e por guardar vale mais do que o que estava no disco
        texts = t + tabs.filter { it.dirty && it.path in t }.associate { it.path to it.value.text }; tree = all; folders = dirs
    }

    // ---- ficheiros ----

    fun openFile(path: String, line: Int = 0) {
        val p = project ?: return
        val f = tabs.firstOrNull { it.path == path } ?: run {
            if (!Project.isText(path.substringAfterLast('/'))) { message = tr(R.string.this_type_of_file_cannot_be_edited); return }
            val t = try { p.read(path).replace("\r\n", "\n") } catch (e: Exception) { message = tr(R.string.could_not_open, path); return }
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
    fun closeOthers(f: OpenFile) { tabs.filter { it !== f }.forEach { save(it) }; tabs.removeAll { it !== f }; current = f }
    fun closeTabs() { saveAll(); tabs.clear(); current = null }
    /** Cria o que se escolheu no "+" de uma pasta. O plano é refeito aqui: o manifesto pode ter mudado desde que foi mostrado. */
    fun create(folder: String, o: NewFile.Option, name: String) = io {
        val m = editing.withLock { NewFile.plan(texts, tree, folder, o, name).also { rewrite(it.files) } }
        openFile(m.open); if (mode == Mode.DESIGN) mode = Mode.CODE
        message = tr(R.string.created) + m.files.keys.filter { it.startsWith(m.open.substringBeforeLast('/')) }.joinToString(tr(R.string.and)) { it.substringAfterLast('/') }
    }
    fun createFolder(path: String) = io { withContext(Dispatchers.IO) { project!!.createFolder(path) }; loadTexts() }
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

    /** O que vem do campo de texto. Com duas teclas antes de o ecrã se atualizar, a segunda ainda não conta com o que se mudou na primeira. */
    fun onField(f: OpenFile, v: TextFieldValue) {
        val next = Edit(v.text, v.selection.start, v.selection.end)
        val real = f.sent?.let { Editing.rebase(it, f.edit, next) }
        if (real == null) onEdit(f, v) else if (real != f.edit) onEdit(f, TextFieldValue(real.text, TextRange(real.start, real.end)))
        f.sent = if (f.edit == next) null else next
    }
    fun onEdit(f: OpenFile, v: TextFieldValue) {
        val old = f.edit
        if (v.text == old.text) {
            if (v.selection != f.value.selection) { f.completions = emptyList(); f.value = v; cursorMoved(f) } else f.value = v
            return
        }
        val new = Edit(v.text, v.selection.start, v.selection.end)
        if (f.completions.isNotEmpty()) Editing.beforeEnter(old, new)?.let { b ->
            val late = b.text != old.text
            if (late) onEdit(f, TextFieldValue(b.text, TextRange(b.start)))
            if (enter(f)) return
            dismiss(f)
            if (late) { insert(f, "\n"); return }
        }
        val cut = f.cut?.takeIf { android.os.SystemClock.uptimeMillis() - it.second < 150 }?.first
        f.cut = if (old.start != old.end && v.text.length < old.text.length) old to android.os.SystemClock.uptimeMillis() else null
        val e = cut?.let { Editing.wrapLate(it, old, new) } ?: if (f.xml) XmlText.onType(old, new) else Editing.onType(old, new, Editing.isCode(f.path))
        f.shift(old.text, e.text)
        f.push(old, force = e.text.getOrNull(e.start - 1)?.isWhitespace() == true)
        f.value = if (e == new) v else TextFieldValue(e.text, TextRange(e.start, e.end))
        // apagar uma letra com a lista aberta não a fecha
        changed(f, complete = v.text.length > old.text.length || f.completions.isNotEmpty())
    }
    fun apply(f: OpenFile, op: (Edit) -> Edit) = replace(f, op(f.edit))
    private fun replace(f: OpenFile, e: Edit) {
        if (e.text != f.value.text) { f.push(f.edit, true); f.shift(f.value.text, e.text) }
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
        f.shift(f.value.text, e.text)
        f.value = TextFieldValue(e.text, TextRange(e.start, e.end)); changed(f, false)
    }
    fun accept(f: OpenFile, c: Completion) {
        replace(f, index.apply(f.value.text, f.value.selection.start, c))
        if (c.start >= 0) { if (XmlAssist.again(f.value.text, f.value.selection.start)) suggest(f); return }
        // `Nome.` aberto pela sugestão pede logo a seguinte
        if (f.value.text.getOrNull(f.value.selection.start - 1) == '.') suggest(f)
    }
    /** Muda o elemento tocado na pré-visualização. Dá para anular como qualquer edição. */
    fun visual(file: String, pos: Int, change: (String) -> pt.forja.core.Visual.Change?, moved: (String) -> Int = { pos }) {
        if (tabs.none { it.path == file }) { openFile(file) }
        val f = tabs.firstOrNull { it.path == file } ?: return
        val old = f.value.text; val c = change(old) ?: run { message = tr(R.string.that_cannot_be_done_to_this_element); return }
        val t = c.on(old); val at = moved(old) + t.length - c.code.length
        replace(f, Edit(t, at.coerceIn(0, t.length)))
        preview.follow(file, at)
    }
    /** Enter com a lista aberta. Devolve false quando deve só mudar de linha. */
    fun enter(f: OpenFile): Boolean {
        val i = if (f.stale) index.pick(f.value.text, f.value.selection.start, f.completions) else f.chosen
        accept(f, f.completions.getOrNull(i) ?: return false); return true
    }
    /** Fecha a lista, sem que uma resposta atrasada do compilador a volte a abrir. */
    fun dismiss(f: OpenFile) { turn++; asking?.cancel(); f.completions = emptyList(); f.wanted = -1 }
    // ---- lâmpada ----

    /** Junta o que se pode fazer na linha do cursor: primeiro as correções de erros, depois as de avisos e por fim as outras ações. */
    suspend fun lookAround(f: OpenFile) {
        val v = f.value
        val at = v.selection.start
        val line = Editing.lineOf(v.text, at)
        // primeiro os erros, e dentro deles o que está debaixo do cursor
        val fixes = fixesAt(f, line).sortedBy { it.first.severity }.map { (p, x) -> BulbItem(x.label, if (p.severity == Severity.ERROR) BulbKind.ERROR else BulbKind.WARNING) { fix(p, x) } }
        val missing = f.problems.mapNotNull { p -> p.importFix ?: p.fixes.firstOrNull { it.import != null }?.import }.distinct().size
        val all = if (missing > 1 && fixes.any { it.title.startsWith("Importar ") }) listOf(BulbItem(tr(R.string.import_everything_missing, missing), BulbKind.ERROR) { fixImports(f) }) else emptyList()
        val files = texts
        val more = withContext(Dispatchers.Default) { index.intentions(f.path, v.text, v.selection.min, v.selection.max, files) }
        if (f.value.text != v.text || f.value.selection != v.selection) return
        fun item(x: Intention): BulbItem = BulbItem(x.title, BulbKind.INTENTION, x.children.map { item(it) }) { applyIntention(f, x, files) }
        val seen = fixes.map { it.title }.toSet()
        f.bulb.set(fixes.take(1) + all + fixes.drop(1) + more.filter { it.title !in seen }.map { item(it) }, f)
    }
    /** [files] são os textos com que a ação foi calculada: as posições dela só valem para esses. */
    private fun applyIntention(f: OpenFile, x: Intention, files: Map<String, String>) {
        fun here() = replace(f, Edit(x.apply(f.value.text), x.caretAfter(f.value.selection.min)))
        if (x.others.isEmpty()) { here(); return }
        val text = f.value.text
        // em fila com as ferramentas, para nenhuma apagar o que outra escreveu
        io {
            editing.withLock {
                if (f.value.text != text || x.others.keys.any { texts[it] != files[it] }) { message = tr(R.string.the_project_changed_in_the_meantime_open); return@withLock }
                val others = x.applyOthers(files)
                here()
                rewrite(others)
                message = tr(R.string.also_changed) + others.keys.joinToString { it.substringAfterLast('/') }
            }
        }
    }

    fun nextProblem(f: OpenFile) {
        val l = f.problems.sortedBy { it.start }
        val p = l.firstOrNull { it.start > f.value.selection.start } ?: l.firstOrNull() ?: run { message = tr(R.string.no_problems_in_this_file); return }
        goTo(f, p.start)
    }
    fun goToLine(n: Int) { current?.let { goTo(it, Editing.offsetOfLine(it.value.text, n)) } }
    fun format(f: OpenFile) {
        if (XmlFormat.handles(f.path)) {
            val e = f.edit
            val r = XmlFormat.format(f.path, e) ?: run { message = tr(R.string.a_tag_or_a_quote_is_not); return }
            if (r.text != e.text) replace(f, r)
            return
        }
        if (!f.path.endsWith(".kt") && !f.path.endsWith(".kts")) { message = tr(R.string.only_kotlin_and_xml_can_be_formatted); return }
        apply(f) { val t = Editing.format(it.text); Edit(t, Editing.offsetOfLine(t, Editing.lineOf(it.text, it.start))) }
    }
    fun comment(f: OpenFile) {
        if (!XmlFormat.handles(f.path)) { apply(f, Editing::toggleComment); return }
        replace(f, XmlFormat.toggleComment(f.edit) ?: run { message = tr(R.string.put_the_cursor_on_the_element_you); return })
    }
    fun fixImports(f: OpenFile) {
        val fixes = f.problems.flatMap { p ->
            p.fixes.filter { it.import != null }.take(1).mapNotNull { it.import } + if (p.fixes.isEmpty()) listOfNotNull(p.importFix) else emptyList()
        }.distinct()
        if (fixes.isEmpty()) { message = tr(R.string.no_missing_imports); return }
        apply(f) { e -> val t = fixes.fold(e.text) { s, i -> Editing.addImport(s, i) }; Edit(t, e.start + t.length - e.text.length) }
    }

    // ---- correções ----

    /** Correções para a linha do cursor: primeiro as do editor, depois as da última compilação. */
    fun fixesAt(f: OpenFile, line: Int): List<Pair<Problem, Fix>> = (f.problems + buildProblems.filter { it.file == f.path }).filter { it.line == line }.sortedBy { if (f.value.selection.start in it.start..it.end) it.end - it.start else 100_000 }.flatMap { p -> p.fixes.map { p to it } }.distinctBy { it.second.label }

    fun fix(p: Problem, x: Fix) {
        if (tabs.none { it.path == p.file }) openFile(p.file)
        val f = tabs.firstOrNull { it.path == p.file } ?: return
        val e = f.edit
        // se o texto mudou desde a última análise, a correção é calculada de novo em vez de acertar no sítio errado
        val now = if (x.on == e.text) x else if (p.kind == Kind.COMPILER) f.problems.filter { it.message == p.message }.flatMap { it.fixes }.firstOrNull { it.label == x.label && it.on == e.text } else (if (p.kind == Kind.BUILD) buildProblems else index.problems(p.file, e.text)).filter { it.file == p.file && it.kind == p.kind && it.message == p.message }.flatMap { fixer.fixes(it, e.text) }.firstOrNull { it.label == x.label }
        if (now == null) { message = tr(R.string.the_code_changed_and_this_fix_no); return }
        if (p.kind == Kind.BUILD) buildProblems = buildProblems.filterNot { it.file == p.file && it.message == p.message && (it.line == p.line || now.changes.isEmpty()) }
        replace(f, now.apply(e))
    }

    /** Aplica as correções seguras de todos os ficheiros abertos. */
    fun fixAll() = io {
        val n = tabs.sumOf { f -> f.problems.count { p -> p.fixes.any { it.auto } } }
        for (f in tabs.toList()) {
            val e = f.edit
            val sure = f.problems.filter { it.kind == Kind.COMPILER }.flatMap { it.fixes }.filter { it.auto && it.import != null }.mapNotNull { it.import }.distinct()
            val r = withContext(Dispatchers.Default) { sure.fold(fixer.fixAll(f.path, e)) { x, i -> Fix("", x.text, emptyList(), i).apply(x) } }
            if (f.value.text == e.text && r.text != e.text) replace(f, r)
        }
        message = (if (n == 1) tr(R.string.one_problem_fixed) else tr(R.string.problems_fixed_x, n)) + tr(R.string.you_can_undo)
        if (buildProblems.any { p -> p.fixes.any { it.auto } }) fixAllBuild()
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
        message = (if (n == 1) tr(R.string.one_error_fixed) else tr(R.string.errors_fixed_x, n)) + tr(R.string.build_again_to_confirm)
    }

    private fun changed(f: OpenFile, complete: Boolean) {
        f.dirty = true
        texts[f.path]?.let { old -> if (buildProblems.any { it.file == f.path }) buildProblems = buildProblems.filter { it.file != f.path } + Fixer.rebase(buildProblems.filter { it.file == f.path }, old, f.value.text) }
        texts = texts + (f.path to f.value.text)
        if (!complete) f.completions = emptyList() else {
            val c = f.value.text.getOrNull(f.value.selection.start - 1)
            if (c != null && (if (f.xml) XmlAssist.triggers(c) else c.isLetterOrDigit() || c == '_' || c == '.' || c == '$')) suggest(f)
            else if (!f.xml && c != null && (c == ',' || c.isWhitespace()) && Editing.afterComma(f.value.text, f.value.selection.start)) missing(f)
            else { f.completions = emptyList(); f.wanted = -1 }
        }
        cursorMoved(f)
        analyze(350)
        saving?.cancel()
        saving = io { delay(1200); saveNow() } // sem espaço ou sem acesso à pasta, avisa em vez de fechar a app
    }

    private fun analyze(wait: Long) {
        analysis?.cancel()
        analysis = viewModelScope.launch {
            delay(wait)
            val t = texts
            val open = tabs.toList()
            val p = project ?: return@launch
            val found = withContext(Dispatchers.Default) { index.update(t); open.map { f -> t[f.path]?.let { fixer.fill(index.problems(f.path, it), it) } ?: emptyList() } }
            val compiler = analyzer.state == AnalysisState.READY
            open.forEachIndexed { i, f -> if (!f.xml && t[f.path] == f.value.text) f.fromText(found[i], compiler && f.path.endsWith(".kt")) }
            // à parte, para não atrasar o Kotlin: da primeira vez lê-se o catálogo inteiro
            launch {
                open.forEachIndexed { i, f ->
                    val s = t[f.path] ?: return@forEachIndexed
                    if (!f.xml) return@forEachIndexed
                    val more = if (found[i].isNotEmpty()) emptyList() else try { withContext(Dispatchers.IO) { xmlAssist().check(f.path, s, t, tree) } } catch (_: java.io.IOException) { emptyList() }
                    if (s == f.value.text) f.fromText(found[i] + more, false)
                }
            }
            val built = buildProblems
            if (built.isNotEmpty()) {
                val l = withContext(Dispatchers.Default) { built.map { p -> p.with(t[p.file]?.let { fixer.fixes(p, it) } ?: emptyList()) } }
                if (buildProblems === built) buildProblems = l
            }
            structure = current?.let { index.outline(it.path) } ?: emptyList()
            // um ficheiro apagado a meio, por outra app ou pelo terminal, não pode fechar o IDE: a próxima análise volta a ler
            val (s, c) = try { withContext(Dispatchers.IO) { resources = p.resourceClass(); p.strings() to p.colors() } } catch (_: java.io.IOException) { return@launch }
            preview.load(index.files(), s, c, current?.path)
            delay(if (wait == 0L) 0 else 500)
            compile()
        }
    }

    // ---- análise com o compilador ----

    private fun sources(): Map<String, String> = texts.filterKeys { it.endsWith(".kt") && "/test/" !in it && "/androidTest/" !in it && Variants.includes(it, variant) } + ("@R.kt" to resources)
    private var turn = 0
    private var active = true

    fun startAnalyzer() {
        val p = project ?: return
        tabs.forEach { it.forgetCompiler() }
        analyzer.start(p.root) { analyze(0); val first = analysis; viewModelScope.launch { signatures(); first?.join(); analyzer.warm(sources()); signatures() } }
    }
    private var indexed = ""
    /** Lê os parâmetros das funções das bibliotecas, para os sugerir sem esperar pelo compilador. */
    private suspend fun signatures() {
        val f = analyzer.index ?: return
        withContext(Dispatchers.IO) {
            val now = "$f ${f.lastModified()}"
            if (now != indexed && f.isFile) try { f.useLines { index.signatures.load(it) }; indexed = now } catch (_: java.io.IOException) { }
        }
    }
    /** Ao sair da app, a análise para: ocuparia memória sem utilidade. */
    fun pause() { active = false; saveAll(); keepTabs(); analyzer.stop() }
    fun resume() { if (!active) { active = true; if (project != null && phase != BuildPhase.RUNNING) startAnalyzer() } }

    private suspend fun compile() {
        if (analyzer.state != AnalysisState.READY) return
        val t = texts
        var found = analyzer.check(sources())
        // num telemóvel ocupado a primeira análise pode passar do tempo: sem outra tentativa, os erros só apareciam à próxima tecla
        if (found == null) { delay(2000); if (analyzer.state == AnalysisState.READY) found = analyzer.check(sources()) }
        if (found == null) return
        val by = found.groupBy { it.file }
        for (f in tabs) if (f.path.endsWith(".kt") && f.value.text == t[f.path]) f.fromCompiler(by[f.path] ?: emptyList())
        val open = tabs.map { it.path }.toSet()
        otherProblems = found.filter { it.file !in open }
    }

    private var asking: Job? = null
    /** Sugestões: as do texto aparecem logo; as do compilador substituem-nas quando chegam. */
    fun suggest(f: OpenFile) {
        val v = f.value
        val at = v.selection.start
        val n = ++turn
        fun still() = n == turn && f.value.text == v.text && f.value.selection == v.selection
        asking?.cancel()
        val start = at - v.text.substring(0, at).takeLastWhile { it.isLetterOrDigit() || it == '_' }.length
        val word = v.text.substring(start, at)
        // a lista à vista acompanha logo a palavra; se é de outro sítio, fecha já, para Enter não aceitar o que lá estava
        if (f.completions.isNotEmpty()) {
            f.completions = if (f.xml) { if (v.text.getOrNull(at - 1).let { it != null && (it.isLetterOrDigit() || it in "._-") }) f.completions else emptyList() } else if (start == f.listed) index.narrow(f.completions, word) else emptyList()
            f.chosen = 0; f.stale = true
        }
        f.moved = false; f.wanted = -1
        /** Mostra [l] com a linha [i] realçada, ou com a que já se tinha escolhido com as setas. */
        fun show(l: List<Completion>, i: Int) {
            val kept = if (f.moved) f.completions.getOrNull(f.chosen)?.let { c -> l.indexOfFirst { it.label == c.label && it.import == c.import } } ?: -1 else -1
            f.moved = kept >= 0; f.completions = l; f.chosen = if (kept >= 0) kept else i; f.listed = start; f.stale = false
        }
        suspend fun pick(l: List<Completion>) = withContext(Dispatchers.Default) { index.pick(v.text, at, l) }
        asking = viewModelScope.launch {
            val quick = if (f.xml) { val all = texts; val paths = tree; withContext(Dispatchers.IO) { try { xmlAssist().complete(f.path, v.text, at, all, paths) } catch (_: java.io.IOException) { emptyList() } } } else withContext(Dispatchers.Default) { index.complete(f.path, v.text, at) }
            if (!still()) return@launch
            val before = v.text.substring(0, start); val after = v.text.substring(at)
            // a mesma palavra com mais letras: estreita a lista do compilador, em vez de voltar por um instante à rápida
            val last = f.complete?.takeIf { !f.xml && it.before == before && it.after == after && word.startsWith(it.word) }?.let { index.narrow(it.list, word) }.orEmpty()
            val now = last.ifEmpty { quick }; val first = pick(now)
            if (!still()) return@launch
            show(now, first)
            if (!f.path.endsWith(".kt") || analyzer.state != AnalysisState.READY) return@launch
            val r = analyzer.complete(sources(), f.path, v.text, at) ?: return@launch
            if (still() && r.isNotEmpty()) {
                val (exact, live) = quick.filter { it.detail in LIVE }.partition { v.text.substring(0, at).endsWith(it.label) }
                val l = exact + r + live.take(3)
                f.complete = Ranked(before, after, word, l)
                val best = pick(l)
                if (still()) show(l, best)
            }
        }
    }

    /**
     * A seguir a uma vírgula: os parâmetros que ainda faltam. Nenhum fica realçado, para Enter continuar a mudar de linha; com as setas
     * escolhe-se um. [known] é a resposta do compilador, que corrige a lista rápida.
     */
    private fun missing(f: OpenFile, known: List<List<pt.forja.core.Parameter>>? = null) {
        val v = f.value; val at = v.selection.start; val n = ++turn
        asking?.cancel(); f.wanted = at
        if (f.completions.any { it.kind != "arg" } || f.chosen >= 0 && !f.moved) f.completions = emptyList()
        asking = viewModelScope.launch {
            val l = withContext(Dispatchers.Default) { index.missing(v.text, at, known) }
            if (n != turn || f.value.text != v.text || f.value.selection != v.selection) return@launch
            val kept = if (f.moved) f.completions.getOrNull(f.chosen)?.let { c -> l.indexOfFirst { it.label == c.label } } ?: -1 else -1
            f.moved = kept >= 0; f.completions = l; f.chosen = kept; f.listed = at; f.stale = false
        }
    }

    private val xmlLock = Mutex()
    private var xml: XmlAssist? = null
    private var xmlFrom = ""
    /** O catálogo do Android vem na app; o das bibliotecas sai dos .aar do projeto e é lido de novo quando a lista delas muda. Lança IOException numa Forja feita no telemóvel ([NoEngine]): com um catálogo vazio, tudo parecia não existir. */
    private suspend fun xmlAssist(): XmlAssist = xmlLock.withLock {
        val x = xml ?: XmlAssist(XmlCatalog.parse(app.assets.open("xml/android.txt").use { it.readBytes().decodeToString() })).also { xml = it }
        val root = project?.root
        val list = root?.let { Libraries.listFile(it) }
        val now = "$root ${list?.lastModified()}"
        if (now != xmlFrom) {
            x.libraries(try { root?.let { r -> Libraries.read(r).filter { it.role == Libraries.LIB }.mapNotNull { it.dir }.distinct().filter { it.isDirectory }.map { XmlCatalog.library(it) } }.orEmpty() } catch (_: java.io.IOException) { emptyList() })
            xmlFrom = now
        }
        x
    }

    private var hint: Job? = null
    private fun cursorMoved(f: OpenFile) {
        hint?.cancel(); reading?.cancel(); f.doc = null
        val v = f.value
        if (!f.path.endsWith(".kt") || analyzer.state != AnalysisState.READY || !Editing.insideCall(v.text, v.selection.start)) { f.info = null; return }
        hint = viewModelScope.launch {
            val at = v.selection.start
            val a = at - v.text.substring(0, at).takeLastWhile { it.isLetterOrDigit() || it == '_' }.length
            // onde vai começar um argumento, pede já: a análise fica pronta para a primeira letra
            delay(if (a == at && v.text.substring(0, at).trimEnd().lastOrNull().let { it == '(' || it == ',' }) 60 else 350)
            val r = analyzer.params(sources(), f.path, v.text, at) ?: return@launch
            if (r.named && r.params.isNotEmpty()) withContext(Dispatchers.Default) { CallSite.at(v.text, a, at)?.let { index.signatures.learn(it, r.params) } }
            if (f.value.selection == v.selection) f.info = r.takeIf { it.params.isNotEmpty() }
            if (f.wanted == at && r.versions.isNotEmpty() && f.value.text == v.text && f.value.selection == v.selection) missing(f, r.versions)
        }
    }
    private var reading: Job? = null
    /** Um toque no código: no nome de uma função mostra a documentação, e numa vírgula os parâmetros que faltam. */
    internal fun tapped(f: OpenFile) {
        if (!f.path.endsWith(".kt") || !f.value.selection.collapsed) return
        val s = f.value.text; val at = f.value.selection.start
        if (s.getOrNull(at - 1) == ',') missing(f) else if (analyzer.state == AnalysisState.READY || analyzer.state == AnalysisState.STARTING) pt.forja.core.Docs.functionAt(s, at)?.let { read(f, false) }
    }
    /** Mostra a documentação do que está no cursor. Sem [asked] foi só um toque: o que não for uma função não incomoda. */
    private fun read(f: OpenFile, asked: Boolean) {
        reading?.cancel()
        val v = f.value; val at = v.selection.start
        reading = viewModelScope.launch {
            fun show(d: DocInfo?, waiting: Boolean) { if (f.value.text == v.text && f.value.selection == v.selection) f.doc = DocShown(v.text, v.selection, word() ?: "", d, waiting) }
            // num instante não vale a pena mostrar que se está à espera
            val slow = launch { delay(350); show(null, true) }
            // ao abrir o projeto, o compilador ainda demora uns segundos
            suspend fun ask(): DocInfo? { withTimeoutOrNull(40_000) { while (analyzer.state == AnalysisState.STARTING) delay(200) }; return analyzer.doc(sources(), f.path, v.text, at) }
            var d = ask()
            // o Android pode ter parado o compilador por falta de memória: ele volta a arrancar
            if (d?.trouble == DocTrouble.SILENT) { delay(1000); d = ask() }
            slow.cancel()
            if (d == null || !asked && !d.function || asked && d.trouble == DocTrouble.UNKNOWN) {
                f.doc = null
                if (!asked) return@launch
                val r = analyzer.info(sources(), f.path, v.text, at)
                if (r?.signature == null) message = if (analyzer.state == AnalysisState.READY) tr(R.string.no_information_for_this_spot) else analyzer.state.label else quickInfo = r.signature
                return@launch
            }
            show(d, d.fetch != null)
            val lib = d.fetch ?: return@launch; val root = project?.root ?: return@launch
            // como no Android Studio: a documentação de uma biblioteca vem do código-fonte dela, que se descarrega uma vez
            val got = withContext(Dispatchers.IO) { try { Libraries.fetchSources(root, lib) } catch (_: java.io.IOException) { false } }
            show(if (got) analyzer.doc(sources(), f.path, v.text, at)?.takeIf { it.trouble == null } ?: d else d, false)
        }
    }
    var quickInfo by mutableStateOf<String?>(null)
    fun describe() = io {
        val f = current ?: return@io
        if (f.xml) {
            val s = f.value.text; val at = f.value.selection.start; val all = texts; val paths = tree
            val d = withContext(Dispatchers.IO) { xmlAssist().describe(f.path, s, at, all, paths) }
            if (d == null) message = tr(R.string.put_the_cursor_on_an_attribute_or) else quickInfo = d
            return@io
        }
        read(f, true)
    }
    fun refreshStructure() { structure = current?.let { index.outline(it.path) } ?: emptyList() }

    fun saveAll() { val p = project ?: return; tabs.filter { it.dirty }.forEach { write(p, it) } }
    /** Guarda o que está aberto, para voltar igual da próxima vez. */
    private var restored = false
    private fun keepTabs() {
        val p = project ?: return
        if (!restored) return
        try { Session.write(p.root, tabs.map { Session.Tab(it.path, it.value.selection.start, it == current) }) } catch (_: java.io.IOException) { }
    }
    private fun save(f: OpenFile) { project?.let { if (f.dirty) write(it, f) } }
    private fun write(p: Project, f: OpenFile) {
        try { p.write(f.path, f.value.text); f.dirty = false } catch (e: Exception) { message = tr(R.string.could_not_save_2, f.name, e.message) }
    }
    internal suspend fun saveNow() {
        val p = project ?: return
        for (f in tabs.filter { it.dirty }) {
            val t = f.value.text
            withContext(Dispatchers.IO) { p.write(f.path, t) }
            if (f.value.text == t) f.dirty = false
        }
    }
    fun restore(f: OpenFile, s: File) = io { val t = withContext(Dispatchers.IO) { s.readText() }; replace(f, Edit(t, 0)); message = tr(R.string.version_restored_you_can_undo) }

    // ---- procurar e substituir no ficheiro ----

    var finding by mutableStateOf(false)
    var findText by mutableStateOf("")
    var findCase by mutableStateOf(false)
    fun matches(text: String): List<IntRange> = if (!finding || findText.isEmpty()) emptyList() else Regex(Regex.escape(findText), if (findCase) emptySet() else setOf(RegexOption.IGNORE_CASE)).findAll(text).map { it.range }.take(2000).toList()
    fun findNext(f: OpenFile, forward: Boolean) {
        val l = matches(f.value.text); if (l.isEmpty()) return
        val m = if (forward) l.firstOrNull { it.first > f.value.selection.min } ?: l.first() else l.lastOrNull { it.first < f.value.selection.min } ?: l.last()
        goTo(f, m.first); f.value = f.value.copy(selection = TextRange(m.first, m.last + 1))
    }
    fun replaceOne(f: OpenFile, with: String) {
        val s = f.value.selection
        if (s.min != s.max && f.value.text.substring(s.min, s.max).equals(findText, !findCase)) replace(f, Edit(f.value.text.replaceRange(s.min, s.max, with), s.min + with.length))
        findNext(f, true)
    }
    fun replaceAll(f: OpenFile, with: String) {
        val l = matches(f.value.text); if (l.isEmpty()) return
        val b = StringBuilder(f.value.text); l.asReversed().forEach { b.replace(it.first, it.last + 1, with) }
        replace(f, Edit(b.toString(), f.value.selection.start.coerceAtMost(b.length))); message = tr(R.string.replacements_x, l.size)
    }

    // ---- navegação e refactoring ----

    fun search(q: String, regex: Boolean, case: Boolean) = io { val t = texts; hits = withContext(Dispatchers.Default) { index.search(t, q, regex, case) } }
    fun word(): String? = current?.let { f -> index.wordAt(f.value.text, f.value.selection.start)?.let { (a, b) -> f.value.text.substring(a, b) } }
    /** Uma ferramenta de cada vez: todas partem do texto atual e a segunda apagaria o que a primeira escreveu. */
    val editing = Mutex()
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
        val f = current ?: return
        io {
            val r = analyzer.info(sources(), f.path, f.value.text, f.value.selection.start)
            val d = index.definitions(w).firstOrNull()
            if (r?.file != null) goTo(r.file, r.pos)
            else if (r?.signature != null) read(f, true)
            else if (d == null) message = tr(R.string.no_definition_of_in_the_project, w) else goTo(d.file, d.pos)
        }
    }
    fun findUsages() { val w = word() ?: return; hits = index.usages(texts, w); ask(Panel.SEARCH) }
    fun rename(old: String, new: String) = io {
        val r = withContext(Dispatchers.Default) { index.rename(texts, old, new) }
        val p = project ?: return@io
        for ((path, t) in r) {
            val f = tabs.firstOrNull { it.path == path }
            if (f != null) replace(f, Edit(t, minOf(f.value.selection.start, t.length))) else withContext(Dispatchers.IO) { p.write(path, t) }
        }
        texts = texts + r; analyze(0)
        message = if (r.size == 1) tr(R.string.is_now_in_1_file, old, new) else tr(R.string.is_now_in_files, old, new, r.size)
    }

    // ---- compilação ----

    var phase by mutableStateOf(BuildPhase.IDLE); private set
    var buildStatus by mutableStateOf(""); private set
    var steps by mutableStateOf<List<BuildStep>>(emptyList()); private set
    var result by mutableStateOf<BuildResult?>(null); private set
    /** Esta Forja não tem motor para compilar ([NoEngine]): só serve a do GitHub. */
    var noEngine by mutableStateOf(false); private set
    /** Erros da última compilação. Acompanham as edições, para as correções continuarem a acertar na linha certa. */
    var buildProblems by mutableStateOf<List<Problem>>(emptyList()); private set
    private fun finish(r: BuildResult?) { noEngine = false; result = r; buildProblems = r?.problems ?: emptyList(); if (buildProblems.isNotEmpty()) analyze(0) }
    /** A página aberta no menu lateral. */
    var side by mutableStateOf(Side.FILES)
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

    /** A ligação ao GitHub. O erro fica no próprio diálogo: o aviso de baixo está tapado por ele e pelo teclado. */
    var connecting by mutableStateOf(false); private set
    var connectError by mutableStateOf<String?>(null)
    private var connectJob: Job? = null
    fun connect(token: String) {
        if (connecting) return
        connecting = true; connectError = null
        connectJob = viewModelScope.launch {
            try {
                val t = GitHub.cleanToken(token)
                val login = withContext(Dispatchers.IO) { GitHub(t).login() }
                store.token = t; store.login = login
                askToken = false; message = tr(R.string.connected_as_x, login)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                connectError = GitHub.explain(e) + if (e is pt.forja.core.HttpError && e.code == 401) " " + GitHub.describe(GitHub.cleanToken(token)) else ""
            }
            // se foi cancelada não chega aqui: pode já haver outra ligação em curso
            connecting = false
        }
    }
    fun closeToken() { connectJob?.cancel(); connecting = false; connectError = null; askToken = false }
    fun disconnect() { store.token = null; store.login = ""; message = tr(R.string.token_deleted_from_this_phone) }

    private var offline: OfflineBuilder? = null

    // ---- depurar ----

    val breakpoints = Breakpoints(this)
    /** Conta recomposições mesmo sem pontos de paragem. */
    var counting by mutableStateOf(false)
    private var back: Job? = null
    fun debug(order: String) {
        back?.cancel()
        DebugLink.order(order)
        // a app volta para a frente; passo a passo fica-se no IDE
        if (order == "continuar") appId?.let { installer.front(it) }
        // no fim de uma função chamada pelo Android não há linha seguinte: a app continua e volta para a frente
        else back = viewModelScope.launch { delay(900); if (DebugLink.stop == null && project != null) appId?.let { installer.front(it) } }
    }
    /** A app parou: mostra a linha e as variáveis. */
    fun stopped() { val s = DebugLink.stop ?: return; s.file?.let { openFile(it, s.line) }; ask(Panel.DEBUG) }

    /** Compila neste telemóvel. Só usa a rede se faltarem bibliotecas que o projeto pede. */
    fun build(echo: Boolean = false) {
        if (phase == BuildPhase.RUNNING) return
        val p = project ?: return
        if (!toolsReady) { openSetup(); return }
        if (console) { runConsole(p); return }
        if (useGradle) { buildWithGradle(p, echo); return }
        if (echo) terminal.busy = true
        analyzer.stop() // liberta memória para o compilador
        select(Panel.BUILD)
        phase = BuildPhase.RUNNING; finish(null); steps = emptyList(); buildStatus = tr(R.string.starting_the_compiler)
        output.clear(); executed = 0; reused = 0; val chosen = variant; val closed = chosen?.debuggable == false
        say(tr(R.string.executing_tasks_app_assemble, (chosen?.name ?: "debug").replaceFirstChar { it.uppercase() })); say("")
        val b = OfflineBuilder(app).also { offline = it }
        val t0 = System.currentTimeMillis()
        buildJob = viewModelScope.launch {
            try {
                saveNow()
                val path = chosen?.trial ?: Variants.APK
                val out = withContext(Dispatchers.IO) { File(app.cacheDir, "apk/${p.name}").deleteRecursively(); p.output(path) }
                breakpoints.sync()
                val id = appId; val probes = counting || breakpoints.list.isNotEmpty()
                if (closed) say(tr(R.string.release_variant_no_logs_or_breakpoints))
                val same = if (!closed && id != null && android.os.Build.VERSION.SDK_INT >= 27) withContext(Dispatchers.IO) { Patch.marker(app, id) } ?: "" else ""
                val r = withContext(Dispatchers.IO) { b.build(p.root, out, { s, run -> viewModelScope.launch { if (offline === b && phase == BuildPhase.RUNNING) localStep(s, run) }; if (echo) terminal.print("  $s${if (run) "" else tr(R.string.up_to_date)}\n") }, { l -> viewModelScope.launch { say(l) } }, if (closed) "publicar" else if (probes) "depurar" else "testar", same) }
                val fast = r.success && b.code.isNotEmpty()
                // o código foi direto para a app: o APK da vez anterior já não corresponde ao projeto
                if (fast) withContext(Dispatchers.IO) { out.delete() }
                val secs = (System.currentTimeMillis() - t0) / 1000
                finish(r); phase = if (r.success) BuildPhase.OK else BuildPhase.FAILED
                if (!r.success && !echo) panel = Panel.BUILD
                steps = steps.map { BuildStep(it.name, "completed", if (r.success || it !== steps.last()) "success" else "failure") }
                buildStatus = if (fast) tr(R.string.code_ready_in_s, secs) else if (r.success) tr(R.string.apk_ready_in_s, secs) else tr(R.string.build_failed)
                if (echo) terminal.print((if (r.success) "" else r.log.trimEnd() + "\n") + "\u001B[${if (r.success) 32 else 31}m$buildStatus\u001B[0m\n")
                say(""); say(if (r.success) tr(R.string.build_successful_in_s, secs) else tr(R.string.build_failed_in_s, secs)); say(tr(R.string.tasks_executed_up_to_date, executed, reused))
                if (fast) say(tr(R.string.only_code_changed_the_app_gets_it)) else if (r.success) say("APK: ${p.name}/$path")
                if (fast) swap(id!!, b.code) else if (r.success) install(b.marker) else tellFailed()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (offline === b) { failed(e); say("ERRO: ${e.message}") }; if (echo) terminal.print("\u001B[31m${e.message}\u001B[0m\n") } finally { if (echo) terminal.busy = false; if (active) startAnalyzer() }
        }
    }
    /** Faz o ficheiro do APK sem o instalar, para quando o código foi aplicado diretamente à app. */
    fun makeApk() {
        val p = project ?: return
        if (phase == BuildPhase.RUNNING) return
        val v = variant; val path = v?.trial ?: Variants.APK
        buildJob = viewModelScope.launch {
            try {
                val r = run(withContext(Dispatchers.IO) { p.output(path) }, if (v?.debuggable == false) "publicar" else "testar", ":app:assemble${(v?.name ?: "debug").replaceFirstChar { it.uppercase() }}", tr(R.string.apk_ready)) ?: return@launch
                if (r.success) { finish(r); say("APK: ${p.name}/$path") }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (phase != BuildPhase.FAILED) message = e.message ?: tr(R.string.could_not_generate_the_apk) }
        }
    }
    /** Um programa sem Android: compila para classes e corre no terminal, onde também se escreve para ele. */
    val console: Boolean get() = Console.isConsole(texts)
    /** Os argumentos guardados no projeto, como se escrevem num terminal. */
    var arguments: String
        get() = project?.let { Console.args(it.root) } ?: ""
        set(s) { project?.let { p -> try { Console.saveArgs(p.root, s.trim()) } catch (e: java.io.IOException) { message = tr(R.string.could_not_save_the_arguments, e.message) } } }
    /** O ficheiro do `main` que vai correr. */
    fun mainFile(): String? = Console.fileOf(texts, current?.path)
    /** Acrescenta `args: Array<String>` ao `main`, que sem isso não vê os argumentos. */
    fun addArgs() { openFile(mainFile() ?: return); current?.let { f -> apply(f) { e -> val t = Console.addArgs(e.text); Edit(t, (e.start + t.length - e.text.length).coerceIn(0, t.length)) } } }
    private fun runConsole(p: Project, arguments: String = this.arguments) {
        buildJob = viewModelScope.launch {
            try {
                val args = Console.split(arguments)
                saveNow()
                val out = File(app.cacheDir, "consola/${p.name}/programa.args")
                val main = Console.choose(texts, current?.path) ?: ""
                run(out, "consola", ":app:classes", tr(R.string.program_built), main) ?: return@launch
                if (phase == BuildPhase.FAILED) return@launch
                panel = Panel.TERMINAL
                fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
                // dentro de ( ), a pasta do terminal não muda
                terminal.launch((main.ifEmpty { p.name } + " " + arguments.trim()).trim(), "(cd ${quote(p.root.path)} && exec java ${(listOf("@" + out.path) + args).joinToString(" ") { quote(it) }})") { c ->
                    // 130, 137 e 143: foi parado com CTRL+C ou para dar lugar a outro
                    buildStatus = when (c) { 0 -> tr(R.string.the_program_finished); 130, 137, 143 -> tr(R.string.program_stopped); else -> tr(R.string.the_program_finished_with_code, c) }
                    if (c != 0) terminal.print("\u001B[31m$buildStatus\u001B[0m\n")
                }
                buildStatus = tr(R.string.running_the_program)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (phase != BuildPhase.FAILED) message = e.message ?: tr(R.string.could_not_run_the_program) }
        }
    }
    /** Compila a versão de publicação para [out], ainda por assinar com a chave final. Devolve falso se o código tiver erros, que ficam no painel. */
    suspend fun buildRelease(out: File, bundle: Boolean = false): Boolean = run(out, if (bundle) "aab" else "publicar", if (bundle) ":app:bundleRelease" else ":app:assembleRelease", tr(R.string.release_version_built))?.success == true
    /** Corre os testes unitários. Cada linha `@T` chega a [each]. Nulo se não chegaram a correr. */
    suspend fun runTests(only: String, each: (String) -> Unit): BuildResult? = run(File(app.cacheDir, "testes.txt"), "testes", ":app:testDebugUnitTest", tr(R.string.tests_finished), only, each)
    private suspend fun run(out: File, mode: String, title: String, done: String, only: String = "", each: ((String) -> Unit)? = null): BuildResult? {
        val p = project ?: return null
        check(phase != BuildPhase.RUNNING) { tr(R.string.wait_for_the_current_build_to_finish) }
        check(toolsReady) { tr(R.string.install_the_build_tools_first) }
        check(!console || mode == "consola") { tr(R.string.a_console_program_runs_in_the_terminal) }
        analyzer.stop()
        phase = BuildPhase.RUNNING; finish(null); steps = emptyList(); buildStatus = tr(R.string.starting_the_compiler)
        output.clear(); executed = 0; reused = 0; say(tr(R.string.executing_tasks_x, title)); say("")
        val b = OfflineBuilder(app).also { offline = it }
        try {
            saveNow()
            val r = withContext(Dispatchers.IO) { b.build(p.root, out, { s, run -> viewModelScope.launch { if (offline === b && phase == BuildPhase.RUNNING) localStep(s, run) } }, { l -> viewModelScope.launch { if (l.startsWith("@T ")) each?.invoke(l) else say(l) } }, mode, only) }
            var tested = false; if (each != null) withContext(Dispatchers.Main) { tested = steps.any { it.name == "correrTestes" } }
            if (!r.success && !tested) { finish(r); panel = Panel.BUILD }
            steps = emptyList(); phase = if (r.success || tested) BuildPhase.IDLE else BuildPhase.FAILED
            buildStatus = if (r.success) done else if (tested) tr(R.string.some_tests_failed) else tr(R.string.build_failed); say(""); say(buildStatus)
            if (r.success || tested) tell(BuildNotice.done(p.name, buildStatus, tr(R.string.tap_to_return_to_forja))) else tellFailed()
            return if (each != null && !tested) null else r
        } catch (e: CancellationException) { b.cancel(); if (offline === b) phase = BuildPhase.IDLE; throw e } catch (e: Exception) { if (offline === b) failed(e); throw e } finally { if (active) startAnalyzer() }
    }
    private fun localStep(s: String, run: Boolean) {
        say("> Tarefa :app:$s" + if (run) "" else tr(R.string.up_to_date_2))
        if (run) executed++ else reused++
        buildStatus = TASKS[s]?.let { tr(it) } ?: s
        steps = steps.map { BuildStep(it.name, "completed", "success") } + BuildStep(s, "in_progress", null)
    }
    /** Saída de compilação, linha a linha, como aparece no painel. */
    val output = mutableStateListOf<String>()
    private var executed = 0
    private var reused = 0
    private fun say(l: String) { output.addAll(l.lines()); if (output.size > 5000) output.removeRange(0, 1000) }
    val progress: Float get() = when { deploying -> 0.85f + installed * 0.0015f; phase == BuildPhase.RUNNING -> (steps.size / 7f).coerceIn(0.03f, 0.8f); else -> 0f }

    fun buildOnline(force: Boolean = false) {
        if (phase == BuildPhase.RUNNING) return
        val p = project ?: return
        if (console) { message = tr(R.string.a_console_program_runs_right_here_in); return }
        if (variant?.name?.let { it != "debug" } == true) { message = tr(R.string.github_builds_the_debug_variant_to_build, variant?.name); return }
        val token = store.token
        if (token == null || store.login.isEmpty()) { askToken = true; return }
        select(Panel.BUILD)
        val errors = tabs.flatMap { it.problems }.count { it.severity == Severity.ERROR }
        phase = BuildPhase.RUNNING; finish(null); steps = emptyList()
        buildStatus = if (errors > 0) tr(R.string.pushing_despite_errors_in_the_editor, errors) else tr(R.string.preparing_to_push)
        offline = null
        val g = GitHub(token).also { github = it }
        buildJob = viewModelScope.launch {
            try {
                saveNow()
                val old = link()
                val repo = old?.repo ?: ("forja-" + p.name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "app" })
                val (sha, _) = withContext(Dispatchers.IO) {
                    g.push(store.login, repo, p.payload(), tr(R.string.build_from_forja), old?.sha, force) { s -> viewModelScope.launch { buildStatus = s } }
                }
                saveLink(Link(repo, sha, sha))
                await(g, store.login, repo, sha); saveLink(Link(repo, sha, null))
            } catch (e: RemoteChanged) { phase = BuildPhase.IDLE; askOverwrite = e.repo; tell(BuildNotice.confirm(p.name, tr(R.string.the_repository_on_github_changed_tap_to))) } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) }
        }
    }
    private fun watch(sha: String) {
        val g = GitHub(store.token ?: return).also { github = it }
        val l = link() ?: return
        phase = BuildPhase.RUNNING; buildStatus = tr(R.string.resuming_the_previous_build)
        buildJob = viewModelScope.launch { try { await(g, store.login, l.repo, sha); saveLink(Link(l.repo, sha, null)) } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) } }
    }
    private suspend fun await(g: GitHub, owner: String, repo: String, sha: String) {
        buildStatus = tr(R.string.waiting_for_github_actions)
        // numa pasta à parte: no lugar do APK feito aqui, a compilação seguinte tomava-o por seu e dizia "sem alterações"
        val p = project ?: return
        val out = withContext(Dispatchers.IO) { p.output("${Variants.APKS}/github/app-debug.apk") }.parentFile!!
        val r = withContext(Dispatchers.IO) { g.await(owner, repo, sha, out) { s -> viewModelScope.launch { if (phase == BuildPhase.RUNNING) { steps = s; buildStatus = s.firstOrNull { it.status == "in_progress" }?.name ?: buildStatus } } } }
        finish(r); phase = if (r.success) BuildPhase.OK else BuildPhase.FAILED
        buildStatus = if (r.success) tr(R.string.apk_ready) else tr(R.string.build_failed)
        if (!r.success) { panel = Panel.BUILD; tellFailed() }
        if (r.success) { say("APK: ${p.name}/${Variants.APKS}/github/app-debug.apk"); install() }
    }
    /** Instala o APK que o GitHub Actions fez do commit atual, no repositório do projeto. Sem repositório, envia o projeto como em [buildOnline]. */
    fun installFromGitHub() {
        if (phase == BuildPhase.RUNNING) return
        val p = project ?: return
        val token = store.token
        if (token == null || store.login.isEmpty()) { askToken = true; return }
        viewModelScope.launch {
            saveNow()
            val sent = try { withContext(Dispatchers.IO) { pt.forja.core.Git(p.root).sent() } } catch (e: CancellationException) { throw e } catch (e: Exception) {
                buildStatus = tr(R.string.could_not_use_github); say(e.message ?: "$e"); return@launch
            }
            if (sent == null) { buildOnline(); return@launch }
            if (phase == BuildPhase.RUNNING) return@launch
            phase = BuildPhase.RUNNING; finish(null); steps = emptyList(); output.clear(); offline = null
            val g = GitHub(token).also { github = it }
            buildJob = viewModelScope.launch { try { await(g, sent.owner, sent.repo, sent.id) } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) } }
        }
    }
    /** O APK do GitHub é o único que traz o motor em dia. [page] abre a página dos APK, para quando não está aberto o projeto da Forja. */
    fun renewEngine(page: () -> Unit) { if (appId == app.packageName) { ask(Panel.BUILD); installFromGitHub() } else page() }
    private fun failed(e: Exception) { noEngine = e is NoEngine; phase = BuildPhase.FAILED; buildStatus = e.message ?: tr(R.string.unknown_error); tellFailed() }
    fun cancelBuild() {
        if (usingGradle) {
            usingGradle = false; buildJob?.cancel(); viewModelScope.launch(Dispatchers.IO) { gradle.cancel() }
            phase = BuildPhase.IDLE; steps = emptyList(); buildStatus = tr(R.string.build_stopped)
            return
        }
        offline?.let { b ->
            offline = null; b.cancel(); buildJob?.cancel()
            phase = BuildPhase.IDLE; steps = emptyList(); buildStatus = tr(R.string.build_stopped)
            return
        }
        github?.cancelled = true; buildJob?.cancel()
        link()?.let { saveLink(Link(it.repo, it.sha, null)) }
        phase = BuildPhase.IDLE; buildStatus = tr(R.string.you_stopped_following_the_build_it_may)
    }
    private companion object {
        /** `> Task :app:compileDebugKotlin UP-TO-DATE` */
        val GRADLE_TASK = Regex("^> Task (:[\\w:\\-]+)(?: (UP-TO-DATE|NO-SOURCE|SKIPPED|FROM-CACHE))?")
        val LIVE = pt.forja.core.Library.LIVE.values.map { it.first }.toSet()
        val TASKS = mapOf("descarregarBibliotecas" to R.string.downloading_libraries, "ksp" to R.string.generating_code_ksp, "bibliotecas" to R.string.preparing_libraries, "otimizar" to R.string.optimizing_with_r8, "compilarTestes" to R.string.compiling_the_tests, "correrTestes" to R.string.running_the_tests, "recursos" to R.string.merging_resources, "compilarKotlin" to R.string.compiling_kotlin, "compilarJava" to R.string.compiling_java, "dex" to R.string.converting_to_dex, "motor" to R.string.building_the_engine, "empacotar" to R.string.packaging_the_apk, "assinar" to R.string.signing_the_apk)
    }

    // ---- app no telemóvel ----

    private val installer = Installer(app)
    var deploying by mutableStateOf(false); private set
    private var installed by mutableIntStateOf(0)
    val appId: String? get() = project?.applicationId()

    // ---- variantes ----

    /** O nome guardado: pode já não existir no Gradle. Para saber qual vale, usar [variant]. */
    private var wanted by mutableStateOf("")
    /** Lidas do texto aberto, para acompanharem o que se escreve no build.gradle.kts. */
    val variants: List<Variant> get() = texts[AppConfig.GRADLE].let { g -> known?.takeIf { it.first == g }?.second ?: (if (g == null || console) emptyList() else Variants.of(g)).also { known = g to it } }
    private var known: Pair<String?, List<Variant>>? = null
    val variant: Variant? get() = variants.takeIf { it.isNotEmpty() }?.let { Variants.pick(it, wanted) }
    fun choose(v: Variant) {
        val p = project ?: return
        if (phase == BuildPhase.RUNNING || deploying) { message = tr(R.string.wait_for_the_current_build_to_finish); return }
        try { Variants.choose(p.root, v.name) } catch (e: java.io.IOException) { message = tr(R.string.could_not_save_your_choice, e.message); return }
        wanted = v.name; finish(null); phase = BuildPhase.IDLE; buildStatus = ""; AppLog.expected = appId
        // entram e saem ficheiros: o compilador tem de voltar a ver o projeto
        tabs.forEach { it.forgetCompiler() }; analyze(0)
    }
    /** Cria um tipo de testes ou um sabor e escolhe-o. */
    fun newVariant(name: String, flavor: Boolean) = io {
        editing.withLock {
            val g = texts[AppConfig.GRADLE] ?: error(tr(R.string.is_missing_x, AppConfig.GRADLE))
            rewrite(mapOf(AppConfig.GRADLE to if (flavor) Variants.addFlavor(g, name) else Variants.addType(g, name)))
            saveNow()
        }
        val now = variant
        (variants.firstOrNull { if (flavor) name in it.flavors && it.type == (now?.type ?: "debug") else it.type == name && it.flavors == now?.flavors } ?: variants.firstOrNull { name in it.flavors || it.type == name })?.let { choose(it); message = tr(R.string.variant_created_and_selected, it.name) }
    }

    /** Só mudou código: a app instalada recebe-o e recomeça, sem instalador. */
    private suspend fun swap(id: String, dex: List<File>) {
        deploying = true
        try { withContext(Dispatchers.IO) { Patch.put(app, id, dex) } } finally { deploying = false }
        say("> Tarefa :app:aplicarCodigo"); say(tr(R.string.applied_to_without_reinstalling, id)); buildStatus = tr(R.string.code_applied)
        // a app pode estar a ser usada: fora da Forja só recomeça quando a pessoa tocar na notificação
        if (away) tell(BuildNotice.done(project?.name ?: id, tr(R.string.new_code_ready), tr(R.string.tap_to_restart_the_app_with_it))) { DebugLink.restart(id) { launchApp() } }
        else if (store.openAfter) DebugLink.restart(id) { launchApp() } else message = tr(R.string.the_new_code_takes_effect_when_you)
    }
    fun install(marker: String? = null) {
        val f = result?.apk ?: return
        val id = appId
        if (id == app.packageName) { installSelf(f); return }
        if (!app.packageManager.canRequestPackageInstalls()) {
            if (away) { later = { install(marker) }; tell(BuildNotice.confirm(project?.name ?: "", tr(R.string.tap_to_allow_forja_to_install_apps))); return }
            message = tr(R.string.allow_forja_to_install_apps_and_build)
            try { app.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: android.content.ActivityNotFoundException) { }
            return
        }
        val name = project?.name ?: id ?: ""
        confirming = false; waiting = false
        deploying = true; installed = 0; buildStatus = tr(R.string.installing_apk); say("> Tarefa :app:instalar")
        AppLog.expected = id
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    installer.install(f, { viewModelScope.launch { installed = it } }, { screen ->
                        if (away) { waiting = true; buildStatus = tr(R.string.the_installation_needs_your_confirmation); later = { confirm(screen) }; tell(BuildNotice.confirm(name, tr(R.string.tap_to_confirm_the_installation))) } else confirm(screen)
                    }) { error ->
                        val gone = away
                        deploying = false; waiting = false; confirming = false; later = null
                        say(error ?: tr(R.string.installed_x, id))
                        if (error == null && id != null && marker != null) Patch.installed(app, id, marker)
                        if (error != null) { buildStatus = error; message = error; if (gone) tell(BuildNotice.failed(name, error, emptyList()).copy(title = tr(R.string.not_installed_x, name))) }
                        else { buildStatus = tr(R.string.installed); if (gone) tell(BuildNotice.done(name, tr(R.string.installed), tr(R.string.tap_to_open_the_app))) { launchApp() } else if (store.openAfter) launchApp() else message = tr(R.string.app_installed) }
                    }
                }
            } catch (e: Exception) { deploying = false; buildStatus = tr(R.string.could_not_install, e.message); say(buildStatus); tell(BuildNotice.failed(name, buildStatus, emptyList()).copy(title = tr(R.string.not_installed_x, name))) }
        }
    }
    /** A Forja por cima de si própria: fica com o instalador do sistema, porque ela fecha a meio e não podia acompanhar nem dizer como correu. */
    private fun installSelf(f: File) {
        viewModelScope.launch {
            try {
                // uma cópia: a pasta do projeto não está ao alcance do instalador e pode mudar entretanto
                val copy = withContext(Dispatchers.IO) { File(app.cacheDir, "apk/forja.apk").also { it.parentFile?.mkdirs(); f.copyTo(it, true) } }
                @Suppress("DEPRECATION") val screen = Intent(Intent.ACTION_INSTALL_PACKAGE)
                    .setDataAndType(androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".files", copy), "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                fun open() {
                    try { app.startActivity(screen); buildStatus = tr(R.string.apk_handed_to_the_system_installer) }
                    catch (e: android.content.ActivityNotFoundException) { buildStatus = tr(R.string.this_phone_has_no_apk_installer); say(buildStatus) }
                }
                say(""); say("> Tarefa :app:instalar"); say(tr(R.string.this_apk_is_forja_itself_confirm_in))
                if (File(project?.root, "builder").isDirectory) say(tr(R.string.it_carries_this_forjas_build_engine_changes))
                if (away) { buildStatus = tr(R.string.the_installation_needs_your_confirmation); later = { open() }; tell(BuildNotice.confirm(project?.name ?: "Forja", tr(R.string.tap_to_open_the_installer))) } else open()
            } catch (e: java.io.IOException) { buildStatus = tr(R.string.could_not_install, e.message); say(buildStatus) }
        }
    }
    fun launchApp() {
        if (console) { build(); return }
        val id = appId ?: return
        AppLog.expected = id; AppLog.crash = null
        if (!installer.launch(id)) message = tr(R.string.the_app_is_not_installed_yet_tap) else select(Panel.LOGCAT)
    }
    fun appDetails() { appId?.let { if (installer.installed(it)) installer.details(it) else message = tr(R.string.the_app_is_not_installed_yet) } }
    fun uninstallApp() { appId?.let { if (installer.installed(it)) installer.uninstall(it) else message = tr(R.string.the_app_is_not_installed_yet) } }

    /** Volta a ler o projeto do disco e reinicia a análise. */
    fun sync(tell: Boolean = true) = io {
        saveNow(); loadTexts()
        for (f in tabs.toList()) { val t = texts[f.path]; if (t == null) closeQuiet(f) else if (!f.dirty && t != f.value.text) { f.value = TextFieldValue(t); f.forgetCompiler() } }
        startAnalyzer(); analyze(0); if (tell) message = tr(R.string.project_synced)
    }
    /** Abre o ficheiro de uma linha de erro: `MainActivity.kt:42` num registo, ou `app/…/X.kt:3:5` na compilação. */
    fun openFromLog(l: String): Boolean { val (p, n) = logTarget(l) ?: return false; openFile(p, n); return true }
    /** Ficheiro do projeto e linha referidos em [l], ou nulo. */
    fun logTarget(l: String): Pair<String, Int>? {
        val m = SOURCE_LINE.find(l) ?: return null
        val p = tree.firstOrNull { it == m.groupValues[1] } ?: tree.firstOrNull { it.endsWith("/" + m.groupValues[1].substringAfterLast('/')) } ?: return null
        return m.groupValues[2].toIntOrNull()?.let { p to it }
    }

    // ---- em segundo plano ----

    /** O ecrã de confirmação do Android está à frente, aberto por nós: a pessoa não saiu. */
    private var confirming = false
    /** O instalador espera que a pessoa volte à Forja. */
    private var waiting by mutableStateOf(false)
    /** Há uma notificação com o resultado que ainda não foi visto. */
    private var unseen by mutableStateOf(false)
    /** O que ficou por fazer até a Forja voltar ao ecrã. */
    private var later: (() -> Unit)? = null
    /** O que fazer só se a pessoa voltar pela notificação. */
    private var tapped: (() -> Unit)? = null
    private val away get() = !active && !confirming
    /** Fechar o ecrã não pode deitar isto fora; ver [Keep]. */
    val working get() = phase == BuildPhase.RUNNING || deploying || unseen || studio.extras.busy

    private fun confirm(screen: Intent) { waiting = false; confirming = true; buildStatus = tr(R.string.installing_apk); app.startActivity(screen) }
    /** Com a Forja à vista não se avisa de nada: está tudo no ecrã. */
    private fun tell(n: BuildNotice, tap: (() -> Unit)? = null) {
        if (!away) return
        unseen = true; tapped = tap
        BuildService.result(app, n)
    }
    private fun tellFailed() {
        val at = buildProblems.filter { it.severity == Severity.ERROR }.firstNotNullOfOrNull { logTarget("${it.file}:${it.line}") }
        // só depois de o ecrã se desenhar: antes disso, o campo de texto podia repor o cursor onde estava
        tell(BuildNotice.failed(project?.name ?: "Forja", buildStatus.takeIf { it != tr(R.string.build_failed) } ?: "", buildProblems), at?.let { (path, line) -> { viewModelScope.launch { delay(250); openFile(path, line) } } })
    }
    private fun forget() { later = null; tapped = null; unseen = false; waiting = false; BuildService.clear(app) }
    /** A Forja está outra vez no ecrã. [followed]: por um toque na notificação. */
    fun arrive(followed: Boolean) {
        val l = later; later = null; unseen = false; BuildService.clear(app)
        // o ecrã pode voltar um instante antes de chegar o toque: [tapped] fica guardado até ele vir
        val t = if (followed) tapped.also { tapped = null } else null
        if (l != null) { tapped = null; l() } else t?.invoke()
    }
    private val notice: BuildNotice? get() {
        val name = project?.name ?: return null
        return if (phase == BuildPhase.RUNNING) BuildNotice.building(name, buildStatus, progress) else if (deploying && !waiting) BuildNotice.installing(name, progress) else null
    }
    override fun onCleared() { BuildService.show(app, null, false) }
    // no fim da classe: lê estado declarado mais acima
    init {
        viewModelScope.launch {
            snapshotFlow { notice to working }.collect { (n, busy) ->
                BuildService.show(app, n, active)
                if (!busy) Keep.release()
                // o Android deita fora atualizações demasiado seguidas
                delay(300)
            }
        }
        // volta ao projeto que estava aberto. Depois de uma falha fica-se na lista: se foi ele a causá-la, a Forja nunca mais abria
        if (!setup && crash == null) store.lastProject?.let { last -> projects.firstOrNull { it.root.path == last } }?.let { open(it) }
        // não se espera por sair do ecrã para guardar os separadores: se o Android matar a Forja, não chega a haver aviso
        viewModelScope.launch { snapshotFlow { project to (tabs.map { it.path } to current?.path) }.collect { delay(500); keepTabs() } }
    }

    fun ideLog(): String = File(app.cacheDir, "analise.log").takeIf { it.exists() }?.readText()?.takeLast(20_000) ?: ""
}
