package pt.forja.core

import org.eclipse.jgit.api.CreateBranchCommand
import org.eclipse.jgit.api.Git as JGit
import org.eclipse.jgit.api.MergeResult
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.diff.RawTextComparator
import org.eclipse.jgit.dircache.DirCacheIterator
import org.eclipse.jgit.lib.BranchTrackingStatus
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.URIish
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.treewalk.EmptyTreeIterator
import org.eclipse.jgit.treewalk.FileTreeIterator
import org.eclipse.jgit.treewalk.filter.PathFilter
import org.eclipse.jgit.util.FS
import java.io.ByteArrayOutputStream
import java.io.File

/** Controlo de versões do projeto, sem o programa `git`. Tudo isto demora: nunca no fio principal. */
class Git(private val root: File) {
    enum class State(val letter: Char, val label: String) { NEW('N', "novo"), CHANGED('M', "mudado"), DELETED('A', "apagado"), CONFLICT('!', "em conflito") }
    class Change(val path: String, val state: State)
    class Status(val branch: String, val changes: List<Change>, val ahead: Int, val behind: Int, val remote: String?, val merging: Boolean)
    class Commit(val id: String, val message: String, val author: String, val time: Long, val parents: Int)

    val exists get() = File(root, ".git").exists()
    private fun <T> open(f: (JGit) -> T): T = JGit.open(root).use(f)
    private fun credentials(url: String?, token: String?) = token?.takeIf { it.isNotEmpty() && github(url) }?.let { UsernamePasswordCredentialsProvider("x-access-token", it) }

    fun init() {
        JGit.init().setDirectory(root).setInitialBranch("main").call().use { setup(it) }
        val i = File(root, ".gitignore"); if (!i.exists()) i.writeText(Templates.IGNORE)
    }
    private fun setup(g: JGit) {
        // a memória partilhada do Android não guarda permissões: sem isto, tudo aparecia como mudado
        g.repository.config.apply { setBoolean("core", null, "filemode", false); save() }
        // o histórico local da Forja nunca entra no repositório
        val x = File(g.repository.directory, "info/exclude"); x.parentFile!!.mkdirs()
        if (!x.exists() || ".forja/" !in x.readText()) x.appendText("\n.forja/\n")
    }

    fun status(): Status = open { g ->
        setup(g)
        val s = g.status().call(); val r = g.repository
        val m = java.util.TreeMap<String, State>()
        (s.untracked + s.added).forEach { m[it] = State.NEW }; (s.modified + s.changed).forEach { if (m[it] != State.NEW) m[it] = State.CHANGED }; (s.missing + s.removed).forEach { m[it] = State.DELETED }; s.conflicting.forEach { m[it] = State.CONFLICT }
        val t = try { BranchTrackingStatus.of(r, r.branch) } catch (_: java.io.IOException) { null }
        val never = if (t == null && r.resolve(Constants.HEAD) != null) g.log().setMaxCount(500).call().count() else 0
        Status(r.branch ?: "main", m.map { Change(it.key, it.value) }, t?.aheadCount ?: never, t?.behindCount ?: 0, url(g), r.repositoryState.name.startsWith("MERGING"))
    }
    private fun url(g: JGit) = g.repository.config.getString("remote", "origin", "url")

    /** Grava só os ficheiros em [paths]. */
    fun commit(message: String, paths: Collection<String>, name: String, email: String): String = open { g ->
        require(message.isNotBlank()) { "Escreve o que mudou" }
        require(paths.isNotEmpty()) { "Escolhe pelo menos um ficheiro" }
        val s = g.status().call()
        require(paths.none { p -> p in s.conflicting && CONFLICT.containsMatchIn(File(root, p).takeIf { it.exists() }?.readText() ?: "") }) { "Ainda há conflitos por resolver: procura por <<<<<<< nos ficheiros" }
        // o que já estava preparado e não foi escolhido fica de fora
        val head = g.repository.resolve(Constants.HEAD) != null
        if (head && !g.repository.repositoryState.name.startsWith("MERGING")) g.reset().setMode(ResetCommand.ResetType.MIXED).call()
        val (gone, here) = paths.partition { !File(root, it).exists() }
        if (here.isNotEmpty()) g.add().apply { here.forEach { addFilepattern(it) } }.call()
        if (gone.isNotEmpty()) g.rm().setCached(true).apply { gone.forEach { addFilepattern(it) } }.call()
        val who = PersonIdent(name.ifBlank { "Forja" }, email.ifBlank { "forja@localhost" })
        g.commit().setMessage(message.trim()).setAuthor(who).setCommitter(who).setSign(false).call().name
    }

    fun log(max: Int = 100): List<Commit> = open { g ->
        if (g.repository.resolve(Constants.HEAD) == null) emptyList() else g.log().setMaxCount(max).call().map { Commit(it.name, it.fullMessage.trim(), it.authorIdent.name, it.commitTime * 1000L, it.parentCount) }
    }

    private fun format(g: JGit, f: (DiffFormatter) -> Unit): String {
        val o = ByteArrayOutputStream()
        DiffFormatter(o).use { it.setRepository(g.repository); it.setDiffComparator(RawTextComparator.DEFAULT); it.isDetectRenames = true; f(it) }
        return o.toString("UTF-8").let { if (it.length > MAX) it.take(MAX) + "\n(continua)" else it }
    }
    private fun tree(g: JGit, id: String) = CanonicalTreeParser().apply { val t = g.repository.resolve("$id^{tree}"); g.repository.newObjectReader().use { reset(it, t) } }
    /** O que mudou num ficheiro desde o último commit. */
    fun diff(path: String): String = open { g ->
        val head = g.repository.resolve(Constants.HEAD)
        format(g) { it.setPathFilter(PathFilter.create(path)); it.format(if (head == null) EmptyTreeIterator() else tree(g, head.name), FileTreeIterator(g.repository)) }
    }
    fun show(id: String): String = open { g -> RevWalk(g.repository).use { w -> val c = w.parseCommit(g.repository.resolve(id)); format(g) { it.format(if (c.parentCount == 0) EmptyTreeIterator() else tree(g, c.getParent(0).name), tree(g, id)) } } }

    /** Volta à versão do último commit. Um ficheiro novo é apagado. */
    fun discard(path: String) { open { g ->
        val head = g.repository.resolve(Constants.HEAD)
        val known = head != null && org.eclipse.jgit.treewalk.TreeWalk.forPath(g.repository, path, g.repository.resolve("HEAD^{tree}"))?.also { it.close() } != null
        if (head != null) g.reset().addPath(path).call()
        if (known) g.checkout().setStartPoint("HEAD").addPath(path).call() else File(root, path).let { f -> require(f.canonicalPath.startsWith(root.canonicalPath + File.separator)); f.delete() }
    } }

    fun branches(): List<String> = open { g -> (g.branchList().call().map { it.name.removePrefix("refs/heads/") } + g.branchList().setListMode(org.eclipse.jgit.api.ListBranchCommand.ListMode.REMOTE).call().filter { !it.name.endsWith("/HEAD") }.map { it.name.removePrefix("refs/remotes/origin/") }).distinct().sorted() }
    fun checkout(name: String, create: Boolean = false) { open { g ->
        if (create) { require(org.eclipse.jgit.lib.Repository.isValidRefName("refs/heads/$name")) { "Nome inválido" }; require(g.repository.resolve(Constants.HEAD) != null) { "Faz primeiro um commit" } }
        val here = g.repository.findRef("refs/heads/$name") != null
        val c = g.checkout().setName(name).setCreateBranch(create || !here)
        if (!create && !here) c.setStartPoint("origin/$name").setUpstreamMode(CreateBranchCommand.SetupUpstreamMode.TRACK)
        try { c.call() } catch (e: org.eclipse.jgit.api.errors.CheckoutConflictException) { throw IllegalStateException("Faz primeiro um commit: a troca apagava o que mudaste em " + e.conflictingPaths.orEmpty().joinToString { it.substringAfterLast('/') }) }
    } }
    fun setRemote(url: String) { require(Regex("https://[^\\s@]+").matches(url)) { "Usa o endereço https:// do repositório, sem utilizador nem palavra-passe" }; open { g ->
        if (url(g) == null) g.remoteAdd().setName("origin").setUri(URIish(url)).call() else g.remoteSetUrl().setRemoteName("origin").setRemoteUri(URIish(url)).call()
    } }

    fun push(token: String?, progress: (String) -> Unit = {}) { open { g ->
        val u = requireNotNull(url(g)) { "Este projeto ainda não tem repositório remoto" }; val b = g.repository.branch
        val l = remote { g.push().setRemote("origin").add(b).setCredentialsProvider(credentials(u, token)).setProgressMonitor(Monitor(progress)).setTimeout(60).call() }
        for (r in l) for (x in r.remoteUpdates) when (x.status) {
            RemoteRefUpdate.Status.OK, RemoteRefUpdate.Status.UP_TO_DATE -> {}
            RemoteRefUpdate.Status.REJECTED_NONFASTFORWARD -> throw IllegalStateException("O repositório tem alterações que ainda não recebeste. Recebe-as primeiro.")
            else -> throw IllegalStateException("O servidor recusou: ${x.message ?: x.status}")
        }
        g.repository.config.apply { setString("branch", b, "remote", "origin"); setString("branch", b, "merge", "refs/heads/$b"); save() }
    } }

    /** Recebe e junta. Devolve o que aconteceu, para mostrar. */
    fun pull(token: String?, progress: (String) -> Unit = {}): String = open { g ->
        val u = requireNotNull(url(g)) { "Este projeto ainda não tem repositório remoto" }
        val r = try { remote { g.pull().setRemote("origin").setRemoteBranchName(g.repository.branch).setCredentialsProvider(credentials(u, token)).setProgressMonitor(Monitor(progress)).setTimeout(60).call() } } catch (e: org.eclipse.jgit.api.errors.CheckoutConflictException) { throw IllegalStateException("Faz primeiro um commit: receber apagava o que mudaste em " + e.conflictingPaths.orEmpty().joinToString { it.substringAfterLast('/') }) }
        when (r.mergeResult?.mergeStatus) {
            MergeResult.MergeStatus.ALREADY_UP_TO_DATE -> "Já estava tudo atualizado"
            MergeResult.MergeStatus.CONFLICTING -> "Há conflitos em " + r.mergeResult.conflicts.keys.joinToString { it.substringAfterLast('/') } + ". Escolhe a versão certa e faz commit."
            MergeResult.MergeStatus.CHECKOUT_CONFLICT, MergeResult.MergeStatus.FAILED -> throw IllegalStateException("Faz primeiro um commit: receber apagava o que mudaste")
            else -> "Alterações recebidas"
        }
    }

    private class Monitor(val say: (String) -> Unit) : ProgressMonitor {
        private var total = 0; private var done = 0; private var title = ""; private var shown = -1
        override fun start(n: Int) {}
        override fun beginTask(t: String, n: Int) { title = LABELS.entries.firstOrNull { t.contains(it.key, true) }?.value ?: "A trabalhar"; total = n; done = 0; shown = -1; say(title) }
        override fun update(n: Int) { done += n; if (total > 0) { val p = done * 100 / total; if (p != shown) { shown = p; say("$title $p%") } } }
        override fun endTask() {}
        override fun isCancelled() = Thread.currentThread().isInterrupted
    }

    companion object {
        private const val MAX = 200_000
        private val CONFLICT = Regex("(?m)^<<<<<<< ")
        private val LABELS = mapOf("Receiving" to "A receber", "Resolving" to "A organizar", "Writing" to "A enviar", "Counting" to "A contar", "Finding" to "A preparar", "Updating" to "A atualizar", "Checking out" to "A extrair")
        private fun github(url: String?) = url != null && Regex("https://(www\\.)?github\\.com/.+").matches(url)
        /** Pasta para a configuração do JGit: a de origem não existe no Android. */
        fun home(dir: File) { FS.DETECTED.setUserHome(dir) }
        private fun <T> remote(f: () -> T): T = try { f() } catch (e: org.eclipse.jgit.api.errors.TransportException) {
            val m = e.message ?: ""
            throw IllegalStateException(when {
                "not authorized" in m || "Authentication" in m || "authentication" in m -> "O GitHub recusou o acesso. Confirma que o token pode ler e escrever neste repositório."
                "not found" in m -> "O repositório não existe ou o token não o pode ver"
                generateSequence<Throwable>(e) { it.cause }.any { it is java.net.UnknownHostException } -> "Sem ligação à Internet"
                else -> m
            }, e)
        }

        fun clone(url: String, to: File, token: String?, progress: (String) -> Unit = {}) {
            val u = url.trim().removeSuffix("/").let { if (Regex("[\\w.-]+/[\\w.-]+").matches(it)) "https://github.com/$it" else it }
            require(Regex("(https://[^\\s@]+|file:.+)").matches(u)) { "Usa o endereço https:// do repositório, ou dono/nome do GitHub" }
            try {
                remote { JGit.cloneRepository().setURI(u).setDirectory(to).setProgressMonitor(Monitor(progress)).setTimeout(60).setCredentialsProvider(token?.takeIf { it.isNotEmpty() && github(u) }?.let { UsernamePasswordCredentialsProvider("x-access-token", it) }).call() }.use { Git(to).setup(it) }
            } catch (e: Exception) { to.deleteRecursively(); throw e }
        }
    }
}
