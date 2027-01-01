package pt.forja.ide

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import pt.forja.core.AppConfig
import pt.forja.core.Assistant
import pt.forja.core.Dependency
import pt.forja.core.Git
import pt.forja.core.Gradle
import pt.forja.core.Libraries
import pt.forja.core.MavenSearch
import pt.forja.core.Recipe
import pt.forja.core.Severity

class TestLine(val result: String, val cls: String, val method: String, val ms: String, val message: String)

/** Bibliotecas, testes, Git e assistente. Os ficheiros do projeto só mudam por [IdeViewModel.rewrite] ou pelo próprio Git. */
class Workbench(private val vm: IdeViewModel, private val app: Application, private val scope: CoroutineScope) {
    var busy by mutableStateOf(false); private set
    /** O que se está a passar numa operação demorada. */
    var progress by mutableStateOf(""); private set

    private fun go(alone: Boolean = false, block: suspend () -> Unit) = scope.launch {
        if (busy) { vm.message = "Espera que a operação anterior termine"; return@launch }
        busy = true; progress = ""
        try { if (alone) vm.editing.withLock { block() } else block() } catch (e: CancellationException) { throw e } catch (e: Exception) { vm.message = e.message ?: e.javaClass.simpleName } finally { busy = false; progress = "" }
    }
    private fun say(s: String) { scope.launch { if (busy) progress = s } }

    fun opened() {
        tests.clear(); status = null; commits = emptyList(); branches = emptyList(); diff = null; missing = false
        chat?.cancel(); turns.clear(); found = null
    }

    // ---- bibliotecas ----

    var found by mutableStateOf<List<MavenSearch.Found>?>(null); private set
    /** Há bibliotecas declaradas que ainda não foram descarregadas. */
    var missing by mutableStateOf(false); private set

    fun check() { scope.launch { missing = state() } }
    private suspend fun state() = withContext(Dispatchers.IO) { val p = vm.project; val kit = vm.tools.installed(); p != null && kit != null && try { Libraries.needed(p.root, kit) && !Libraries.ready(p.root, kit) } catch (_: Exception) { false } }
    fun add(r: Recipe) = go(true) { vm.rewrite(r.apply(vm.allTexts)); vm.message = "${r.title} no projeto"; fetch() }
    fun add(f: MavenSearch.Found, config: String) = go(true) {
        vm.rewrite(mapOf(AppConfig.GRADLE to Gradle.add(vm.allTexts[AppConfig.GRADLE] ?: error("Falta ${AppConfig.GRADLE}"), config, "${f.group}:${f.name}:${f.version}"))); vm.message = "${f.name} no projeto"; fetch()
    }
    fun remove(d: Dependency) = go(true) {
        val t = vm.allTexts[AppConfig.GRADLE] ?: return@go; val n = Gradle.remove(t, d)
        if (n == t) vm.message = "Esta vem do catálogo de versões. Tira-a em app/build.gradle.kts." else vm.rewrite(mapOf(AppConfig.GRADLE to n))
        missing = state()
    }
    fun download() = go { fetch() }
    private suspend fun fetch() {
        vm.saveAll()
        val p = vm.project ?: return
        val kit = vm.tools.installed() ?: run { vm.message = "Instala primeiro as ferramentas de compilação"; return }
        try { withContext(Dispatchers.IO) { OfflineBuilder.libraries(app, p.root, kit, ::say) } } finally { missing = state() }
        // o editor passa a conhecer as classes novas
        vm.startAnalyzer()
    }
    fun search(q: String) = go { found = withContext(Dispatchers.IO) { MavenSearch.search(q) } }

    // ---- testes ----

    val tests = mutableStateListOf<TestLine>()
    fun test(only: String = "") = go {
        tests.clear()
        vm.runTests(only) { l -> l.removePrefix("@T ").split('\t').let { p -> if (p.size >= 5) tests.add(TestLine(p[0], p[1], p[2], p[3], p[4].replace(Regex("\\\\(.)")) { if (it.groupValues[1] == "n") "\n" else it.groupValues[1] })) } }
            ?: run { vm.studio.hide(); vm.message = vm.buildStatus }
    }
    /** Abre a linha do teste que falhou ou, sem ela, o próprio teste. */
    fun openTest(t: TestLine) {
        vm.studio.hide()
        if (t.message.lines().any { l -> l.trim().startsWith("at ") && vm.openFromLog(l) }) return
        val f = vm.allTexts.entries.firstOrNull { "/test/" in it.key && Regex("\\bclass\\s+${Regex.escape(t.cls.substringAfterLast('.'))}\\b").containsMatchIn(it.value) } ?: return
        vm.goTo(f.key, Regex("\\bfun\\s+`?${Regex.escape(t.method)}\\b").find(f.value)?.range?.first ?: 0)
    }

    // ---- git ----

    private val git get() = vm.project?.let { Git(it.root) }
    var hasGit by mutableStateOf(false); private set
    var status by mutableStateOf<Git.Status?>(null); private set
    var commits by mutableStateOf<List<Git.Commit>>(emptyList()); private set
    var branches by mutableStateOf<List<String>>(emptyList()); private set
    /** Título e texto da comparação aberta. */
    var diff by mutableStateOf<Pair<String, String>?>(null)

    fun refresh() = go { load() }
    private suspend fun load() {
        val g = git ?: return
        vm.saveAll()
        val r = withContext(Dispatchers.IO) { if (!g.exists) null else Triple(g.status(), g.log(), g.branches()) }
        hasGit = r != null; status = r?.first; commits = r?.second.orEmpty(); branches = r?.third.orEmpty()
    }
    /** [files] se a operação mexe nos ficheiros do projeto: o editor volta a lê-los. */
    private fun git(files: Boolean = false, f: (Git) -> String?) = go(files) {
        val g = git ?: return@go
        vm.saveAll()
        try { withContext(Dispatchers.IO) { f(g) }?.let { vm.message = it } } finally { if (files) vm.sync(false).join(); load() }
    }
    fun start() = git { it.init(); "Repositório criado neste telemóvel" }
    fun commit(message: String, paths: Collection<String>) = git { it.commit(message, paths, vm.store.gitName, vm.store.gitEmail); "Commit feito" }
    fun discard(path: String) = git(true) { it.discard(path); null }
    fun checkout(name: String, create: Boolean) = git(!create) { it.checkout(name, create); "Ramo $name" }
    fun pull() = git(true) { it.pull(vm.store.token, ::say) }
    fun push() = git { it.push(vm.store.token, ::say); "Enviado" }
    fun remote(url: String) = git { it.setRemote(url.trim()); null }
    fun compare(path: String) = go { diff = path to withContext(Dispatchers.IO) { git!!.diff(path) } }
    fun show(c: Git.Commit) = go { diff = c.message.lines().first() to withContext(Dispatchers.IO) { git!!.show(c.id) } }

    // ---- assistente ----

    val turns = mutableStateListOf<Assistant.Turn>()
    private var chat: Job? = null
    private var client: Assistant? = null
    var thinking by mutableStateOf(false); private set

    fun ask(text: String) {
        val key = vm.store.aiKey ?: return
        if (thinking || text.isBlank()) return
        turns.add(Assistant.Turn(true, text.trim())); thinking = true
        val open = vm.current?.path
        val problems = (vm.tabs.flatMap { it.problems } + vm.otherProblems).filter { it.severity == Severity.ERROR }
        val log = vm.result?.takeIf { !it.success }?.log ?: ""
        chat = scope.launch {
            val a = Assistant(key, vm.store.model).also { client = it }
            try {
                val files = vm.allTexts; val l = turns.toList()
                val r = withContext(Dispatchers.IO) { a.ask(l, Assistant.context(files, open, problems, log)) }
                if (client === a) turns.add(Assistant.Turn(false, r))
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (client === a) { vm.message = e.message ?: "Sem resposta"; turns.removeLastOrNull() } } finally { if (client === a) { thinking = false; client = null } }
        }
    }
    fun stop() { client?.let { c -> client = null; thinking = false; scope.launch(Dispatchers.IO) { c.cancel() } }; if (turns.lastOrNull()?.user == true) turns.removeAt(turns.size - 1) }
    fun apply(l: List<Assistant.Proposal>) = go(true) {
        vm.rewrite(l.associate { it.path to it.code })
        vm.message = if (l.size == 1) "${l[0].path.substringAfterLast('/')} alterado. Dá para anular se estava aberto; senão, está no histórico." else "${l.size} ficheiros alterados"
    }
}
