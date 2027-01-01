package pt.forja.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class VisualTest {
    private val s = "import x.y\n\n@Composable fun A() {\n    Column(Modifier.padding(16.dp).fillMaxWidth()) {\n        Text(\"Olá, (mundo)\", color = Color.Red)\n\n        Button(onClick = { f(1, 2) }) {\n            Text(\"Ir \${n(\")\")}\")\n        }\n        Spacer(\n            modifier = Modifier.height(8.dp),\n        )\n        Row { }\n    }\n}\n"
    private fun at(n: String) = s.indexOf(n)

    @Test fun le() {
        assertEquals("\"Olá, (mundo)\"", Visual.get(s, at("Text("), "text")); assertEquals("Color.Red", Visual.get(s, at("Text("), "color"))
        assertEquals("Modifier.padding(16.dp).fillMaxWidth()", Visual.get(s, at("Column"), "modifier")); assertEquals("16.dp", Visual.modifierArgs(s, at("Column"), "padding")); assertEquals(16f, Visual.number("16.dp"))
        assertEquals("Olá, (mundo)", Visual.literal(Visual.get(s, at("Text("), "text"))); assertNull(Visual.literal("\"a \$b\"")); assertNull(Visual.literal("\"a\" + \"b\"")); assertEquals("a \"b\" \$c\n", Visual.literal(Visual.quote("a \"b\" \$c\n")))
        assertNull("import não é chamada", Visual.call(s, 0))
    }
    @Test fun muda() {
        fun line(c: Visual.Change?, has: String) = assertTrue("${c?.code}", has in c!!.code)
        line(Visual.set(s, at("Text("), "text", "\"Oi\""), "Text(\"Oi\", color = Color.Red)")
        line(Visual.set(s, at("Text("), "fontSize", "20.sp"), "color = Color.Red, fontSize = 20.sp)")
        line(Visual.set(s, at("Text("), "color", null), "Text(\"Olá, (mundo)\")"); assertNull(Visual.set(s, at("Text("), "text", null))
        line(Visual.set(s, at("Row"), "modifier", "Modifier"), "Row(modifier = Modifier) { }")
        line(Visual.modifier(s, at("Column"), "padding", "8.dp"), "Modifier.padding(8.dp).fillMaxWidth()"); line(Visual.modifier(s, at("Column"), "padding", null), "Column(Modifier.fillMaxWidth())")
        line(Visual.modifier(s, at("Spacer"), "height", null), "Spacer(\n            ,".let { "Spacer(\n" }); line(Visual.modifier(s, at("Button"), "fillMaxWidth", ""), "}, modifier = Modifier.fillMaxWidth()) {")
        line(Visual.set(s, at("Spacer"), "x", "1"), "Modifier.height(8.dp),\n            x = 1,\n        )")
        assertTrue("import $DP" in Visual.modifier(s, at("Row"), "padding", "4.dp", listOf(DP))!!.on(s))
    }
    private val DP = Visual.DP
    @Test fun moveDuplicaEApaga() {
        val (c, p) = Visual.move(s, at("Text("), 1)!!; assertTrue(c.code.indexOf("Button(") < c.code.indexOf("Olá")); assertTrue(c.code.startsWith("Text(\"Olá", p)); assertEquals(s, Visual.move(c.code, p, -1)!!.first.code)
        assertNull(Visual.move(s, at("Text("), -1)); assertNull(Visual.move(s, at("Row"), 1))
        assertEquals(2, Regex("Olá").findAll(Visual.duplicate(s, at("Text("))!!.code).count()); assertFalse("Olá" in Visual.delete(s, at("Text("))!!.code)
    }
    /** Nenhuma mudança pode estragar a sintaxe, em nenhum componente dos modelos. */
    @Test fun todosOsComponentes() {
        val dir = File.createTempFile("visual", "").apply { delete(); mkdirs() }; var n = 0
        for (t in Templates.ALL) Templates.create(dir, t.id, "com.exemplo.a", t.id).texts().filterKeys { it.endsWith(".kt") }.forEach { (path, code) ->
            for (m in Regex("\\b[A-Z]\\w+(?=\\s*[({])").findAll(code)) {
                if (m.value !in Library.COMPOSABLES) continue
                val at = m.range.first
                val all = listOf(Visual.set(code, at, "color", "Color.Red"), Visual.set(code, at, "modifier", null), Visual.modifier(code, at, "padding", "3.dp"), Visual.modifier(code, at, "padding", null), Visual.modifier(code, at, "fillMaxWidth", ""), Visual.duplicate(code, at), Visual.move(code, at, 1)?.first, Visual.move(code, at, -1)?.first)
                for (c in all.filterNotNull()) { n++; Parser(c.code, path).parseFile().errors.firstOrNull()?.let { e -> fail("$path ${m.value}: ${e.message}\n${c.code}") } }
            }
        }
        println("$n mudanças visuais"); assertTrue(n > 60); dir.deleteRecursively()
    }
    @Test fun aPosicaoEADoNome() {
        val src = "package a\nimport androidx.compose.ui.tooling.preview.Preview\n@Preview @androidx.compose.runtime.Composable fun P() {\n    Column(Modifier.padding(4.dp)) { Text(\"a\"); Row { Text(text = \"b\") } }\n}\n"
        val i = Interpreter(listOf(Parser(src, "a.kt").parseFile()), PreviewConfig(false, 360, 740, emptyMap(), emptyMap())); val l = ArrayList<UiNode>(); i.compose(i.previews()[0].function).forEach { n -> n.walk { x, _ -> l += x } }
        assertEquals(listOf("Column", "Text", "Row", "Text"), l.map { it.name }); l.forEach { assertEquals(it.name, Visual.call(src, it.pos)?.name) }
    }
    /** A resposta chega aos poucos, e qualquer falha diz porquê. */
    @Test fun assistenteResponde() {
        var status = 200; var reply = ""; var sent = ""
        val s = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { x -> sent = x.requestBody.readBytes().toString(Charsets.UTF_8); val b = reply.toByteArray(); x.sendResponseHeaders(status, b.size.toLong()); x.responseBody.use { it.write(b) } }
        s.start()
        fun ev(vararg l: String) = l.joinToString("") { "event: x\ndata: $it\n\n" }
        fun text(t: String) = """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"$t"}}"""
        fun stop(r: String) = """{"type":"message_delta","delta":{"stop_reason":"$r"}}"""
        val think = """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}"""; val end = """{"type":"message_stop"}"""
        val q = listOf(Assistant.Turn(true, "sem resposta"), Assistant.Turn(true, "olá"))
        fun ask(live: (String) -> Unit = {}) = Assistant("k", "m", "http://127.0.0.1:${s.address.port}").ask(q, "ctx", live)
        fun fails(has: String) { val m = try { ask() } catch (e: java.io.IOException) { e.message!! }; assertTrue(m, has in m) }
        try {
            reply = ev(think, """{"type":"ping"}""", text("Olá, "), text("ção"), stop("end_turn"), end); val seen = ArrayList<String>()
            assertEquals("Olá, ção", ask { seen += it }); assertEquals(listOf("Olá, ", "Olá, ção"), seen); assertFalse(sent, "sem resposta" in sent); assertTrue("\"stream\":true" in sent)
            reply = ev(text("meio")); assertTrue(ask().startsWith("meio\n\n(A resposta ficou incompleta"))
            reply = ev(text("meio"), stop("max_tokens"), end); assertTrue("cortada" in ask())
            reply = ev(think, stop("max_tokens"), end); fails("a pensar")
            reply = ev(text("x"), stop("refusal"), end); fails("recusou")
            reply = ev("""{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}"""); fails("sobrecarregado")
            reply = ""; fails("caiu")
            status = 400; reply = """{"type":"error","error":{"type":"invalid_request_error","message":"Your credit balance is too low to access the Anthropic API."}}"""; fails("não tem saldo")
            reply = """{"error":{"message":"campo errado"}}"""; fails("campo errado (erro 400)")
            status = 401; reply = "nada"; fails("chave não é válida"); status = 500; reply = "<html>"; fails("erro 500")
        } finally { s.stop(0) }
        fails("Vê se tens Internet")
        assertEquals("Aqui:\n▸ a/B.kt (a escrever…)", Assistant.partial("Aqui:\n```kotlin ficheiro=a/B.kt\nfun a() {"))
    }
    @Test fun respostasDoAssistente() {
        val a = "Aqui está:\n```kotlin ficheiro=app/src/main/java/A.kt\nfun a() {}\n```\n```kotlin\nexemplo()\n```\n```kotlin ficheiro=../fora.kt\nx\n```\n```kotlin ficheiro=.git/config\nx\n```\n"
        assertEquals(listOf("app/src/main/java/A.kt" to "fun a() {}\n"), Assistant.proposals(a).map { it.path to it.code }); assertTrue("exemplo()" in Assistant.prose(a) && "fun a()" !in Assistant.prose(a))
        val c = Assistant.context(mapOf("app/src/main/java/A.kt" to "AAA", "app/src/main/java/B.kt" to "B".repeat(500)), "app/src/main/java/A.kt", emptyList(), "", 400); assertTrue("AAA" in c && "BBB" !in c && "1 ficheiros" in c)
    }
}
