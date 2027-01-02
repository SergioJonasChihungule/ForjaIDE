package pt.forja.core

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ToolsTest {
    private fun type(s: String, c: String): String { val i = s.indexOf('|'); val t = s.replace("|", ""); val r = Editing.onType(Edit(t, i), Edit(t.substring(0, i) + c + t.substring(i), i + c.length)); return r.text.substring(0, r.start) + "|" + r.text.substring(r.start) }

    @Test fun escrita() {
        assertEquals("f(|)", type("f|", "(")); assertEquals("f()|", type("f(|)", ")")); assertEquals("a {\n    |\n}", type("a {|}", "\n"))
        assertEquals("    x\n    |", type("    x|", "\n")); assertEquals("a\"|", type("a|", "\"")); assertEquals("a(b|", type("a(|", "b"))
        assertEquals(Edit("f", 1), Editing.onType(Edit("f()", 2), Edit("f)", 1)))
    }
    @Test fun cursorVisivel() {
        assertEquals(0, Editing.reveal(0, 500, 100, 120, 20)); assertEquals(540, Editing.reveal(0, 500, 1000, 1020, 20)); assertEquals(180, Editing.reveal(600, 500, 200, 220, 20))
        assertEquals(0, Editing.reveal(50, 500, 5, 25, 20)); assertEquals(1000, Editing.reveal(0, 20, 1000, 1020, 20))
    }
    @Test fun linhas() {
        assertEquals("// a\n// b", Editing.toggleComment(Edit("a\nb", 0, 3)).text); assertEquals("a\nb", Editing.toggleComment(Edit("// a\n// b", 0, 9)).text)
        assertEquals("b\na", Editing.moveLine(Edit("a\nb", 2), true).text); assertEquals("b\na", Editing.moveLine(Edit("a\nb", 0), false).text)
        assertEquals("a\na\nb", Editing.duplicateLine(Edit("a\nb", 0)).text); assertEquals("b", Editing.deleteLine(Edit("a\nb", 0)).text); assertEquals("a", Editing.deleteLine(Edit("a\nb", 2)).text)
    }
    @Test fun formatar() {
        val s = "fun a() {\nif (x) {\nb(\nc\n)\n}\nval s = \"\"\"\n  fica\n\"\"\"\nModifier\n.size(1)\n}\n"
        val r = "fun a() {\n    if (x) {\n        b(\n            c\n        )\n    }\n    val s = \"\"\"\n  fica\n\"\"\"\n    Modifier\n        .size(1)\n}\n"
        assertEquals(r, Editing.format(s)); assertEquals(r, Editing.format(r))
        val d = Files.createTempDirectory("f").toFile()
        Templates.ALL.forEach { t -> Templates.create(d, t.id, "a.b", t.id).texts().filterKeys { it.endsWith(".kt") }.forEach { (k, x) -> assertEquals(k, x, Editing.format(x)) } }
        d.deleteRecursively()
    }
    @Test fun diagnosticos() {
        val ix = ProjectIndex()
        fun p(s: String): List<Problem> { ix.update(mapOf("a/A.kt" to s)); return ix.problems("a/A.kt", s) }
        assertTrue(p("fun a() { b(").any { it.message.contains("por fechar") })
        assertTrue(p("val s = \"abc\n").any { it.message.contains("String") })
        val q = p("package a\n\n@Composable\nfun A() {\n    var x by remember { mutableStateOf(0) }\n    Text(\"\", Modifier.padding(8.dp))\n}\n")
        assertEquals(setOf("Composable", "remember", "mutableStateOf", "Text", "Modifier", "padding", "dp", "getValue", "setValue"), q.mapNotNull { it.importFix?.substringAfterLast('.') }.toSet())
        assertEquals(0, p("import b.C\nval x = \"${'$'}{if (y is C) \"${'$'}y\" else 0}\"\n").size)
        assertEquals(0, p("fun f() { @Suppress(\"x\") g(1) }\nclass A { var a = 1; private set\n var b = 2 }\nfun g(i: Int) = i\n").size)
        assertEquals(1, p("fun f(c: Boolean) { val a = if (c) { x -> x } else null }").size)
        var s = "package a\n\nfun f() {}\n"; s = Editing.addImport(s, "b.C"); s = Editing.addImport(s, "a.B"); assertTrue(s, s.startsWith("package a\n\nimport a.B\nimport b.C\n"))
        assertEquals(1, ix.problems("x.xml", "<a>\n<b></a>").size); assertEquals(0, ix.problems("x.xml", "<?xml version=\"1.0\"?><a><b x=\"1>2\"/></a>").size)
    }
    @Test fun completar() {
        val ix = ProjectIndex()
        fun c(s: String): List<String> { val i = s.indexOf('|'); val t = s.replace("|", ""); ix.update(mapOf("A.kt" to t)); return ix.complete("A.kt", t, i).map { it.label } }
        assertEquals("LazyColumn", c("fun a() { LazyC| }")[0]); assertTrue("padding" in c("val m = Modifier.fillMaxSize().pad|")); assertTrue("CenterStart" in c("val a = Alignment.C|"))
        assertTrue("name" in c("data class U(val name: String)\nfun f(u: U) { u.| }")); assertTrue(c("val a = \"Te|\"").isEmpty()); assertTrue(c("// Te|").isEmpty()); assertTrue("dp" in c("val a = 8.|"))
        val t = "package a\n\nfun f() { Tex }\n"; ix.update(mapOf("A.kt" to t)); val at = t.indexOf("Tex") + 3
        val r = ix.apply(t, at, ix.complete("A.kt", t, at).first { it.label == "Text" })
        assertTrue(r.text, r.text.contains("import androidx.compose.material3.Text")); assertEquals("\")", r.text.substring(r.start, r.start + 2))
    }
    @Test fun renomearEPesquisar() {
        val ix = ProjectIndex(); val fs = mapOf("A.kt" to "val foo = 1 // foo\nval s = \"foo \$foo \${foo + 1}\"\nval food = foo")
        assertEquals("val bar = 1 // foo\nval s = \"foo \$bar \${bar + 1}\"\nval food = bar", ix.rename(fs, "foo", "bar")["A.kt"])
        assertEquals(7, ix.search(fs, "FOO", false, false).size); assertEquals(0, ix.search(fs, "[", true, true).size)
    }
    @Test fun ficheiros() {
        val d = Files.createTempDirectory("p").toFile(); val p = Templates.create(d, "X", "a.b", "vazio")
        try { p.write("../fora.txt", "x"); fail() } catch (_: IllegalArgumentException) { }
        val m = "app/src/main/java/a/b/MainActivity.kt"; val old = p.read(m); p.write(m, "novo"); assertEquals(old, p.history(m).single().file.readText()); assertEquals("a.b", p.packageOf(m))
        val z = ByteArrayOutputStream(); p.exportZip(z); val q = Project.importZip(z.toByteArray().inputStream(), d, "Y"); assertEquals(p.texts(), q.texts())
        val bad = ByteArrayOutputStream(); ZipOutputStream(bad).use { it.putNextEntry(ZipEntry("../../mau.txt")); it.write(1) }
        try { Project.importZip(bad.toByteArray().inputStream(), d, "Z"); fail() } catch (_: IllegalArgumentException) { }
        d.deleteRecursively()
    }
    @Test fun json() { val v = mapOf("a" to listOf(1L, 2.5, null, true, "ç\n\"\\"), "b" to emptyMap<String, Any>()); assertEquals(v, Json.parse(Json.write(v))) }

    @Test fun compilacaoRemota() {
        GitHub.POLL = 20
        val seen = ArrayList<String>(); var fail = false; var auth: String? = "x"; var created = false
        val zip = ByteArrayOutputStream().also { ZipOutputStream(it).use { z -> z.putNextEntry(ZipEntry("app-debug.apk")); z.write("APK".toByteArray()) } }.toByteArray()
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); val base = "http://127.0.0.1:${s.address.port}"; var polls = 0
        s.createContext("/") { x ->
            val p = x.requestURI.toString(); val body = x.requestBody.readBytes().toString(Charsets.UTF_8); seen.add("${x.requestHeaders.getFirst("X-HTTP-Method-Override") ?: x.requestMethod} $p")
            var code = 200
            val r: ByteArray = when {
                p == "/repos/u/r" -> if (created) "{\"default_branch\":\"main\"}".toByteArray() else { code = 404; "{\"message\":\"Not Found\"}".toByteArray() }
                p == "/user/repos" -> { created = true; "{\"default_branch\":\"main\"}".toByteArray() }
                p.endsWith("/git/ref/heads/main") -> "{\"object\":{\"sha\":\"H\"}}".toByteArray()
                p.endsWith("/git/trees") -> { assertTrue(body.contains("\"content\":\"olá\"") && body.contains("\"sha\":\"B\"")); "{\"sha\":\"T\"}".toByteArray() }
                p.endsWith("/git/blobs") -> "{\"sha\":\"B\"}".toByteArray(); p.endsWith("/git/commits") -> "{\"sha\":\"C\"}".toByteArray()
                p.contains("runs?head_sha=C") -> (if (++polls < 2) "{\"workflow_runs\":[]}" else "{\"workflow_runs\":[{\"id\":5,\"path\":\".github/workflows/forja.yml\",\"html_url\":\"u\"}]}").toByteArray()
                p.endsWith("/runs/5") -> "{\"status\":\"completed\",\"conclusion\":\"${if (fail) "failure" else "success"}\"}".toByteArray()
                p.endsWith("/runs/5/jobs") -> "{\"jobs\":[{\"id\":7,\"conclusion\":\"${if (fail) "failure" else "success"}\",\"steps\":[{\"name\":\"Compilar APK\",\"status\":\"completed\",\"conclusion\":null}]}]}".toByteArray()
                p.endsWith("/artifacts") -> "{\"artifacts\":[{\"id\":9}]}".toByteArray()
                p.endsWith("/9/zip") || p.endsWith("/7/logs") -> { code = 302; x.responseHeaders.add("Location", base + if (p.endsWith("zip")) "/blob" else "/log"); ByteArray(0) }
                p == "/blob" -> { auth = x.requestHeaders.getFirst("Authorization"); zip }
                p == "/log" -> "2026-01-01T00:00:00.123Z e: file:///home/runner/work/r/r/app/src/main/java/a/A.kt:12:5 Unresolved reference 'x'.\n".toByteArray()
                else -> "{}".toByteArray()
            }
            x.sendResponseHeaders(code, if (r.isEmpty()) -1 else r.size.toLong()); x.responseBody.use { it.write(r) }
        }
        s.start()
        try {
            val g = GitHub("tok", base); val fs = mapOf("a.txt" to "olá".toByteArray(), "b.jar" to byteArrayOf(0, 1)); val d = Files.createTempDirectory("apk").toFile()
            val (c, _) = g.push("u", "r", fs, "m", null, false) {}
            assertEquals("C", c); assertTrue(seen.any { it == "PATCH /repos/u/r/git/refs/heads/main" })
            val r = g.await("u", "r", c, d) {}; assertEquals("APK", r.apk!!.readText()); assertNull("o token não pode seguir no redirecionamento", auth)
            try { g.push("u", "r", fs, "m", "outro", false) {}; fail() } catch (_: RemoteChanged) { }
            g.push("u", "r", fs, "m", "H", false) {}
            fail = true; val e = g.await("u", "r", c, d) {}.problems.single(); assertEquals("app/src/main/java/a/A.kt", e.file); assertEquals(12, e.line)
        } finally { s.stop(0) }
    }

    /** Num repositório com vários fluxos, como o da própria Forja, só interessa o que faz o APK, mesmo que outro apareça antes. */
    @Test fun escolheOFluxoDoApk() {
        GitHub.POLL = 20; var polls = 0
        val zip = ByteArrayOutputStream().also { ZipOutputStream(it).use { z -> z.putNextEntry(ZipEntry("app-debug.apk")); z.write("APK".toByteArray()) } }.toByteArray()
        fun run(id: Int, f: String) = "{\"id\":$id,\"path\":\".github/workflows/$f.yml\"}"
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { x ->
            val p = x.requestURI.toString()
            val r = when {
                "head_sha=" in p -> "{\"workflow_runs\":[${run(1, "offline")}${if (++polls < 3) "" else "," + run(2, "apk")}]}".toByteArray()
                p.endsWith("/runs/2") -> "{\"status\":\"completed\",\"conclusion\":\"success\"}".toByteArray()
                p.endsWith("/runs/2/artifacts") -> "{\"artifacts\":[{\"id\":9}]}".toByteArray()
                p.endsWith("/9/zip") -> zip
                p.endsWith("/runs/1") -> "{\"status\":\"completed\",\"conclusion\":\"failure\"}".toByteArray()
                else -> "{}".toByteArray()
            }
            x.sendResponseHeaders(200, r.size.toLong()); x.responseBody.use { it.write(r) }
        }
        s.start()
        try { assertEquals("APK", GitHub("t", "http://127.0.0.1:${s.address.port}").await("u", "r", "C", Files.createTempDirectory("apk").toFile()) {}.apk?.readText()) } finally { s.stop(0) }
    }

    @Test fun ligarAoGitHub() {
        assertEquals("ghp_aB3", GitHub.cleanToken(" ghp_\naB3\u200B "))
        val a = "ghp_" + "a1B2".repeat(9); val b = "ghp_" + "c3D4".repeat(9); val f = "github_pat_11ABC_" + "x".repeat(76)
        assertEquals(40, a.length); assertEquals(93, f.length)
        for ((typed, want) in listOf(a to a, f to f, a + b to b, a + a to a, "xyz$a" to a, a + f to f, "0123456789abcdef" to "0123456789abcdef")) assertEquals(want, GitHub.cleanToken(typed))
        assertTrue("faltam 3" in GitHub.describe(a.dropLast(3))); assertTrue("3 a mais" in GitHub.describe(a + "abc")); assertTrue("cortado" in GitHub.describe(f.dropLast(1))); assertTrue("expirou" in GitHub.describe(a)); assertTrue("palavra-passe" in GitHub.describe("segredo"))
        for (x in listOf(a, f, "segredo")) assertFalse("não pode revelar o token", x in GitHub.describe(x))
        for (t in listOf("", " \n", "ghp_ção", "ghp_a•b")) try { GitHub.cleanToken(t); fail(t) } catch (e: IllegalArgumentException) { if (t.isNotBlank()) assertFalse("o token não pode ir na mensagem", t in e.message!!) }
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/user") { x ->
            val ok = x.requestHeaders.getFirst("Authorization") == "Bearer bom"
            val r = (if (ok) "{\"login\":\"ana\"}" else "{\"message\":\"Bad credentials\"}").toByteArray()
            x.sendResponseHeaders(if (ok) 200 else 401, r.size.toLong()); x.responseBody.use { it.write(r) }
        }
        s.start(); val base = "http://127.0.0.1:${s.address.port}"
        try {
            assertEquals("ana", GitHub("bom", base).login())
            try { GitHub("mau", base).login(); fail() } catch (e: HttpError) { assertTrue(GitHub.explain(e), "não aceitou este token" in GitHub.explain(e)) }
        } finally { s.stop(0) }
        try { GitHub("bom", base).login(); fail() } catch (e: java.io.IOException) { assertTrue(GitHub.explain(e), "Internet" in GitHub.explain(e)) }
    }

    @Test fun terminal() {
        val b = TermBuffer()
        b.feed("10%\r20%\n\u001B[1;32mok\u001B[0m fim\u001B["); b.feed("31mX")
        assertEquals("20%\nok fimX", b.text()); assertEquals(listOf(2, -1, 1), b.lines()[1].map { it.color })
        val q = java.util.concurrent.LinkedBlockingQueue<Pair<Int, String>>(); val t = TermBuffer()
        val sh = ShellSession("/bin/sh", java.io.File("/tmp"), mapOf("X" to "val"), { t.feed(it) }, { c, d -> q.add(c to d) })
        fun done() = q.poll(30, java.util.concurrent.TimeUnit.SECONDS)
        // a marca do arranque não conta: o primeiro aviso é o do primeiro comando
        sh.run("echo \"olá \$X 'a'\"; Y=3"); assertEquals(0 to "/tmp", done()); assertEquals("olá val 'a'\n", t.text() + "\n")
        sh.run("cd / && echo \$Y"); assertEquals(0 to "/", done()); assertTrue(t.text().endsWith("3"))
        sh.run("read a; echo li \$a"); Thread.sleep(300); sh.type("isto\n"); done(); assertTrue(t.text().endsWith("li isto"))
        sh.run("naoexiste"); assertEquals(127, done()!!.first)
        sh.run("sleep 60"); Thread.sleep(1000); sh.interrupt(); assertTrue(done()!!.first != 0)
        sh.run("(cd / && exec sh -c 'trap \"\" INT; sleep 60; sleep 60')"); Thread.sleep(1000); sh.interrupt(); Thread.sleep(300); sh.interrupt("KILL"); assertEquals(137, done()!!.first)
        sh.run("echo vivo"); assertEquals(0, done()!!.first); sh.close()
    }

    @Test fun variaveisEmStrings() {
        val ix = ProjectIndex()
        fun c(s: String): List<Completion> { val i = s.indexOf('|'); val t = s.replace("|", ""); ix.update(mapOf("A.kt" to t)); return ix.complete("A.kt", t, i) }
        val d = "$"
        assertEquals(listOf("idade", "nome"), c("fun f(nome: String) { val idade = 3; print(\"Olá, $d|!\") }").map { it.label })
        assertEquals(listOf("nome"), c("fun f(nome: String) { print(\"Olá, ${d}no|!\") }").map { it.label })
        assertEquals("{nome}|", c("fun f(nome: String) { print(\"$d|abc\") }")[0].insert)
        assertTrue(c("fun f(nome: String) { print(\"custa no|\") }").isEmpty())
    }
    /** Os nomes dos parâmetros aparecem logo, a partir do índice, sem o compilador. */
    @Test fun nomesDosParametros() {
        val ix = ProjectIndex(); val row = { n: String, recv: String, p: String -> "$n\ta.b\t$recv\t$p\tUnit\tf\t$n(|)" }
        ix.signatures.load(sequenceOf(
            row("Column", "", "(modifier: Modifier = …, verticalArrangement: Vertical = …, horizontalAlignment: Horizontal = …, content: ColumnScope.() -> Unit)"),
            row("padding", "a.Modifier", "(horizontal: Dp = …, vertical: Dp = …)"), row("padding", "a.Modifier", "(all: Dp)"), row("remember", "", "(key1: Any?, calculation: () -> T)"), "estragada"
        ))
        fun c(s: String): List<Completion> { val i = s.indexOf('|'); val t = s.removeRange(i, i + 1); ix.update(mapOf("A.kt" to t)); return ix.complete("A.kt", t, i) }
        fun args(s: String) = c(s).filter { it.kind == "arg" }.map { it.label }
        // o caso da captura: o nome vem antes de VerticalPager, VerticalDivider…
        val l = c("fun T() {\n    Column(modifier = Modifier.padding(8.dp),\n        verti|) {\n        Text(\"Home\")\n    }\n}")
        assertEquals("verticalArrangement =", l[0].label); assertEquals("Vertical", l[0].type); assertEquals("verticalArrangement = |", l[0].insert)
        assertEquals(listOf("content ="), args("fun T() { Column(con|) }"))
        assertEquals(emptyList<String>(), args("fun T() { Column(Modifier, mod|, modifier = x) }"))
        assertEquals(emptyList<String>(), args("fun T() { Column(modifier = mod|) }")); assertEquals(emptyList<String>(), args("fun T() { Column(mod| = x) }"))
        assertEquals(emptyList<String>(), args("fun T() { Column { mod| } }")); assertEquals(emptyList<String>(), args("fun Column(mod|) {}")); assertEquals(emptyList<String>(), args("fun X.Column(mod|) {}"))
        assertEquals(setOf("horizontal =", "all ="), (args("val m = Modifier.padding(ho|)") + args("val m = Modifier.padding(a|)")).filter { it.startsWith("ho") || it == "all =" }.toSet())
        assertEquals(listOf("calculation ="), args("fun T() { remember<List<String>>(1, calc|) }"))
        assertEquals("idade =", c("fun pessoa(nome: String, idade: Int = 3) {}\nfun T() { pessoa(\"a, b(\", id|) }")[0].label)
        assertEquals("nome =", c("data class U(val nome: String)\nval u = U(no|)")[0].label)
        // aceitar deixa o cursor no valor
        val t = "fun T() { Column(verti) }"; val at = t.indexOf("verti") + 5; ix.update(mapOf("A.kt" to t))
        val e = ix.apply(t, at, ix.complete("A.kt", t, at).let { it[ix.pick(t, at, it)] }); assertEquals("fun T() { Column(verticalArrangement = ) }", e.text); assertEquals(e.text.indexOf("= ") + 2, e.start)
        // o que o compilador já disse de um construtor serve da próxima vez
        ix.signatures.learn(CallSite("TextStyle", false, emptySet()), listOf("color: Color = …", "fontSize: TextUnit = …")); assertEquals(listOf("fontSize ="), args("val s = TextStyle(fontS|)"))
        assertEquals(listOf("a" to "Map<String, Int>", "b" to "(X, Y) -> Z", "c" to "Int"), Signatures.split("(a: Map<String, Int> = …, b: (X, Y) -> Z, c: Int)").map { it.name to it.type })
        assertEquals(listOf("verticalArrangement =", "VerticalPager"), ix.narrow(listOf(Completion("vertex", "", ""), Completion("VerticalPager", "", ""), Completion("verticalArrangement =", "", "")), "verti").map { it.label })
    }
    /** Uma vírgula dentro dos parênteses mostra só o que ainda falta. */
    @Test fun parametrosEmFalta() {
        val ix = ProjectIndex(); val row = { n: String, recv: String, p: String -> "$n\ta.b\t$recv\t$p\tUnit\tf\t$n(|)" }
        ix.signatures.load(sequenceOf(
            row("Column", "", "(modifier: Modifier = …, verticalArrangement: Vertical = …, horizontalAlignment: Horizontal = …, content: ColumnScope.() -> Unit)"),
            row("padding", "a.Modifier", "(horizontal: Dp = …, vertical: Dp = …)"), row("padding", "a.Modifier", "(all: Dp)"), row("padding", "a.Modifier", "(start: Dp = …, top: Dp = …, end: Dp = …, bottom: Dp = …)"),
            row("listOf", "", "(element: T)"), row("listOf", "", "(elements: Array<out T>)"),
            row("Botao", "", "(aoTocar: () -> Unit, fontes: List<() -> Unit>, icone: ((Int) -> Unit)? = …, texto: String)")
        ))
        var t = ""; var at = 0
        fun c(s: String): List<Completion> { at = s.indexOf('|'); t = s.removeRange(at, at + 1); ix.update(mapOf("A.kt" to t)); return ix.missing(t, at) }
        fun names(s: String) = c(s).map { it.label.removeSuffix(" =") }
        fun accept(s: String, n: String): String { val x = c(s).first { it.label == "$n =" }; val e = ix.apply(t, at, x); return e.text.substring(0, e.start) + "|" + e.text.substring(e.start) }
        // os obrigatórios primeiro; o que já foi dado, por nome ou por posição, não aparece
        assertEquals(listOf("content", "horizontalAlignment"), names("fun T() { Column(a, b,|) }"))
        assertEquals(listOf("content", "verticalArrangement", "horizontalAlignment"), names("fun T() { Column(Modifier,|) }"))
        assertEquals(listOf("verticalArrangement", "horizontalAlignment"), names("fun T() { Column(modifier = Modifier.a(1, 2), |) { } }"))
        assertEquals(listOf("verticalArrangement"), names("fun T() {\n    Column(\n        modifier = Modifier,\n        |\n        horizontalAlignment = a\n    ) { }\n}"))
        assertEquals(listOf("verticalArrangement"), names("fun T() { Column(modifier = Modifier,| horizontalAlignment = a) { } }"))
        // só as versões que servem ao que já se escreveu
        assertEquals(listOf("top", "end", "bottom"), names("val m = Modifier.padding(start = 1.dp,|)"))
        assertEquals(listOf("vertical"), names("val m = Modifier.padding(horizontal = 1.dp,|)"))
        assertEquals(emptyList<String>(), names("val l = listOf(1,|)"))
        assertEquals(listOf("idade"), names("fun pessoa(nome: String, idade: Int = 3) {}\nfun T() { pessoa(\"a, b(\",|) }"))
        // onde não é uma lista de argumentos, ou um nome não compilaria
        for (x in listOf("val (a,|b) = c", "val l = a[1,|]", "fun f(a: Int,|) {}", "val s = \"Column(a,|)\"", "// Column(a,|)", "fun T() { Column(a, { b,| }) }", "fun T() { Column(|) }", "fun T() { Column(a,|b) }", "fun T() { Column(a, mod|) }")) assertEquals(x, emptyList<String>(), names(x))
        // aceitar deixa o cursor no valor e o resto da chamada certo
        assertEquals("fun T() { Column(a, verticalArrangement = |) }", accept("fun T() { Column(a,|) }", "verticalArrangement"))
        assertEquals("fun T() { Column(a, content = { | }) }", accept("fun T() { Column(a, |) }", "content"))
        assertEquals("fun T() { Column(modifier = a, verticalArrangement = |, horizontalAlignment = b) }", accept("fun T() { Column(modifier = a,| horizontalAlignment = b) }", "verticalArrangement"))
        assertEquals("fun T() { Column(modifier = a, verticalArrangement = |, horizontalAlignment = b) }", accept("fun T() { Column(modifier = a, |horizontalAlignment = b) }", "verticalArrangement"))
        assertEquals(listOf("= {  }", "= ", "= {  }"), c("fun T() { Botao(texto = \"\",|) }").map { it.insert.replace("|", "").substringAfter(' ').substringAfter(' ') })
        // Enter só muda de linha; com uma letra, volta a haver uma linha realçada
        assertEquals(-1, ix.pick(t, at, ix.missing(t, at)))
        // o compilador sabe melhor
        c("fun T() { Column(a,|) }"); assertEquals(listOf("x =", "y ="), ix.missing(t, at, listOf(Signatures.split("(z: Int, y: Int = …, x: Int)"))).map { it.label })
    }

    /** Enter aceita a sugestão, mas não estraga uma palavra completa nem um nome novo. */
    @Test fun enterNasSugestoes() {
        val ix = ProjectIndex()
        fun enter(s: String): String? {
            val i = s.indexOf('|'); val t = s.removeRange(i, i + 1); ix.update(mapOf("A.kt" to t))
            val l = ix.complete("A.kt", t, i); return l.getOrNull(ix.pick(t, i, l))?.let { ix.apply(t, i, it).text }
        }
        val r = enter("package a\n\nfun T() {\n    Colu|\n}\n")!!
        assertTrue(r, r.contains("import androidx.compose.foundation.layout.Column\n") && r.contains("\n    Column"))
        assertTrue(enter("fun T() {\n    Column|\n}\n")!!.contains("layout.Column\n"))
        assertTrue(enter("fun calcular() {}\nfun T() {\n    calc|\n}")!!.contains("    calcular()\n"))
        assertEquals(null, enter("fun T() {\n    val nome = 1\n    val nomeCompleto = 2\n    val x = nome|\n}"))
        // aparecer no ficheiro não chega para a palavra estar completa: nos imports, num argumento, num membro ou noutra função
        val head = "import androidx.compose.ui.text.TextStyle\nimport androidx.compose.material3.Text\n"
        for (x in listOf("", "fun A() { Text(text = \"a\") }\n", "fun A() { b.text }\n", "fun A(text: String) { a(text) }\n", "fun A(text: String) = 1\n", "fun A() { val text = 1 }\n", "fun A() { b { text -> 1 } }\n", "class A(val text: String) { fun b() {} }\n"))
            assertTrue(x, enter(head + x + "fun T() {\n    text|\n}")?.contains("\n    Text") == true)
        assertTrue(enter(head + "fun Rotulo(text: String) { }\nfun T() {\n    Rotulo(text|)\n}")!!.contains("Rotulo(text = )"))
        // mas um nome que se pode usar ali está completo
        for (x in listOf("fun T(text: String) {\n    text|\n}", "fun T(text: String) {\n    if (a) { b() }\n    text|\n}", "fun T() {\n    val (text, b) = c\n    text|\n}", "fun T() {\n    for (text in c) text|\n}", "fun T() {\n    a { text -> text|\n }\n}", "fun T() {\n    a { text, b -> text|\n }\n}", "class T(val text: String) {\n    fun a() {\n        text|\n    }\n}", "class T {\n    fun a() {\n        text|\n    }\n    val text = 1\n}", "fun T() {\n    a { it| }\n}"))
            assertEquals(x, null, enter(head + x))
        for (x in listOf("return|", "if (a) b else|", "val colu|", "class Colu|", "val x = null|", "val x = 1|")) assertEquals(x, null, enter("fun T() {\n    $x\n}"))
        // a lista ainda é a da letra anterior
        val t = "fun T() {\n    Colx\n}"; assertEquals(-1, ix.pick(t, t.indexOf("x\n") + 1, listOf(Completion("Column", "", "Column(|)"))))
        // XML: depois de um espaço, Enter muda de linha; a meio de um nome, aceita
        val x = "<Button "; val a = Completion("android:text", "", "android:text=\"|\"", kind = "attr", start = 8)
        assertEquals(-1, ix.pick(x, 8, listOf(a))); assertEquals(0, ix.pick(x + "tex", 11, listOf(a)))
        // a mudança de linha pode vir sozinha, com as últimas letras ou com a palavra corrigida
        fun caret(s: String) = Edit(s.replace("|", ""), s.indexOf('|'))
        fun late(old: String, new: String): String? = Editing.beforeEnter(caret(old), caret(new))?.let { it.text.substring(0, it.start) + "|" + it.text.substring(it.start) }
        assertEquals("a Colu| b", late("a Colu| b", "a Colu\n| b")); assertEquals("a Column| b", late("a Colu| b", "a Column\n| b")); assertEquals("a Column| b", late("a colu| b", "a Column\n| b"))
        for ((o, n) in listOf("a| b" to "ab| b", "a| b" to "a\n\n| b", "a| b" to "a (\n| b", "a| b" to "a\n|b", "a b|" to "\n|")) assertEquals(n, null, late(o, n))
    }
    @Test fun refatorar() {
        fun sel(s: String): Edit { val a = s.indexOf('<'); val b = s.indexOf('>'); return Edit(s.removeRange(b, b + 1).removeRange(a, a + 1), a, b - 1) }
        assertEquals("    if () {\n        a()\n        b()\n    }\nc", Editing.surround(sel("    <a()\n    b()>\nc"), Editing.SURROUND[0].second).text)
        assertEquals("fun f() {\n    val total = lista.total()\n    print(total)\n}", Editing.extractVariable(sel("fun f() {\n    print(<lista.total()>)\n}")).text)
        var e = Edit("f(ab + c)", 3); val r = ArrayList<String>(); repeat(3) { e = Editing.expand(e); r.add(e.text.substring(e.start, e.end)) }; assertEquals(listOf("ab", "ab + c", "(ab + c)"), r)
        assertEquals("package a\n\nimport b.A\nimport b.C\n\nval x = C + \"$\\{A}\"".replace("$\\", "$"), Editing.optimizeImports("package a\n\nimport b.C\nimport b.D\nimport b.A\n\nval x = C + \"$\\{A}\"".replace("$\\", "$")))
        assertEquals("aXc", Fix("", "abc", listOf(Change(1, 2, "X"))).apply(Edit("abc", 0)).text)
    }
    @Test fun classeR() {
        val d = Files.createTempDirectory("r").toFile(); val p = Templates.create(d, "X", "a.b", "vazio")
        val r = p.resourceClass(); assertTrue(r, r.contains("object string") && r.contains("`app_name`") && r.contains("`ic_launcher`")); assertEquals(0, Parser(r).parseFile().errors.size); d.deleteRecursively()
    }
}
