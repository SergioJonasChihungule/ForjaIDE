@file:Suppress("DEPRECATION", "DEPRECATION_ERROR")
@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package pt.forja.builder

import com.sun.source.tree.ClassTree
import com.sun.source.tree.MethodTree
import com.sun.source.tree.Tree
import com.sun.source.tree.VariableTree
import com.sun.source.util.JavacTask
import com.sun.source.util.TreePath
import com.sun.source.util.Trees
import org.jetbrains.kotlin.cli.common.CLIConfigurationKeys
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.config.CommonConfigurationKeys
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.*
import pt.forja.core.Docs
import pt.forja.core.Http
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.zip.ZipFile
import javax.lang.model.element.Modifier
import javax.tools.DiagnosticCollector
import javax.tools.JavaFileObject
import javax.tools.SimpleJavaFileObject
import javax.tools.ToolProvider

/**
 * A documentação de uma declaração. [owner] é a classe, como `Color.Companion`, ou vazio; [kind] é `f`, `p` ou `c`. Os construtores
 * chamam-se `<init>`. [params] são `nome:Tipo`, com os tipos reduzidos ao essencial ([base]), para distinguir as versões de uma função.
 */
class DocRow(val owner: String, val name: String, val kind: Char, val receiver: String, val params: List<String>, val doc: String) {
    fun row() = listOf(owner, name, kind.toString(), receiver, params.joinToString(","), doc.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "    ")).joinToString("\t")
    companion object {
        fun of(r: String): DocRow? = r.split('\t').takeIf { it.size == 6 }?.let { DocRow(it[0], it[1], it[2][0], it[3], it[4].split(',').filter { p -> p.isNotEmpty() }, open(it[5])) }
        private fun open(s: String): String { if ('\\' !in s) return s; val b = StringBuilder(); var i = 0; while (i < s.length) { if (s[i] == '\\' && i + 1 < s.length) { b.append(if (s[i + 1] == 'n') '\n' else s[i + 1]); i += 2 } else b.append(s[i++]) }; return b.toString() }
        /** `Map<String, Int>?` -> Map, `ColumnScope.() -> Unit` -> fun */
        fun base(type: String): String {
            val t = type.replace(Regex("@[\\w.]+(\\([^)]*\\))?\\s*"), "").trim()
            if (Regex("\\)\\s*->").containsMatchIn(t.replace(Regex("<.*>"), ""))) return "fun"
            return t.substringBefore('<').trim('(', ')', '?', '!', ' ').substringAfterLast(' ').substringAfterLast('.').trim('?', '!')
        }
    }
}

/**
 * A documentação das bibliotecas: os .jar compilados não a trazem. A do Android, do Compose, do Kotlin e das corrotinas é lida do código-fonte
 * por [DocsGenerator] quando o motor é compilado e vai no JAR, com um ficheiro por pacote. A das bibliotecas que o projeto acrescenta é lida
 * do `-sources.jar` de cada uma, que a app descarrega quando é preciso.
 */
object DocIndex {
    /** Largados se faltar memória: voltam a ler-se num instante. */
    private val packages = HashMap<String, java.lang.ref.SoftReference<Map<String, List<DocRow>>>>()
    private fun keep(key: String, read: () -> Map<String, List<DocRow>>) = packages[key]?.get() ?: read().also { packages[key] = java.lang.ref.SoftReference(it) }
    private fun group(l: Sequence<DocRow>) = l.groupBy { it.owner + " " + it.name }

    fun of(pkg: String): Map<String, List<DocRow>> = keep(pkg) { DocIndex::class.java.getResourceAsStream("/docs/$pkg")?.bufferedReader()?.useLines { ls -> group(ls.mapNotNull { DocRow.of(it) }) } ?: emptyMap() }
    /** Só lê os ficheiros do pacote pedido: numa biblioteca grande, ler tudo demorava. */
    fun of(pkg: String, sources: File, psi: KtPsiFactory): Map<String, List<DocRow>> = keep("$sources $pkg") {
        val dir = pkg.replace('.', '/')
        try { group(SourceDocs(psi).read(sources) { it.substringBeforeLast('/', "").let { d -> d == dir || d.endsWith("/$dir") } }.filter { it.first == pkg }.map { it.second }.asSequence()) } catch (_: IOException) { emptyMap() }
    }
}

/** Lê os comentários de documentação de um `-sources.jar`. Só interessa a sintaxe: nada é resolvido. */
class SourceDocs(private val psi: KtPsiFactory) {
    fun read(jar: File, want: (String) -> Boolean): List<Pair<String, DocRow>> {
        if (jar.length() == 0L) return emptyList()
        val kt = ArrayList<String>(); val java = ArrayList<Pair<String, String>>()
        ZipFile(jar).use { z -> for (e in z.entries()) if (want(e.name)) when (e.name.substringAfterLast('.')) { "kt" -> kt.add(z.getInputStream(e).readBytes().decodeToString()); "java" -> java.add(e.name to z.getInputStream(e).readBytes().decodeToString()) } }
        // aos poucos: o código do Android inteiro não cabe na memória de uma vez
        return kt.filter { "/**" in it }.flatMap { kotlin(it) } + java.filter { "/**" in it.second }.chunked(150).flatMap { java(it) }
    }

    fun kotlin(text: String): List<Pair<String, DocRow>> {
        val f = psi.createFile("fonte.kt", text.replace("\r\n", "\n")); val pkg = f.packageFqName.asString()
        val out = ArrayList<Pair<String, DocRow>>()
        fun type(t: KtTypeReference?): String { var e = t?.typeElement; while (e is KtNullableType) e = e.innerType; return when (e) { null -> ""; is KtFunctionType -> "fun"; is KtUserType -> e.referencedName ?: ""; else -> DocRow.base(e.text) } }
        fun add(d: KtDeclaration, owner: String, name: String, kind: Char, recv: String = "", ps: List<KtParameter> = emptyList()) {
            val t = d.docComment?.text?.let { Docs.clean(it) }?.takeIf { it.isNotEmpty() } ?: return
            out.add(pkg to DocRow(owner, name, kind, recv, ps.map { (it.name ?: "") + ":" + type(it.typeReference) }, Docs.shorten(t, 6000)))
        }
        fun walk(l: List<KtDeclaration>, owner: String) {
            for (d in l) {
                if (d.hasModifier(KtTokens.PRIVATE_KEYWORD) || d.hasModifier(KtTokens.INTERNAL_KEYWORD)) continue
                when (d) {
                    is KtNamedFunction -> add(d, owner, d.name ?: continue, 'f', type(d.receiverTypeReference), d.valueParameters)
                    is KtProperty -> add(d, owner, d.name ?: continue, 'p', type(d.receiverTypeReference))
                    is KtTypeAlias -> add(d, d.name ?: continue, "", 'c')
                    is KtSecondaryConstructor -> add(d, owner, "<init>", 'f', "", d.valueParameters)
                    is KtEnumEntry -> add(d, owner, d.name ?: continue, 'p')
                    is KtClassOrObject -> {
                        val n = d.name ?: if (d is KtObjectDeclaration && d.isCompanion()) "Companion" else continue
                        val me = if (owner.isEmpty()) n else "$owner.$n"
                        add(d, me, "", 'c')
                        d.primaryConstructor?.let { add(it, me, "<init>", 'f', "", it.valueParameters) }
                        d.primaryConstructorParameters.filter { it.hasValOrVar() }.forEach { add(it, me, it.name ?: "", 'p') }
                        walk(d.declarations, me)
                    }
                }
            }
        }
        walk(f.declarations, "")
        return out
    }

    fun java(sources: List<Pair<String, String>>): List<Pair<String, DocRow>> {
        if (sources.isEmpty()) return emptyList()
        val files = sources.map { (n, s) -> object : SimpleJavaFileObject(URI("string", null, "/$n", null), JavaFileObject.Kind.SOURCE) { override fun getCharContent(ignore: Boolean) = s } }
        val compiler = ToolProvider.getSystemJavaCompiler() ?: return emptyList()
        val task = compiler.getTask(null, null, DiagnosticCollector(), listOf("-proc:none"), null, files) as JavacTask
        val trees = Trees.instance(task)
        val out = ArrayList<Pair<String, DocRow>>()
        for (u in task.parse()) {
            val pkg = u.packageName?.toString() ?: continue
            fun add(at: TreePath, owner: String, name: String, kind: Char, params: List<String> = emptyList()) {
                val raw = trees.getDocComment(at)?.takeIf { "@hide" !in it && "@removed" !in it } ?: return
                val t = raw.let { Docs.fromJava(Docs.clean(it)) }?.takeIf { it.isNotEmpty() } ?: return
                out.add(pkg to DocRow(owner, name, kind, "", params, Docs.shorten(t, 3000)))
            }
            fun type(at: TreePath, outer: String, vars: Map<String, String>) {
                val c = at.leaf as ClassTree; val me = outer + c.simpleName; val mine = NamesGenerator.bounds(vars, c.typeParameters)
                add(at, me, "", 'c')
                // numa interface, o que não diz nada é público
                val open = c.kind == Tree.Kind.INTERFACE || c.kind == Tree.Kind.ANNOTATION_TYPE || c.kind == Tree.Kind.ENUM
                for (m in c.members) { val p = TreePath(at, m)
                    val mods = when (m) { is ClassTree -> m.modifiers; is VariableTree -> m.modifiers; is MethodTree -> m.modifiers; else -> continue }.flags
                    if (!open && Modifier.PUBLIC !in mods && Modifier.PROTECTED !in mods || Modifier.PRIVATE in mods) continue
                    when (m) {
                    is ClassTree -> type(p, "$me.", mine)
                    is VariableTree -> add(p, me, m.name.toString(), 'p')
                    is MethodTree -> { val v = NamesGenerator.bounds(mine, m.typeParameters); add(p, me, m.name.toString(), 'f', m.parameters.map { it.name.toString() + ":" + NamesGenerator.erase(it.type, v) }) }
                    else -> {}
                } }
            }
            val root = TreePath(u)
            u.typeDecls.filterIsInstance<ClassTree>().forEach { type(TreePath(root, it), "", emptyMap()) }
        }
        return out
    }
}

/** Uso: android-stubs-src.jar lista-de-bibliotecas pasta-de-saída pasta-para-descargas */
object DocsGenerator {
    @JvmStatic fun main(args: Array<String>) {
        val out = File(args[2], "docs"); out.deleteRecursively(); out.mkdirs()
        val cache = File(args[3]).apply { mkdirs() }
        val rows = HashMap<String, MutableList<DocRow>>()
        val d = Disposer.newDisposable()
        val env = KotlinCoreEnvironment.createForProduction(d, CompilerConfiguration().apply { put(CommonConfigurationKeys.MODULE_NAME, "docs"); put(CLIConfigurationKeys.MESSAGE_COLLECTOR_KEY, MessageCollector.NONE) }, EnvironmentConfigFiles.JVM_CONFIG_FILES)
        val reader = SourceDocs(KtPsiFactory(env.project, false))
        fun take(name: String, jar: File, only: (String) -> Boolean = { true }) {
            val l = reader.read(jar) { n -> only(n) && "/internal/" !in n && !Regex("(^|/)(samples|test|\\w+Test|\\w+Samples)/").containsMatchIn(n) }
            l.forEach { (p, r) -> rows.getOrPut(p) { ArrayList() }.add(r) }
            println("Documentação: $name, ${l.size} declarações")
        }
        // as assinaturas do SDK dizem o que é público, mas só alguns módulos trazem comentários: os outros estão no código-fonte
        val stubs = File(args[0])
        val public = ZipFile(stubs).use { z -> z.entries().asSequence().map { it.name.removePrefix("src/") }.filter { it.endsWith(".java") }.toSet() }
        take("Android (código-fonte)", android(cache)) { it.substringAfter('/') in public && it.substringAfter('/').startsWith("android/") }
        val have = rows.values.sumOf { it.size }
        take("Android (assinaturas)", stubs)
        check(have > 20_000) { "O código-fonte do Android mudou de sítio: só há $have declarações" }
        for (line in File(args[1]).readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }) { val (g, n, v) = line.split(':'); take(line, sources(g, n, v, cache)) }
        Disposer.dispose(d)
        var size = 0L
        rows.forEach { (p, l) -> File(out, p).apply { writeText(l.distinctBy { listOf(it.owner, it.name, it.kind, it.receiver, it.params) }.joinToString("\n") { it.row() }); size += length() } }
        val packed = out.listFiles()!!.sumOf { f -> java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { g -> g.write(f.readBytes()) } }.size() }
        println("Documentação: ${rows.values.sumOf { it.size }} declarações em ${rows.size} pacotes, ${size / 1024} KB, ${packed / 1024} KB no APK")
        // se o formato de uma origem mudar, é melhor parar aqui do que publicar uma Forja muda
        for ((p, o, n) in listOf(Triple("android.util", "Log", "d"), Triple("androidx.compose.material3", "", "Text"), Triple("androidx.compose.foundation.layout", "", "Column"), Triple("androidx.compose.runtime", "", "remember"), Triple("kotlin.collections", "", "map"), Triple("kotlinx.coroutines", "", "launch")))
            check(rows[p]?.any { it.owner == o && it.name == n } == true) { "Falta a documentação de $p.$o.$n" }
    }

    /** O pacote `sources;android-35` do SDK, o mesmo que o Android Studio usa. */
    private fun android(cache: File): File {
        val f = File(cache, "sources-35.zip")
        if (f.length() > 0) return f
        // o nome do ficheiro muda com as revisões: diz-o o catálogo que o sdkmanager usa
        val base = "https://dl.google.com/android/repository/"
        val list = fetch(base + "repository2-3.xml")?.decodeToString() ?: throw IOException("Não há catálogo do SDK")
        val pack = list.substringAfter("<remotePackage path=\"sources;android-35\"", "").substringBefore("</remotePackage>")
        val name = Regex("<url>([^<]+\\.zip)</url>").find(pack)?.groupValues?.get(1) ?: throw IOException("O catálogo do SDK não tem o código-fonte do Android 35: " + Regex("path=\"(sources;[^\"]+)\"").findAll(list).joinToString { it.groupValues[1] })
        val b = fetch(if (name.startsWith("https://")) name else base + name) ?: throw IOException("Não há $name")
        println("Documentação: código-fonte do Android em $name")
        File(cache, f.name + ".parte").let { it.writeBytes(b); check(it.renameTo(f)) { "Não foi possível guardar $f" } }
        return f
    }

    /** As bibliotecas para várias plataformas publicam o código do Android com outro nome, que traz também o código comum. */
    private fun sources(group: String, name: String, version: String, cache: File): File {
        val google = group.startsWith("androidx.")
        for (n in listOf("$name-android", "$name-jvm", name)) {
            val f = File(cache, "$group.$n-$version-sources.jar")
            if (f.length() > 0) return f
            val u = (if (google) "https://dl.google.com/dl/android/maven2" else "https://repo.maven.apache.org/maven2") + "/${group.replace('.', '/')}/$n/$version/$n-$version-sources.jar"
            val b = fetch(u) ?: continue
            File(cache, f.name + ".parte").let { it.writeBytes(b); check(it.renameTo(f)) { "Não foi possível guardar $f" } }
            return f
        }
        throw IOException("Não há código-fonte de $group:$name:$version")
    }
    private fun fetch(u: String): ByteArray? { for (wait in listOf(2L, 8L, 20L)) try { return Http.get(u) } catch (e: IOException) { println("A tentar de novo $u: $e"); Thread.sleep(wait * 1000) }; return Http.get(u) }
}
