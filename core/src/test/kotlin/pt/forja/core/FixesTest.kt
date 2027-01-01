package pt.forja.core

import org.junit.Assert.*
import org.junit.Test

class FixesTest {
    private val ix = ProjectIndex()
    private val fx = Fixer(ix)
    private fun fixes(s: String, path: String = "a/A.kt"): List<Fix> { ix.update(mapOf(path to s)); return fx.fill(ix.problems(path, s), s).flatMap { it.fixes } }
    private fun first(s: String, path: String = "a/A.kt") = fixes(s, path).first().apply(Edit(s, 0)).text
    private fun all(s: String, path: String = "a/A.kt"): String { ix.update(mapOf(path to s)); return fx.fixAll(path, Edit(s, 0)).text }

    @Test fun imports() {
        val s = "package a\n\nimport b.Item\nimport b.Items\n\nval x = Items()\n"
        assertEquals("package a\n\nimport b.Items\n\nval x = Items()\n", first(s)); assertEquals("Remover import", fixes(s).single().label)
        assertEquals("package a\n\nimport b.Items\n\nval x = Items()\n", first(s.replace("import b.Item\nimport b.Items", "import b.Items\nimport b.Item")))
        assertEquals(0, fixes("package a\n\nimport b.plus\nimport b.C\n\nval x = C() + C()\n").size)
        val t = "package a\n\nimport b.Nada\n\n@Composable\nfun A() {\n    var x by remember { mutableStateOf(0) }\n    Text(\"\", Modifier.padding(8.dp))\n}\n"
        val r = all(t); assertEquals(r, 0, ix.problems("a/A.kt", r).size); assertFalse("Nada" in r); assertTrue(r, "import androidx.compose.runtime.setValue\n" in r)
        // o cursor fica no mesmo sítio do código
        val at = t.indexOf("remember"); val e = fx.fixAll("a/A.kt", Edit(t, at)); assertEquals(e.text.indexOf("remember {"), e.start)
        // o mesmo nome em dois pacotes: quem programa escolhe
        ix.update(mapOf("b/B.kt" to "package b\nclass Card", "a/A.kt" to "package a\nval c = Card()\n"))
        val p = ix.problems("a/A.kt", "package a\nval c = Card()\n").single()
        assertEquals(listOf("Importar b.Card", "Importar androidx.compose.material3.Card"), fx.fixes(p, "package a\nval c = Card()\n").map { it.label })
    }

    @Test fun sintaxe() {
        fun ok(want: String, s: String) { assertEquals(want, first(s)); assertEquals(want, all(s)) }
        ok("fun a() {\n    b(1)\n}\n", "fun a() {\n    b(1\n}\n")
        ok("fun a() {\n    if (x) {\n        b()\n    }\n    c()\n}\n", "fun a() {\n    if (x) {\n        b()\n    c()\n}\n")
        ok("class A {\n    fun a() {\n        b()\n    }\n\n    fun c() {\n    }\n}\n", "class A {\n    fun a() {\n        b()\n\n    fun c() {\n    }\n}\n")
        ok("fun a() {\n    if (x) {\n    }\n}\n", "fun a() {\n    if (x {\n    }\n}\n")
        ok("fun a() {\n    b(\n        c = 1,\n        d = 2\n    )\n    e()\n}\n", "fun a() {\n    b(\n        c = 1,\n        d = 2\n    e()\n}\n")
        ok("fun a() {\n    b(onClick = { c() })\n}\n", "fun a() {\n    b(onClick = { c() )\n}\n")
        ok("fun a() {\n    b()\n}\n", "fun a() {\n    b()\n}\n}\n")
        ok("fun a() {\n    b(1)\n}\n", "fun a() {\n    b(1))\n}\n")
        ok("fun a() {\n    t(\"abc\")\n}\n", "fun a() {\n    t(\"abc)\n}\n")
        ok("val s = \"abc\"\n", "val s = \"abc\n"); ok("val s = t(\"abc\")\n", "val s = t(\"abc\"\")\n"); ok("/* a */", "/* a")
        ok("fun a(x: Int) {\n}\n", "fum a(x: Int) {\n}\n"); ok("private val x = 1\n", "privat val x = 1\n")
        ok("fun a() {\n    b()\n}", "fun a() {\n    b()")
    }

    @Test fun xml() {
        assertEquals("<a>\n    <b></b></a>", first("<a>\n    <b></a>", "x.xml")); assertEquals("<a>\n</a>", first("<a>", "x.xml")); assertEquals("<a>\n</a>\n", first("<a>\n</b>\n</a>\n", "x.xml"))
        assertEquals(0, ix.problems("x.xml", all("<a>\n<b>\n<c></a>", "x.xml")).size)
    }

    @Test fun modelosSemProblemas() {
        val d = java.nio.file.Files.createTempDirectory("f").toFile()
        for (t in Templates.ALL) { val s = Templates.create(d, t.id, "a.b", t.id).texts(); ix.update(s); s.forEach { (k, x) -> assertEquals(k, emptyList<String>(), ix.problems(k, x).map { "${it.line} ${it.message}" }); assertEquals(x, fx.fixAll(k, Edit(x, 0)).text) } }
        d.deleteRecursively()
    }

    private fun build(s: String, line: Int, col: Int, msg: String): List<Fix> {
        ix.update(mapOf("a/A.kt" to s))
        return fx.fixes(BuildLog.problems("e: file:///x/a/A.kt:$line:$col $msg").single().let { Problem("a/A.kt", 0, 0, it.line, it.message, it.severity, col = it.col) }, s)
    }
    private fun Fix.on() = apply(Edit(on, 0)).text

    /** Mensagens tal como o Kotlin 2.0.21 as escreve. */
    @Test fun compilador() {
        assertEquals("fun f() {\n    println(1)\n}", build("fun f() {\n    printn(1)\n}", 2, 5, "Unresolved reference 'printn'.").first().on())
        assertEquals(listOf("?.", "!!."), build("val l = s.length", 1, 10, "Only safe (?.) or non-null asserted (!!.) calls are allowed on a nullable receiver of type 'kotlin.String?'.").map { it.changes[0].text })
        assertEquals("fun f() {\n    var k = 1\n    k = 2\n}", build("fun f() {\n    val k = 1\n    k = 2\n}", 3, 5, "'val' cannot be reassigned.").single().on())
        fun conv(want: String, e: String, from: String, to: String) = assertEquals("val a = g($want)", build("val a = g($e)", 1, 11, "Argument type mismatch: actual type is '$from', but '$to' was expected.").first().on())
        conv("n.toString()", "n", "kotlin.Int", "kotlin.String"); conv("(n + 1).toString()", "n + 1", "kotlin.Int", "kotlin.String"); conv("1.5f", "1.5", "kotlin.Double", "kotlin.Float")
        conv("s.b(1, 2) ?: \"\"", "s.b(1, 2)", "kotlin.String?", "kotlin.String"); conv("\"1\".toIntOrNull() ?: 0", "\"1\"", "kotlin.String", "kotlin.Int")
        assertEquals("package a\n\nimport androidx.compose.ui.unit.dp\n\nval a = g(8.dp)", build("package a\n\nval a = g(8)", 3, 11, "Argument type mismatch: actual type is 'kotlin.Int', but 'androidx.compose.ui.unit.Dp' was expected.").single().on().replace("dp\nval", "dp\n\nval"))
        val w = "fun f() {\n    when (e) {\n        E.A -> {}\n    }\n}"
        assertEquals("fun f() {\n    when (e) {\n        E.A -> {}\n        E.B -> TODO()\n        E.C -> TODO()\n    }\n}", build(w, 2, 5, "'when' expression must be exhaustive. Add the 'B', 'C' branches or an 'else' branch.")[0].on())
        assertEquals("val w = when (x) { is S.X -> 1\n    is S.Y -> TODO()\n}", build("val w = when (x) { is S.X -> 1 }", 1, 9, "'when' expression must be exhaustive. Add the 'is Y' branch or an 'else' branch.")[0].on())
        assertEquals("package a\n\nimport androidx.compose.material3.ExperimentalMaterial3Api\n@OptIn(ExperimentalMaterial3Api::class)\nfun f() {\n    Bar()\n}", build("package a\n\nfun f() {\n    Bar()\n}", 4, 5, "This material API is experimental and is likely to change or to be removed in the future.").single().on().replace("Api\n\n@", "Api\n@"))
        assertTrue("import androidx.compose.material.icons.filled.Add\n" in build("package a\n\nval i = Icons.Default.Add", 3, 23, "Unresolved reference 'Add'.").single().on())
        assertTrue("@Composable\nfun f()" in build("package a\n\nfun f() {\n    Text(\"\")\n}", 4, 5, "@Composable invocations can only happen from the context of a @Composable function").single().on())
        // se o código mudou entretanto, não inventa
        assertEquals(0, build("fun f() {\n    outro(1)\n}", 2, 5, "Unresolved reference 'printn'.").size)
    }

    @Test fun errosAcompanhamEdicao() {
        fun p(l: Int) = Problem("a", 0, 0, l, "m", Severity.ERROR, col = 2)
        val r = Fixer.rebase(listOf(p(1), p(2), p(3)), "a\nb\nc", "x\na\nB\nc")
        assertEquals(listOf(2 to 2, 2 to 0, 4 to 2), r.map { it.line to it.col })
        assertEquals(6, Fixer.rebase(listOf(p(1)), "xab", "novoxab").single().col)
        assertEquals(listOf(1, 2, 4), Fixer.rebase(listOf(p(1), p(2), p(3)), "a\nb\nc", "a\nb\nx\nc").map { it.line })
    }
}
