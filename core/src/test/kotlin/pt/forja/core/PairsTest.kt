package pt.forja.core

import org.junit.Assert.*
import org.junit.Test

/** `|` é o cursor e `«»` a seleção. `§` faz de `$`. */
class PairsTest {
    private fun real(s: String) = s.replace('§', '$')
    private fun show(e: Edit) = if (e.start == e.end) e.text.substring(0, e.start) + "|" + e.text.substring(e.start) else e.text.substring(0, e.start) + "«" + e.text.substring(e.start, e.end) + "»" + e.text.substring(e.end)
    private fun put(e: Edit, k: Char, path: String): Edit {
        val a = minOf(e.start, e.end)
        val n = Edit(e.text.replaceRange(a, maxOf(e.start, e.end), k.toString()), a + 1)
        return if (path.endsWith(".xml")) XmlText.onType(e, n) else Editing.onType(e, n, Editing.isCode(path))
    }
    /** Escreve [keys] como no teclado, uma tecla de cada vez. */
    private fun check(want: String, from: String, keys: String, path: String = "A.kt") {
        val s = real(from); val i = s.indexOf('|')
        var e = if (i >= 0) Edit(s.replaceFirst("|", ""), i) else { val a = s.indexOf('«'); val b = s.indexOf('»') - 1; Edit(s.replace("«", "").replace("»", ""), a, b) }
        for (k in real(keys)) e = put(e, k, path)
        assertEquals(real(want), show(e))
    }
    private fun erase(want: String, from: String, path: String = "A.kt") {
        val i = from.indexOf('|'); val t = from.replaceFirst("|", "")
        val o = Edit(t, i); val n = Edit(t.removeRange(i - 1, i), i - 1)
        assertEquals(want, show(if (path.endsWith(".xml")) XmlText.onType(o, n) else Editing.onType(o, n)))
    }

    @Test fun parenteses() {
        check("f(|)", "f|", "("); check("a[|]", "a|", "["); check("fun a() {|}", "fun a() |", "{")
        check("foo(|).size", "foo|.size", "("); check("a(|) + b", "a| + b", "("); check("f(g(|))", "f(|)", "g(")
        check("fun a() {\n    |\n}", "|", "fun a() {\n"); check("f(g(1))|", "|", "f(g(1))")
        // à frente de um nome não se fecha
        check("(|nome", "|nome", "("); check("(|-1", "|-1", "(")
    }
    @Test fun soFechaOQueFalta() {
        check("f(|)", "f|)", "("); check("f(g(1)|)", "f(g(1|)", ")"); check("f(g(1))|", "f(g(1)|)", ")")
        check("f(\n    g(|)\n)", "f(\n    g|\n)", "("); check("f(\n    x = g(|))", "f(\n    x = g|)", "(")
    }
    @Test fun aspas() {
        check("val a = \"|\"", "val a = |", "\""); check("val a = \"abc\"|", "val a = |", "\"abc\""); check("\"a\\\"|\"", "\"a|\"", "\\\"")
        check("val a = \"abc \"|", "val a = \"abc |", "\""); check("val a = \"\"\"|\"\"\"", "val a = |", "\"\"\""); check("val a = \"\"\"x\"\"\"|", "val a = |", "\"\"\"x\"\"\"")
        check("'|'", "|", "'"); check("'a'|", "|", "'a'"); check("'('|", "|", "'('"); check("'\\''|", "|", "'\\''"); check("'\"'|", "|", "'\"'")
        check("// d'|", "// d|", "'"); check("// '|", "// |", "'"); check("/* '|", "/* |", "'")
    }
    @Test fun dentroDeTexto() {
        check("\"§{|}\"", "\"|\"", "§{"); check("\"§{f(|)}\"", "\"|\"", "§{f("); check("\"§{f(1)} x\"|", "|", "\"§{f(1)} x\"")
        check("\"Olá (|)\"", "\"Olá |\"", "("); check("\"\\(|\"", "\"|\"", "\\("); check("\"\"\"§{|}\"\"\"", "\"\"\"|\"\"\"", "§{")
        // um parêntese num texto ou num comentário não conta para os do código
        check("f(\")\", g(|))", "f(\")\", g|)", "("); check("f(|) // )", "f| // )", "(")
    }
    @Test fun tipos() {
        check("val a: List<|>", "val a: List|", "<"); check("val a: Map<String, List<Int>>|", "val a: |", "Map<String, List<Int>>")
        check("listOf<|>()", "listOf|()", "<"); check("fun <|>", "|", "fun <"); check("List<(Int) -> Unit>|", "|", "List<(Int) -> Unit>")
        check("a <|", "a |", "<"); check("i<|", "i|", "<"); check("a < b >|", "|", "a < b >"); check("x.size<|", "x.size|", "<")
    }
    @Test fun selecao() {
        check("(«abc»)", "«abc»", "("); check("\"§{«nome»}\"", "\"§«nome»\"", "{"); check("\"«abc»\"", "«abc»", "\""); check("[(«a»)]", "«a»", "[(")
        check("x|", "«abc»", "x"); check("'«a»'", "«a»", "'")
        // nunca substitui, mesmo com várias linhas ou com mais de uma letra entre plicas
        for (path in listOf("A.kt", "LEIA.md", "a.xml")) for (p in listOf("\"\"", "''", "[]", "()", "{}")) for (x in listOf("a", "nome", "val a = 1\nval b = 2")) check("x ${p[0]}«$x»${p[1]} y", "x «$x» y", p.take(1), path)
        check("\"\"\"«a\nb»\"\"\"", "«a\nb»", "\"\"\"")
    }
    /** Nem todos os teclados escrevem da mesma maneira. */
    @Test fun selecaoNoutrosTeclados() {
        // seleção ao contrário, e o par escrito de uma vez
        assertEquals("x («abc»)", show(Editing.onType(Edit("x abc", 5, 2), Edit("x (", 3))))
        assertEquals("x («abc»)", show(Editing.onType(Edit("x abc", 2, 5), Edit("x ()", 3))))
        // primeiro apaga, depois escreve
        val sel = Edit("x abc y", 2, 5); val gone = Edit("x  y", 2)
        assertEquals("x \"«abc»\" y", show(Editing.wrapLate(sel, gone, Edit("x \" y", 3))!!))
        assertNull(Editing.wrapLate(sel, gone, Edit("x z y", 3))); assertNull(Editing.wrapLate(sel, Edit("x  y", 1), Edit("x( y", 2)))
        assertEquals("x | y", show(Editing.onType(sel, gone)))
    }
    /** Duas teclas antes de o ecrã se atualizar: a segunda não pode apagar o fecho que a Forja pôs. */
    @Test fun teclasSeguidas() {
        val raw = Edit("f(\")", 3); val real = Edit("f(\"\")", 3)
        assertEquals("f(\"a|\")", show(Editing.rebase(raw, real, Edit("f(\"a)", 4))!!)); assertEquals(real, Editing.rebase(raw, real, raw))
        assertEquals("(x|)", show(Editing.rebase(Edit("(", 1), Edit("(abc)", 1, 4), Edit("(x", 2))!!))
        assertNull(Editing.rebase(raw, real, Edit("f()", 2))); assertNull(Editing.rebase(raw, real, Edit("f(\")", 1)))
    }
    @Test fun palavraNoDedo() {
        val s = "val nome_1 = f(x)\n\n  \uD83D\uDE00"
        for (i in 4..10) assertEquals(4 to 10, Editing.wordAt(s, i))
        assertEquals(11 to 12, Editing.wordAt(s, 11)); assertEquals(18 to 18, Editing.wordAt(s, 18)); assertEquals(20 to 20, Editing.wordAt(s, 20))
        assertEquals(21 to 23, Editing.wordAt(s, 21)); assertEquals(21 to 23, Editing.wordAt(s, 23)); assertEquals(0 to 0, Editing.wordAt("", 5))
        assertEquals(0f, Editing.pull(50f, 40f, 60f, 20f), 0f); assertEquals(-0.5f, Editing.pull(30f, 40f, 60f, 20f), 0f); assertEquals(1f, Editing.pull(900f, 40f, 60f, 20f), 0f)
    }
    @Test fun apagar() {
        for (p in listOf("()", "[]", "{}", "\"\"", "''", "<>")) erase("x|", "x" + p[0] + "|" + p[1])
        erase("(|a)", "(x|a)"); erase("|a)", "(|a)"); erase("<a b=\"@|\"", "<a b=\"@{|}\"", "a.xml")
    }
    @Test fun outrosFicheiros() {
        check("não é d'|", "não é d|", "'", "LEIA.md"); check("a (|)", "a |", "(", "LEIA.md"); check("'|", "|", "'", "a.properties"); check("{\n    \"a\": [|]\n}", "|", "{\n\"a\": [", "a.json")
        check("<a b=\"@{|}\"/>", "<a b=\"@|\"/>", "{", "a.xml"); check("<a>x (y)|</a>", "<a>x |</a>", "(y)", "a.xml"); check("<a>(«x»)</a>", "<a>«x»</a>", "(", "a.xml")
    }
    /** Escrever um modelo do princípio ao fim, com o fecho automático ligado, tem de dar o mesmo código. */
    @Test fun escreverOsModelos() {
        val d = java.nio.file.Files.createTempDirectory("p").toFile()
        for (t in Templates.ALL) for ((k, x) in Templates.create(d, t.id, "a.b", t.id).texts().filterKeys { it.endsWith(".kt") }) {
            // sem mudanças de linha nem espaços à esquerda: a indentação automática é outra conversa
            for (l in x.lines().map { it.trim() }) { var e = Edit("", 0); for (c in l) e = put(e, c, k); assertEquals(l, e.text.substring(0, e.start)); assertTrue("$l → ${e.text}", e.text.substring(e.start).all { it in ")]}\">'" }) }
        }
        d.deleteRecursively()
    }
    @Test fun nuncaFalha() {
        val s = "fun a() { f(\"§{b[1]} \\\" x\", 'c') /* ( */ // {\n val r = \"\"\"§{x}\"\"\"\n `a (b`() }\n\"§{".let(::real)
        for (i in 0..s.length) for (c in "()[]{}\"'<>\\§".let(::real)) for (p in listOf("A.kt", "a.md", "a.xml")) { val e = put(Edit(s, i), c, p); assertTrue(e.start in 0..e.text.length) }
    }
}
