package pt.forja.builder

import pt.forja.core.Project
import java.io.File
import kotlin.system.exitProcess

/** Prova do motor de análise com as bibliotecas reais. Uso: ferramentas projeto */
object SelfTest {
    private var bad = 0
    private fun ok(what: String, c: Boolean, detail: () -> Any?) { println((if (c) "certo   " else "ERRADO  ") + what + if (c) "" else ": ${detail()}"); if (!c) bad++ }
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
        problems("fun t() { Text(\"a\") }").let { l -> ok("regras do Compose", "Juntar @Composable a t" in titles(l)) { l.toString() + e.plugins() } }
        problems("@Composable fun T() { androidx.compose.material3.TopAppBar(title = { Text(R.string.app_name.toString()) }) }").let { l -> ok("OptIn", titles(l).any { it.startsWith("Juntar @OptIn(ExperimentalMaterial3Api") }) { l } }
        ok("variáveis numa string", labels("fun f(nome: String) { val idade = 3; println(\"Olá, $d|!\") }").take(2).toSet() == setOf("nome", "idade")) { labels("fun f(nome: String) { val idade = 3; println(\"Olá, $d|!\") }") }
        ok("membros de Color sem import", labels("@Composable fun T() { Text(\"a\", color = Color.|) }").containsAll(listOf("Red", "White"))) { labels("@Composable fun T() { Text(\"a\", color = Color.|) }") }
        ok("modificadores", labels("@Composable fun T() { Text(\"a\", Modifier.fil|) }").containsAll(listOf("fillMaxWidth", "fillMaxSize"))) { labels("@Composable fun T() { Text(\"a\", Modifier.fil|) }") }
        ok("argumentos com nome", "fontSize =" in labels("@Composable fun T() { Text(\"a\", fontS|) }")) { labels("@Composable fun T() { Text(\"a\", fontS|) }") }
        ok("componentes por importar", complete("@Composable fun T() { LazyCol| }").firstOrNull()?.get("import") == "androidx.compose.foundation.lazy.LazyColumn") { complete("@Composable fun T() { LazyCol| }").take(3) }
        ok("métodos a substituir", "onCreate" in labels("class A : androidx.activity.ComponentActivity() {\n    override fun onC|\n}")) { labels("class A : androidx.activity.ComponentActivity() {\n    override fun onC|\n}") }
        ok("lambda it", labels("data class U(val nome: String)\nfun f(l: List<U>) { l.map { it.no| } }").firstOrNull() == "nome") { labels("data class U(val nome: String)\nfun f(l: List<U>) { l.map { it.no| } }") }
        val t = head + "@Composable fun T() { Text(\"a\", ) }"
        load(); val i = timed("informação") { e.info("B.kt", t, t.indexOf(", )") + 2) }
        ok("parâmetros", (i["params"] as? List<String>)?.getOrNull(1)?.startsWith("modifier") == true && i["active"] == 1) { i }
        println(if (bad == 0) "MOTOR OK" else "$bad FALHAS"); exitProcess(if (bad == 0) 0 else 1)
    }
}
