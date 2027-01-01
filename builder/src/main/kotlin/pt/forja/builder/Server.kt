package pt.forja.builder

import pt.forja.core.Console
import pt.forja.core.Json
import pt.forja.core.Libraries
import pt.forja.core.Module
import java.io.File
import java.io.PrintStream

/**
 * Processo de análise que fica a correr enquanto se edita. Lê um pedido JSON por linha e responde da mesma forma.
 * Uso: pasta-do-projeto pacote-de-ferramentas
 */
object Server {
    @JvmStatic fun main(args: Array<String>) {
        val out = PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8")
        System.setOut(System.err) // as bibliotecas do compilador não podem escrever no canal das respostas
        val project = File(args[0]); val kit = File(args[1])
        val modules = try { Module.all(project) } catch (_: IllegalArgumentException) { emptyList() }
        val extra = try { Libraries.read(project).filter { it.role == Libraries.LIB || it.role == Libraries.TEST }.flatMap { it.jars } } catch (_: java.io.IOException) { emptyList() }
        val gradle = File(project, "app/build.gradle.kts").takeIf { it.exists() }?.readText() ?: ""
        val console = Console.isConsole(gradle)
        // num programa de consola não se sugere o que só existe no Android
        val jars = listOf(File(kit, "android.jar")) + ((File(kit, "libs").listFiles().orEmpty().filter { !console || Console.allows(it.name, gradle) } + modules.flatMap { File(it.dir, "libs").listFiles().orEmpty().toList() }).filter { it.extension == "jar" }.sortedBy { it.name } + extra).filter { it.isFile }
        val optIns = Regex("-opt-in=([\\w.]+)").findAll(gradle).map { it.groupValues[1] }.toList()
        val engine = Engine(jars, (modules.map { File(it.dir, "src/main/java") }.ifEmpty { listOf(File(project, "app/src/main/java")) }).filter { d -> d.walkTopDown().any { it.extension == "java" } }, optIns, if (extra.isEmpty() && !console) File(kit, "indice-2.tsv") else if (extra.isEmpty()) File(project, ".forja/indice-consola-2${if ("kotlinx-coroutines" in gradle) "-corrotinas" else ""}.tsv") else File(project, ".forja/indice-${extra.map { it.path }.hashCode()}.tsv"))
        fun reply(m: Map<String, Any?>) { out.println(Json.write(m)) }
        reply(mapOf("ready" to true))
        for (line in generateSequence(::readLine)) {
            if (line.isBlank()) continue
            @Suppress("UNCHECKED_CAST") val q = Json.parse(line) as Map<String, Any?>
            val id = q["id"]
            try {
                @Suppress("UNCHECKED_CAST") (q["files"] as? Map<String, String?>)?.forEach { (p, t) -> engine.set(p, t) }
                val path = q["path"] as? String ?: ""
                val text = q["text"] as? String ?: ""
                val at = (q["at"] as? Number)?.toInt() ?: 0
                val r: Map<String, Any?> = when (q["op"]) {
                    "check" -> mapOf("problems" to engine.check())
                    "complete" -> engine.complete(path, text, at)
                    "info" -> engine.info(path, text, at)
                    "warm" -> mapOf("index" to engine.index.size, "classes" to engine.classes.size)
                    else -> emptyMap()
                }
                reply(r + ("id" to id))
            } catch (e: OutOfMemoryError) { System.exit(3) } catch (e: Throwable) {
                e.printStackTrace()
                reply(mapOf("id" to id, "failure" to "$e"))
            }
        }
    }
}
