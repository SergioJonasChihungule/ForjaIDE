package pt.forja.builder

import pt.forja.core.Json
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
        val jars = listOf(File(kit, "android.jar")) + (File(kit, "libs").listFiles().orEmpty().toList() + File(project, "app/libs").listFiles().orEmpty()).filter { it.extension == "jar" }.sortedBy { it.name }
        val gradle = File(project, "app/build.gradle.kts").takeIf { it.exists() }?.readText() ?: ""
        val optIns = Regex("-opt-in=([\\w.]+)").findAll(gradle).map { it.groupValues[1] }.toList()
        val engine = Engine(jars, listOf(File(project, "app/src/main/java")).filter { d -> d.walkTopDown().any { it.extension == "java" } }, optIns, File(kit, "indice-2.tsv"))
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
