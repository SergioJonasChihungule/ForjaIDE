package pt.forja.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class PublishTest {
    private fun clean(s: String) { val r = Parser(s).parseFile(); assertEquals(s, emptyList<String>(), r.errors.map { it.toString() }) }

    @Test fun jsonParaKotlin() {
        val s = JsonToKotlin.convert("""{"id": 1, "nome completo": "Ana", "saldo": 10.5, "total": 9999999999, "class": true, "morada": {"rua": "A"}, "tags": ["x", null],
            "pedidos": [{"id": 1, "nota": null}, {"id": 2.5, "pago": false}], "vazio": null}""", "User", "a.b", true)
        clean(s)
        for (x in listOf("val id: Int,", "val nomeCompleto: String,", "val saldo: Double,", "val total: Long,", "val `class`: Boolean,", "val morada: Morada,", "val tags: List<String?>,", "val pedidos: List<Pedido>,", "val vazio: Any?",
            "data class Pedido(\n    val id: Double,\n    val nota: Any?,\n    val pago: Boolean?\n)", "nomeCompleto = o.getString(\"nome completo\")", "pago = if (o.isNull(\"pago\")) null else o.getBoolean(\"pago\")")) assertTrue("falta $x em\n$s", x in s)
        val l = JsonToKotlin.convert("[[{\"a\": \"\$b\"}]]", "Ponto", "", false); clean(l); assertTrue(l, "org.json" !in l && l.startsWith("data class"))
        for (bad in listOf("3", "{", "[]", "[1]")) try { JsonToKotlin.convert(bad, "A", "", true); fail(bad) } catch (_: IllegalArgumentException) { }
    }

    @Test fun paletaTemContrasteEmQualquerCor() {
        val seeds = listOf(0xFF474FB8, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFF00, 0xFF000000, 0xFFFFFFFF, 0xFF808080, 0xFFFF8800, 0xFF00FFFF, 0xFF2F5D50)
        for (c in seeds) for (m in Palette.Mood.entries) for (d in listOf(false, true)) {
            val s = Palette.scheme(c, m, d)
            fun ok(a: String, b: String, min: Double) { val k = ColorCode.contrast(s[a]!!, s[b]!!); assertTrue("%X $m escuro=$d $a/$b %.2f".format(c, k), k >= min) }
            for (n in listOf("primary", "secondary", "tertiary", "error")) { val u = n.replaceFirstChar { it.uppercase() }; ok(n, "on$u", 4.5); ok("${n}Container", "on${u}Container", 4.5); ok(n, "surface", 4.5) }
            ok("surface", "onSurface", 7.0); ok("surfaceContainerHighest", "onSurface", 7.0); ok("surfaceVariant", "onSurfaceVariant", 4.5); ok("surface", "outline", 3.0); ok("inverseSurface", "inverseOnSurface", 4.5)
        }
        // um cinzento não ganha cor; um vermelho continua vermelho
        val g = Palette.scheme(0xFF808080, Palette.Mood.BRIGHT, false)["primary"]!!; assertTrue("%X".format(g), (g shr 16 and 255) == (g and 255))
        val r = Palette.scheme(0xFFE01010, Palette.Mood.EXACT, false)["primary"]!!; assertTrue("%X".format(r), (r shr 16 and 255) > 150 && (r and 255) < 60)
    }
    @Test fun temaMantemORestoDoFicheiro() {
        val d = Files.createTempDirectory("t").toFile(); val p = Templates.create(d, "X", "a.b", "vazio"); val f = p.texts()
        val path = Palette.themeFile(f)!!; assertTrue(path.endsWith("Theme.kt")); assertEquals(0xFF2F5D50, Palette.current(f[path]!!))
        val t = Palette.write(f[path]!!, 0xFF474FB8, Palette.Mood.SOFT); clean(t)
        assertTrue(t, "inverseOnSurface = Color(0x" in t && "fun AppTheme(" in t && t.count { it == '(' } == t.count { it == ')' })
        assertEquals(t, Palette.write(t, 0xFF474FB8, Palette.Mood.SOFT)); d.deleteRecursively()
    }

    @Test fun traducoes() {
        val f = mapOf(Resources.STRINGS to "<resources><string name=\"app\" translatable=\"false\">X</string><string name=\"a\">Olá %1\$s</string><string name=\"b\">Sim</string><string name=\"c\">100%%</string></resources>",
            Translations.path("en") to "<resources><string name=\"a\">Hello</string><string name=\"c\">100%%</string><string name=\"z\">Old</string></resources>", Translations.path("pt-rBR") to "<resources/>")
        assertEquals(listOf("en", "pt-rBR"), Translations.languages(f))
        val r = Translations.rows(f, "en"); assertEquals(listOf("a", "b", "c"), r.map { it.name }); assertTrue(r[0].problem!!.contains("%1\$s")); assertEquals("Por traduzir", r[1].problem); assertNull(r[2].problem)
        assertEquals(listOf("z"), Translations.orphans(f, "en")); assertEquals("Inglês", Translations.label("en")); assertTrue(Translations.label("pt-rBR").contains("Brasil"))
    }

    /** Os textos da própria Forja: nada por traduzir, parâmetros certos e nenhum nome a mais ou a menos no código. */
    @Test fun aForjaEstaTraduzida() {
        val root = File("..").canonicalFile.let { if (File(it, "app/src/main/res").isDirectory) it else File(".").canonicalFile }
        val f = File(root, "app/src/main/res").walk().filter { it.name == "strings.xml" }.associate { it.relativeTo(root).invariantSeparatorsPath to it.readText() }
        assertEquals(listOf("en", "pt", "pt-rBR"), Translations.languages(f))
        for (l in Translations.languages(f)) {
            assertEquals(l, emptyList<String>(), Translations.rows(f, l).filter { it.problem != null }.map { "${it.name}: ${it.problem}" }); assertEquals(l, emptyList<String>(), Translations.orphans(f, l))
        }
        // sem values-en, um telemóvel em inglês com o português como segunda língua ficava em português
        assertEquals("values-en tem de ser igual a values", f[Resources.STRINGS], f[Translations.path("en")])
        val used = File(root, "app/src/main/java").walk().filter { it.extension == "kt" }.flatMap { k -> Regex("R\\.string\\.(\\w+)").findAll(k.readText()).map { it.groupValues[1] } }.toSet()
        val names = Translations.rows(f, "pt").map { it.name }.toSet()
        assertEquals("Sem texto", emptySet<String>(), used - names - "x"); assertEquals("Texto sem uso", emptySet<String>(), names - used)
    }

    @Test fun errosLigadosAoCodigo() {
        val f = mapOf("app/src/main/java/a/b/Main.kt" to "package a.b\n", "app/src/main/java/a/c/Main.kt" to "package a.c\n")
        val log = """
E/AndroidRuntime( 812): FATAL EXCEPTION: main
E/AndroidRuntime( 812): Process: a.b, PID: 812
E/AndroidRuntime( 812): java.lang.RuntimeException: Unable to start activity
E/AndroidRuntime( 812): 	at android.app.ActivityThread.performLaunchActivity(ActivityThread.java:3000)
E/AndroidRuntime( 812): 	at android.os.Looper.loop(Looper.java)
E/AndroidRuntime( 812): 	Suppressed: kotlinx.coroutines.internal.DiagnosticCoroutineContextException: [x]
E/AndroidRuntime( 812): Caused by: java.lang.NumberFormatException: For input string: "a"
E/AndroidRuntime( 812): 	at java.lang.Integer.parseInt(Integer.java:10)
E/AndroidRuntime( 812): 	at a.c.MainKt${'$'}Tela${'$'}1.invoke(Main.kt:42)
E/AndroidRuntime( 812): 	... 11 more"""
        val t = StackTrace.parse(log, f)!!
        assertEquals(listOf("RuntimeException", "NumberFormatException"), t.causes.map { it.simple })
        assertEquals("app/src/main/java/a/c/Main.kt" to 42, t.culprit!!.file to t.culprit!!.line); assertTrue(t.hint!!.contains("toIntOrNull"))
        val u = StackTrace.parse("01-01 04:00:00.123  99  99 E AndroidRuntime: java.lang.IllegalArgumentException: Key \"1\" was already used. If you are\n01-01 04:00:00.123  99  99 E AndroidRuntime: using lists\n01-01 04:00:00.123  99  99 E AndroidRuntime: \tat a.X.y(X.kt:1)", f)!!
        assertTrue(u.root.message, u.root.message.endsWith("using lists")); assertTrue(u.hint!!.contains("key")); assertNull(u.culprit)
        // como aparece no painel de registos da app
        assertEquals(7, StackTrace.parse("E java.lang.NullPointerException\nE \tat a.b.A.f(Main.kt:7)", f)!!.culprit!!.line)
        assertNull(StackTrace.parse("nada de especial\nat casa", f))
    }

    @Test fun modelosDeFicheiros() {
        val d = Files.createTempDirectory("s").toFile(); val p = Templates.create(d, "X", "a.b", "vazio")
        for (k in Scaffold.Kind.entries) for (sub in listOf("", "ui.novo")) {
            val f = p.texts(); val m = Scaffold.make(f, k, k.suggestion, sub)
            for ((path, s) in m.files) if (path.endsWith(".kt")) { clean(s); assertTrue("$k: $s", '@' + "N@" !in s && '@' + "T@" !in s && s.startsWith("package a.b" + if (sub.isEmpty()) "\n" else ".ui.novo\n")) }
            val all = f + m.files
            // a lista recebe `items` por parâmetro: o aviso de recurso ou de Compose seria culpa do modelo
            assertEquals("$k", emptyList<String>(), Inspections.run(all, all.keys.toList()).map { it.message })
            if (k == Scaffold.Kind.ACTIVITY) { val x = m.files[AppConfig.MANIFEST]!!; assertTrue(x, "DetalheActivity\"" in x && x.indexOf("DetalheActivity") < x.indexOf("</application>")) }
        }
        val m = Scaffold.make(p.texts(), Scaffold.Kind.SCREEN, "Perfil", ""); m.files.forEach { (a, b) -> p.write(a, b) }
        for (bad in listOf({ Scaffold.make(p.texts(), Scaffold.Kind.SCREEN, "Perfil", "") }, { Scaffold.make(p.texts(), Scaffold.Kind.SCREEN, "perfil", "") }, { Scaffold.make(p.texts(), Scaffold.Kind.SCREEN, "A", "ui.class") })) try { bad(); fail() } catch (_: IllegalArgumentException) { }
        d.deleteRecursively()
    }

    @Test fun gravacoesAoMesmoTempo() {
        val d = Files.createTempDirectory("w").toFile(); val p = Templates.create(d, "X", "a.b", "vazio"); val errors = java.util.Collections.synchronizedList(ArrayList<Throwable>())
        (1..8).map { n -> Thread { try { repeat(300) { if (n < 5) p.write(Resources.COLORS, "<resources/>" + " ".repeat(n * 50) + it) else { p.resourceClass(); p.payload() } } } catch (e: Throwable) { errors.add(e) } }.also { it.start() } }.forEach { it.join() }
        assertEquals(emptyList<Throwable>(), errors); assertEquals(listOf("colors.xml", "strings.xml", "themes.xml"), File(p.root, "app/src/main/res/values").list()!!.sorted()); d.deleteRecursively()
    }

    /** Manifesto binário mínimo: tabela de identificadores e um elemento com dois atributos. */
    private fun axml(): ByteArray {
        val b = ByteBuffer.allocate(200).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(3).putShort(8).putInt(0)
        b.putShort(0x0180).putShort(8).putInt(16).putInt(0x01010003).putInt(0x0101000F)
        b.putShort(0x0102).putShort(16).putInt(16 + 20 + 40).putInt(1).putInt(-1)
        b.putInt(-1).putInt(0).putShort(20).putShort(20).putShort(2).putShort(0).putShort(0).putShort(0)
        for (n in 0..1) b.putInt(0).putInt(n).putInt(-1).putShort(8).put(0).put(0x12).putInt(-1)
        b.putInt(4, b.position()); return b.array().copyOf(b.position())
    }
    @Test fun chaveEPublicacao() {
        val k = Signing.create("José & Cª", "Forja")
        k.cert.verify(k.cert.publicKey); k.cert.checkValidity()
        assertTrue(k.cert.subjectX500Principal.name, k.cert.subjectX500Principal.name.contains("José")); assertTrue(k.cert.notAfter.time > System.currentTimeMillis() + 25 * 365 * 86_400_000L)
        val d = Files.createTempDirectory("k").toFile(); val f = File(d, "a.p12"); Signing.save(k, f, "segredo")
        assertEquals(k.cert, Signing.load(f.readBytes(), "segredo").cert); assertEquals(95, Signing.fingerprint(k.cert).length)
        for (bad in listOf({ Signing.load(f.readBytes(), "errada") }, { Signing.load(byteArrayOf(1), "segredo") }, { Signing.save(k, f, "123") })) try { bad(); fail() } catch (_: IllegalArgumentException) { }

        val apk = File(d, "a.apk")
        ZipOutputStream(apk.outputStream()).use { z ->
            fun put(n: String, x: ByteArray, stored: Boolean) { val e = ZipEntry(n); if (stored) { e.method = ZipEntry.STORED; e.size = x.size.toLong(); e.compressedSize = e.size; e.crc = java.util.zip.CRC32().apply { update(x) }.value }; z.putNextEntry(e); z.write(x); z.closeEntry() }
            put("AndroidManifest.xml", axml(), false); put("resources.arsc", ByteArray(100), true); put("META-INF/CERT.RSA", ByteArray(3), false); put("META-INF/services/x", ByteArray(3), false)
        }
        val out = File(d, "b.apk"); Signing.release(apk, out)
        ZipFile(out).use { z ->
            assertEquals(listOf("AndroidManifest.xml", "resources.arsc", "META-INF/services/x"), z.entries().asSequence().map { it.name }.toList()); assertEquals(ZipEntry.STORED, z.getEntry("resources.arsc").method)
            val a = axml(); val b = z.getInputStream(z.getEntry("AndroidManifest.xml")).readBytes()
            assertEquals("só muda o valor de debuggable", (a.size - 4 until a.size).toList(), a.indices.filter { a[it] != b[it] }); assertTrue(b.takeLast(4).all { it == 0.toByte() })
        }
        d.deleteRecursively()
    }
}
