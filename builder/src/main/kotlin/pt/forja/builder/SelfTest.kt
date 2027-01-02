package pt.forja.builder

import pt.forja.core.Project
import java.io.File
import kotlin.system.exitProcess

/** Prova do motor de análise com as bibliotecas reais. Uso: ferramentas projeto */
object SelfTest {
    private var bad = 0
    private fun ok(what: String, c: Boolean, detail: () -> Any?) { println((if (c) "certo   " else "ERRADO  ") + what + if (c) "" else ": ${detail()}"); if (!c) bad++ }
    private fun names(text: String, at: Int, v: List<List<String>>) = pt.forja.core.ProjectIndex().missing(text, at, v.map { l -> l.mapNotNull { pt.forja.core.Signatures.param(it) } }).map { it.label }
    private fun <T> timed(n: String, f: () -> T): T { val t = System.nanoTime(); return f().also { println("tempo   $n ${(System.nanoTime() - t) / 1_000_000} ms") } }

    @Suppress("UNCHECKED_CAST")
    @JvmStatic fun main(args: Array<String>) {
        val kit = File(args[0]); val p = Project(File(args[1]))
        val jars = listOf(File(kit, "android.jar")) + File(kit, "libs").listFiles()!!.filter { it.extension == "jar" }.sortedBy { it.name }
        val e = timed("arranque") { Engine(jars, emptyList(), emptyList(), null) }
        val files = p.texts().filterKeys { it.endsWith(".kt") }
        fun load() { e.clear(); files.forEach { (k, v) -> e.set(k, v) }; e.set("@R.kt", p.resourceClass()) }
        load()
        val clean = timed("primeira verificação") { e.check() }
        ok("o modelo não tem problemas", clean.isEmpty()) { clean.map { "${it["file"]} ${it["code"]} ${it["message"]}" } }
        timed("segunda verificação") { e.check() }
        println("índice  " + timed("índice") { e.index.size } + " funções, ${e.classes.size} classes")
        val head = "package com.exemplo.prova\n\nimport androidx.compose.material3.Text\nimport androidx.compose.runtime.*\nimport androidx.compose.ui.Modifier\n"
        fun problems(s: String): List<Map<String, Any?>> { load(); e.set("B.kt", head + s); return e.check().filter { it["file"] == "B.kt" } }
        fun titles(l: List<Map<String, Any?>>) = l.flatMap { (it["fixes"] as List<Map<String, Any?>>).map { x -> x["title"] as String } }
        fun complete(s: String): List<Map<String, Any?>> { val t = head + s; val i = t.indexOf('|'); load(); return timed("sugestões") { e.complete("B.kt", t.removeRange(i, i + 1), i) }["items"] as List<Map<String, Any?>> }
        fun labels(s: String) = complete(s).map { it["label"] as String }
        val d = "$"
        titles(problems("@Composable fun T() { Row(Modifier.padding(8.dp)) { Button(onClick = {}) { } } }")).let { l -> for (x in listOf("foundation.layout.Row", "foundation.layout.padding", "ui.unit.dp", "material3.Button")) ok("importar $x", "Importar androidx.compose.$x" in l) { l } }
        problems("fun f(s: String?) { val x: Int = \"a\"; println(s.length + x) }").let { l -> ok("tipos", l.any { it["code"] == "TYPE_MISMATCH" } && l.any { it["code"] == "UNSAFE_CALL" }) { l } }
        problems("fun t() { Text(\"a\") }").let { l -> ok("regras do Compose", "Juntar @Composable a t" in titles(l)) { l } }
        problems("@Composable fun T() { androidx.compose.material3.TopAppBar(title = { Text(R.string.app_name.toString()) }) }").let { l -> ok("OptIn", titles(l).any { it.startsWith("Juntar @OptIn(ExperimentalMaterial3Api") }) { l } }
        ok("variáveis numa string", labels("fun f(nome: String) { val idade = 3; println(\"Olá, $d|!\") }").take(2).toSet() == setOf("nome", "idade")) { labels("fun f(nome: String) { val idade = 3; println(\"Olá, $d|!\") }") }
        ok("membros de Color sem import", labels("@Composable fun T() { Text(\"a\", color = Color.|) }").containsAll(listOf("Red", "White"))) { labels("@Composable fun T() { Text(\"a\", color = Color.|) }") }
        ok("modificadores", labels("@Composable fun T() { Text(\"a\", Modifier.fil|) }").containsAll(listOf("fillMaxWidth", "fillMaxSize"))) { labels("@Composable fun T() { Text(\"a\", Modifier.fil|) }") }
        ok("argumentos com nome", "fontSize =" in labels("@Composable fun T() { Text(\"a\", fontS|) }")) { labels("@Composable fun T() { Text(\"a\", fontS|) }") }
        ok("argumentos com nome depois de outros", labels("import androidx.compose.foundation.layout.*\n@Composable fun T() { Column(modifier = Modifier,\n verti|) { } }").firstOrNull() == "verticalArrangement =") { labels("import androidx.compose.foundation.layout.*\n@Composable fun T() { Column(modifier = Modifier,\n verti|) { } }") }
        ok("argumentos com nome por importar", labels("@Composable fun T() { Column(verti|) { } }").firstOrNull() == "verticalArrangement =") { labels("@Composable fun T() { Column(verti|) { } }") }
        // abrir os parênteses prepara a primeira letra, e as seguintes não repetem a análise
        load(); run {
            val s = head + "import androidx.compose.foundation.layout.*\n@Composable fun T() { Column(|) { } }"; val k = s.indexOf('|'); val u = s.removeRange(k, k + 1)
            val h = timed("parâmetros ao abrir") { e.params("B.kt", u, k) }
            ok("parâmetros ao abrir", (h["params"] as? List<String>)?.any { it.startsWith("verticalArrangement") } == true && h["active"] == 0 && h["named"] == true) { h }
            val t0 = System.nanoTime(); "verti".indices.forEach { n -> e.complete("B.kt", u.substring(0, k) + "verti".take(n + 1) + u.substring(k), k + n + 1) }
            val ms = (System.nanoTime() - t0) / 1_000_000; println("tempo   cinco letras seguidas $ms ms")
        }
        ok("componentes por importar", complete("@Composable fun T() { LazyCol| }").firstOrNull()?.get("import") == "androidx.compose.foundation.lazy.LazyColumn") { complete("@Composable fun T() { LazyCol| }").take(3) }
        ok("métodos a substituir", "onCreate" in labels("class A : androidx.activity.ComponentActivity() {\n    override fun onC|\n}")) { labels("class A : androidx.activity.ComponentActivity() {\n    override fun onC|\n}") }
        ok("lambda it", labels("data class U(val nome: String)\nfun f(l: List<U>) { l.map { it.no| } }").firstOrNull() == "nome") { labels("data class U(val nome: String)\nfun f(l: List<U>) { l.map { it.no| } }") }
        val t = head + "@Composable fun T() { Text(\"a\", ) }"
        load(); val i = timed("informação") { e.info("B.kt", t, t.indexOf(", )") + 2) }
        ok("parâmetros", (i["params"] as? List<String>)?.getOrNull(1)?.startsWith("modifier") == true && i["active"] == 1) { i }
        // o android.jar não traz os nomes dos parâmetros: têm de vir do índice
        fun info(s: String): Map<String, Any?> { val x = head + s; val k = x.indexOf('|'); load(); return e.info("B.kt", x.removeRange(k, k + 1), k) }
        fun params(what: String, s: String, vararg want: String) { val r = info(s); ok("nomes em $what", (r["params"] as? List<*>)?.map { "$it".substringBefore(':') } == want.toList()) { r } }
        params("Log.d", "fun f() { android.util.Log.d(|\"a\", \"b\") }", "tag", "msg")
        params("função herdada", "fun f(v: android.widget.Button) { v.setPadding(|1, 2, 3, 4) }", "left", "top", "right", "bottom")
        params("versões com os mesmos números", "fun f(v: android.os.Bundle) { v.putInt(|\"a\", 1) }", "key", "value")
        params("construtor", "fun f(c: android.content.Context) { android.content.Intent(|c, String::class.java) }", "packageContext", "cls")
        params("classe interna", "fun f(c: android.content.Context) { android.app.AlertDialog.Builder(|c) }", "context")
        params("genéricos de Java", "fun f(m: java.util.TreeMap<String, Int>) { m.ceilingKey(|\"a\") }", "key")
        info("fun f() { android.util.Log.|d(\"a\", \"b\") }").let { r -> ok("nomes na assinatura", "tag: String" in "${r["signature"]}" && "msg: String" in "${r["signature"]}") { r } }
        complete("fun f() { android.util.Log.d| }").filter { it["label"] == "d" }.let { l -> ok("nomes nas sugestões", l.any { "${it["tail"]}".startsWith("(tag: ") }) { l } }
        complete("class V(c: android.content.Context) : android.view.View(c) {\n    override fun onDr|\n}").firstOrNull { it["label"] == "onDraw" }.let { x -> ok("nomes ao substituir", "onDraw(canvas: Canvas)" in "${x?.get("insert")}" && "super.onDraw(canvas)" in "${x?.get("insert")}") { x } }
        labels("fun f() { android.util.Log.d(ta|) }").let { l -> ok("Java sem argumentos com nome", "tag =" !in l && "p0 =" !in l) { l } }
        problems("fun f(v: android.view.View) { v.setPadding(1, 2, 3) }").let { l -> ok("falta o argumento bottom", l.any { "'bottom'" in "${it["message"]}" } && "Juntar o argumento bottom" in titles(l)) { l } }

        // ---- documentação e parâmetros em falta ----
        fun doc(s: String, at: Engine = e): Map<String, Any?> { val x = head + s; val k = x.indexOf('|'); load(); if (at !== e) files.forEach { (p, v) -> at.set(p, v) }; return at.doc("B.kt", x.removeRange(k, k + 1), k) }
        fun says(what: String, r: Map<String, Any?>, h: String, d: String) = ok("documentação: $what", r["function"] == true && h in "${r["head"]}" && d.lowercase() in "${r["doc"]}".lowercase()) { r }
        says("KDoc do projeto", doc("/** Soma dois números.\n * @param a o primeiro */\nfun soma(a: Int, b: Int = 2) = a + b\nfun f() { so|ma(1) }"), "fun soma(a: Int, b: Int = …): Int", "Soma dois números.\n@param a o primeiro")
        says("na própria declaração", doc("/** Saúda. */\nfun sau|dar() { }"), "fun saudar()", "Saúda.")
        says("classe do projeto", doc("/** Uma pessoa. */\nclass Pessoa(val nome: String)\nval p = Pes|soa(\"a\")"), "class Pessoa(nome: String)", "Uma pessoa.")
        says("função substituída", doc("interface A { /** Faz. */ fun faz() }\nclass B : A { override fun faz() {} }\nfun f(b: B) { b.fa|z() }"), "fun faz()", "Faz.")
        says("Compose", timed("documentação") { doc("import androidx.compose.foundation.layout.*\n@Composable fun T() { Col|umn(Modifier) { } }") }, "@Composable\nfun Column(\n    modifier: Modifier = …,", "@param verticalArrangement")
        says("a versão certa", doc("import androidx.compose.foundation.layout.*\nimport androidx.compose.ui.unit.dp\nval m = Modifier.pad|ding(horizontal = 1.dp)"), "fun Modifier.padding(horizontal: Dp = …, vertical: Dp = …): Modifier".replace("(h", "(\n    h").replace(", v", ",\n    v").replace("…)", "…\n)"), "horizontal")
        says("Kotlin", doc("val l = listOf(1).ma|p { it + 1 }"), "Iterable<T>.map(", "applying the given")
        says("corrotinas", doc("import kotlinx.coroutines.*\nfun f(c: CoroutineScope) { c.lau|nch { } }"), "fun CoroutineScope.launch(", "without blocking the current thread")
        says("construtor", doc("val s = androidx.compose.ui.text.Text|Style()"), "class TextStyle(", "@param color")
        says("Android", doc("fun f() { android.util.Log.|d(\"a\", \"b\") }"), "fun d(", "@param tag")
        says("herdada no Android", doc("fun f(v: android.widget.Button) { v.setOn|ClickListener { } }"), "fun setOnClickListener(", "@param l")
        says("chamada incompleta", doc("import androidx.compose.foundation.layout.*\n@Composable fun T() { Colu|mn(modifier = , ) }"), "fun Column(", "@param")
        ok("uma variável não é função", doc("val no|me = 1")["function"] == false) { doc("val no|me = 1") }
        // uma biblioteca do projeto: pede o código-fonte e, com ele, mostra a documentação
        val dir = File.createTempFile("fontes", "").apply { delete(); mkdirs() }
        try {
            val jar = File(kit, "libs").listFiles()!!.first { "kotlinx-serialization-core" in it.name }.copyTo(File(dir, "serial-1.0.jar"))
            val e2 = Engine(jars, emptyList(), emptyList(), null, listOf(pt.forja.core.Prepared("lib", "x.y:serial:1.0", listOf(jar), null)))
            val s = "import kotlinx.serialization.*\nval x = Serialization|Exception(\"a\")"
            doc(s, e2).let { r -> ok("documentação: falta o código-fonte", r["doc"] == null && r["fetch"] == "x.y:serial:1.0" && "class SerializationException(" in "${r["head"]}") { r } }
            java.util.zip.ZipOutputStream(File(dir, "serial-1.0-sources.jar").outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("commonMain/kotlinx/serialization/A.kt")); z.write("package kotlinx.serialization\n/** Falhou a leitura. */\npublic open class SerializationException : Exception {\n  /** Com a mensagem [message]. */\n  public constructor(message: String?) : super(message)\n}".toByteArray()); z.closeEntry() }
            says("biblioteca do projeto", doc(s, e2), "class SerializationException(", "Com a mensagem")
            e2.close()
        } finally { dir.deleteRecursively() }
        fun missing(s: String): List<String> { val x = head + s; val k = x.indexOf('|'); val u = x.removeRange(k, k + 1); load(); val r = e.params("B.kt", u, k)
            @Suppress("UNCHECKED_CAST") return names(u, k, (r["versions"] as? List<List<String>>).orEmpty()) }
        missing("import androidx.compose.foundation.layout.*\n@Composable fun T() { Column(Modifier,|) { } }").let { l -> ok("em falta depois da vírgula", l == listOf("verticalArrangement =", "horizontalAlignment =")) { l } }
        missing("import androidx.compose.foundation.layout.*\nimport androidx.compose.ui.unit.dp\nval m = Modifier.padding(start = 1.dp,|)").let { l -> ok("em falta na versão certa", l == listOf("top =", "end =", "bottom =")) { l } }
        missing("class P(val nome: String, val idade: Int = 1, val email: String)\nval p = P(\"a\",|)").let { l -> ok("em falta: os obrigatórios primeiro", l == listOf("email =", "idade =")) { l } }
        println("índice  documentação de Column:\n" + doc("import androidx.compose.foundation.layout.*\n@Composable fun T() { Col|umn(Modifier) { } }")["doc"].toString().take(600))
        println(if (bad == 0) "MOTOR OK" else "$bad FALHAS"); exitProcess(if (bad == 0) 0 else 1)
    }
}
