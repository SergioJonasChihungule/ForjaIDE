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
        assertTrue(assertThrows(IllegalStateException::class.java) { ga.pull(null) }.message!!.contains("commit"))
        ga.all("A")
        assertTrue(assertThrows(IllegalStateException::class.java) { ga.push(null) }.message!!.contains("Recebe"))
        assertTrue(ga.pull(null).startsWith("Há conflitos em f.txt")); assertEquals('!', ga.status().changes[0].state.letter)
        assertThrows(IllegalArgumentException::class.java) { ga.all("x") }
        File(a, "f.txt").writeText("AB\n"); ga.all("Junta"); assertEquals(2, ga.log()[0].parents); ga.push(null)
        assertEquals("Alterações recebidas", gb.pull(null)); assertEquals("AB\n", File(b, "f.txt").readText()); assertEquals("Já estava tudo atualizado", gb.pull(null))
        assertThrows(IllegalArgumentException::class.java) { ga.setRemote("https://eu:segredo@github.com/x/y") }
        d.deleteRecursively()
    }
}
