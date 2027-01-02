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
import kotlinx.coroutines.delay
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
        if (busy) { vm.message = tr(R.string.wait_for_the_previous_operation_to_finish); return@launch }
        busy = true; progress = ""
        try { if (alone) vm.editing.withLock { block() } else block() } catch (e: CancellationException) { throw e } catch (e: Exception) { vm.message = e.message ?: e.javaClass.simpleName } finally { busy = false; progress = "" }
    }
    private fun say(s: String) { scope.launch { if (busy) progress = s } }

    fun opened() {
        tests.clear(); forgetGit(); missing = false
        stop(); chat?.cancel(); turns.clear(); unanswered = null; found = null
    }

    // ---- bibliotecas ----

    var found by mutableStateOf<List<MavenSearch.Found>?>(null); private set
    /** Há bibliotecas declaradas que ainda não foram descarregadas. */
    var missing by mutableStateOf(false); private set

    fun check() { scope.launch { missing = state() } }
    private suspend fun state() = withContext(Dispatchers.IO) { val p = vm.project; val kit = vm.tools.installed(); p != null && kit != null && try { Libraries.needed(p.root, kit) && !Libraries.ready(p.root, kit) } catch (_: Exception) { false } }
    fun add(r: Recipe) = go(true) { vm.rewrite(r.apply(vm.allTexts)); vm.message = tr(R.string.in_the_project_2, r.title); fetch() }
    fun add(f: MavenSearch.Found, config: String) = go(true) {
        vm.rewrite(mapOf(AppConfig.GRADLE to Gradle.add(vm.allTexts[AppConfig.GRADLE] ?: error(tr(R.string.is_missing_x, AppConfig.GRADLE)), config, "${f.group}:${f.name}:${f.version}"))); vm.message = tr(R.string.in_the_project_2, f.name); fetch()
    }
    fun remove(d: Dependency) = go(true) {
        val t = vm.allTexts[AppConfig.GRADLE] ?: return@go; val n = Gradle.remove(t, d)
        if (n == t) vm.message = tr(R.string.this_one_comes_from_the_version_catalog) else vm.rewrite(mapOf(AppConfig.GRADLE to n))
        missing = state()
    }
    fun download() = go { fetch() }
    private suspend fun fetch() {
        vm.saveAll()
        val p = vm.project ?: return
        val kit = vm.tools.installed() ?: run { vm.message = tr(R.string.install_the_build_tools_first); return }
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

    private val git get() = vm.project?.let { Git(it.root, vm.store.gitName, vm.store.gitEmail) }
    var hasGit by mutableStateOf(false); private set
    var status by mutableStateOf<Git.Status?>(null); private set
    /** O histórico do ramo, também com o que está no servidor por receber. O commit atual é [last]. */
    var commits by mutableStateOf<List<Git.Commit>>(emptyList()); private set
    /** O commit onde o projeto está. */
    var last by mutableStateOf<Git.Commit?>(null); private set
    /** Quando se viu o servidor pela última vez (0 se ainda não), e porque não se conseguiu ver. */
    var seen by mutableStateOf(0L); private set
    var trouble by mutableStateOf<String?>(null); private set
    /** A perguntar ao servidor, em segundo plano: o resto continua a poder usar-se. */
    var seeking by mutableStateOf(false); private set
    private var seeker: Job? = null
    /** O histórico de [onlyPath] ou de [onlyBranch], quando se escolheu um. */
    private var narrow by mutableStateOf<List<Git.Commit>?>(null)
    val shown get() = narrow ?: commits
    var onlyPath by mutableStateOf<String?>(null); private set
    var onlyBranch by mutableStateOf<String?>(null); private set
    private var limit by mutableStateOf(PAGE)
    val more get() = shown.size >= limit
    var branches by mutableStateOf<List<Git.Branch>>(emptyList()); private set
    var stashes by mutableStateOf<List<Git.Stash>>(emptyList()); private set
    var tags by mutableStateOf<List<Git.Tag>>(emptyList()); private set
    var remotes by mutableStateOf<List<Git.Remote>>(emptyList()); private set
    /** Título e texto da comparação aberta. */
    var diff by mutableStateOf<Pair<String, String>?>(null)
    var blame by mutableStateOf<Pair<String, List<Git.Blame>>?>(null)
    /** Mensagem do próximo commit: fica ao fechar o menu para ver um ficheiro. */
    var draft by mutableStateOf("")
    /** Nome do remoto novo, à espera do endereço. */
    var naming by mutableStateOf<String?>(null)

    /** Porque falhou a última operação do Git: fica à vista no painel até se fechar ou outra correr bem. */
    var failed by mutableStateOf<String?>(null)

    private fun forgetGit() {
        failed = null
        seeker?.cancel(); seeker = null; seeking = false; seen = 0; trouble = null
        hasGit = false; status = null; commits = emptyList(); last = null; narrow = null; onlyPath = null; onlyBranch = null; limit = PAGE
        branches = emptyList(); stashes = emptyList(); tags = emptyList(); remotes = emptyList(); diff = null; blame = null; naming = null; draft = ""
    }
    private class Loaded(val status: Git.Status, val last: Git.Commit?, val commits: List<Git.Commit>, val narrow: List<Git.Commit>?, val branches: List<Git.Branch>, val stashes: List<Git.Stash>, val tags: List<Git.Tag>, val remotes: List<Git.Remote>)
    fun refresh() = go { load() }
    /** Ao abrir o Git: mostra logo o que há no telemóvel e, se já passou um bocado, pergunta ao servidor. */
    fun peek() { scope.launch { if (!busy) refresh().join(); if (System.currentTimeMillis() - seen > FRESH) seek(false) } }
    /** O botão Atualizar: pergunta sempre ao servidor. */
    fun reload() { scope.launch { if (!busy) refresh().join(); seek(true) } }
    private fun seek(asked: Boolean) {
        val p = vm.project; val g = git
        if (p == null || g == null || remotes.isEmpty() || seeker?.isActive == true) return
        seeking = true
        seeker = scope.launch {
            try {
                val n = withContext(Dispatchers.IO) { g.news(vm.store.token, seconds = 20) }
                seen = System.currentTimeMillis(); trouble = null
                if (n > 0) { while (busy) delay(200); refresh().join() } else if (asked) vm.message = tr(R.string.the_history_is_up_to_date)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { trouble = e.message ?: tr(R.string.could_not_check_the_server); if (asked) vm.message = trouble }
            finally { if (vm.project === p) seeking = false }
        }
    }
    private suspend fun load() {
        val g = git ?: return
        vm.saveAll()
        val n = limit; val path = onlyPath
        val r = withContext(Dispatchers.IO) {
            if (!g.exists) null else {
                val b = g.allBranches(); val from = onlyBranch?.takeIf { x -> b.any { it.name == x && !it.current } }
                Loaded(g.status(), g.log(1).firstOrNull(), g.log(n, server = true), if (path == null && from == null) null else g.log(n, path, from, server = true), b, g.stashes(), g.tags(), g.remotes())
            }
        }
        if (r == null) { forgetGit(); return }
        if (onlyBranch != null && r.branches.none { it.name == onlyBranch && !it.current }) onlyBranch = null
        hasGit = true; status = r.status; last = r.last; commits = r.commits; narrow = r.narrow; branches = r.branches; stashes = r.stashes; tags = r.tags; remotes = r.remotes
    }
    private suspend fun attempt(g: Git, f: (Git) -> String?) {
        failed = null
        try { withContext(Dispatchers.IO) { f(g) }?.let { vm.message = it } } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = e.message ?: e.javaClass.simpleName; throw e }
    }
    /** [files] se a operação mexe nos ficheiros do projeto: o editor volta a lê-los. */
    private fun git(files: Boolean = false, f: (Git) -> String?) = go(files) {
        val g = git ?: return@go
        vm.saveAll()
        try { attempt(g, f) } finally { if (files) vm.sync(false).join(); load() }
    }
    /** Fala com o servidor. Espera pelo [seeker], para não mexerem os dois nos mesmos ramos. */
    private fun online(files: Boolean = false, f: (Git) -> String?) = go(files) {
        val g = git ?: return@go
        vm.saveAll(); if (seeker?.isActive == true) { progress = tr(R.string.checking_the_server); seeker?.join() }
        try { attempt(g, f); seen = System.currentTimeMillis(); trouble = null } finally { if (files) vm.sync(false).join(); load() }
    }
    /** Preparar não muda o histórico: só se volta a ler o estado. */
    private fun prepare(f: (Git) -> String?) = go {
        val g = git ?: return@go
        vm.saveAll()
        try { attempt(g, f) } finally { status = withContext(Dispatchers.IO) { g.status() } }
    }
    fun start() = git { it.init(); tr(R.string.repository_created_on_this_phone) }

    fun stage(paths: List<String>) = prepare { it.stage(paths); null }
    fun stageAll() = prepare { val n = it.stageAll(); if (n == 1) tr(R.string.one_file_staged) else tr(R.string.files_staged_x, n) }
    fun unstage(paths: List<String>) = prepare { it.unstage(paths); null }
    fun ignore(path: String) = git(true) { it.ignore(path); tr(R.string.is_now_ignored, path.substringAfterLast('/')) }
    fun commit(message: String, paths: Collection<String>) = git { it.commit(message, paths, vm.store.gitName, vm.store.gitEmail); tr(R.string.committed) }
    /** [done] só corre se o commit ficou feito: assim a mensagem escrita nunca se perde. */
    fun commitStaged(message: String, amend: Boolean, push: Boolean, done: () -> Unit): Job {
        val f = { g: Git ->
            g.commitStaged(message, amend); scope.launch { done() }
            if (push) { g.push(vm.store.token, progress = ::say); tr(R.string.committed_and_pushed) } else if (amend) tr(R.string.commit_amended) else tr(R.string.committed)
        }
        return if (push) online(f = f) else git(f = f)
    }
    fun discard(path: String) = git(true) { it.discard(path); null }
    fun discardAll() = git(true) { it.discardAll(); tr(R.string.everything_is_as_in_the_last_commit) }
    fun stash(message: String) = git(true) { it.stash(message); tr(R.string.stashed) }
    fun unstash(index: Int, drop: Boolean) = git(true) { it.unstash(index, drop); tr(R.string.changes_restored) }
    fun dropStash(index: Int) = git { it.dropStash(index); null }

    fun resolve(path: String, mine: Boolean) = git(true) { it.resolve(path, mine); null }
    fun proceed(skip: Boolean) = git(true) { it.proceed(skip) }
    fun abort() = git(true) { it.abort(); tr(R.string.operation_cancelled) }

    /** Escolhe que histórico se vê: o de um ficheiro, o de um ramo ou, sem nada, o do ramo atual. */
    fun look(path: String? = null, branch: String? = null) {
        if (busy) { vm.message = tr(R.string.wait_for_the_previous_operation_to_finish); return }
        onlyPath = path; onlyBranch = branch?.takeIf { b -> branches.none { it.name == b && it.current } }; limit = PAGE; refresh()
    }
    fun older() { if (!busy) { limit += PAGE; refresh() } }
    fun revert(id: String) = git(true) { it.revert(id) }
    fun pick(id: String) = git(true) { it.pick(id) }
    fun undo() = git { it.undo(); tr(R.string.the_changes_from_that_commit_are_staged) }
    fun reset(id: String, mode: Git.Reset) = git(true) { it.reset(id, mode); tr(R.string.branch_at_x, id.take(7)) }
    fun tag(name: String, id: String) = git { it.tag(name, id); tr(R.string.tag_created_x, name) }
    fun deleteTag(name: String) = git { it.deleteTag(name); null }
    fun pushTags() = online { it.pushTags(vm.store.token, ::say); tr(R.string.tags_pushed) }

    fun checkout(name: String, create: Boolean) = git(!create) { it.checkout(name, create); tr(R.string.branch_x, name) }
    fun branchAt(name: String, id: String) = git(true) { it.branchAt(name, id); tr(R.string.branch_x, name) }
    fun merge(name: String) = git(true) { it.merge(name) }
    fun rebase(name: String) = git(true) { it.rebase(name) }
    fun renameBranch(old: String, new: String) = git { it.renameBranch(old, new); null }
    fun deleteBranch(name: String, force: Boolean) = git { it.deleteBranch(name, force); tr(R.string.branch_deleted_x, name) }
    fun deleteRemoteBranch(name: String) = online { it.deleteRemoteBranch(name, vm.store.token); tr(R.string.deleted_from_the_server, name) }

    fun pull(rebase: Boolean) = online(true) { it.pull(vm.store.token, rebase, ::say) }
    fun push(force: Boolean) = online { it.push(vm.store.token, force, ::say); tr(R.string.pushed) }
    fun news() = online { it.fetch(vm.store.token, ::say) }
    fun remote(url: String, name: String) = git { it.setRemote(url, name); null }
    fun removeRemote(name: String) = git { it.removeRemote(name); null }

    fun compare(path: String, staged: Boolean? = null) = go { diff = path to withContext(Dispatchers.IO) { git!!.let { if (staged == null) it.diff(path) else it.diff(path, staged) } } }
    fun show(c: Git.Commit) = go { diff = c.message.lines().first() to withContext(Dispatchers.IO) { git!!.show(c.id) } }
    fun show(t: Git.Tag) = go { diff = t.name to withContext(Dispatchers.IO) { git!!.show(t.commit) } }
    fun show(s: Git.Stash) = go { diff = s.message to withContext(Dispatchers.IO) { git!!.showStash(s.index) } }
    fun blame(path: String) = go { blame = path to withContext(Dispatchers.IO) { git!!.blame(path) } }
    fun openIgnore() { vm.studio.hide(); vm.openFile(".gitignore") }

    // ---- assistente ----

    val turns = mutableStateListOf<Assistant.Turn>()
    private var chat: Job? = null
    private var client: Assistant? = null
    var thinking by mutableStateOf(false); private set

    /** O que já chegou da resposta em curso. */
    var live by mutableStateOf(""); private set
    /** Porque é que a última pergunta ficou sem resposta. Mostra-se na conversa: o aviso de baixo fica tapado pelo menu. */
    var unanswered by mutableStateOf<String?>(null); private set

    fun ask(text: String) {
        if (thinking || text.isBlank()) return
        turns.add(Assistant.Turn(true, text.trim())); answer()
    }
    /** Volta a fazer a última pergunta. */
    fun retry() { if (!thinking && turns.lastOrNull()?.user == true) answer() }

    private fun answer() {
        val key = vm.store.aiKey ?: run { unanswered = tr(R.string.could_not_read_the_api_key_tap); return }
        thinking = true; live = ""; unanswered = null
        val open = vm.current?.path
        val problems = (vm.tabs.flatMap { it.problems } + vm.otherProblems).filter { it.severity == Severity.ERROR }
        val log = vm.result?.takeIf { !it.success }?.log ?: ""
        val a = Assistant(key, vm.store.model).also { client = it }
        chat = scope.launch {
            try {
                val files = vm.allTexts; val l = turns.toList()
                val r = withContext(Dispatchers.IO) { a.ask(l, Assistant.context(files, open, problems, log)) { s -> scope.launch { if (client === a) live = s } } }
                if (client === a) turns.add(Assistant.Turn(false, r))
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (client === a) unanswered = e.message ?: tr(R.string.no_answer_x, e.javaClass.simpleName) } finally { if (client === a) { thinking = false; client = null; live = "" } }
        }
    }
    fun stop() {
        val c = client ?: return
        client = null; thinking = false; live = ""; unanswered = tr(R.string.you_stopped_the_answer)
        scope.launch(Dispatchers.IO) { c.cancel() }
    }
    fun apply(l: List<Assistant.Proposal>) = go(true) {
        vm.rewrite(l.associate { it.path to it.code })
        vm.message = if (l.size == 1) tr(R.string.changed_you_can_undo_it_if_it, l[0].path.substringAfterLast('/')) else tr(R.string.files_changed_x, l.size)
    }

    private companion object { const val PAGE = 100; const val FRESH = 60_000L }
}
