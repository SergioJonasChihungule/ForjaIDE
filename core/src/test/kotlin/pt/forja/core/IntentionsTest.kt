package pt.forja.core

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class IntentionsTest {
    private val d = "$"
    private val xml = "app/src/main/res/values/strings.xml"
    private val env = mapOf(xml to "<resources>\n    <string name=\"app_name\">X</string>\n</resources>\n", "app/build.gradle.kts" to "android {\n    namespace = \"a.b\"\n}\n")

    private class R(val all: List<Intention>, val text: String, val at: Int, val files: Map<String, String>) {
        val titles = all.map { it.title }
        fun pick(t: String): Intention { val (g, c) = if (" > " in t) t.split(" > ") else listOf(t, ""); val i = all.firstOrNull { it.title == g } ?: throw AssertionError("Sem '$g' em $titles"); return if (c.isEmpty()) i else i.children.first { it.title == c } }
        /** O resultado com o cursor marcado. */
        fun run(t: String): String { val i = pick(t); val r = i.apply(text); val c = i.caretAfter(at); return r.substring(0, c) + "|" + r.substring(c) }
        fun text(t: String) = pick(t).apply(text)
    }
    private fun at(s: String, more: Map<String, String> = emptyMap()): R {
        val i = s.indexOf('|'); val t = s.removeRange(i, i + 1); val j = t.indexOf('¦'); val x = if (j < 0) t else t.removeRange(j, j + 1)
        val fs = env + more + ("a/A.kt" to x); val ix = ProjectIndex(); ix.update(fs)
        return R(ix.intentions("a/A.kt", x, i, if (j < 0) i else j, fs), x, i, fs)
    }
    private fun c(body: String) = "package a.b\n\n@Composable\nfun T() {\n$body\n}\n"
    private fun body(s: String) = s.substringAfter("fun T() {\n").removeSuffix("\n}\n")

    @Test fun envolverERetirar() {
        val r = at(c("    Te|xt(\n        \"a\"\n    )"))
        val x = r.run("Envolver com > Box")
        assertTrue(x, x.startsWith("package a.b\n\nimport androidx.compose.foundation.layout.Box\n\n@Composable")); assertEquals("    Box| {\n        Text(\n            \"a\"\n        )\n    }", body(x))
        val k = at(c("    Col|umn {\n        Text(\"a\")\n        Text(\"b\")\n    }"))
        assertEquals("    Text(\"a\")\n    Text(\"b\")", body(k.text("Retirar Column e manter o conteúdo"))); assertTrue(k.text("Apagar Column").endsWith("fun T() {\n}\n"))
        assertEquals("    Column(modifier = Modifier|) {\n        Text(\"a\")\n        Text(\"b\")\n    }", body(k.run("Juntar modifier a Column")))
        // um valor de outra chamada não é uma instrução, e um lambda com parâmetros não se pode desfazer
        assertFalse("Envolver com" in at(c("    val x = Te|xt(\"a\")")).titles)
        assertFalse(at(c("    Scaf|fold { p ->\n        Text(\"a\")\n    }")).titles.any { it.startsWith("Retirar") })
        assertFalse("Envolver com" in at("fun f() { Te|xt(\"a\") }").titles)
        assertEquals("    Text(\"a\", modifier = Modifier|)", body(at(c("    Text(\"|a\")")).run("Juntar modifier a Text")))
        assertFalse(at(c("    Te|xt(\"a\", Modifier.padding(8.dp))")).titles.any { it.startsWith("Juntar modifier") })
        assertTrue("Envolver com" in at(c("    LazyColumn {\n        items(l) { x ->\n            Te|xt(x)\n        }\n    }")).titles)
        // as linhas de uma string comprida não mudam
        assertTrue(at(c("    Te|xt(\"\"\"x\n  y\"\"\")")).text("Envolver com > Row").contains("x\n  y"))
    }
    @Test fun recursos() {
        val r = at(c("    Text(\"Olá, |José & 'Ana'!\")"))
        val i = r.pick("Extrair para strings.xml (ola_jose_ana)")
        val x = i.apply(r.text); assertTrue(x, x.contains("Text(stringResource(R.string.ola_jose_ana))") && x.contains("import androidx.compose.ui.res.stringResource")); assertFalse(x.contains("import a.b.R"))
        assertEquals("<resources>\n    <string name=\"app_name\">X</string>\n    <string name=\"ola_jose_ana\">Olá, José &amp; \\'Ana\\'!</string>\n</resources>\n", i.applyOthers(r.files)[xml])
        val same = at(c("    Text(\"|X\")").replace("a.b", "a.b.ui")); val s = same.pick("Usar o recurso R.string.app_name"); assertTrue(s.others.isEmpty()); assertTrue(s.apply(same.text).contains("import a.b.R\n"))
        for (no in listOf("    Button(onClick = { f(\"|a\") }) { }", "    Text(\"|a ${d}b\")", "    LaunchedEffect(Unit) { f(\"|a\") }")) assertFalse(no, at(c(no)).titles.any { "strings.xml" in it })
        assertEquals("texto_3_maos", Intentions.slug("3 mãos")); assertEquals("texto", Intentions.slug("…")); assertEquals("texto_new", Intentions.slug("New"))
    }
    @Test fun estado() {
        val a = at(c("    val x = muta|bleStateOf(0)"))
        assertTrue(a.text("Guardar com remember").contains("val x = remember { mutableStateOf(0) }")); assertTrue(a.text("Usar mutableIntStateOf").contains("import androidx.compose.runtime.mutableIntStateOf"))
        val b = at(c("    var x by remem|ber { mutableStateOf(\"\") }"))
        assertFalse("Guardar com remember" in b.titles); assertTrue(b.text("Usar rememberSaveable").contains("by rememberSaveable { mutableStateOf(\"\") }"))
        assertFalse("Guardar com remember" in at("class V : ViewModel() {\n    val x = muta|bleStateOf(0)\n}").titles)
    }
    @Test fun funcoes() {
        val th = mapOf("a/T.kt" to "package a.b.ui\n\n@Composable\nfun AppTheme(content: @Composable () -> Unit) {\n}\n")
        val x = at("package a.b\n\n@Composable\nfun Ca|rtao(nome: String, n: Int = 1, onOk: () -> Unit, mudou: (Int, String) -> Unit) {\n    Text(nome)\n}\n", th)
        val p = x.text("Criar @Preview de Cartao")
        assertTrue(p, p.contains("import a.b.ui.AppTheme\n") && p.endsWith("}\n\n@Preview(showBackground = true)\n@Composable\nprivate fun CartaoPreview() {\n    AppTheme {\n        Cartao(nome = \"Nome\", onOk = {}, mudou = { _, _ -> })\n    }\n}\n"))
        assertFalse(at("class U(val a: Int)\n@Composable\nfun Ca|rtao(u: U) {\n}\n").titles.any { "@Preview" in it })
        assertTrue(at("@Composable\nfun C|(content: @Composable () -> Unit) {\n    Column {\n        content()\n    }\n}\n").text("Juntar parâmetro modifier a C").contains("fun C(modifier: Modifier = Modifier, content: @Composable () -> Unit) {\n    Column(modifier = modifier) {"))
        val e = at("fun so|ma(a: Int, b: Int): Int {\n    return a + b\n}\n"); assertEquals("fun soma(a: Int, b: Int): Int = a + b\n", e.text("Converter para função de expressão")); assertEquals("private fun soma(a: Int, b: Int): Int {\n    return a + b\n}\n", e.text("Tornar soma privado"))
        assertEquals("fun soma(a: Int): Int {\n    return a + 1\n}\n", at("fun so|ma(a: Int): Int = a + 1\n").text("Converter para função com bloco"))
        assertEquals("@A(1)\nfun f() {}\n", at("@A(1)\nprivate fun f|() {}\n").text("Tornar f público"))
    }
    @Test fun codigo() {
        fun f(x: String) = at("fun f(a: Int) {\n    $x\n}\n")
        fun body(s: String) = s.substringAfter("{\n    ").removeSuffix("\n}\n")
        assertEquals("val x: Int = 1", body(f("val |x = 1").text("Indicar o tipo: Int"))); assertEquals("val x = 1L", body(f("val |x: Long = 1L").text("Retirar o tipo"))); assertFalse("Retirar o tipo" in f("val |x: Long = 1").titles)
        assertTrue("Mudar para val" in f("var |x = 1; print(x)").titles); assertFalse("Mudar para val" in f("var |x = 1; x += 2").titles); assertFalse("Mudar para val" in at("var x| = 1\n").titles)
        assertEquals("print(\"a${d}{x}b ${d}{y.z()} ${d}w\")", body(f("print(\"|a\" + x + \"b \" + y.z() + \" \" + w)").text("Converter para string com ${d}variáveis")))
        assertFalse(f("print(x * \"|a\" + b)").titles.any { "string com" in it })
        assertEquals("if (a <= 1) {\n        y()\n    } else {\n        x()\n    }", body(f("i|f (a > 1) {\n        x()\n    } else {\n        y()\n    }").text("Inverter o if")))
        for ((a, b) in listOf("ok" to "!ok", "!ok" to "ok", "a && b" to "!(a && b)", "x.y(1)" to "!x.y(1)", "x is Y" to "!(x is Y)", "a == b && c" to "!(a == b && c)", "x in y" to "!(x in y)")) assertTrue(a, f("i|f ($a) { x() } else { y() }").text("Inverter o if").contains("if ($b) { y() } else { x() }"))
        assertEquals("when {\n        a > 1 -> {\n            x()\n        }\n        a > 0 -> { z() }\n        else -> { y() }\n    }", body(f("i|f (a > 1) {\n        x()\n    } else if (a > 0) { z() } else { y() }").text("Converter if em when")))
    }
    @Test fun argumentos() {
        val a = at(c("    Row|(Modifier.padding(8.dp), verticalAlignment = Alignment.Top) { }"))
        assertEquals("    Row(\n        Modifier.padding(8.dp),\n        verticalAlignment = Alignment.Top\n    ) { }", body(a.text("Pôr cada argumento numa linha")))
        assertEquals("    Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.Top) { }", body(a.text("Juntar o nome aos argumentos")))
        assertEquals("    Row(a = 1, b = 2)", body(at(c("    Row|(\n        a = 1,\n        b = 2\n    )")).text("Juntar os argumentos numa linha")))
        assertTrue(at("fun g(x: Map<String, Int>, y: (Int, Int) -> Unit, z: Int) {}\nfun f() {\n    g|(a, b, 3)\n}\n").text("Juntar o nome aos argumentos").contains("g(x = a, y = b, z = 3)"))
    }
    @Test fun selecao() {
        val r = at("fun f() {\n|    a()\n    b()¦\n}\n"); assertEquals("fun f() {\n    if () {\n        a()\n        b()\n    }\n}\n", r.text("Envolver com > if")); assertTrue("Comentar" in r.titles); assertFalse("Extrair para variável" in r.titles)
        assertTrue(at("fun f() {\n    print(|x.total()¦)\n}\n").text("Extrair para variável").contains("val total = x.total()\n    print(total)"))
    }
    @Test fun nadaOndeNaoDeve() {
        assertEquals(emptyList<String>(), at("// Te|xt(\"a\")\n").titles); assertEquals(emptyList<String>(), at("|").titles); assertEquals(listOf("Organizar os imports"), at("import b.C\nimport a.|B\nval x = B() to C()\n").titles)
    }

    /** Em todas as posições dos modelos: nenhuma ação rebenta nem estraga a sintaxe. */
    @Test fun todasAsPosicoes() {
        val dir = Files.createTempDirectory("i").toFile(); var n = 0; val seen = HashSet<String>()
        for (t in Templates.ALL) {
            val fs = Templates.create(dir, t.id, "a.b", t.id).texts(); val ix = ProjectIndex(); ix.update(fs)
            for ((p, s) in fs) if (p.endsWith(".kt")) {
                val done = HashSet<String>()
                for (i in 0..s.length) for (x in ix.intentions(p, s, i, i, fs).flatMap { it.children.ifEmpty { listOf(it) } }) {
                    val r = x.apply(s); assertTrue("${x.title} em $i", x.caretAfter(i) in 0..r.length)
                    if (!done.add(r)) continue
                    n++; seen.add(x.title)
                    val e = Parser(r, p).parseFile().errors; assertTrue("${x.title} em $p:${Editing.lineOf(s, i)}: ${e.firstOrNull()?.message}\n$r", e.isEmpty())
                    val k = ix.problems(p, r).filter { it.severity == Severity.ERROR }; assertTrue("${x.title} em $p:${Editing.lineOf(s, i)}: ${k.joinToString { it.message }}\n$r", k.isEmpty())
                }
            }
        }
        dir.deleteRecursively(); println("$n resultados, ${seen.size} ações"); assertTrue("$n $seen", n > 200)
    }
    /** Enquanto se escreve, o código está incompleto: só interessa não rebentar. */
    @Test fun codigoIncompleto() {
        val dir = Files.createTempDirectory("i").toFile(); val fs = Templates.create(dir, "l", "a.b", "lista").texts(); val ix = ProjectIndex(); ix.update(fs)
        val (p, s) = fs.entries.first { it.key.endsWith("MainActivity.kt") }
        for (cut in 0..s.length step 7) { val x = s.substring(0, cut); ix.intentions(p, x, cut, cut, fs).forEach { it.apply(x) }; val y = s.removeRange(cut, minOf(s.length, cut + 5)); ix.intentions(p, y, cut, cut, fs).forEach { it.apply(y) } }
        dir.deleteRecursively()
    }
}
