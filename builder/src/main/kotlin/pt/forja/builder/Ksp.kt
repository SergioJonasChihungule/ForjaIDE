package pt.forja.builder

import org.jetbrains.kotlin.cli.common.ExitCode
import org.jetbrains.kotlin.cli.common.messages.MessageRenderer
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import org.jetbrains.org.objectweb.asm.ClassReader
import org.jetbrains.org.objectweb.asm.ClassVisitor
import org.jetbrains.org.objectweb.asm.ClassWriter
import org.jetbrains.org.objectweb.asm.MethodVisitor
import org.jetbrains.org.objectweb.asm.Opcodes
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream

/**
 * Corre os geradores de código (Room, Hilt, Moshi…) com o KSP 1, que é uma extensão do compilador na versão 1.9 da linguagem.
 * O resultado fica em [out]: `kotlin`, `java`, `classes` e `resources`.
 */
class Ksp(private val project: File, private val kit: File, private val out: File, private val sources: List<File>, private val classpath: List<File>, private val processors: List<File>, private val tool: List<File>, private val options: Map<String, String>) {
    fun run(rel: (String) -> String) {
        val dirs = listOf("kotlin", "java", "classes", "resources", "cache").associateWith { File(out, it).apply { mkdirs() } }
        val processors = RoomCheck.prepare(processors, out)
        val id = "plugin:com.google.devtools.ksp.symbol-processing:"
        val o = linkedMapOf(
            "projectBaseDir" to project.path, "kspOutputDir" to out.path, "classOutputDir" to dirs["classes"]!!.path, "javaOutputDir" to dirs["java"]!!.path, "kotlinOutputDir" to dirs["kotlin"]!!.path,
            "resourceOutputDir" to dirs["resources"]!!.path, "cachesDir" to dirs["cache"]!!.path, "incremental" to "false", "incrementalLog" to "false", "allWarningsAsErrors" to "false", "withCompilation" to "false", "returnOkOnError" to "false",
            "apclasspath" to processors.joinToString(File.pathSeparator) { it.path }
        )
        // o que o plugin do Hilt para o Gradle diria ao processador; a ligação das classes é feita em [Hilt]
        val args = linkedMapOf("dagger.fastInit" to "enabled", "dagger.hilt.android.internal.disableAndroidSuperclassValidation" to "true", "dagger.hilt.android.internal.projectType" to "APP", "dagger.hilt.internal.useAggregatingRootProcessor" to "true").filter { processors.any { p -> "hilt" in p.name } } + options
        val a = listOf(
            "-d", File(out, "nada").path, "-cp", classpath.joinToString(File.pathSeparator) { it.path }, "-no-jdk", "-no-stdlib", "-no-reflect", "-jvm-target", "17", "-module-name", "app_debug", "-language-version", "1.9", "-nowarn", "-Xallow-no-source-files",
            "-Xplugin=" + tool.joinToString(",") { it.path }
        ) + (o.map { (k, v) -> "$id$k=$v" } + args.map { (k, v) -> "${id}apoption=$k=$v" }).flatMap { listOf("-P", it) } + sources.map { it.path }
        val b = ByteArrayOutputStream()
        val code = PrintStream(b, true, "UTF-8").use { K2JVMCompiler().exec(it, MessageRenderer.GRADLE_STYLE, *a.toTypedArray()) }
        val log = rel(b.toString("UTF-8")).lines().filter { "Language version 1.9 is deprecated" !in it && it.isNotBlank() }.joinToString("\n")
        if (code != ExitCode.OK) throw Failure(log) else if (log.isNotEmpty()) println(log)
        File(out, "cache").deleteRecursively()
    }
}

/**
 * `@AndroidEntryPoint class X : Activity()` tem de herdar de `Hilt_X`, que o Hilt gera. No Gradle é o plugin dele que
 * faz essa troca nas classes já compiladas; aqui é isto.
 */
object Hilt {
    private val MARKS = setOf("Ldagger/hilt/android/AndroidEntryPoint;", "Ldagger/hilt/android/HiltAndroidApp;")

    fun link(classes: File) {
        classes.walkTopDown().filter { it.name.startsWith("Hilt_") && it.extension == "class" && '$' !in it.name }.toList().forEach { h ->
            val f = File(h.parentFile, h.name.removePrefix("Hilt_").replace('_', '$')).takeIf { it.isFile } ?: File(h.parentFile, h.name.removePrefix("Hilt_")).takeIf { it.isFile } ?: return@forEach
            change(f.readBytes(), h.relativeTo(classes).invariantSeparatorsPath.removeSuffix(".class"))?.let { f.writeBytes(it) }
        }
    }

    fun change(bytes: ByteArray, parent: String): ByteArray? {
        val r = ClassReader(bytes); val old = r.superName
        if (old == parent) return null
        var marked = false
        r.accept(object : ClassVisitor(Opcodes.ASM9) {
            override fun visitAnnotation(d: String, v: Boolean) = null.also { if (d in MARKS) marked = true }
        }, ClassReader.SKIP_CODE)
        if (!marked) return null
        val w = ClassWriter(0)
        r.accept(object : ClassVisitor(Opcodes.ASM9, w) {
            override fun visit(v: Int, a: Int, n: String, s: String?, sup: String?, i: Array<out String>?) = super.visit(v, a, n, s?.replace("L$old;", "L$parent;"), parent, i)
            override fun visitMethod(a: Int, n: String, d: String, s: String?, e: Array<out String>?): MethodVisitor = object : MethodVisitor(Opcodes.ASM9, super.visitMethod(a, n, d, s, e)) {
                override fun visitMethodInsn(op: Int, owner: String, name: String, desc: String, itf: Boolean) = super.visitMethodInsn(op, if (op == Opcodes.INVOKESPECIAL && owner == old) parent else owner, name, desc, itf)
            }
        }, 0)
        return w.toByteArray()
    }
}
