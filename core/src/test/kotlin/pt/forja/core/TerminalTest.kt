package pt.forja.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TerminalTest {
    private val e = "\u001B"
    private fun screen(s: String, cols: Int = 10, rows: Int = 4) = TermBuffer().apply { resize(cols, rows); feed(s) }

    @Test fun linhasNormaisNaoTemEcra() {
        val b = screen("$e[32mverde$e[0m\n" + "x".repeat(40) + "\nabc\r$e[2K12")
        assertNull(b.screen); assertEquals("uma linha comprida fica inteira", "verde\n" + "x".repeat(40) + "\n12 ", b.text())
    }

    @Test fun porOCursorNumSitioAbreOEcra() {
        val b = screen("antes\n$e[H$e[Jum\r\ndois$e[1;5HX$e[4;1Hfim")
        assertEquals("um  X\ndois\n\nfim", b.screen!!.text()); assertEquals(3 to 3, b.screen!!.run { row to col })
        b.finish(); assertNull(b.screen); assertEquals("o último ecrã fica à vista", "antes\num  X\ndois\n\nfim", b.text())
    }

    @Test fun ecraSoDoProgramaDesaparece() {
        val b = screen("antes\n$e[?1049h$e[?1h$e[?25l~ vi"); val s = b.screen!!
        assertTrue(s.alt && s.appKeys && !s.cursor)
        b.feed("$e[?1049l"); assertNull(b.screen); b.feed("depois"); assertEquals("antes\ndepois", b.text())
    }

    @Test fun deslizarApagarEInserir() {
        assertEquals("b\nc\nd\ne", screen("$e[Ha\r\nb\r\nc\r\nd\r\ne").screen!!.text())
        assertEquals("só a zona do meio", "a\nc\n\nd", screen("$e[Ha\r\nb\r\nc\r\nd$e[2;3r$e[3;1H\n").screen!!.text())
        assertEquals("a\n\nb\nc", screen("$e[Ha\r\nb\r\nc\r\nd$e[2;1H$e[L").screen!!.text())
        assertEquals("a\nc\nd\n", screen("$e[Ha\r\nb\r\nc\r\nd$e[2;1H$e[M").screen!!.text())
        assertEquals("a  bcd", screen("$e[Habcd$e[1;2H$e[2@").screen!!.text().trim())
        assertEquals("ad", screen("$e[Habcd$e[1;2H$e[2P").screen!!.text().trim())
        assertEquals("0123456789\nab", screen("$e[H0123456789ab").screen!!.text().trim())
        assertEquals("na última coluna ainda não muda de linha", 0 to 9, screen("$e[H0123456789").screen!!.run { row to col })
    }

    @Test fun cores() {
        val l = screen("$e[H$e[7mA$e[0;38;5;196mB$e[48;2;0;0;255mC").screen!!.lines()[0]
        assertTrue(l[0].inverse); assertEquals(1, l[1].color); assertFalse(l[1].bold); assertEquals(1 to 4, l[2].color to l[2].back)
    }

    @Test fun sequenciasPartidasEDesconhecidas() {
        val b = screen("a$e"); b.feed("[3"); b.feed("1mb$e(Bc$e]0;título\u0007d$e]8;;x$e\\e$e=f$e[>1uz")
        assertEquals("abcdefz", b.text())
    }

    @Test fun responderEMudarDeTamanho() {
        val said = ArrayList<String>(); val b = TermBuffer { said.add(it) }; b.resize(10, 4)
        b.feed("$e[3;2H$e[6n"); assertEquals(listOf("$e[3;2R"), said)
        b.feed("x"); b.resize(6, 2); assertEquals("\n x", b.screen!!.text()); assertEquals(1, b.screen!!.row)
        b.feed("\n\n$e[99;99Hy"); assertEquals("     y", b.screen!!.text().lines()[1])
    }

    // ---- git ----

    @Test fun lerALinha() {
        assertEquals(listOf(listOf("add", ".") to false, listOf("commit", "-m", "um && dois") to true), GitCommand.parse("git add . && git commit -m \"um && dois\""))
        assertEquals(listOf(listOf("commit", "-m", "it's") to false), GitCommand.parse("git commit -m it\\'s;"))
        for (x in listOf("git log | head", "cd a && git status", "ls", "git add *.kt", "git show \$X", "git commit -m 'a", "git status > x")) assertNull(x, GitCommand.parse(x))
    }

    @Test fun comandosDoGit() {
        val top = java.nio.file.Files.createTempDirectory("git").toFile().canonicalFile; val a = File(top, "a").apply { mkdirs() }
        Git.home(File(top, "casa").apply { mkdirs() })
        try {
            fun go(line: String, dir: File = a, code: Int = 0): String { val o = StringBuilder(); var r = 0; for ((x, _) in GitCommand.parse("git $line")!!) r = GitCommand(dir, "Ana", "ana@x.y", null) { o.append(it) }.run(x); val t = TermBuffer().apply { feed(o.toString()) }.text(); assertEquals("git $line: $t", code, r); return t }
            assertTrue("git init" in go("status", code = 129)); go("init")
            File(a, "um.txt").writeText("1\n"); File(a, "src").mkdirs(); File(a, "src/dois.txt").writeText("2\n")
            assertTrue("só o que está na pasta", go("add .", File(a, "src")).isEmpty()); assertEquals("A  src/dois.txt", go("status -s").lines().single { "dois" in it })
            go("commit -m vazio", code = 0); go("add um.txt .gitignore"); assertTrue("Início" in go("commit -m \"Início\""))
            File(a, "um.txt").writeText("1\nmais\n"); assertTrue("+mais" in go("diff")); assertTrue(go("diff --staged").isEmpty())
            go("commit", code = 129); assertTrue("Mudança" in go("commit -am Mudança")); assertEquals(3, go("log --oneline").lines().size)
            go("commit --amend -m Outra"); assertTrue(go("log -1 --oneline").endsWith("Outra"))
            assertTrue("Agora em nova" in go("switch -c nova")); File(a, "tres.txt").writeText("3\n"); go("add -A && git commit -m Três")
            assertTrue("* nova" in go("branch")); go("checkout main"); assertFalse(File(a, "tres.txt").exists()); go("merge nova"); assertTrue(File(a, "tres.txt").exists())
            go("branch -d nova"); go("branch lado HEAD~1"); assertEquals("main", go("branch --show-current"))
            File(a, "um.txt").writeText("estragado"); go("restore um.txt"); assertEquals("1\nmais\n", File(a, "um.txt").readText())
            File(a, "novo.txt").writeText("x"); go("restore novo.txt"); assertTrue("um ficheiro novo nunca é apagado", File(a, "novo.txt").exists())
            go("stash push -m meio"); assertTrue("meio" in go("stash list")); assertFalse(File(a, "novo.txt").exists()); go("stash pop"); assertTrue(File(a, "novo.txt").exists())
            go("add novo.txt"); go("reset novo.txt"); assertTrue("novo.txt" in go("status")); go("tag v1"); assertEquals("v1", go("tag"))
            go("clone file:${a.path} b", top); assertTrue(File(top, "b/tres.txt").exists()); assertTrue("origin" in go("remote -v", File(top, "b")))
            File(top, "b/um.txt").writeText("de b\n"); go("commit -am DeB", File(top, "b"))
            go("push", a, 1); go("add ../fora", code = 129); go("push --mirror", code = 129); go("bisect", code = 129)
            go("checkout lado"); assertTrue("Enviado" in go("push -u origin main", File(top, "b"))); go("checkout main"); assertEquals("de b\n", File(a, "um.txt").readText())
            assertEquals(0, File(a, "um.txt").length() - 5)
        } finally { top.deleteRecursively() }
    }
}
