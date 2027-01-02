package pt.forja.core

import org.eclipse.jgit.api.CreateBranchCommand
import org.eclipse.jgit.api.Git as JGit
import org.eclipse.jgit.api.CheckoutCommand
import org.eclipse.jgit.api.CherryPickResult
import org.eclipse.jgit.api.ListBranchCommand
import org.eclipse.jgit.api.MergeResult
import org.eclipse.jgit.api.RebaseCommand
import org.eclipse.jgit.api.RebaseResult
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.diff.RawTextComparator
import org.eclipse.jgit.dircache.DirCacheIterator
import org.eclipse.jgit.lib.BranchTrackingStatus
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.transport.RefLeaseSpec
import org.eclipse.jgit.transport.RefSpec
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
class Git(private val root: File, private val name: String = "", private val email: String = "") {
    enum class State(val letter: Char, val label: String) { NEW('N', "novo"), CHANGED('M', "mudado"), DELETED('A', "apagado"), CONFLICT('!', "em conflito") }
    class Change(val path: String, val state: State)
    class Status(val branch: String, val changes: List<Change>, val ahead: Int, val behind: Int, val remote: String?, val merging: Boolean,
        /** O que já está preparado para o próximo commit e o que ainda não está. O mesmo ficheiro pode aparecer nos dois. */
        val staged: List<Change> = emptyList(), val unstaged: List<Change> = emptyList(), val doing: Doing? = null, val tracked: Boolean = false) {
        private fun files(staged: List<Change>, unstaged: List<Change>, changes: List<Change> = this.changes) = Status(branch, changes, ahead, behind, remote, merging, staged, unstaged, doing, tracked)
        /** O ramo deste, com os ficheiros de [o]. */
        fun with(o: Status) = files(o.staged, o.unstaged, o.changes)
        /** Como fica depois de preparar ([on]) ou tirar [paths], para mostrar sem esperar pelo Git. Um conflito só ele sabe se está resolvido. */
        fun moved(paths: Collection<String>, on: Boolean): Status {
            val go = (if (on) unstaged else staged).filter { it.path in paths && it.state != State.CONFLICT }; val names = go.mapTo(HashSet()) { it.path }
            val here = (if (on) staged else unstaged); val known = here.associateBy { it.path }
            // um ficheiro novo que voltou a mudar continua a ser novo
            val to = (here.filter { it.path !in names } + go.map { c -> if (known[c.path]?.state == State.NEW && c.state == State.CHANGED) known.getValue(c.path) else c }).sortedBy { it.path }
            val from = (if (on) unstaged else staged).filter { it.path !in names }
            return if (on) files(to, from) else files(from, to)
        }
    }
    /** Operação que parou a meio por causa de conflitos. */
    enum class Doing(val label: String) { MERGE("Junção"), REBASE("Reaplicação de commits"), PICK("Cópia de commit"), REVERT("Anulação de commit") }
    class Commit(val id: String, val message: String, val author: String, val time: Long, val parents: Int, val refs: List<String> = emptyList(), val side: Side = Side.BOTH)
    /** Onde está um commit: nos dois lados, só no servidor ([IN], por receber) ou só aqui ([OUT], por enviar). */
    enum class Side { BOTH, IN, OUT }
    class Branch(val name: String, val remote: Boolean, val current: Boolean, val message: String, val time: Long, val ahead: Int, val behind: Int, val merged: Boolean)
    class Remote(val name: String, val url: String)
    class Stash(val index: Int, val message: String, val time: Long)
    class Tag(val name: String, val commit: String)
    class Blame(val commit: String?, val author: String, val time: Long, val text: String)
    enum class Reset(val label: String, val about: String) {
        SOFT("Manter tudo preparado", "Os commits desaparecem e as mudanças deles ficam prontas para um commit novo."),
        MIXED("Manter os ficheiros", "Os commits desaparecem e os ficheiros ficam como estão, por preparar."),
        HARD("Apagar tudo o que veio depois", "Os ficheiros voltam a esse commit. O que não estiver noutro ramo perde-se.")
    }

    val exists get() = File(root, ".git").exists()
    private fun <T> open(f: (JGit) -> T): T = JGit.open(root).use(f)
    private fun credentials(url: String?, token: String?) = token?.takeIf { it.isNotEmpty() && github(url) }?.let { UsernamePasswordCredentialsProvider("x-access-token", it) }

    fun init() {
        JGit.init().setDirectory(root).setInitialBranch("main").call().use { setup(it) }
        val i = File(root, ".gitignore"); if (!i.exists()) i.writeText(Templates.IGNORE)
    }
    private fun setup(g: JGit) {
        // a memória partilhada do Android não guarda permissões: sem isto, tudo aparecia como mudado
        // só grava se for preciso: isto também corre ao ler, e a configuração não pode ser escrita por dois ao mesmo tempo
        g.repository.config.apply { if (getBoolean("core", null, "filemode", true)) { setBoolean("core", null, "filemode", false); save() } }
        // o histórico local da Forja nunca entra no repositório
        val x = File(g.repository.directory, "info/exclude"); x.parentFile!!.mkdirs()
        if (!x.exists() || ".forja/" !in x.readText()) x.appendText("\n.forja/\n")
    }

    /** O ramo e a distância ao servidor, sem percorrer os ficheiros do projeto: é imediato. */
    fun glance(): Status = open { g -> head(g) }
    private fun head(g: JGit): Status {
        val r = g.repository
        val t = try { BranchTrackingStatus.of(r, r.branch) } catch (_: java.io.IOException) { null }
        val never = if (t == null && r.resolve(Constants.HEAD) != null) g.log().setMaxCount(500).call().count() else 0
        return Status(branch(g), emptyList(), t?.aheadCount ?: never, t?.behindCount ?: 0, url(g, home(g)), r.repositoryState.name.startsWith("MERGING"), doing = doing(g), tracked = t != null)
    }
    fun status(): Status = open { g ->
        setup(g)
        val s = g.status().call()
        val m = java.util.TreeMap<String, State>()
        (s.untracked + s.added).forEach { m[it] = State.NEW }; (s.modified + s.changed).forEach { if (m[it] != State.NEW) m[it] = State.CHANGED }; (s.missing + s.removed).forEach { m[it] = State.DELETED }; s.conflicting.forEach { m[it] = State.CONFLICT }
        fun l(vararg x: Pair<Set<String>, State>) = x.flatMap { (p, st) -> p.map { Change(it, st) } }.sortedBy { it.path }
        val h = head(g)
        Status(
            h.branch, m.map { Change(it.key, it.value) }, h.ahead, h.behind, h.remote, h.merging,
            l(s.added to State.NEW, s.changed to State.CHANGED, s.removed to State.DELETED),
            l(s.untracked to State.NEW, s.modified - s.conflicting to State.CHANGED, s.missing - s.conflicting to State.DELETED, s.conflicting to State.CONFLICT), h.doing, h.tracked
        )
    }
    /** Um commit que já está num repositório do GitHub. */
    class Sent(val owner: String, val repo: String, val id: String)
    /** O commit atual, se o projeto tem um repositório no GitHub; senão, null. Falha se aqui houver trabalho que lá não está. */
    fun sent(): Sent? {
        if (!exists) return null
        val s = status(); val (owner, repo) = s.remote?.let { slug(it) } ?: return null
        check(s.changes.isEmpty()) { "Há mudanças por gravar. No Git, faz commit e envia; depois volta a tentar." }
        check(s.tracked && s.ahead == 0) { "Há commits por enviar. No Git, envia-os e volta a tentar." }
        return Sent(owner, repo, open { it.repository.resolve(Constants.HEAD).name })
    }
    /** O ramo atual. A meio de uma reaplicação o Git está solto num commit, mas continua a ser esse ramo. */
    private fun branch(g: JGit): String {
        if (g.repository.repositoryState.isRebasing) listOf("rebase-merge/head-name", "rebase-apply/head-name").map { File(g.repository.directory, it) }.firstOrNull { it.exists() }?.let { return it.readText().trim().removePrefix("refs/heads/") }
        return g.repository.branch?.let { if (ObjectId.isId(it)) it.take(7) else it } ?: "main"
    }
    private fun loose(g: JGit) = g.repository.fullBranch?.startsWith("refs/heads/") != true
    private fun doing(g: JGit): Doing? = g.repository.repositoryState.let { s -> when {
        s.isRebasing -> Doing.REBASE
        s.name.startsWith("MERGING") -> Doing.MERGE
        s.name.startsWith("CHERRY_PICKING") -> Doing.PICK
        s.name.startsWith("REVERTING") -> Doing.REVERT
        else -> null
    } }
    private fun url(g: JGit, remote: String = "origin") = g.repository.config.getString("remote", remote, "url")
    /** O remoto do ramo atual: o que ele segue, senão o `origin`, senão o primeiro que houver. */
    private fun home(g: JGit): String {
        val all = g.repository.remoteNames
        return g.repository.config.getString("branch", g.repository.branch ?: "", "remote")?.takeIf { it in all } ?: if ("origin" in all) "origin" else all.firstOrNull() ?: "origin"
    }
    private fun who() = PersonIdent(name.ifBlank { "Forja" }, email.ifBlank { "forja@localhost" })
    /** Os commits feitos pelo próprio JGit (junções, cópias, anulações) tiram o autor daqui. */
    private fun sign(g: JGit) = g.repository.config.apply { val w = who(); setString("user", null, "name", w.name); setString("user", null, "email", w.emailAddress); setBoolean("commit", null, "gpgsign", false); save() }

    // ---- preparar e gravar ----

    private fun marked(p: String) = File(root, p).let { it.isFile && CONFLICT.containsMatchIn(it.readText()) }
    fun stage(paths: Collection<String>) { if (paths.isNotEmpty()) open { g ->
        val bad = g.status().call().conflicting.filter { it in paths && marked(it) }
        require(bad.isEmpty()) { "Ainda há conflitos por resolver em " + bad.joinToString { it.substringAfterLast('/') } }
        add(g, paths)
    } }
    private fun add(g: JGit, paths: Collection<String>) {
        val (gone, here) = paths.partition { !File(root, it).exists() }
        if (here.isNotEmpty()) g.add().apply { here.forEach { addFilepattern(it) } }.call()
        if (gone.isNotEmpty()) g.rm().setCached(true).apply { gone.forEach { addFilepattern(it) } }.call()
    }
    /** `git add --all`: ficheiros novos, mudados e apagados. Devolve quantos entraram. */
    fun stageAll(): Int { val l = status().unstaged.map { it.path }; stage(l); return l.size }
    /** Tira do próximo commit. Os ficheiros não mudam. */
    fun unstage(paths: Collection<String>) { if (paths.isNotEmpty()) open { g ->
        if (g.repository.resolve(Constants.HEAD) != null) g.reset().apply { paths.forEach { addPath(it) } }.call()
        else g.rm().setCached(true).apply { paths.forEach { addFilepattern(it) } }.call()
    } }
    /** Grava o que está preparado. Com [amend], refaz o último commit. */
    fun commitStaged(message: String, amend: Boolean = false): String = open { g ->
        require(message.isNotBlank()) { "Escreve o que mudou" }
        val s = g.status().call(); val d = doing(g)
        require(s.conflicting.isEmpty()) { "Ainda há conflitos por resolver em " + s.conflicting.joinToString { it.substringAfterLast('/') } }
        check(d != Doing.REBASE) { "A meio de uma reaplicação, usa Continuar" }
        if (amend) { check(d == null) { "Termina primeiro: ${d!!.label.lowercase()} a meio" }; require(g.repository.resolve(Constants.HEAD) != null) { "Ainda não há nenhum commit para refazer" } }
        else require(d != null || s.added.size + s.changed.size + s.removed.size > 0) { "Nada preparado: escolhe primeiro os ficheiros" }
        g.commit().setMessage(message.trim()).setAmend(amend).setCommitter(who()).setSign(false).apply { if (!amend) setAuthor(who()) }.call().name
    }
    /** Junta ao `.gitignore`. */
    fun ignore(path: String) {
        val f = File(root, ".gitignore"); val t = if (f.exists()) f.readText() else ""
        val line = "/" + path.replace(Regex("[\\\\*?\\[]")) { "\\" + it.value }
        if (line !in t.lines()) f.writeText(t + (if (t.isEmpty() || t.endsWith("\n")) "" else "\n") + line + "\n")
    }

    /** Grava só os ficheiros em [paths]. */
    fun commit(message: String, paths: Collection<String>, name: String, email: String): String = open { g ->
        require(message.isNotBlank()) { "Escreve o que mudou" }
        require(paths.isNotEmpty()) { "Escolhe pelo menos um ficheiro" }
        val s = g.status().call()
        require(paths.none { p -> p in s.conflicting && CONFLICT.containsMatchIn(File(root, p).takeIf { it.exists() }?.readText() ?: "") }) { "Ainda há conflitos por resolver: procura por <<<<<<< nos ficheiros" }
        // o que já estava preparado e não foi escolhido fica de fora
        val head = g.repository.resolve(Constants.HEAD) != null
        if (head && !g.repository.repositoryState.name.startsWith("MERGING")) g.reset().setMode(ResetCommand.ResetType.MIXED).call()
        add(g, paths)
        val who = PersonIdent(name.ifBlank { "Forja" }, email.ifBlank { "forja@localhost" })
        g.commit().setMessage(message.trim()).setAuthor(who).setCommitter(who).setSign(false).call().name
    }

    /** Os commits do ramo atual, ou de [from]. Com [path], só os que mexeram nesse ficheiro.
     *  Com [server], entram também os que já se sabe que estão no servidor e ainda não foram recebidos: o primeiro pode não ser o commit atual. */
    fun log(max: Int = 100, path: String? = null, from: String? = null, server: Boolean = false): List<Commit> = open { g ->
        val head = g.repository.resolve(Constants.HEAD) ?: return@open emptyList()
        val theirs = if (server && from == null) tracked(g) else null
        fun only(a: ObjectId, b: ObjectId) = g.log().add(a).not(b).call().mapTo(HashSet()) { it.name }
        val into = theirs?.let { only(it, head) }.orEmpty(); val out = theirs?.let { only(head, it) }.orEmpty()
        val refs = HashMap<String, MutableList<String>>()
        g.branchList().setListMode(ListBranchCommand.ListMode.ALL).call().filter { !it.name.endsWith("/HEAD") && it.objectId != null }.forEach { refs.getOrPut(it.objectId.name) { ArrayList() }.add(it.name.removePrefix("refs/heads/").removePrefix("refs/remotes/")) }
        tags(g).forEach { refs.getOrPut(it.commit) { ArrayList() }.add(it.name) }
        g.log().setMaxCount(max).apply { if (path != null) addPath(path); if (from != null) add(ref(g, from).objectId) else { theirs?.let { add(it) }; add(head) } }.call().map { Commit(it.name, it.fullMessage.trim(), it.authorIdent.name, it.commitTime * 1000L, it.parentCount, refs[it.name].orEmpty(), if (it.name in into) Side.IN else if (it.name in out) Side.OUT else Side.BOTH) }
    }
    /** O commit onde está, no servidor, o ramo que o atual segue. É o que se viu da última vez: ver [news]. */
    private fun tracked(g: JGit): ObjectId? = g.repository.branch?.let { org.eclipse.jgit.lib.BranchConfig(g.repository.config, it).trackingBranch }?.let { g.repository.findRef(it)?.objectId }
    /** Quem mudou cada linha, e quando. Uma linha sem commit ainda não foi gravada. */
    fun blame(path: String): List<Blame> = open { g ->
        val b = requireNotNull(if (g.repository.resolve(Constants.HEAD) == null) null else g.blame().setFilePath(path).setFollowFileRenames(true).call()) { "Este ficheiro ainda não está no Git" }
        b.computeAll()
        (0 until b.resultContents.size()).map { i -> val c: RevCommit? = b.getSourceCommit(i); Blame(c?.name, c?.authorIdent?.name ?: "", (c?.commitTime ?: 0) * 1000L, b.resultContents.getString(i)) }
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
    /** Só a parte preparada, ou só a que falta preparar. */
    fun diff(path: String, staged: Boolean): String = open { g ->
        val head = g.repository.resolve(Constants.HEAD); val index = g.repository.readDirCache()
        if (!staged && (0 until index.entryCount).any { index.getEntry(it).let { e -> e.stage > 0 && e.pathString == path } }) return@open diff(path)
        format(g) {
            it.setPathFilter(PathFilter.create(path))
            if (staged) it.format(if (head == null) EmptyTreeIterator() else tree(g, head.name), DirCacheIterator(index)) else it.format(DirCacheIterator(index), FileTreeIterator(g.repository))
        }
    }
    fun show(id: String): String = open { g -> RevWalk(g.repository).use { w -> val c = w.parseCommit(g.repository.resolve(id)); format(g) { it.format(if (c.parentCount == 0) EmptyTreeIterator() else tree(g, c.getParent(0).name), tree(g, id)) } } }

    /** Volta à versão do último commit. Um ficheiro novo é apagado. */
    fun discard(path: String) { open { restore(it, path) } }
    private fun restore(g: JGit, path: String) {
        val head = g.repository.resolve(Constants.HEAD)
        val known = head != null && org.eclipse.jgit.treewalk.TreeWalk.forPath(g.repository, path, g.repository.resolve("HEAD^{tree}"))?.also { it.close() } != null
        if (head != null) g.reset().addPath(path).call()
        if (known) g.checkout().setStartPoint("HEAD").addPath(path).call() else File(root, path).let { f -> require(f.canonicalPath.startsWith(root.canonicalPath + File.separator)); f.delete() }
    }
    /** Volta tudo ao último commit e apaga os ficheiros novos. O que está no `.gitignore` fica. */
    fun discardAll() { open { g -> require(g.repository.resolve(Constants.HEAD) != null) { "Faz primeiro um commit" }; check(doing(g) == null) { "Termina ou cancela primeiro a operação a meio" } }; status().changes.forEach { discard(it.path) } }

    // ---- conflitos ----

    /** Fica com uma das versões inteiras: a [mine] ou a que chegou. */
    fun resolve(path: String, mine: Boolean) { open { g ->
        // ao reaplicar, para o Git a base é "ours" e os commits próprios são "theirs"
        val stage = if (mine != (doing(g) == Doing.REBASE)) 2 else 3
        val index = g.repository.readDirCache()
        val there = (0 until index.entryCount).any { index.getEntry(it).let { e -> e.stage == stage && e.pathString == path } }
        if (there) { g.checkout().addPath(path).setStage(if (stage == 2) CheckoutCommand.Stage.OURS else CheckoutCommand.Stage.THEIRS).call(); g.add().addFilepattern(path).call() }
        else { File(root, path).delete(); g.rm().setCached(true).addFilepattern(path).call() }
    } }
    /** Cancela a operação a meio. Só mexe no que ela mudou: o resto do que estava por gravar fica. */
    fun abort() { open { g ->
        when (doing(g)) {
            null -> throw IllegalStateException("Não há nenhuma operação a meio")
            Doing.REBASE -> g.rebase().setOperation(RebaseCommand.Operation.ABORT).call()
            else -> {
                val s = g.status().call(); val l = s.conflicting + s.added + s.changed + s.removed
                g.reset().setMode(ResetCommand.ResetType.MIXED).call(); l.forEach { restore(g, it) }
                g.repository.writeMergeCommitMsg(null)
            }
        }
    } }
    /** Continua uma reaplicação depois de resolvidos os conflitos. Com [skip], deixa esse commit de fora. */
    fun proceed(skip: Boolean = false): String = open { g ->
        check(doing(g) == Doing.REBASE) { "Não há nenhuma reaplicação a meio" }
        sign(g)
        if (!skip) { val s = g.status().call(); require(s.conflicting.isEmpty()) { "Ainda há conflitos por resolver em " + s.conflicting.joinToString { it.substringAfterLast('/') } } }
        val r = g.rebase().setOperation(if (skip) RebaseCommand.Operation.SKIP else RebaseCommand.Operation.CONTINUE).call()
        told(if (r.status == RebaseResult.Status.NOTHING_TO_COMMIT) g.rebase().setOperation(RebaseCommand.Operation.SKIP).call() else r)
    }
    /** A operação não começou, porque apagava mudanças por gravar. */
    private class Dirty(m: String) : IllegalStateException(m)
    private fun told(r: RebaseResult): String = when (r.status) {
        RebaseResult.Status.UP_TO_DATE -> "Já estava tudo atualizado"
        // no JGit, CONFLICTS quer dizer que nem começou; os conflitos a sério são STOPPED
        RebaseResult.Status.CONFLICTS -> throw Dirty("Faz primeiro um commit: a operação apagava o que mudaste")
        RebaseResult.Status.STOPPED, RebaseResult.Status.EDIT -> "Há conflitos. Resolve-os, prepara os ficheiros e continua."
        RebaseResult.Status.UNCOMMITTED_CHANGES -> throw Dirty("Faz primeiro um commit, ou guarda as mudanças de lado")
        RebaseResult.Status.FAILED, RebaseResult.Status.STASH_APPLY_CONFLICTS -> throw Dirty("Faz primeiro um commit: a operação apagava o que mudaste")
        RebaseResult.Status.ABORTED -> "Reaplicação cancelada"
        else -> "Commits reaplicados"
    }
    private fun told(r: MergeResult, done: String): String = when (r.mergeStatus) {
        MergeResult.MergeStatus.ALREADY_UP_TO_DATE -> "Já estava tudo atualizado"
        MergeResult.MergeStatus.CONFLICTING -> "Há conflitos em " + r.conflicts.keys.joinToString { it.substringAfterLast('/') } + ". Escolhe a versão certa e faz commit."
        MergeResult.MergeStatus.CHECKOUT_CONFLICT, MergeResult.MergeStatus.FAILED, MergeResult.MergeStatus.ABORTED -> throw Dirty("Faz primeiro um commit: a operação apagava o que mudaste")
        else -> done
    }
    private fun idle(g: JGit) { doing(g)?.let { throw IllegalStateException("Termina ou cancela primeiro: ${it.label.lowercase()} a meio") }; sign(g) }
    /** Sem mudanças por gravar em ficheiros conhecidos: assim, cancelar nunca estraga trabalho. */
    private fun clean(g: JGit) { idle(g); check(g.status().call().uncommittedChanges.isEmpty()) { "Faz primeiro um commit, ou guarda as mudanças de lado" } }
    private fun ref(g: JGit, name: String) = g.repository.findRef("refs/heads/$name") ?: g.repository.findRef("refs/remotes/$name") ?: throw IllegalArgumentException("O ramo $name não existe")

    /** Traz os commits de outro ramo para o atual. */
    fun merge(name: String): String = open { g -> clean(g); told(g.merge().include(ref(g, name)).call(), "$name junto a ${branch(g)}") }
    /** Põe os commits do ramo atual por cima dos de [name]. */
    fun rebase(name: String): String = open { g -> clean(g); val r = ref(g, name); told(g.rebase().setUpstream(r.objectId).setUpstreamName(name).call()) }

    // ---- mexer no histórico ----

    fun revert(id: String): String = open { g ->
        clean(g); single(g, id)
        val c = g.revert().include(g.repository.resolve(id))
        when { c.call() != null -> "Commit anulado com um novo"; c.failingResult != null && doing(g) == null -> throw IllegalStateException("Não foi possível anular este commit"); else -> "Há conflitos. Resolve-os e faz commit." }
    }
    /** Copia um commit de outro ramo para o atual. */
    fun pick(id: String): String = open { g ->
        clean(g); single(g, id)
        when (g.cherryPick().include(g.repository.resolve(id)).call().status) {
            CherryPickResult.CherryPickStatus.OK -> "Commit copiado para ${branch(g)}"
            CherryPickResult.CherryPickStatus.CONFLICTING -> "Há conflitos. Resolve-os e faz commit."
            else -> throw IllegalStateException("Não foi possível copiar este commit")
        }
    }
    private fun single(g: JGit, id: String) = RevWalk(g.repository).use { require(it.parseCommit(g.repository.resolve(id)).parentCount < 2) { "Isto é uma junção de ramos: escolhe os commits que ela trouxe, um a um" } }
    fun reset(id: String, mode: Reset) { open { g ->
        idle(g)
        g.reset().setRef(id).setMode(when (mode) { Reset.SOFT -> ResetCommand.ResetType.SOFT; Reset.MIXED -> ResetCommand.ResetType.MIXED; Reset.HARD -> ResetCommand.ResetType.HARD }).call()
    } }
    /** Desfaz o último commit e deixa as mudanças preparadas. */
    fun undo() { open { g -> RevWalk(g.repository).use { w -> val h = requireNotNull(g.repository.resolve(Constants.HEAD)) { "Ainda não há nenhum commit" }; require(w.parseCommit(h).parentCount > 0) { "É o primeiro commit: não há para onde voltar" } } }; reset("HEAD~1", Reset.SOFT) }

    // ---- guardado de lado ----

    fun stashes(): List<Stash> = open { g -> if (g.repository.resolve(Constants.HEAD) == null) emptyList() else g.stashList().call().mapIndexed { i, c -> Stash(i, c.fullMessage.trim(), c.commitTime * 1000L) } }
    /** Guarda tudo de lado, também os ficheiros novos, e volta ao último commit. */
    fun stash(message: String) { open { g ->
        require(g.repository.resolve(Constants.HEAD) != null) { "Faz primeiro um commit" }; idle(g)
        val m = message.trim().ifEmpty { "Trabalho em ${branch(g)}" }
        // o JGit trata isto como um formato: plicas e chavetas têm de ir escapadas
        val c = g.stashCreate().setIncludeUntracked(true).setPerson(who()).setWorkingDirectoryMessage(m.replace("'", "''").replace("{", "'{'")).call()
        checkNotNull(c) { "Não há nada para guardar" }
    } }
    /** Repõe o que estava guardado. Com [drop], deixa de estar guardado se correr bem. */
    fun unstash(index: Int, drop: Boolean) { open { g ->
        clean(g)
        try { g.stashApply().setStashRef("stash@{$index}").setRestoreIndex(false).call() } catch (e: org.eclipse.jgit.api.errors.StashApplyFailureException) { g.reset().setMode(ResetCommand.ResetType.HARD).call(); throw IllegalStateException("O que guardaste não encaixa no código atual. Continua guardado: muda para o ramo onde o guardaste.") }
        // os ficheiros conhecidos já podem ter sido mudados quando um dos novos não cabe
        catch (e: org.eclipse.jgit.api.errors.JGitInternalException) { g.reset().setMode(ResetCommand.ResetType.HARD).call(); throw IllegalStateException("Há ficheiros novos no lugar dos que guardaste. Grava-os ou apaga-os primeiro.", e) }
        if (drop) g.stashDrop().setStashRef(index).call()
    } }
    fun dropStash(index: Int) { open { it.stashDrop().setStashRef(index).call() } }
    fun showStash(index: Int): String = open { g -> val id = g.repository.resolve("stash@{$index}"); format(g) { it.format(tree(g, id.name + "^1"), tree(g, id.name)) } }

    // ---- etiquetas ----

    fun tags(): List<Tag> = open { tags(it) }
    private fun tags(g: JGit) = g.tagList().call().map { val p = g.repository.refDatabase.peel(it); Tag(it.name.removePrefix("refs/tags/"), (p.peeledObjectId ?: p.objectId).name) }.sortedBy { it.name }
    fun tag(name: String, id: String? = null, message: String = "") { open { g ->
        require(org.eclipse.jgit.lib.Repository.isValidRefName("refs/tags/$name")) { "Nome inválido" }; require(g.repository.findRef("refs/tags/$name") == null) { "A etiqueta $name já existe" }
        val at = requireNotNull(g.repository.resolve(id ?: Constants.HEAD)) { "Faz primeiro um commit" }; sign(g)
        RevWalk(g.repository).use { w -> g.tag().setName(name).setObjectId(w.parseCommit(at)).setTagger(who()).setSigned(false).setAnnotated(true).setMessage(message.trim().ifEmpty { name }).call() }
    } }
    fun deleteTag(name: String) { open { it.tagDelete().setTags("refs/tags/$name").call() } }

    // ---- ramos ----

    fun branches(): List<String> = open { g -> (g.branchList().call().map { it.name.removePrefix("refs/heads/") } + g.branchList().setListMode(org.eclipse.jgit.api.ListBranchCommand.ListMode.REMOTE).call().filter { !it.name.endsWith("/HEAD") }.map { it.name.removePrefix("refs/remotes/origin/") }).distinct().sorted() }
    fun allBranches(): List<Branch> = open { g ->
        val head = g.repository.resolve(Constants.HEAD) ?: return@open emptyList()
        val now = branch(g)
        RevWalk(g.repository).use { w ->
            val h = w.parseCommit(head)
            g.branchList().setListMode(ListBranchCommand.ListMode.ALL).call().filter { !it.name.endsWith("/HEAD") }.map { r ->
                val remote = r.name.startsWith("refs/remotes/"); val n = r.name.removePrefix("refs/heads/").removePrefix("refs/remotes/")
                val c = w.parseCommit(r.objectId); val t = if (remote) null else try { BranchTrackingStatus.of(g.repository, n) } catch (_: java.io.IOException) { null }
                Branch(n, remote, !remote && n == now, c.shortMessage, c.commitTime * 1000L, t?.aheadCount ?: 0, t?.behindCount ?: 0, w.isMergedInto(c, h))
            }.sortedWith(compareBy({ it.remote }, { !it.current }, { -it.time }))
        }
    }
    /** Cria um ramo a partir de um commit e muda para ele. */
    fun branchAt(name: String, id: String) { open { g ->
        idle(g); valid(name); require(g.repository.findRef("refs/heads/$name") == null) { "O ramo $name já existe" }
        moving { g.checkout().setName(name).setCreateBranch(true).setStartPoint(id).call() }
    } }
    /** Cria um ramo sem sair do atual. */
    fun newBranch(name: String, id: String = Constants.HEAD) { open { g ->
        valid(name); require(g.repository.findRef("refs/heads/$name") == null) { "O ramo $name já existe" }
        requireNotNull(g.repository.resolve(id)) { "O commit $id não existe" }; g.branchCreate().setName(name).setStartPoint(id).call()
    } }
    private fun valid(name: String) = require(org.eclipse.jgit.lib.Repository.isValidRefName("refs/heads/$name")) { "Nome inválido" }
    private fun <T> moving(f: () -> T): T = try { f() } catch (e: org.eclipse.jgit.api.errors.CheckoutConflictException) { throw IllegalStateException("Faz primeiro um commit: a troca apagava o que mudaste em " + e.conflictingPaths.orEmpty().joinToString { it.substringAfterLast('/') }) }
    fun renameBranch(old: String, new: String) { open { g -> valid(new); require(g.repository.findRef("refs/heads/$new") == null) { "O ramo $new já existe" }; g.branchRename().setOldName(old).setNewName(new).call() } }
    /** Sem [force], recusa apagar um ramo com commits que não estão no atual. */
    fun deleteBranch(name: String, force: Boolean = false) { open { g ->
        require(branch(g) != name) { "Muda primeiro para outro ramo" }
        try { g.branchDelete().setBranchNames(name).setForce(force).call() } catch (_: org.eclipse.jgit.api.errors.NotMergedException) { throw IllegalStateException("O ramo $name tem commits que não estão em ${branch(g)}") }
    } }
    fun checkout(name: String, create: Boolean = false) { open { g ->
        if (create) { valid(name); require(g.repository.resolve(Constants.HEAD) != null) { "Faz primeiro um commit" } }
        val here = g.repository.findRef("refs/heads/$name") != null
        val c = g.checkout().setName(name).setCreateBranch(create || !here)
        if (!create && !here) c.setStartPoint("origin/$name").setUpstreamMode(CreateBranchCommand.SetupUpstreamMode.TRACK)
        moving { c.call() }
    } }

    // ---- remotos ----

    fun remotes(): List<Remote> = open { g -> g.repository.remoteNames.sorted().map { Remote(it, url(g, it) ?: "") } }
    /** Junta o remoto [name], ou muda-lhe o endereço se já existir. */
    fun setRemote(url: String, name: String = "origin") {
        require(Regex("https://[^\\s@]+").matches(url)) { "Usa o endereço https:// do repositório, sem utilizador nem palavra-passe" }; require(Regex("[\\w][\\w.-]*").matches(name)) { "Nome inválido" }
        open { g -> if (url(g, name) == null) g.remoteAdd().setName(name).setUri(URIish(url)).call() else g.remoteSetUrl().setRemoteName(name).setRemoteUri(URIish(url)).call() }
    }
    /** Esquece o remoto e o que se sabia dele. No servidor nada muda. */
    fun removeRemote(name: String) { open { g ->
        g.remoteRemove().setRemoteName(name).call()
        g.branchList().setListMode(ListBranchCommand.ListMode.REMOTE).call().filter { it.name.startsWith("refs/remotes/$name/") }.forEach { g.repository.updateRef(it.name).apply { isForceUpdate = true }.delete() }
        g.repository.config.apply { getSubsections("branch").filter { getString("branch", it, "remote") == name }.forEach { unset("branch", it, "remote"); unset("branch", it, "merge") }; save() }
    } }
    /** Vê o que há de novo em todos os remotos, sem mexer nos ficheiros. */
    fun fetch(token: String?, progress: (String) -> Unit = {}): String {
        val n = news(token, progress)
        return if (n == 0) "Nada de novo" else if (n == 1) "1 ramo ou etiqueta atualizado" else "$n ramos ou etiquetas atualizados"
    }
    /** O mesmo, mas diz só quantos ramos e etiquetas mudaram. */
    fun news(token: String?, progress: (String) -> Unit = {}, seconds: Int = 60): Int = open { g ->
        val l = g.repository.remoteNames; require(l.isNotEmpty()) { "Este projeto ainda não tem repositório remoto" }
        l.sumOf { r -> remote { g.fetch().setRemote(r).setRemoveDeletedRefs(true).setCredentialsProvider(credentials(url(g, r), token)).setProgressMonitor(Monitor(progress)).setTimeout(seconds).call() }.trackingRefUpdates.size }
    }
    /** Apaga um ramo no servidor. [name] vem com o remoto: `origin/ramo`. */
    fun deleteRemoteBranch(name: String, token: String?) { open { g ->
        val r = g.repository.remoteNames.filter { name.startsWith("$it/") }.maxByOrNull { it.length } ?: throw IllegalArgumentException("O ramo $name não existe")
        accepted(remote { g.push().setRemote(r).setRefSpecs(RefSpec(":refs/heads/" + name.removePrefix("$r/"))).setCredentialsProvider(credentials(url(g, r), token)).setTimeout(60).call() })
        g.repository.updateRef("refs/remotes/$name").apply { isForceUpdate = true }.delete()
    } }
    fun pushTags(token: String?, progress: (String) -> Unit = {}) { open { g ->
        val r = home(g); val u = requireNotNull(url(g, r)) { "Este projeto ainda não tem repositório remoto" }
        accepted(remote { g.push().setRemote(r).setPushTags().setCredentialsProvider(credentials(u, token)).setProgressMonitor(Monitor(progress)).setTimeout(60).call() })
    } }
    private fun accepted(l: Iterable<org.eclipse.jgit.transport.PushResult>) {
        for (r in l) for (x in r.remoteUpdates) when (x.status) {
            RemoteRefUpdate.Status.OK, RemoteRefUpdate.Status.UP_TO_DATE, RemoteRefUpdate.Status.NON_EXISTING -> {}
            RemoteRefUpdate.Status.REJECTED_NONFASTFORWARD -> throw IllegalStateException("O repositório tem alterações que ainda não recebeste. Recebe-as primeiro.")
            RemoteRefUpdate.Status.REJECTED_REMOTE_CHANGED -> throw IllegalStateException("Alguém enviou commits que ainda não viste. Vê primeiro o que há de novo.")
            else -> throw IllegalStateException("O servidor recusou: ${x.message ?: x.status}")
        }
    }

    /** Com [force], substitui o que está no servidor, mas só se ninguém lá pôs nada desde a última vez que se viu. */
    fun push(token: String?, force: Boolean = false, progress: (String) -> Unit = {}) { open { g ->
        check(!loose(g)) { "Muda primeiro para um ramo" }
        val to = home(g); val u = requireNotNull(url(g, to)) { "Este projeto ainda não tem repositório remoto" }; val b = g.repository.branch
        require(g.repository.resolve(Constants.HEAD) != null) { "Faz primeiro um commit" }
        val theirs = upstream(g, b); val known = "refs/remotes/$to/$theirs"
        val c = g.push().setRemote(to).setRefSpecs(RefSpec("refs/heads/$b:refs/heads/$theirs").setForceUpdate(force)).setCredentialsProvider(credentials(u, token)).setProgressMonitor(Monitor(progress)).setTimeout(60)
        if (force && g.repository.findRef(known) != null) c.setRefLeaseSpecs(RefLeaseSpec("refs/heads/$theirs", known))
        accepted(remote { c.call() })
        g.repository.config.apply { setString("branch", b, "remote", to); setString("branch", b, "merge", "refs/heads/$theirs"); save() }
    } }
    private fun upstream(g: JGit, b: String) = g.repository.config.getString("branch", b, "merge")?.removePrefix("refs/heads/") ?: b

    /** Recebe e junta ou, com [rebase], põe os commits daqui por cima. Se o que está por gravar estorvar, é guardado de lado e reposto no fim:
     *  se já não encaixar, fica guardado. Devolve o que aconteceu, para mostrar. */
    fun pull(token: String?, rebase: Boolean = false, progress: (String) -> Unit = {}): String = open { g ->
        check(!loose(g)) { "Muda primeiro para um ramo" }
        val from = home(g); val u = requireNotNull(url(g, from)) { "Este projeto ainda não tem repositório remoto" }
        idle(g)
        fun get(): String {
            val r = try { remote { g.pull().setRemote(from).setRemoteBranchName(upstream(g, g.repository.branch)).setRebase(rebase).setCredentialsProvider(credentials(u, token)).setProgressMonitor(Monitor(progress)).setTimeout(60).call() } }
            catch (e: org.eclipse.jgit.api.errors.CheckoutConflictException) { throw Dirty("Faz primeiro um commit: receber apagava o que mudaste em " + e.conflictingPaths.orEmpty().joinToString { it.substringAfterLast('/') }) }
            catch (e: org.eclipse.jgit.api.errors.RefNotAdvertisedException) { throw IllegalStateException("O ramo ${g.repository.branch} ainda não existe no servidor. Envia-o primeiro.", e) }
            return r.rebaseResult?.let { told(it) } ?: r.mergeResult?.let { told(it, "Alterações recebidas") } ?: "Alterações recebidas"
        }
        try { get() } catch (_: Dirty) {
            stash("Antes de receber")
            val m = try { get() } catch (e: Exception) { if (doing(g) == null) unstash(0, true); throw e }
            if (doing(g) != null) "$m O que tinhas por gravar está em Guardado de lado."
            else try { unstash(0, true); "$m. O que tinhas por gravar continua por gravar." } catch (_: IllegalStateException) { "$m. O que tinhas por gravar mexe nas mesmas linhas: ficou em Guardado de lado, nas Alterações." }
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
        /** O dono e o nome de um repositório do GitHub, a partir do endereço do remoto. */
        fun slug(url: String): Pair<String, String>? = Regex("(?:https://(?:[^/@]+@)?(?:www\\.)?github\\.com/|(?:ssh://)?git@github\\.com[:/])([^/]+)/([^/]+?)(?:\\.git)?/?").matchEntire(url.trim())?.let { it.groupValues[1] to it.groupValues[2] }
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
