package pt.forja.builder

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * A Forja compilada na Forja: faz o motor (`core` e `builder`) a partir do código do projeto, para não ir o da Forja instalada.
 * Só compila o que mudou. Os índices dos nomes e da documentação vêm do motor instalado ([from]): para os gerar é preciso o SDK
 * completo e centenas de MB de código-fonte.
 */
class EngineBuild(private val project: File, private val kit: File, private val work: File, private val from: File, private val libraries: List<File>) {
    class Result(val log: String, val ok: Boolean, val note: String)

    /** Deixa em [to] o `forja-core.jar` e o `forja-builder.jar`. */
    fun run(to: File, version: String): Result {
        // as que o pacote de ferramentas traz do motor com que foi feito são antigas
        val tools = File(kit, "tools").listFiles()!!.filter { it.extension == "jar" && it.name !in OLD && it.name != "compose-plugin.jar" }.sortedBy { it.name }
        val core = File(work, "motor-core"); val builder = File(work, "motor-builder")
        val a = compile("core", core, tools + libraries, version); if (!a.ok) return a
        val b = compile("builder", builder, tools + core, version); if (!b.ok) return b
        to.mkdirs()
        jar(File(to, CORE), core, File(project, "core/src/main/resources"), null)
        jar(File(to, BUILDER), builder, File(project, "builder/src/main/resources"), File(from, BUILDER))
        return Result(a.log + b.log, true, "core: ${a.note}, builder: ${b.note}")
    }

    private fun compile(name: String, classes: File, cp: List<File>, version: String): Result {
        val src = File(project, "$name/src/main").walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList()
        // ao contrário da app, o motor corre no Java: usa as classes dele, e não as do android.jar
        val args = listOf("-cp", cp.joinToString(File.pathSeparator) { it.path }, "-jdk-home", System.getProperty("java.home"), "-no-stdlib", "-no-reflect", "-jvm-target", "17", "-module-name", name)
        val r = Incremental(File(work, "incremental-$name"), classes, version).compile(args, src.filter { it.extension == "kt" }, src.filter { it.extension == "java" })
        return Result(r.log, r.ok, if (r.count == null) "${src.size} ficheiros" else "${r.count} de ${src.size} ficheiros")
    }

    private fun jar(to: File, classes: File, resources: File, index: File?) {
        val seen = HashSet<String>()
        val tmp = File(to.path + ".novo")
        ZipOutputStream(tmp.outputStream().buffered()).use { z ->
            z.setLevel(5)
            fun put(n: String, b: ByteArray) { if (seen.add(n)) { z.putNextEntry(ZipEntry(n).apply { time = 315532800000L }); z.write(b); z.closeEntry() } }
            for (d in listOf(classes, resources)) d.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach { put(it.relativeTo(d).invariantSeparatorsPath, it.readBytes()) }
            index?.takeIf { it.isFile }?.let { f -> ZipFile(f).use { s -> s.entries().asSequence().filter { e -> !e.isDirectory && INDEX.any { e.name.startsWith(it) } }.forEach { e -> put(e.name, s.getInputStream(e).use { it.readBytes() }) } } }
        }
        to.delete(); check(tmp.renameTo(to)) { "Não foi possível guardar $to" }
    }

    companion object {
        const val CORE = "forja-core.jar"; const val BUILDER = "forja-builder.jar"
        private val OLD = setOf("core.jar", "builder.jar")
        /** O que o `builder/build.gradle.kts` junta ao JAR sem ser código: ver `parameterNames` e `documentation`. */
        private val INDEX = listOf("nomes/", "docs/")
        fun isForja(project: File) = listOf("core", "builder").all { File(project, "$it/src/main/kotlin/pt/forja/$it").isDirectory }
    }
}
