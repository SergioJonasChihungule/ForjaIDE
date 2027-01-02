package pt.forja.builder

import com.sun.source.tree.ArrayTypeTree
import com.sun.source.tree.AnnotatedTypeTree
import com.sun.source.tree.ClassTree
import com.sun.source.tree.IdentifierTree
import com.sun.source.tree.MemberSelectTree
import com.sun.source.tree.MethodTree
import com.sun.source.tree.ParameterizedTypeTree
import com.sun.source.tree.PrimitiveTypeTree
import com.sun.source.tree.Tree
import com.sun.source.util.JavacTask
import java.io.File
import java.net.URI
import java.util.zip.ZipFile
import javax.tools.DiagnosticCollector
import javax.tools.JavaFileObject
import javax.tools.SimpleJavaFileObject
import javax.tools.ToolProvider

/**
 * Nomes verdadeiros dos parâmetros do Android. O android.jar não os traz e o compilador inventa p0, p1…
 * O índice é criado por [NamesGenerator] quando o motor é compilado e fica no JAR, com um ficheiro por pacote:
 * só se lê o do pacote pedido. Cada linha tem `Classe.Interna função(Tipo,Tipo) nome,nome`, com os tipos sem pacote.
 */
object Names {
    private class Entry(val types: List<String>, val names: List<String>)
    private val packages = HashMap<String, Map<String, List<Entry>>>()

    /** [types] são os tipos de Java sem pacote nem genéricos, como em `String,int[],Entry`. */
    fun of(pkg: String, type: String, method: String, types: List<String>): List<String>? {
        val l = load(pkg)["$type $method"]?.filter { it.types.size == types.size } ?: return null
        l.firstOrNull { it.types == types }?.let { return it.names }
        // sem correspondência exata só serve se não houver dúvida
        return l.map { it.names }.distinct().singleOrNull()
    }

    private fun load(pkg: String) = synchronized(packages) {
        packages.getOrPut(pkg) {
            val m = HashMap<String, MutableList<Entry>>()
            Names::class.java.getResourceAsStream("/nomes/$pkg")?.bufferedReader()?.useLines { ls ->
                for (r in ls) {
                    val (type, call, names) = r.split(' ').takeIf { it.size == 3 } ?: continue
                    m.getOrPut(type + " " + call.substringBefore('(')) { ArrayList(1) }.add(Entry(call.substringAfter('(').removeSuffix(")").split(','), names.split(',')))
                }
            }
            m
        }
    }
}

/** Uso: android-stubs-src.jar pasta-de-saída */
object NamesGenerator {
    @JvmStatic fun main(args: Array<String>) {
        val out = File(args[1], "nomes")
        out.deleteRecursively(); out.mkdirs()
        val rows = ZipFile(args[0]).use { z ->
            read(z.entries().asSequence().filter { it.name.endsWith(".java") }.map { it.name to z.getInputStream(it).readBytes().decodeToString() }.toList())
        }
        rows.forEach { (p, l) -> File(out, p).writeText(l.sorted().joinToString("\n")) }
        println("Nomes de parâmetros: ${rows.values.sumOf { it.size }} funções em ${rows.size} pacotes")
        check(rows["android.util"]?.contains("Log d(String,String) tag,msg") == true) { "O índice não tem Log.d: o formato de ${args[0]} mudou?" }
    }

    fun read(sources: List<Pair<String, String>>): Map<String, List<String>> {
        val files = sources.map { (n, s) -> object : SimpleJavaFileObject(URI("string", null, "/$n", null), JavaFileObject.Kind.SOURCE) { override fun getCharContent(ignore: Boolean) = s } }
        // só a sintaxe interessa: nada é resolvido nem compilado
        val task = ToolProvider.getSystemJavaCompiler().getTask(null, null, DiagnosticCollector(), listOf("-proc:none"), null, files) as JavacTask
        val out = HashMap<String, MutableList<String>>()
        for (u in task.parse()) {
            val l = out.getOrPut(u.packageName?.toString() ?: continue) { ArrayList() }
            u.typeDecls.filterIsInstance<ClassTree>().forEach { type(it, "", emptyMap(), l) }
        }
        return out.filterValues { it.isNotEmpty() }
    }

    private fun type(c: ClassTree, outer: String, vars: Map<String, String>, out: MutableList<String>) {
        val name = outer + c.simpleName
        val mine = bounds(vars, c.typeParameters)
        for (m in c.members) when (m) {
            is ClassTree -> type(m, "$name.", mine, out)
            is MethodTree -> if (m.parameters.isNotEmpty()) {
                val v = bounds(mine, m.typeParameters)
                out.add("$name ${m.name}(${m.parameters.joinToString(",") { erase(it.type, v) }}) ${m.parameters.joinToString(",") { it.name }}")
            }
            else -> {}
        }
    }
    internal fun bounds(old: Map<String, String>, l: List<com.sun.source.tree.TypeParameterTree>): Map<String, String> {
        if (l.isEmpty()) return old
        val m = HashMap(old)
        l.forEach { m[it.name.toString()] = "Object" }
        // duas voltas: um limite pode ser outro parâmetro de tipo declarado depois
        repeat(2) { l.forEach { p -> p.bounds.firstOrNull()?.let { b -> m[p.name.toString()] = erase(b, m) } } }
        return m
    }
    internal fun erase(t: Tree, vars: Map<String, String>): String = when (t) {
        is AnnotatedTypeTree -> erase(t.underlyingType, vars)
        is ParameterizedTypeTree -> erase(t.type, vars)
        is ArrayTypeTree -> erase(t.type, vars) + "[]"
        is PrimitiveTypeTree -> t.primitiveTypeKind.name.lowercase()
        is MemberSelectTree -> t.identifier.toString()
        is IdentifierTree -> t.name.toString().let { vars[it] ?: it }
        else -> t.toString()
    }
}
