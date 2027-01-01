package pt.forja.core

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class StudioTest {
    private val m = "app/src/main/java/a/b/A.kt"
    private fun check(s: String, vararg more: Pair<String, String>): List<String> { val f = mapOf(m to s) + more; return Inspections.run(f, f.keys.toList()).map { it.message } }

    @Test fun inspecoesDosModelosSaoLimpas() {
        val d = Files.createTempDirectory("f").toFile()
        for (t in Templates.ALL) { val p = Templates.create(d, t.id, "a.b", t.id); assertEquals(t.id, emptyList<String>(), Inspections.run(p.texts(), p.all().map { p.rel(it) }).map { it.file + ": " + it.message }) }
        d.deleteRecursively()
    }
    @Test fun inspecoesDeCompose() {
        fun one(body: String) = check("@Composable\nfun A(l: List<Int>, c: @Composable () -> Unit) {\n$body\n}\n")
        assertTrue(one("val x = mutableStateOf(0)").single().contains("sem remember"))
        assertEquals(1, one("if (l.isEmpty()) { Column { var x by mutableStateOf<Int>(0) } }").size)
        assertEquals(0, one("val x = remember { mutableStateOf(0) }\nval y by remember(l) { derivedStateOf { 1 } }\nButton(onClick = { val z = mutableStateOf(1) }) { }").size)
        assertTrue(one("LazyColumn { items(l) { Text(\"\") } }").single().contains("key"))
        assertEquals(0, one("LazyColumn { items(l, key = { it }) { }\nitems(3) { }\nitems(l.size) { } }").size)
        assertTrue(one("Thread.sleep(10)").single().contains("bloqueia"))
        assertEquals(0, one("LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Thread.sleep(10) } }").size)
        assertTrue(check("@Composable\nprivate fun ecra() {\n}").single().contains("Ecra")); assertEquals(0, check("@Composable\nfun cor(): Int { return 1 }").size)
        assertEquals(0, check("fun a(c: @Composable () -> Unit) { val x = mutableStateOf(0) }\nclass V { val x = mutableStateOf(0) }").size)
    }
    @Test fun inspecoesDeRecursosEManifesto() {
        val xml = "app/src/main/res/values/strings.xml" to "<resources>\n    <string name=\"ola\">Olá</string>\n    <string name=\"so\">x</string>\n</resources>"
        val r = check("val a = R.string.ola\nval b = \"\${R.string.falta}\"\nval c = android.R.string.ok", xml)
        assertEquals(listOf("O recurso string/falta não existe", "string/so não é usado"), r)
        val man = AppConfig.MANIFEST to "<manifest>\n    <application>\n<activity android:name=\".Falta\" /><activity android:name=\".A\" /></application></manifest>"
        assertEquals(listOf("A classe .Falta não existe no projeto", "HttpURLConnection precisa da permissão INTERNET no manifesto", "A permissão CAMERA não está declarada no manifesto").sorted(), check("class A { val u: HttpURLConnection? = null; val p = Manifest.permission.CAMERA }", man).sorted())
    }
    @Test fun todos() {
        val l = Inspections.todos(mapOf("A.kt" to "// TODO: um\nval s = \"TODO não\"\nfun f() { TODO(\"dois\") }\n/* FIXME três */", "a.xml" to "<a/><!-- TODO quatro -->"))
        assertEquals(listOf("TODO: um", "TODO(\"dois\") }", "FIXME três", "TODO quatro"), l.map { it.preview }); assertEquals(listOf(1, 3, 4, 1), l.map { it.line })
    }
    @Test fun recursos() {
        var x = Resources.put(null, "string", "a", "um"); assertEquals("<resources>\n    <string name=\"a\">um</string>\n</resources>\n", x)
        x = Resources.put(x, "string", "b", "custa \$1"); x = Resources.put(x, "string", "a", "dois"); assertEquals(listOf("a=dois", "b=custa \$1"), Resources.list(mapOf(Resources.STRINGS to x), "string").map { it.name + "=" + it.value })
        assertEquals("<resources>\n    <string name=\"b\">custa \$1</string>\n</resources>\n", Resources.remove(x, "string", "a")); assertTrue(Resources.put("<resources/>", "color", "c", "#FFFFFF").contains("<color name=\"c\">#FFFFFF</color>\n</resources>"))
        for (s in listOf("D'Ávila & \"Filhos\" <b>", " a  b ", "@x", "1\\2\n3", "?")) assertEquals(s, Resources.unescape(Resources.escape(s)))
        try { Resources.put(null, "string", "Mau Nome", ""); fail() } catch (_: IllegalArgumentException) { }
        assertEquals("ola_mundo", Resources.suggestName("Olá, mundo!", emptySet())); assertEquals("ola_mundo_2", Resources.suggestName("Olá, mundo!", setOf("ola_mundo"))); assertEquals("texto_3_dias", Resources.suggestName("3 dias", emptySet()))
    }
    @Test fun extrairTexto() {
        val s = "package a.b.ui\n\n@Composable\nfun A(n: Int) {\n    Text(\"Olá \$n: 100% de \${n + 1}\")\n    Button(onClick = { log(\"não\") }) { }\n}\n"
        val e = Resources.extract(s, s.indexOf("Olá"), "ola", "a.b")
        assertTrue(e.code, e.code.contains("Text(stringResource(R.string.ola, n, n + 1))")); assertTrue(e.code.contains("import a.b.R\nimport androidx.compose.ui.res.stringResource")); assertEquals("Olá %1\$s: 100%% de %2\$s", e.value)
        assertTrue(e.code.substring(0, e.cursor).endsWith("n + 1)"))
        try { Resources.extract(s, s.indexOf("não"), "x", "a.b"); fail() } catch (_: IllegalArgumentException) { }
        try { Resources.extract(s, 2, "x", "a.b"); fail() } catch (_: IllegalArgumentException) { }
        assertFalse(Resources.extract("package a.b\n@Composable fun A() { Text(\"50%\") }", 41, "x", "a.b").let { it.code.contains("import a.b.R") || it.value != "50%" })
    }
    @Test fun cores() {
        val s = "val a = Color(0xFF112233)\nval b = 1"
        assertEquals("val a = Color(0x80ABCDEF)\nval b = 1", ColorCode.set(Edit(s, 3), 0x80ABCDEF, true).text); assertEquals(0xFF112233, ColorCode.at(s, 3)!!.argb); assertNull(ColorCode.at(s, s.length))
        assertTrue(ColorCode.set(Edit("package a\n\nval b = ", 19), 0xFF000000, true).text.contains("val b = Color(0xFF000000)")); assertEquals("<c>#00FF00</c>", ColorCode.set(Edit("<c>#FFF0F0F0</c>", 5), 0xFF00FF00, false).text)
        assertEquals(21.0, ColorCode.contrast(0xFF000000, 0xFFFFFFFF), 0.01); assertNull(ColorCode.parse("#12")); assertNull(ColorCode.parse("-12345")); assertEquals("#80ABCDEF", ColorCode.hex(0x80ABCDEF))
    }
    @Test fun configuracao() {
        val d = Files.createTempDirectory("f").toFile(); val p = Templates.create(d, "X", "a.b", "vazio")
        val g = p.read(AppConfig.GRADLE); val c = AppConfig.read(g)!!; assertEquals(AppConfig("a.b", 24, 35, 1, "1.0"), c); assertEquals(g, AppConfig.write(g, c))
        val n = c.copy(applicationId = "a.b.c", versionCode = 2, versionName = "1.1"); val w = AppConfig.write(g, n); assertEquals(n, AppConfig.read(w)); assertEquals("a.b", AppConfig.namespace(mapOf(AppConfig.GRADLE to w))); assertTrue(w.contains("compileSdk = 35"))
        try { AppConfig.write(g, c.copy(minSdk = 36)); fail() } catch (_: IllegalArgumentException) { }
        val x = p.read(AppConfig.MANIFEST); val y = AppConfig.setPermission(AppConfig.setPermission(x, "INTERNET", true), "CAMERA", true)
        assertEquals(setOf("INTERNET", "CAMERA"), AppConfig.permissions(y)); assertEquals(0, ProjectIndex().problems("m.xml", y).size); assertEquals(x, AppConfig.setPermission(AppConfig.setPermission(y, "CAMERA", false), "INTERNET", false))
        d.deleteRecursively()
    }
    @Test fun apk() {
        val f = Files.createTempFile("a", ".apk").toFile()
        val dex = ByteArray(200).also { "dex\n035".toByteArray().copyInto(it); it[88] = 0x10; it[89] = 1; it[96] = 7 }
        ZipOutputStream(f.outputStream()).use { z -> for ((n, b) in listOf("classes.dex" to dex, "classes2.dex" to dex, "res/a.xml" to ByteArray(9), "AndroidManifest.xml" to ByteArray(3))) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        val a = Apk.read(f); assertEquals(544, a.methods); assertEquals(14, a.classes); assertEquals(setOf("Código (DEX)", "Recursos", "Manifesto"), a.groups.map { it.label }.toSet()); f.delete()
    }
    @Test fun diferencas() {
        val a = (1..20).joinToString("\n"); val b = a.replace("\n10\n", "\ndez\n")
        assertEquals("…7 8 9 -10+dez 11 12 13 …", Diff.lines(a, b).joinToString("") { if (it.kind == '…') "…" else if (it.kind == ' ') it.text + " " else "${it.kind}${it.text}" }.replace("dez", "dez ").replace("  ", " "))
        assertEquals(0, Diff.lines(a, a).size); assertEquals(listOf('+'), Diff.lines("a\nb", "a\nx\nb").filter { it.kind != ' ' }.map { it.kind })
    }
    @Test fun procurarTudo() {
        val l = listOf("DomainAction.kt", "MainActivity.kt", "Theme.kt", "build.gradle.kts")
        fun q(s: String) = Finder.rank(l, s, 10) { it }
        assertEquals("MainActivity.kt", q("MA")[0]); assertEquals("MainActivity.kt", q("main")[0]); assertEquals(listOf("build.gradle.kts"), q("gradle")); assertEquals("MainActivity.kt", q("mnacty")[0]); assertEquals(4, q("").size); assertEquals(0, q("zzz").size)
    }
    @Test fun marcadores() {
        val b = Bookmark.read(Bookmark.write(listOf(Bookmark("A.kt", 2, "b")))).single(); assertEquals(2, b.locate("a\nb\nc")); assertEquals(4, b.locate("a\nx\ny\n  b\nc")); assertNull(b.locate("a"))
    }
    @Test fun substituirNoProjeto() {
        val ix = ProjectIndex(); val fs = mapOf("A" to "foo Foo", "B" to "x")
        assertEquals(mapOf("A" to "\$1 \$1"), ix.replaceAll(fs, "foo", false, false, "\$1")); assertEquals(mapOf("A" to "oof Foo"), ix.replaceAll(fs, "(f)(oo)", true, true, "$2$1"))
        try { ix.replaceAll(fs, "(", true, true, ""); fail() } catch (_: IllegalArgumentException) { }
        try { ix.replaceAll(fs, "foo", true, true, "$9"); fail() } catch (_: IllegalArgumentException) { }
    }
}
