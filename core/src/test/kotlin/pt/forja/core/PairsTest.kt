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
        check("x|", "«abc»", "x"); check("\"|", "«a\nb»", "\""); check("'«a»'", "«a»", "'")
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
