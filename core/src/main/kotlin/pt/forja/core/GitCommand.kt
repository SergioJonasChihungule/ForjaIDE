package pt.forja.core

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

/**
 * O comando `git` do terminal. Não há o programa `git` no Android: faz-se aqui, com o mesmo [Git] que os botões usam.
 * Tudo isto demora: nunca no fio principal.
 */
class GitCommand(private val dir: File, private val name: String, private val email: String, private val token: String?, private val rebase: Boolean = false, private val out: (String) -> Unit) {
    private class Wrong(m: String) : Exception(m)
    private val root: File? = generateSequence(dir.canonicalFile) { it.parentFile }.firstOrNull { File(it, ".git").exists() }
    private val git by lazy { Git(root ?: throw Wrong("Esta pasta não está num repositório. Cria um com: git init"), name, email) }

    /** Devolve o código de saída, como o programa. [args] vem sem a palavra `git`. */
    fun run(args: List<String>): Int = try { go(args.firstOrNull() ?: "help", args.drop(1)); 0 }
        catch (e: InterruptedException) { throw e }
        catch (e: Exception) { if (Thread.currentThread().isInterrupted) throw InterruptedException(); out("$RED${e.message ?: e.javaClass.simpleName}$END\n"); if (e is Wrong) 129 else 1 }

    private fun say(s: String) = out(s + "\n")
    private fun need(ok: Boolean, m: String) { if (!ok) throw Wrong(m) }
    /** As opções conhecidas; outra qualquer é recusada, em vez de ignorada. */
    private fun only(l: List<String>, vararg known: String) { l.takeWhile { it != "--" }.firstOrNull { it.startsWith("-") && it != "-" && it !in known }?.let { throw Wrong("A opção $it não existe aqui. Vê o que há com: git help") } }
    private fun rel(p: String): String {
        val r = root!!; val f = (if (p.startsWith("/")) File(p) else File(dir, p)).let { it.parentFile?.canonicalFile?.resolve(it.name)?.normalize() ?: it }
        need(f == r || f.path.startsWith(r.path + File.separator), "$p está fora do repositório")
        return f.relativeTo(r).path.replace(File.separatorChar, '/')
    }
    /** Os caminhos de [l] que estão em [known]; uma pasta vale por tudo o que tem. */
    private fun match(l: List<String>, known: Collection<String>): List<String> {
        git.exists
        return l.flatMap { a -> val p = rel(a); known.filter { p.isEmpty() || it == p || it.startsWith("$p/") }.also { need(it.isNotEmpty() || p.isEmpty() || File(root, p).exists(), "$a não corresponde a nenhum ficheiro") } }.distinct()
    }
    private var last = ""
    private val progress: (String) -> Unit = { s -> if (s != last) { out((if (last.isNotEmpty() && s.substringBeforeLast(' ') == last.substringBeforeLast(' ')) "\r" else if (last.isEmpty()) "" else "\n") + s); last = s } }
    private fun <T> network(f: () -> T): T = try { f() } finally { if (last.isNotEmpty()) { out("\n"); last = "" } }
    private fun upstream(l: List<String>) {
        val w = l.filter { !it.startsWith("-") }; if (w.isEmpty()) return
        val s = git.status()
        need(git.remotes().any { it.name == w[0] }, "O remoto ${w[0]} não existe"); need(w.size < 2 || w[1] == s.branch, "Aqui só se envia e recebe o ramo atual, ${s.branch}")
    }

    private fun go(c: String, a: List<String>) {
        val words = a.filter { !it.startsWith("-") }
        when (c) {
            "help", "--help", "-h" -> say(HELP)
            "--version", "version" -> say("git da Forja (JGit)")
            "init" -> { need(root != dir.canonicalFile, "Já há um repositório aqui"); Git(dir, name, email).init(); say("Repositório criado em ${dir.path}") }
            "clone" -> {
                only(a); need(words.isNotEmpty(), "Falta o endereço: git clone https://github.com/dono/nome")
                val to = File(dir, words.getOrNull(1) ?: words[0].trimEnd('/').substringAfterLast('/').removeSuffix(".git")); need(!to.exists() || to.list().isNullOrEmpty(), "${to.name} já existe e não está vazia")
                network { Git.clone(words[0], to, token, progress) }; say("Clonado para ${to.name}")
            }
            "status" -> { only(a, "-s", "--short"); status("-s" in a || "--short" in a) }
            "add" -> { only(a, "-A", "--all", "-u"); val l = git.status().unstaged; need(a.isNotEmpty(), "O que queres preparar? Para tudo: git add ."); git.stage(if (words.isEmpty() || "-A" in a || "--all" in a) l.filter { "-u" !in a || it.state != Git.State.NEW }.map { it.path } else match(words, l.map { it.path })) }
            "commit" -> commit(a)
            "restore" -> { only(a, "--staged"); need(words.isNotEmpty(), "Falta o ficheiro"); files(words, "--staged" in a) }
            "rm" -> { only(a, "--cached"); need(words.isNotEmpty(), "Falta o ficheiro"); words.forEach { w -> val p = rel(w); need(File(root, p).isFile, "$w não é um ficheiro"); need(git.status().changes.none { it.path == p }, "$w tem mudanças por gravar"); File(root, p).delete(); git.stage(listOf(p)) }; }
            "reset" -> reset(a, words)
            "log" -> log(a)
            "diff" -> { only(a, "--staged", "--cached"); val s = git.status(); val st = "--staged" in a || "--cached" in a; val l = (if (st) s.staged else s.unstaged.filter { it.state != Git.State.NEW }).map { it.path }.distinct(); (if (words.isEmpty()) l else match(words, l)).forEach { diff(git.diff(it, st)) } }
            "show" -> { only(a); diff(git.show(words.firstOrNull() ?: "HEAD")) }
            "blame" -> { need(words.size == 1, "Falta o ficheiro"); git.blame(rel(words[0])).forEachIndexed { i, b -> say("$YELLOW${b.commit?.take(7) ?: "       "}$END ${b.author.take(14).padEnd(14)} ${"${i + 1}".padStart(4)} ${b.text}") } }
            "branch" -> branch(a, words)
            "checkout", "switch" -> {
                only(a, "-b", "-c"); val new = "-b" in a || "-c" in a
                if ("--" in a) { files(a.drop(a.indexOf("--") + 1), false); return }
                need(words.isNotEmpty(), "Falta o nome do ramo")
                if (new && words.size > 1) git.branchAt(words[0], words[1]) else if (!new && c == "checkout" && words[0] !in git.branches() && File(dir, words[0]).exists()) { files(words, false); return } else git.checkout(words[0], new)
                say("Agora em ${git.status().branch}")
            }
            "merge" -> { only(a, "--abort"); if ("--abort" in a) { git.abort(); say("Junção cancelada") } else { need(words.size == 1, "Falta o ramo a juntar"); say(git.merge(words[0])) } }
            "rebase" -> { only(a, "--abort", "--continue", "--skip"); when { "--abort" in a -> { git.abort(); say("Reaplicação cancelada") }; "--continue" in a -> say(git.proceed()); "--skip" in a -> say(git.proceed(true)); else -> { need(words.size == 1, "Falta o ramo"); say(git.rebase(words[0])) } } }
            "cherry-pick", "revert" -> { only(a, "--abort", "--no-edit"); if ("--abort" in a) { git.abort(); say("Operação cancelada") } else { need(words.size == 1, "Falta o commit"); say(if (c == "revert") git.revert(words[0]) else git.pick(words[0])) } }
            "fetch" -> { only(a, "--all", "--prune", "-p"); say(network { git.fetch(token, progress) }) }
            "pull" -> { only(a, "--rebase", "--no-rebase"); upstream(a); say(network { git.pull(token, "--rebase" in a || rebase && "--no-rebase" !in a, progress) }) }
            "push" -> {
                only(a, "-f", "--force", "--force-with-lease", "-u", "--set-upstream", "--tags", "origin"); upstream(a)
                network { if ("--tags" in a) git.pushTags(token, progress) else git.push(token, a.any { it == "-f" || it.startsWith("--force") }, progress) }; say("${GREEN}Enviado$END")
            }
            "remote" -> when (words.firstOrNull()) {
                null -> git.remotes().forEach { say(if ("-v" in a) "${it.name}\t${it.url}" else it.name) }
                "add", "set-url" -> { need(words.size == 3, "Usa: git remote ${words[0]} origin https://…"); val there = git.remotes().any { it.name == words[1] }; need(there == (words[0] == "set-url"), if (there) "O remoto ${words[1]} já existe" else "O remoto ${words[1]} não existe"); git.setRemote(words[2], words[1]) }
                "remove", "rm" -> { need(words.size == 2, "Falta o nome do remoto"); need(git.remotes().any { it.name == words[1] }, "O remoto ${words[1]} não existe"); git.removeRemote(words[1]) }
                else -> throw Wrong("Usa: git remote [-v | add | set-url | remove]")
            }
            "stash" -> stash(a, words)
            "tag" -> { only(a, "-d", "-m", "-a"); val m = option(a, "-m"); val w = words.filter { it != m }; if (w.isEmpty()) git.tags().forEach { say(it.name) } else if ("-d" in a) w.forEach { git.deleteTag(it) } else git.tag(w[0], w.getOrNull(1), m ?: "") }
            else -> throw Wrong("git $c não existe aqui. Vê o que há com: git help")
        }
    }
    private fun option(a: List<String>, n: String): String? = a.indexOf(n).let { if (it < 0) null else a.getOrNull(it + 1) ?: throw Wrong("Falta o valor de $n") }

    private fun status(short: Boolean) {
        val s = git.status()
        if (short) { s.changes.forEach { c -> val st = s.staged.firstOrNull { it.path == c.path }?.state; val un = s.unstaged.firstOrNull { it.path == c.path }?.state; say("$GREEN${letter(st)}$END$RED${letter(un)}$END ${c.path}") }; return }
        say("No ramo $BOLD${s.branch}$END")
        s.doing?.let { say("$YELLOW${it.label} a meio$END") }
        if (s.tracked) { if (s.ahead > 0) say("${s.ahead} por enviar (git push)"); if (s.behind > 0) say("${s.behind} por receber (git pull)") }
        fun part(t: String, l: List<Git.Change>, c: String) { if (l.isNotEmpty()) { say("\n$t"); l.forEach { say("  $c${it.state.label.padEnd(12)}$END$c${it.path}$END") } } }
        part("Preparado para o commit:", s.staged, GREEN); part("Por preparar (git add):", s.unstaged, RED)
        if (s.changes.isEmpty()) say("Nada por gravar")
    }
    private fun letter(s: Git.State?) = when (s) { null -> ' '; Git.State.NEW -> 'A'; Git.State.CHANGED -> 'M'; Git.State.DELETED -> 'D'; Git.State.CONFLICT -> 'U' }

    private fun commit(a0: List<String>) {
        // `-am "texto"` é o mesmo que `-a -m "texto"`
        val a = a0.flatMap { if (it == "-am") listOf("-a", "-m") else if (it.startsWith("--message=")) listOf("-m", it.substringAfter('=')) else listOf(if (it == "--message") "-m" else if (it == "--all") "-a" else it) }
        val texts = ArrayList<String>(); val rest = ArrayList<String>(); var i = 0
        while (i < a.size) { if (a[i] == "-m") { texts.add(a.getOrNull(i + 1) ?: throw Wrong("Falta a mensagem depois de -m")); i++ } else rest.add(a[i]); i++ }
        only(rest, "-a", "--amend", "--no-edit"); need(rest.all { it.startsWith("-") }, "Prepara primeiro os ficheiros com git add")
        val amend = "--amend" in rest
        val m = if (texts.isNotEmpty()) texts.joinToString("\n\n") else if (amend) git.log(1).firstOrNull()?.message ?: "" else throw Wrong("Escreve a mensagem: git commit -m \"O que mudou\"")
        if ("-a" in rest) git.stage(git.status().unstaged.filter { it.state != Git.State.NEW }.map { it.path })
        val n = git.status().staged.size
        say("$YELLOW${git.commitStaged(m, amend).take(7)}$END ${m.lineSequence().first()}" + if (n > 0) " ($n ${if (n == 1) "ficheiro" else "ficheiros"})" else "")
    }
    /** `restore` e `checkout -- ficheiro`: o que não foi preparado perde-se, tal como no programa. */
    private fun files(l: List<String>, staged: Boolean) {
        need(l.isNotEmpty(), "Falta o ficheiro"); val s = git.status()
        if (staged) { git.unstage(match(l, s.staged.map { it.path })); return }
        // um ficheiro novo não está no Git: restaurar não o pode apagar
        val p = match(l, s.unstaged.filter { it.state != Git.State.NEW }.map { it.path })
        need(p.none { x -> s.staged.any { it.path == x } }, "Tira primeiro da preparação: git restore --staged")
        p.forEach { git.discard(it) }; say("${p.size} ${if (p.size == 1) "ficheiro reposto" else "ficheiros repostos"}")
    }
    private fun reset(a: List<String>, words: List<String>) {
        only(a, "--soft", "--mixed", "--hard"); val staged = git.status().staged.map { it.path }
        val mode = when { "--soft" in a -> Git.Reset.SOFT; "--hard" in a -> Git.Reset.HARD; "--mixed" in a -> Git.Reset.MIXED; else -> null }
        if (mode == null) {
            val w = words.filter { it != "HEAD" }
            if (w.isEmpty()) { git.unstage(staged); return }
            if (w.all { File(dir, it).exists() || rel(it) in staged }) { git.unstage(match(w, staged)); return }
        }
        need(words.size < 2, "Só um commit de cada vez"); git.reset(words.firstOrNull() ?: "HEAD", mode ?: Git.Reset.MIXED)
        git.log(1).firstOrNull()?.let { say("Agora em $YELLOW${it.id.take(7)}$END ${it.message.lineSequence().first()}") }
    }
    private fun log(a: List<String>) {
        var max = 20; var line = false; val rest = ArrayList<String>(); var i = 0
        while (i < a.size) { val x = a[i]; when { x == "--oneline" -> line = true; x == "-n" -> { max = a.getOrNull(i + 1)?.toIntOrNull() ?: throw Wrong("Falta o número depois de -n"); i++ }; Regex("-n?\\d+").matches(x) -> max = x.filter { it.isDigit() }.toIntOrNull() ?: 20; x == "--" -> {}; x.startsWith("-") -> throw Wrong("A opção $x não existe aqui"); else -> rest.add(x) }; i++ }
        val branch = rest.firstOrNull()?.takeIf { r -> git.allBranches().any { it.name == r } }; val path = rest.firstOrNull { it != branch }?.let { rel(it) }?.ifEmpty { null }
        val f = SimpleDateFormat("dd/MM/yyyy HH:mm")
        git.log(max.coerceAtLeast(1), path, branch).forEach { c ->
            val refs = if (c.refs.isEmpty()) "" else " $GREEN(${c.refs.joinToString(", ")})$END"
            if (line) say("$YELLOW${c.id.take(7)}$END$refs ${c.message.lineSequence().first()}") else say("$YELLOW${c.id.take(10)}$END$refs\n${c.author}, ${f.format(Date(c.time))}\n\n${c.message.prependIndent("    ")}\n")
        }
    }
    private fun diff(s: String) = s.trimEnd('\n').lineSequence().forEach { l -> say(when { l.startsWith("+++") || l.startsWith("---") || l.startsWith("diff ") -> "$BOLD$l$END"; l.startsWith("+") -> "$GREEN$l$END"; l.startsWith("-") -> "$RED$l$END"; l.startsWith("@@") -> "$CYAN$l$END"; else -> l }) }
    private fun branch(a: List<String>, words: List<String>) {
        only(a, "-a", "-r", "-d", "-D", "-m", "--show-current")
        when {
            "--show-current" in a -> say(git.status().branch)
            "-d" in a || "-D" in a -> { need(words.isNotEmpty(), "Falta o ramo"); words.forEach { git.deleteBranch(it, "-D" in a); say("Ramo $it apagado") } }
            "-m" in a -> { need(words.size in 1..2, "Falta o nome novo"); git.renameBranch(if (words.size == 2) words[0] else git.status().branch, words.last()) }
            words.isNotEmpty() -> { val now = git.status(); need(now.branch != words[0], "O ramo ${words[0]} já existe"); git.newBranch(words[0], words.getOrNull(1) ?: "HEAD") }
            else -> git.allBranches().filter { if ("-r" in a) it.remote else "-a" in a || !it.remote }.forEach { say(if (it.current) "* $GREEN${it.name}$END" else if (it.remote) "  $RED${it.name}$END" else "  ${it.name}") }
        }
    }
    private fun stash(a: List<String>, words: List<String>) {
        only(a, "-m", "-u"); val n = words.lastOrNull()?.let { Regex("(?:stash@\\{)?(\\d+)}?").matchEntire(it) }?.groupValues?.get(1)?.toInt() ?: 0
        fun there() = need(git.stashes().any { it.index == n }, "Não há nada guardado de lado")
        when (words.firstOrNull()) {
            null, "push", "save" -> { git.stash(option(a, "-m") ?: words.getOrNull(1) ?: ""); say("Guardado de lado") }
            "list" -> git.stashes().forEach { say("stash@{${it.index}}: ${it.message}") }
            "pop", "apply" -> { there(); git.unstash(n, words[0] == "pop"); say("Reposto") }
            "drop" -> { there(); git.dropStash(n) }
            "show" -> { there(); diff(git.showStash(n)) }
            else -> if ("-m" in a && words[0] == option(a, "-m")) { git.stash(words[0]); say("Guardado de lado") } else throw Wrong("Usa: git stash [push -m | list | pop | apply | drop | show]")
        }
    }

    companion object {
        private const val END = "\u001B[0m"; private const val BOLD = "\u001B[1m"; private const val RED = "\u001B[31m"; private const val GREEN = "\u001B[32m"; private const val YELLOW = "\u001B[33m"; private const val CYAN = "\u001B[36m"
        private val READS = setOf("status", "log", "diff", "show", "blame", "help", "--version", "version", "fetch", "push", "--help", "-h", "add", "commit", "remote", "tag", "branch", "clone", "init")
        /** Pode mudar ficheiros do projeto? */
        fun changes(args: List<String>) = args.firstOrNull() !in READS
        private val HELP = """
            Ver       status [-s]   log [--oneline] [-5] [ficheiro]   diff [--staged]   show   blame
            Gravar    add   commit -m "…" [-a] [--amend]   reset   restore [--staged]   rm
            Ramos     branch [-a -d -m]   switch [-c]   merge   rebase   cherry-pick   revert   tag
            Servidor  clone   remote [-v add set-url remove]   fetch   pull [--rebase]   push [--force --tags]
            De lado   stash [push -m, list, pop, apply, drop, show]
            Vários de seguida: git add . && git commit -m "…"
        """.trimIndent()

        /**
         * Os comandos de uma linha só com `git`, separados por `&&` ou `;`, e se o seguinte depende do anterior.
         * Null quando não é só isso, como em `git log | head`: aí a linha vai para a shell.
         */
        fun parse(line: String): List<Pair<List<String>, Boolean>>? {
            val out = ArrayList<Pair<List<String>, Boolean>>(); var words = ArrayList<String>(); val w = StringBuilder(); var open = false; var and = false
            fun word() { if (open) { words.add(w.toString()); w.clear(); open = false } }
            fun end(next: Boolean): Boolean { word(); if (words.firstOrNull() != "git") return false; out.add(words.drop(1) to and); words = ArrayList(); and = next; return true }
            var i = 0
            while (i < line.length) {
                val c = line[i]
                when {
                    c == '\'' -> { val z = line.indexOf('\'', i + 1); if (z < 0) return null; w.append(line, i + 1, z); open = true; i = z }
                    c == '"' -> { open = true; i++; while (i < line.length && line[i] != '"') { if (line[i] == '$' || line[i] == '`') return null; if (line[i] == '\\' && line.getOrNull(i + 1) in setOf('"', '\\', '$', '`')) i++; w.append(line[i]); i++ }; if (i >= line.length) return null }
                    c == '\\' -> { w.append(line.getOrNull(++i) ?: return null); open = true }
                    c.isWhitespace() -> word()
                    c == ';' -> if (!end(false)) return null
                    c == '&' && line.getOrNull(i + 1) == '&' -> { if (!end(true)) return null; i++ }
                    c in "|&<>$`()*?" -> return null
                    else -> { w.append(c); open = true }
                }
                i++
            }
            word()
            if (words.isNotEmpty() || out.isEmpty()) { if (!end(false)) return null }
            return out
        }
    }
}
