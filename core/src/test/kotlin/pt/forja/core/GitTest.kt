package pt.forja.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class GitTest {
    // sem isto, a configuração de Git do computador entrava nos testes
    init { Git.home(tmp()) }
    private fun tmp() = File.createTempFile("git", "").apply { delete(); mkdirs() }
    private fun Git.all(m: String) = commit(m, status().changes.map { it.path }, "Ana", "a@b.c")

    @Test fun cicloCompleto() {
        val d = tmp(); val p = Templates.create(d, "x", "com.exemplo.x", "vazio"); val g = Git(p.root)
        assertFalse(g.exists); g.init(); assertTrue(g.exists)
        p.write("app/a.txt", "um\ndois\n"); File(p.root, ".forja").mkdirs(); File(p.root, ".forja/x").writeText("")
        val s = g.status(); assertEquals("main", s.branch); assertTrue(s.changes.all { it.state == Git.State.NEW }); assertTrue(s.changes.none { ".forja" in it.path })
        g.all("Início"); assertEquals(emptyList<String>(), g.status().changes.map { it.path }); assertEquals("Início", g.log()[0].message)
        // só entra o que se escolhe
        p.write("app/a.txt", "um\ntrês\n"); p.write("b.txt", "b"); p.delete("gradlew.bat")
        assertEquals(listOf("app/a.txt" to 'M', "b.txt" to 'N', "gradlew.bat" to 'A'), g.status().changes.map { it.path to it.state.letter })
        val diff = g.diff("app/a.txt"); assertTrue(diff, "-dois" in diff && "+três" in diff)
        g.commit("Só a", listOf("app/a.txt", "gradlew.bat"), "Ana", ""); assertEquals(listOf("b.txt"), g.status().changes.map { it.path })
        assertTrue("+três" in g.show(g.log()[0].id)); assertTrue("+um" in g.show(g.log()[1].id))
        p.write("app/a.txt", "estragado"); g.discard("app/a.txt"); assertEquals("um\ntrês\n", p.read("app/a.txt")); g.discard("b.txt"); assertFalse(p.file("b.txt").exists())
        g.checkout("nova", true); p.write("c.txt", "c"); g.all("c"); g.checkout("main"); assertFalse(p.file("c.txt").exists()); assertEquals(listOf("main", "nova"), g.branches())
        d.deleteRecursively()
    }

    @Test fun enviarReceberEConflitos() {
        val d = tmp(); val bare = File(d, "r.git"); org.eclipse.jgit.api.Git.init().setBare(true).setInitialBranch("main").setDirectory(bare).call().close()
        val a = File(d, "a").apply { mkdirs() }; val ga = Git(a); ga.init(); File(a, "f.txt").writeText("1\n"); ga.all("um")
        org.eclipse.jgit.api.Git.open(a).use { it.remoteAdd().setName("origin").setUri(org.eclipse.jgit.transport.URIish(bare.toURI().toString())).call() }
        assertEquals(1, ga.status().ahead); ga.push(null); assertEquals(0, ga.status().ahead)
        val b = File(d, "b"); Git.clone(bare.toURI().toString(), b, null); val gb = Git(b); assertEquals("1\n", File(b, "f.txt").readText())
        File(b, "f.txt").writeText("B\n"); gb.all("B"); gb.push(null)
        File(a, "f.txt").writeText("A\n")
        // o que está por gravar mexe na mesma linha: recebe-se na mesma e fica guardado
        assertTrue(ga.pull(null).contains("Guardado de lado")); assertEquals("B\n", File(a, "f.txt").readText()); assertEquals(0, ga.status().behind); assertTrue("+A" in ga.showStash(0)); ga.dropStash(0)
        ga.reset("HEAD~1", Git.Reset.HARD); File(a, "f.txt").writeText("A\n"); ga.all("A")
        assertTrue(assertThrows(IllegalStateException::class.java) { ga.push(null) }.message!!.contains("Recebe"))
        assertTrue(ga.pull(null).startsWith("Há conflitos em f.txt")); assertEquals('!', ga.status().changes[0].state.letter)
        assertThrows(IllegalArgumentException::class.java) { ga.all("x") }
        File(a, "f.txt").writeText("AB\n"); ga.all("Junta"); assertEquals(2, ga.log()[0].parents); ga.push(null)
        assertEquals("Alterações recebidas", gb.pull(null)); assertEquals("AB\n", File(b, "f.txt").readText()); assertEquals("Já estava tudo atualizado", gb.pull(null))
        assertThrows(IllegalArgumentException::class.java) { ga.setRemote("https://eu:segredo@github.com/x/y") }
        d.deleteRecursively()
    }

    /** Só se vai buscar ao GitHub o APK do que lá está tal como aqui. */
    @Test fun jaEnviado() {
        val d = tmp(); assertNull(Git(d).sent()); val (a, g) = repo(d); assertNull("sem remoto", g.sent())
        g.setRemote("https://github.com/ana/app.git"); assertTrue("por enviar" in assertThrows(IllegalStateException::class.java) { g.sent() }.message!!)
        val id = org.eclipse.jgit.api.Git.open(a).use { j ->
            val h = j.repository.resolve("HEAD"); j.repository.updateRef("refs/remotes/origin/main").apply { setNewObjectId(h); update() }
            j.repository.config.apply { setString("branch", "main", "remote", "origin"); setString("branch", "main", "merge", "refs/heads/main"); setString("remote", "origin", "fetch", "+refs/heads/*:refs/remotes/origin/*"); save() }; h.name
        }
        g.sent()!!.let { assertEquals("ana app $id", "${it.owner} ${it.repo} ${it.id}") }
        File(a, "f.txt").writeText("2\n"); assertTrue("commit" in assertThrows(IllegalStateException::class.java) { g.sent() }.message!!)
        g.save(a, "f.txt", "2\n"); assertTrue("por enviar" in assertThrows(IllegalStateException::class.java) { g.sent() }.message!!)
        for (u in listOf("https://github.com/a/b", "https://github.com/a/b.git", "https://www.github.com/a/b/", "git@github.com:a/b.git")) assertEquals(u, "a" to "b", Git.slug(u))
        for (u in listOf("https://gitlab.com/a/b", "https://github.com/a", "/tmp/r.git")) assertNull(u, Git.slug(u))
        d.deleteRecursively()
    }

    private fun repo(d: File, n: String = "a") = File(d, n).apply { mkdirs() }.let { it to Git(it, "Ana", "ana@x.y").apply { init(); File(it, "f.txt").writeText("1\n"); stageAll(); commitStaged("um") } }
    private fun Git.save(r: File, f: String, t: String, m: String = t.trim()): String { File(r, f).writeText(t); stageAll(); return commitStaged(m) }
    private fun letters(l: List<Git.Change>) = l.joinToString(" ") { it.path + ":" + it.state.letter }

    @Test fun preparar() {
        val d = tmp(); val a = File(d, "a").apply { mkdirs() }; val g = Git(a, "Ana", "ana@x.y"); g.init()
        // antes do primeiro commit também se prepara e se tira
        File(a, "f.txt").writeText("1\n"); File(a, "x.txt").writeText("x"); g.stageAll(); assertEquals(".gitignore:N f.txt:N x.txt:N", letters(g.status().staged)); g.unstage(listOf("x.txt")); assertEquals("x.txt:N", letters(g.status().unstaged)); assertTrue(File(a, "x.txt").exists())
        g.commitStaged("um"); assertEquals(listOf("x.txt"), g.status().changes.map { it.path }); g.stageAll(); g.commitStaged("dois")
        assertThrows(IllegalArgumentException::class.java) { g.commitStaged("vazio") }
        // o mesmo ficheiro, metade preparado e metade não
        File(a, "f.txt").writeText("2\n"); g.stage(listOf("f.txt")); File(a, "f.txt").writeText("3\n"); File(a, "x.txt").delete(); File(a, "n.txt").writeText("n")
        g.status().let { assertEquals("f.txt:M", letters(it.staged)); assertEquals("f.txt:M n.txt:N x.txt:A", letters(it.unstaged)) }
        g.diff("f.txt", true).let { assertTrue(it, "+2" in it && "+3" !in it) }; g.diff("f.txt", false).let { assertTrue(it, "-2" in it && "+3" in it) }
        // o que se mostra logo ao tocar é o que o Git diz a seguir
        g.status().let { s -> val m = s.moved(listOf("f.txt", "n.txt", "x.txt"), true); assertEquals("f.txt:M n.txt:N x.txt:A", letters(m.staged)); assertEquals("", letters(m.unstaged)); m.moved(listOf("f.txt"), false).let { assertEquals("n.txt:N x.txt:A", letters(it.staged)); assertEquals("f.txt:M", letters(it.unstaged)) } }
        g.glance().let { assertEquals("main", it.branch); assertTrue(it.changes.isEmpty()); assertEquals(3, it.with(g.status()).changes.size); assertEquals(g.status().ahead, it.ahead) }
        assertEquals(3, g.stageAll()); assertEquals("f.txt:M n.txt:N x.txt:A", letters(g.status().staged)); g.unstage(listOf("f.txt", "x.txt")); assertEquals("f.txt:M x.txt:A", letters(g.status().unstaged)); assertEquals("3\n", File(a, "f.txt").readText())
        g.commitStaged("três"); g.stageAll(); g.commitStaged("três, refeito", amend = true); assertEquals(listOf("três, refeito", "dois", "um"), g.log().map { it.message }); assertTrue(g.status().changes.isEmpty()); assertEquals("Ana", g.log()[0].author)
        g.undo(); assertEquals("dois", g.log()[0].message); assertEquals("f.txt:M n.txt:N x.txt:A", letters(g.status().staged)); g.discardAll(); assertTrue(g.status().changes.isEmpty()); assertEquals("1\n", File(a, "f.txt").readText()); assertFalse(File(a, "n.txt").exists()); assertTrue(File(a, "x.txt").exists())
        File(a, "s[1].txt").writeText(""); g.ignore("s[1].txt"); g.ignore("s[1].txt"); assertEquals(".gitignore:M", letters(g.status().changes)); assertEquals(1, File(a, ".gitignore").readLines().count { "s" in it && "1" in it })
        d.deleteRecursively()
    }

    @Test fun ramosJuntarEReaplicar() {
        val d = tmp(); val (a, g) = repo(d)
        g.checkout("nova", true); g.save(a, "n.txt", "n\n"); g.checkout("main"); g.save(a, "m.txt", "m\n")
        g.allBranches().let { l -> assertEquals(listOf("main", "nova"), l.map { it.name }); assertTrue(l[0].current && !l[1].merged) }
        assertThrows(IllegalStateException::class.java) { g.deleteBranch("nova") }; assertThrows(IllegalArgumentException::class.java) { g.deleteBranch("main") }
        File(a, "m.txt").writeText("por gravar"); assertThrows(IllegalStateException::class.java) { g.merge("nova") }; g.discard("m.txt")
        assertEquals("nova junto a main", g.merge("nova")); assertEquals("Ana", g.log()[0].author); assertEquals(2, g.log()[0].parents); assertTrue(File(a, "n.txt").exists()); assertEquals("Já estava tudo atualizado", g.merge("nova"))
        g.renameBranch("nova", "velha"); g.deleteBranch("velha"); assertEquals(listOf("main"), g.branches())
        // reaplicar com conflito: o nome do ramo mantém-se, e "a minha" é mesmo a minha
        g.checkout("r", true); g.save(a, "f.txt", "r\n"); g.save(a, "r2.txt", "r2\n"); g.checkout("main"); g.save(a, "f.txt", "main\n"); g.checkout("r")
        assertTrue(g.rebase("main").startsWith("Há conflitos")); g.status().let { assertEquals(Git.Doing.REBASE, it.doing); assertEquals("r", it.branch); assertEquals("f.txt:!", letters(it.unstaged)) }
        assertThrows(IllegalArgumentException::class.java) { g.stageAll() }; assertThrows(IllegalArgumentException::class.java) { g.proceed() }
        g.abort(); assertNull(g.status().doing); assertEquals("r\n", File(a, "f.txt").readText())
        g.rebase("main"); g.resolve("f.txt", true); assertEquals("r\n", File(a, "f.txt").readText()); assertEquals("Commits reaplicados", g.proceed()); assertEquals(listOf("r2", "r", "main"), g.log().take(3).map { it.message }); assertEquals("r", g.status().branch); assertNull(g.status().doing)
        g.checkout("main"); assertEquals(listOf("r2", "r"), g.log(2, from = "r").map { it.message }); g.checkout("r")
        // ficar com a versão de baixo deixa o commit vazio: salta-se
        g.checkout("s", true); g.save(a, "f.txt", "s\n"); g.checkout("main"); g.save(a, "f.txt", "main2\n"); g.checkout("s"); g.rebase("main"); g.status(); 
        while (g.status().doing != null) { g.status().unstaged.filter { it.state == Git.State.CONFLICT }.forEach { g.resolve(it.path, false) }; g.proceed() }
        assertEquals("main2\n", File(a, "f.txt").readText()); assertEquals("s", g.status().branch)
        d.deleteRecursively()
    }

    @Test fun conflitosEMexerNoHistorico() {
        val d = tmp(); val (a, g) = repo(d); g.save(a, "outro.txt", "o\n")
        g.checkout("b", true); val b = g.save(a, "f.txt", "b\n"); g.checkout("main"); g.save(a, "f.txt", "m\n")
        g.merge("b"); assertEquals(Git.Doing.MERGE, g.status().doing); assertTrue("<<<<<<<" in g.diff("f.txt", false))
        File(a, "outro.txt").writeText("mudado a meio"); g.abort(); assertNull(g.status().doing); assertEquals("m\n", File(a, "f.txt").readText()); assertEquals("mudado a meio", File(a, "outro.txt").readText()); g.discard("outro.txt")
        g.merge("b"); g.resolve("f.txt", false); assertEquals("b\n", File(a, "f.txt").readText()); g.commitStaged("Junta"); assertEquals(2, g.log()[0].parents); assertNull(g.status().doing)
        assertThrows(IllegalArgumentException::class.java) { g.revert(g.log()[0].id) }
        // apagado de um lado, mudado do outro
        g.checkout("c", true); File(a, "outro.txt").delete(); g.stageAll(); g.commitStaged("apaga"); g.checkout("main"); g.save(a, "outro.txt", "novo\n"); g.merge("c"); g.resolve("outro.txt", false); assertFalse(File(a, "outro.txt").exists()); g.commitStaged("Junta c"); assertTrue(g.status().changes.isEmpty())
        // anular, copiar, voltar atrás
        val x = g.save(a, "f.txt", "x\n"); assertEquals("Commit anulado com um novo", g.revert(x)); assertEquals("b\n", File(a, "f.txt").readText())
        g.branchAt("velho", g.log().last().id); assertEquals("1\n", File(a, "f.txt").readText()); assertEquals("Commit copiado para velho", g.pick(b)); assertEquals("b\n", File(a, "f.txt").readText())
        g.save(a, "f.txt", "z\n"); assertTrue(g.pick(x).startsWith("Há conflitos")); assertEquals(Git.Doing.PICK, g.status().doing); g.abort(); assertNull(g.status().doing); assertEquals("z\n", File(a, "f.txt").readText())
        g.pick(x); g.resolve("f.txt", false); g.commitStaged("copiado"); assertNull(g.status().doing); assertEquals("x\n", File(a, "f.txt").readText())
        val first = g.log().last().id; g.reset(first, Git.Reset.MIXED); assertEquals("f.txt:M", letters(g.status().unstaged)); g.reset(first, Git.Reset.HARD); assertEquals("1\n", File(a, "f.txt").readText()); assertEquals(1, g.log().size)
        assertThrows(IllegalArgumentException::class.java) { g.undo() }
        d.deleteRecursively()
    }

    @Test fun guardarEtiquetasEAutores() {
        val d = tmp(); val (a, g) = repo(d)
        File(a, "f.txt").writeText("meio\n"); File(a, "n.txt").writeText("novo"); g.stash("o botão d'água {0}"); assertTrue(g.status().changes.isEmpty()); assertFalse(File(a, "n.txt").exists()); assertEquals(listOf("o botão d'água {0}"), g.stashes().map { it.message }); assertTrue("+meio" in g.showStash(0))
        assertThrows(IllegalStateException::class.java) { g.stash("") }
        g.unstash(0, false); assertEquals("meio\n", File(a, "f.txt").readText()); assertTrue(File(a, "n.txt").exists()); assertEquals(1, g.stashes().size); g.discardAll(); g.unstash(0, true); assertEquals(0, g.stashes().size); g.discardAll()
        // não encaixa: nada se estraga e continua guardado
        File(a, "f.txt").writeText("meio\n"); g.stash(""); assertEquals("Trabalho em main", g.stashes()[0].message); g.save(a, "f.txt", "outro\n"); assertThrows(IllegalStateException::class.java) { g.unstash(0, true) }; assertTrue(g.status().changes.isEmpty()); assertEquals("outro\n", File(a, "f.txt").readText()); assertEquals(1, g.stashes().size); g.dropStash(0); assertEquals(0, g.stashes().size)
        File(a, "n.txt").writeText("guardado"); File(a, "f.txt").writeText("guardado"); g.stash("x"); File(a, "n.txt").writeText("outro novo"); assertThrows(IllegalStateException::class.java) { g.unstash(0, true) }
        assertEquals("outro novo", File(a, "n.txt").readText()); assertEquals("outro\n", File(a, "f.txt").readText()); assertEquals(1, g.stashes().size); g.dropStash(0); g.discardAll()
        g.tag("v1", g.log()[1].id); g.tag("v2", message = "Dois"); assertEquals(listOf("v1", "v2"), g.tags().map { it.name }); assertEquals(g.log()[1].id, g.tags()[0].commit); assertEquals(listOf("main", "v2"), g.log()[0].refs); assertThrows(IllegalArgumentException::class.java) { g.tag("v1") }; g.deleteTag("v1"); assertEquals(listOf("v2"), g.tags().map { it.name })
        g.save(a, "f.txt", "outro\nmais\n", "mais"); g.save(a, "g.txt", "g"); assertEquals(listOf("mais", "outro", "um"), g.log(path = "f.txt").map { it.message })
        File(a, "f.txt").appendText("solta\n"); g.blame("f.txt").let { l -> assertEquals(listOf("outro", "mais", "solta"), l.map { it.text }); assertEquals(listOf(g.log()[2].id, g.log()[1].id, null), l.map { it.commit }) }
        d.deleteRecursively()
    }

    /** O histórico mostra o que está no servidor e ainda não chegou, sem o confundir com o que já cá está. */
    @Test fun historicoComOServidor() {
        val d = tmp(); val u = File(d, "r.git").also { org.eclipse.jgit.api.Git.init().setBare(true).setInitialBranch("main").setDirectory(it).call().close() }.toURI().toString()
        fun Git.see(path: String? = null) = log(path = path, server = true).map { it.message to it.side }.toSet()
        val (a, ga) = repo(d); assertEquals(setOf("um" to Git.Side.BOTH), ga.see())
        org.eclipse.jgit.api.Git.open(a).use { g -> g.repository.config.apply { setString("remote", "origin", "url", u); setString("remote", "origin", "fetch", "+refs/heads/*:refs/remotes/origin/*"); save() } }
        ga.push(null); val b = File(d, "b"); Git.clone(u, b, null); val gb = Git(b, "Bia", "bia@x.y")
        gb.save(b, "b.txt", "b\n"); gb.save(b, "f.txt", "2\n"); gb.push(null)
        // antes de perguntar ao servidor não se pode saber
        assertEquals(1, ga.see().size); assertEquals(1, ga.news(null)); assertEquals(0, ga.news(null))
        assertEquals(setOf("2" to Git.Side.IN, "b" to Git.Side.IN, "um" to Git.Side.BOTH), ga.see()); assertEquals("2", ga.log(server = true)[0].message); assertEquals(listOf("origin/main"), ga.log(server = true)[0].refs)
        assertEquals(listOf("um"), ga.log().map { it.message }); assertEquals(setOf("2" to Git.Side.IN, "um" to Git.Side.BOTH), ga.see("f.txt"))
        ga.save(a, "a.txt", "a\n"); assertEquals(setOf("a" to Git.Side.OUT, "2" to Git.Side.IN, "b" to Git.Side.IN, "um" to Git.Side.BOTH), ga.see())
        ga.pull(null, rebase = true); assertEquals(setOf("a" to Git.Side.OUT, "2" to Git.Side.BOTH, "b" to Git.Side.BOTH, "um" to Git.Side.BOTH), ga.see())
        ga.push(null); assertTrue(ga.see().all { it.second == Git.Side.BOTH })
        d.deleteRecursively()
    }

    /** Com mudanças por gravar num ficheiro que também mudou no servidor, recebe-se e nada se perde. */
    @Test fun receberComMudancasPorGravar() {
        for (rebase in listOf(false, true)) {
            val d = tmp(); val u = File(d, "r.git").also { org.eclipse.jgit.api.Git.init().setBare(true).setInitialBranch("main").setDirectory(it).call().close() }.toURI().toString()
            val (b, gb) = repo(d, "b"); File(b, ".git/config").appendText("\n[remote \"origin\"]\n\turl = $u\n\tfetch = +refs/heads/*:refs/remotes/origin/*\n"); val t = (1..20).map { "linha $it\n" }
            gb.save(b, "f.txt", t.joinToString(""), "um"); gb.save(b, "x.txt", "x\n"); gb.push(null)
            val a = File(d, "a"); Git.clone(u, a, null); val ga = Git(a, "Ana", "ana@x.y")
            gb.save(b, "f.txt", "nova\n" + t.joinToString(""), "dois"); gb.save(b, "n.txt", "do servidor\n"); gb.push(null)
            File(a, "f.txt").writeText(t.joinToString("") + "minha\n"); File(a, "x.txt").delete(); File(a, "solto.txt").writeText("s")
            assertTrue(ga.pull(null, rebase), ga.status().behind == 0)
            assertEquals("nova\n" + t.joinToString("") + "minha\n", File(a, "f.txt").readText()); assertEquals("f.txt:M solto.txt:N x.txt:A", letters(ga.status().changes)); assertEquals("do servidor\n", File(a, "n.txt").readText()); assertEquals(0, ga.stashes().size)
            // um ficheiro novo com o nome de um que chega: fica o do servidor e o meu guardado
            gb.save(b, "solto.txt", "outro\n"); gb.push(null)
            val m = ga.pull(null, rebase); assertEquals(m, 0, ga.status().behind); assertEquals("outro\n", File(a, "solto.txt").readText()); assertEquals(1, ga.stashes().size); assertTrue(m, "Guardado de lado" in m)
            d.deleteRecursively()
        }
    }

    @Test fun remotos() {
        val d = tmp(); fun bare(n: String) = File(d, n).also { org.eclipse.jgit.api.Git.init().setBare(true).setInitialBranch("main").setDirectory(it).call().close() }.toURI().toString()
        val u = bare("r.git"); val (a, ga) = repo(d); ga.setRemote("https://github.com/x/y"); ga.setRemote("https://github.com/x/z", "copia"); assertEquals(listOf("copia", "origin"), ga.remotes().map { it.name })
        org.eclipse.jgit.api.Git.open(a).use { g -> g.repository.config.apply { setString("remote", "origin", "url", u); setString("remote", "copia", "url", bare("c.git")); save() } }
        ga.push(null); assertTrue(ga.status().tracked); ga.tag("v1"); ga.pushTags(null)
        val b = File(d, "b"); Git.clone(u, b, null); val gb = Git(b, "Bia", "bia@x.y"); assertEquals(listOf("v1"), gb.tags().map { it.name })
        gb.save(b, "b.txt", "b\n"); gb.push(null); gb.checkout("extra", true); gb.push(null)
        // ver o que há sem mexer nos ficheiros
        assertEquals("2 ramos ou etiquetas atualizados", ga.fetch(null)); assertEquals(1, ga.status().behind); assertFalse(File(a, "b.txt").exists()); assertEquals("Nada de novo", ga.fetch(null)); assertEquals(listOf("main", "origin/extra", "origin/main"), ga.allBranches().map { it.name }.sorted())
        ga.save(a, "a.txt", "a\n"); assertEquals("Commits reaplicados", ga.pull(null, rebase = true)); assertEquals(listOf(1, 1, 0), ga.log().map { it.parents }); ga.push(null)
        // refazer um commit já enviado: só passa à força, e nunca por cima do que não se viu
        ga.commitStaged("a refeito", amend = true); assertThrows(IllegalStateException::class.java) { ga.push(null) }; ga.push(null, force = true); assertEquals(0, ga.status().ahead)
        gb.checkout("main"); assertThrows(IllegalStateException::class.java) { gb.save(b, "b.txt", "bb\n"); gb.push(null, force = true) }; gb.pull(null); gb.push(null)
        ga.save(a, "a.txt", "aa\n"); assertTrue(assertThrows(IllegalStateException::class.java) { ga.push(null, force = true) }.message!!.contains("ainda não viste"))
        ga.deleteRemoteBranch("origin/extra", null); gb.fetch(null); assertTrue(gb.allBranches().none { it.name == "origin/extra" })
        ga.removeRemote("origin"); assertEquals(listOf("copia"), ga.remotes().map { it.name }); assertFalse(ga.status().tracked); assertTrue(ga.allBranches().none { it.name.startsWith("origin/") }); ga.push(null); assertEquals(0, ga.status().ahead)
        d.deleteRecursively()
    }
}
