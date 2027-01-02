package pt.forja.builder

import org.jetbrains.kotlin.build.report.BuildReporter
import org.jetbrains.kotlin.build.report.DoNothingICReporter
import org.jetbrains.kotlin.build.report.ICReporter
import org.jetbrains.kotlin.build.report.metrics.DoNothingBuildMetricsReporter
import org.jetbrains.kotlin.cli.common.ExitCode
import org.jetbrains.kotlin.cli.common.arguments.K2JVMCompilerArguments
import org.jetbrains.kotlin.cli.common.arguments.parseCommandLineArguments
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSeverity
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSourceLocation
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.common.messages.MessageRenderer
import org.jetbrains.kotlin.cli.common.messages.PrintingMessageCollector
import org.jetbrains.kotlin.incremental.ChangedFiles
import org.jetbrains.kotlin.incremental.ClasspathChanges
import org.jetbrains.kotlin.incremental.IncrementalCompilationFeatures
import org.jetbrains.kotlin.incremental.IncrementalJvmCompilerRunner
import org.jetbrains.kotlin.incremental.multiproject.EmptyModulesApiHistory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.security.MessageDigest

/**
 * Compila só os ficheiros Kotlin que mudaram e os que dependem do que neles mudou. Quem decide quais são é o motor
 * incremental do próprio Kotlin, o mesmo que o Gradle usa e que já vem dentro do compilador; aqui só se lhe diz que
 * ficheiros têm outro conteúdo.
 *
 * As classes ficam em [out], onde mais ninguém mexe, e o que ele precisa de lembrar em [memory]. Com outra [key]
 * (bibliotecas, opções, versão do motor) começa tudo do princípio.
 */
class Incremental(memory: File, out: File, private val key: String) {
    // com caminhos relativos, o motor tomava um ficheiro por dois e apagava as classes que acabava de escrever
    private val memory: File = memory.absoluteFile.normalize()
    private val out: File = out.absoluteFile.normalize()
    class Result(val ok: Boolean, val log: String, /** Quantos ficheiros foram compilados, ou null se foram todos. */ val count: Int?)

    private val index = File(this.memory, "fontes.txt")
    private val names = File(this.memory, "recursos.txt")
    private val caches = File(this.memory, "memoria")

    /** [args] sem os ficheiros a compilar. [java] é só para o Kotlin ver o que lá está declarado. */
    fun compile(args: List<String>, kotlin: List<File>, java: List<File>): Result = all(args, kotlin.map { it.absoluteFile.normalize() }, java.map { it.absoluteFile.normalize() })

    private fun all(args: List<String>, kotlin: List<File>, java: List<File>): Result {
        val now = (kotlin + java).associate { it.path to digest(it) }
        val before = if (index.isFile) index.readLines().let { l -> if (l.firstOrNull() == key + " " + state()) l.drop(1).associate { it.substring(65) to it.substring(0, 64) } else null } else null
        val changed = if (before == null) emptySet() else (now.filter { (p, h) -> before[p] != h }.keys + (before.keys - now.keys))
        // o motor não sabe quem usava o que desapareceu de um ficheiro Java. O R.java é o único que muda muitas vezes
        if (before != null && changed.none { it.endsWith(".java") && (File(it).name != "R.java" || it !in before || it !in now) }) {
            val gone = (if (names.isFile) names.readLines() else emptyList()) - resources(java)
            val users = if (gone.isEmpty()) emptyList() else gone.toSet().let { g -> kotlin.filter { f -> WORD.findAll(f.readText()).any { it.value in g } } }
            val modified = (changed.filter { it in now && it.endsWith(".kt") }.map { File(it) } + users).distinct(); val removed = (before.keys - now.keys).map { File(it) }
            if (modified.isEmpty() && removed.isEmpty()) { if (changed.isNotEmpty()) save(now, java); return Result(true, "", 0) }
            // uma falha do motor incremental nunca pode impedir de compilar: nesse caso, compila-se tudo
            val r = try { run(args, kotlin, java, ChangedFiles.Known(modified, removed, false)) } catch (e: OutOfMemoryError) { throw e } catch (e: Throwable) { null }
            // com erros no código, o motor repõe tudo como estava
            if (r != null && (r.ok || r.log.lineSequence().any { it.startsWith("e: ") && ".kt:" in it })) { if (r.ok) save(now, java); return r }
        }
        index.delete(); caches.deleteRecursively(); out.deleteRecursively(); caches.mkdirs(); out.mkdirs()
        val r = run(args, kotlin, java, ChangedFiles.Known(kotlin + java, emptyList(), false))
        if (r.ok) save(now, java)
        return Result(r.ok, r.log, null)
    }

    private fun run(args: List<String>, kotlin: List<File>, java: List<File>, changed: ChangedFiles): Result {
        val a = K2JVMCompilerArguments().also { parseCommandLineArguments(args + listOf("-d", out.path), it) }
        a.incrementalCompilation = true
        a.javaSourceRoots = java.map { it.path }.toTypedArray()
        val seen = HashSet<File>()
        val spy = object : ICReporter by DoNothingICReporter {
            override fun reportCompileIteration(incremental: Boolean, sourceFiles: Collection<File>, exitCode: ExitCode) { seen += sourceFiles }
        }
        val o = ByteArrayOutputStream()
        val code = PrintStream(o, true, "UTF-8").use { p ->
            IncrementalJvmCompilerRunner(
                caches, BuildReporter(spy, DoNothingBuildMetricsReporter), usePreciseJavaTracking = false, buildHistoryFile = File(memory, "historia.bin"), outputDirs = listOf(out, caches),
                modulesApiHistory = EmptyModulesApiHistory, kotlinSourceFilesExtensions = setOf("kt"), classpathChanges = ClasspathChanges.ClasspathSnapshotDisabled,
                // as classes e a memória só mudam no disco se tudo correr bem
                icFeatures = IncrementalCompilationFeatures(withAbiSnapshot = false, preciseCompilationResultsBackup = true, keepIncrementalCompilationCachesInMemory = true)
            ).compile(kotlin + java, a, Quiet(PrintingMessageCollector(p, MessageRenderer.GRADLE_STYLE, false)), changed)
        }
        return Result(code == ExitCode.OK, o.toString("UTF-8"), seen.size)
    }

    /** Sem a lista do que foi escrito, que o motor pede sempre ao compilador. */
    private class Quiet(private val to: MessageCollector) : MessageCollector by to {
        override fun report(severity: CompilerMessageSeverity, message: String, location: CompilerMessageSourceLocation?) { if (severity != CompilerMessageSeverity.LOGGING && severity != CompilerMessageSeverity.OUTPUT) to.report(severity, message, location) }
    }

    /** Os nomes de todos os recursos. */
    private fun resources(java: List<File>) = java.filter { it.name == "R.java" }.flatMap { f -> RESOURCE.findAll(f.readText()).map { it.groupValues[1] } }.toSet()

    private fun save(now: Map<String, String>, java: List<File>) { memory.mkdirs(); names.writeText(resources(java).joinToString("\n")); index.writeText((listOf(key + " " + state()) + now.map { (p, h) -> "$h $p" }).joinToString("\n")) }

    /** Se a Forja foi parada a meio, ou alguém mexeu nas classes, isto já não é o que ficou escrito. */
    private fun state(): String {
        val d = MessageDigest.getInstance("SHA-256")
        listOf(out, caches).forEach { r -> r.walkTopDown().filter { it.isFile }.map { "${it.path} ${it.length()} ${it.lastModified()}\n" }.sorted().forEach { d.update(it.toByteArray()) } }
        return hex(d)
    }

    companion object {
        private fun hex(d: MessageDigest) = d.digest().joinToString("") { "%02x".format(it) }
        private val RESOURCE = Regex("\\b(?:class|int|int\\[\\]) (\\w+)")
        private val WORD = Regex("\\w+")
        /** No `R.java`, os números mudam com qualquer recurso novo, mas quem o usa só depende dos nomes. */
        private val NUMBERS = Regex("0x[0-9a-f]{8}")
        private fun digest(f: File): String {
            val b = if (f.name == "R.java") f.readText().replace(NUMBERS, "0").toByteArray() else f.readBytes()
            return hex(MessageDigest.getInstance("SHA-256").apply { update(b) })
        }
    }
}
