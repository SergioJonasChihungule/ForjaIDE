package pt.forja.builder

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.URLClassLoader

/**
 * Corre testes do JUnit 4 por reflexão, para a versão do JUnit ser a do projeto. Escreve uma linha `@T` por teste:
 * resultado, classe, método, milissegundos e mensagem. Com [only], só `Classe#metodo` ou `Classe`.
 */
class Tests(path: List<File>, private val classes: File, private val only: String) {
    private val loader = object : URLClassLoader(path.map { it.toURI().toURL() }.toTypedArray(), getPlatformClassLoader()) {
        // o android.jar também traz classes java.*: o que o Java daqui não tiver é como se não existisse, em vez de um erro de segurança
        override fun findClass(name: String): Class<*> = if (name.startsWith("java.")) throw ClassNotFoundException(name) else super.findClass(name)
    }
    private fun load(n: String) = Class.forName(n, false, loader)

    fun run(): Boolean {
        Thread.currentThread().contextClassLoader = loader
        val (cls, method) = only.substringBefore('#') to only.substringAfter('#', "")
        val names = classes.walkTopDown().filter { it.extension == "class" && '$' !in it.name }.map { it.relativeTo(classes).invariantSeparatorsPath.removeSuffix(".class").replace('/', '.') }.filter { cls.isEmpty() || it == cls }.sorted()
        @Suppress("UNCHECKED_CAST") val test = load("org.junit.Test") as Class<Annotation>
        @Suppress("UNCHECKED_CAST") val runWith = load("org.junit.runner.RunWith") as Class<Annotation>
        val request = load("org.junit.runner.Request"); val core = load("org.junit.runner.JUnitCore"); val result = load("org.junit.runner.Result")
        var ok = 0; var bad = 0
        for (n in names) {
            val c = load(n)
            if (java.lang.reflect.Modifier.isAbstract(c.modifiers) || c.getAnnotation(runWith) == null && c.methods.none { it.getAnnotation(test) != null }) continue
            if (c.getAnnotation(runWith) != null) { one(request.getMethod("aClass", Class::class.java).invoke(null, c), core, result, n, "").let { if (it) ok++ else bad++ }; continue }
            for (m in c.methods.filter { it.getAnnotation(test) != null && (method.isEmpty() || it.name == method) }.sortedBy { it.name })
                if (one(request.getMethod("method", Class::class.java, String::class.java).invoke(null, c, m.name), core, result, n, m.name)) ok++ else bad++
        }
        if (ok + bad == 0) wrong(if (only.isEmpty()) "Não encontrei nenhum método com @Test" else "Não encontrei o teste $only")
        println("$ok ${if (ok == 1) "teste passou" else "testes passaram"}, $bad ${if (bad == 1) "falhou" else "falharam"}")
        return bad == 0
    }

    private fun one(request: Any, core: Class<*>, result: Class<*>, cls: String, method: String): Boolean {
        val t = System.nanoTime()
        val r = core.getMethod("run", load("org.junit.runner.Request")).invoke(core.getConstructor().newInstance(), request)
        val ms = (System.nanoTime() - t) / 1_000_000
        val l = result.getMethod("getFailures").invoke(r) as List<*>
        val skipped = result.getMethod("getIgnoreCount").invoke(r) as Int > 0
        val e = l.firstOrNull()?.let { it.javaClass.getMethod("getException").invoke(it) as Throwable }
        fun clean(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", " ")
        val hint = if (e?.message?.contains("Stub!") == true) "Este teste usa uma classe do Android, que só existe no telemóvel. Separa essa parte ou usa um substituto." else null
        val trace = e?.let { x -> StringWriter().also { x.printStackTrace(PrintWriter(it)) }.toString().lines().filterNot { Regex("^\\s*at (org\\.junit|junit|java\\.base|jdk\\.internal|pt\\.forja\\.builder)").containsMatchIn(it) }.take(25).joinToString("\n") }
        println("@T " + listOf(if (e != null) "falhou" else if (skipped) "saltado" else "ok", cls, method, "$ms", clean(listOfNotNull(hint, trace).joinToString("\n"))).joinToString("\t")); System.out.flush()
        return e == null
    }
}
