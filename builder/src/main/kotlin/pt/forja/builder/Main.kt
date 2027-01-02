package pt.forja.builder

import com.android.apksig.ApkSigner
import com.android.tools.r8.CompilationMode
import com.android.tools.r8.D8
import com.android.tools.r8.D8Command
import com.android.tools.r8.OutputMode
import com.android.tools.r8.R8
import com.android.tools.r8.R8Command
import org.jetbrains.kotlin.cli.common.ExitCode
import org.jetbrains.kotlin.cli.common.messages.MessageRenderer
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import org.w3c.dom.Document
import org.w3c.dom.Element
import pt.forja.core.Console
import pt.forja.core.Gradle
import pt.forja.core.Libraries
import pt.forja.core.Module
import pt.forja.core.Variant
import pt.forja.core.Variants
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.tools.Diagnostic
import javax.tools.DiagnosticCollector
import javax.tools.JavaFileObject
import javax.tools.ToolProvider
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import kotlin.system.exitProcess

private const val ANDROID = "http://schemas.android.com/apk/res/android"
private const val TOOLS = "http://schemas.android.com/tools"
private const val MIN_SDK = 24
private const val FORMAT = "4"

class Failure(message: String) : Exception(message)

/** O que se quer: APK de testes, o mesmo com pontos de paragem, APK de publicação, pacote para a Play Store ou correr os testes unitários. */
enum class Mode { TESTAR, DEPURAR, PUBLICAR, AAB, TESTES, CONSOLA }

/** Uso: projeto pacote-de-ferramentas pasta-de-trabalho saída modo [classe#teste, ou a marca do que está instalado] [variante] [pasta com o que juntar ao APK]. Termina com 4 se faltar memória. */
fun main(args: Array<String>) {
    val code = try {
        Build(File(args[0]).canonicalFile, File(args[1]).canonicalFile, File(args[2]), File(args[3]), Mode.valueOf((args.getOrNull(4) ?: "testar").uppercase()), args.getOrNull(5) ?: "", args.getOrNull(6) ?: "", args.getOrNull(7)?.let { File(it) }).run(); 0
    } catch (e: Failure) {
        println(e.message); 1
    } catch (e: OutOfMemoryError) {
        println("* What went wrong:\nMemória insuficiente para compilar. Fecha outras aplicações e tenta de novo."); 4
    } catch (e: Throwable) {
        println("* What went wrong:\n$e"); e.printStackTrace(System.out); 1
    }
    System.out.flush()
    exitProcess(code)
}

internal fun wrong(m: String): Nothing = throw Failure("* What went wrong:\n$m")

/** Os valores da variante que se compila, com o que se assume quando o build.gradle.kts não os diz. */
class Config(text: String, val variant: Variant) {
    val namespace = variant.namespace ?: wrong("Falta 'namespace' em app/build.gradle.kts")
    val applicationId = variant.applicationId ?: namespace
    val minSdk = variant.minSdk ?: MIN_SDK
    val targetSdk = variant.targetSdk ?: 35
    val versionCode = variant.versionCode
    val versionName = variant.versionName
    val compilerArgs = args(text)
    val placeholders = variant.placeholders
    /** O R8 só corre se o projeto o pedir, como no Gradle. */
    val minify = variant.minify
    val rules = variant.rules

    companion object {
        fun args(t: String) = Regex("\"(-(?:opt-in|X)[^\"]+)\"").findAll(Gradle.clean(t)).map { it.groupValues[1] }.toList()
    }
}

class Build(private val project: File, private val kit: File, private val work: File, private val out: File, private val mode: Mode = Mode.TESTAR, private val only: String = "", wanted: String = "",
    /** Ficheiros que outro projeto teria de uma tarefa do Gradle, já com o caminho que têm no APK. Os do projeto valem mais. */
    private val more: File? = null) {
    private val release = mode == Mode.PUBLICAR || mode == Mode.AAB
    /** As bibliotecas do projeto vêm antes de quem as usa; a app é a última. São compiladas em conjunto. */
    private val modules = try { Module.all(project) } catch (e: IllegalArgumentException) { wrong(if (Gradle.file(File(project, "app")) == null) "Só são suportados projetos com app/build.gradle.kts" else e.message!!) }
    private val variant = Variants.of(modules.last().gradle).let { Variants.pick(it, wanted, release) }
    /** Em cada biblioteca do projeto, a variante que corresponde à da app. */
    private val variants = modules.map { m -> if (m === modules.last()) variant else Variants.matching(Variants.of(m.gradle), variant) }
    private val mains = modules.map { File(it.dir, "src/main") }
    private val main = mains.last()
    /** As pastas próprias da variante em cada módulo, da que vale menos para a que vale mais. */
    private val overlays = modules.mapIndexed { i, m -> variants[i].sets.drop(1).map { File(m.dir, "src/$it") }.filter { it.isDirectory } }
    /** Tudo o que entra: cada `src/main` e, a seguir, o que a variante lhe junta. */
    private val roots = modules.indices.flatMap { listOf(mains[it]) + overlays[it] }
    private val androidJar = File(kit, "android.jar")
    private val libs = File(kit, "libs").listFiles()!!.filter { it.extension == "jar" }.sortedBy { it.name }
    private val localJars = modules.flatMap { m -> File(m.dir, "libs").listFiles()?.filter { it.extension == "jar" } ?: emptyList() }
    private val extra = if (Libraries.needed(project, kit)) { if (!Libraries.ready(project, kit)) wrong("Faltam bibliotecas que o projeto pede. Liga a Internet e compila de novo."); Libraries.read(project) } else emptyList()
    private val added = extra.filter { it.role == Libraries.LIB }
    private val addedJars = added.flatMap { it.jars }.filter { hasClasses(it) }
    private val processors = extra.filter { it.role == Libraries.KSP }.flatMap { it.jars }
    private val ksp = File(work, "ksp")
    private val engine = File(work, "motor")

    private fun hasClasses(f: File) = ZipFile(f).use { z -> z.entries().asSequence().any { it.name.endsWith(".class") } }

    private val stamps = File(work, "estado.txt")
    private val done = HashMap<String, String>().apply { if (stamps.exists()) stamps.readLines().forEach { l -> put(l.substringBefore('='), l.substringAfter('=')) } }

    /** O que a tarefa em curso tem a dizer do que fez, como quantos ficheiros compilou. */
    private var note = ""

    /** Corre uma tarefa só se as entradas mudaram desde a última compilação com sucesso. */
    private fun task(name: String, key: String, output: File, run: () -> Unit) {
        if (done[name] == key && output.exists()) { println("@= $name"); System.out.flush(); return }
        println("@@ $name"); System.out.flush()
        done.remove(name); save()
        val start = System.nanoTime(); note = ""
        run()
        val s = (System.nanoTime() - start) / 1_000_000_000
        // para se ver onde vai o tempo; o que é instantâneo não interessa
        if (s > 0 || note.isNotEmpty()) { println("  ${listOf("$s s", note).filter { it.isNotEmpty() }.joinToString(", ")}"); System.out.flush() }
        done[name] = key; save()
    }
    private fun save() = stamps.writeText(done.entries.joinToString("\n") { it.key + "=" + it.value })

    /** Resumo do conteúdo dos ficheiros. Os grandes, como vídeos em assets, contam pelo tamanho e data. */
    private fun hash(vararg parts: Any?): String {
        val d = java.security.MessageDigest.getInstance("SHA-256")
        fun add(x: Any?) { when (x) {
            is File -> x.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach { f -> d.update(f.path.toByteArray()); if (f.length() > 2_000_000) d.update("${f.length()} ${f.lastModified()}".toByteArray()) else d.update(f.readBytes()) }
            is Collection<*> -> x.forEach { add(it) }
            else -> d.update((x.toString() + "\u0000").toByteArray())
        } }
        parts.forEach { add(it) }
        return d.digest().joinToString("") { "%02x".format(it) }
    }
    private fun rel(s: String) = s.replace("file://" + project.path + "/", "").replace(project.path + "/", "")

    /**
     * Um programa sem Android: só Kotlin e Java. Em vez de um APK, [out] fica com os argumentos para o `java @ficheiro`.
     * [only] é a classe com o `main`; vazio usa a do Gradle.
     */
    private fun console() {
        val gradle = modules.last().gradle
        if (mode != Mode.CONSOLA) wrong("Este projeto é um programa de consola: corre no terminal e não dá um APK")
        // são as do android.jar, as mesmas que o editor conhece; o que é só do Android não existe ao correr
        files("kt", sources).plus(files("java", sources)).forEach { f -> f.readLines().forEachIndexed { i, l -> if (Regex("^\\s*import\\s+(android|androidx|dalvik)\\.").containsMatchIn(l)) throw Failure("${rel(f.path)}:${i + 1}: error: Um programa de consola não pode usar classes do Android") } }
        val own = libs.filter { Console.allows(it.name, gradle) } + addedJars + localJars
        val classes = File(work, "consola")
        val key = hash(FORMAT, kit.path, modules.map { it.gradle }, sources, own.map { it.path }, localJars, File(javaClass.protectionDomain.codeSource.location.toURI()).let { "${it.length()}" })
        task("compilarKotlin", key, classes) { done.remove("compilarJava"); classes.deleteRecursively(); classes.mkdirs(); compile(Config.args(gradle), sources, classes, listOf(androidJar) + own, extra.filter { it.role == Libraries.PLUGIN }.flatMap { it.jars }) }
        task("compilarJava", key, classes) { javac(files("java", sources), classes, listOf(classes, androidJar) + own) }
        val main = only.ifEmpty { Console.configured(gradle) ?: "" }
        if (main.isEmpty() || !File(classes, main.replace('.', '/') + ".class").isFile) wrong("Não encontrei fun main()" + if (main.isEmpty()) "" else " em $main. Confirma mainClass em app/build.gradle.kts")
        val resources = roots.asReversed().map { File(it, "resources") }.filter { it.isDirectory }
        fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        out.absoluteFile.parentFile.mkdirs()
        // sem um terminal a sério, o Java escrevia "?" no lugar dos acentos
        out.writeText(listOf("-Dfile.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8", "-Dsun.stderr.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-cp", quote((listOf(classes) + resources + own).joinToString(File.pathSeparator) { it.path }), main).joinToString("\n") + "\n")
    }

    fun run() {
        work.mkdirs()
        if (Console.isConsole(modules.last().gradle)) return console()
        if (mode == Mode.CONSOLA) wrong("Este projeto é uma app Android, não um programa de consola")
        val cfg = Config(modules.last().gradle, variant)
        if (release && variant.debuggable) wrong("A variante ${variant.name} é de testes: para publicar, escolhe uma que não seja depurável")
        if (!release && !variant.debuggable && mode != Mode.TESTES) wrong("A variante ${variant.name} é de publicação: não aceita registos nem pontos de paragem")
        val min = maxOf(cfg.minSdk, MIN_SDK)
        val base = File(work, "base.apk"); val gen = File(work, "gen"); val classes = File(work, "classes"); val dex = File(work, "dex"); val raw = File(work, "raw.apk")
        val version = hash(FORMAT, mode == Mode.AAB, release, variant.name, kit.path, modules.map { it.gradle }, extra.map { it.at }, File(javaClass.protectionDomain.codeSource.location.toURI()).let { "${it.length()}" })
        val k1 = hash(version, roots.flatMap { listOf(File(it, "AndroidManifest.xml"), File(it, "res"), File(it, "assets")) })
        task("recursos", k1, base) { gen.deleteRecursively(); gen.mkdirs(); resources(cfg, min, base, gen); buildConfig(cfg, gen); if (!release) { val d = File(gen, "pt/forja/registo").apply { mkdirs() }; File(d, "Registo.java").writeText(Registo.SOURCE); File(d, "Depurador.java").writeText(Registo.DEBUG) } }
        val k2 = hash(version, sources, gen, localJars)
        if (processors.isNotEmpty()) task("ksp", k2, ksp) { ksp.deleteRecursively(); Ksp(project, kit, ksp, sources + gen, compilePath, processors, extra.filter { it.role == Libraries.KSP_TOOL }.flatMap { it.jars }, kspOptions()).run { rel(it) } }
        else ksp.deleteRecursively()
        // só do compilador de Kotlin: a pasta das classes junta-lhes as de Java e muda algumas
        val own = File(work, "classes-kotlin")
        task("compilarKotlin", k2, own) { done.remove("compilarJava"); incremental(cfg, hash(version, localJars), sources + listOf(File(ksp, "kotlin"), File(ksp, "java")).filter { it.isDirectory } + gen, own) }
        task("compilarJava", k2, classes) { join(own, classes); generated(version, gen).copyRecursively(classes, true); javac(files("java", sources + File(ksp, "java")), classes, listOf(classes) + compilePath); File(ksp, "classes").takeIf { it.isDirectory }?.copyRecursively(classes, true); Hilt.link(classes) }
        if (mode == Mode.TESTES) { tests(cfg, classes); return }
        // o motor da própria Forja: o que mudou em `core` e `builder` chega também à análise e ao compilador dela
        val ke = more?.takeIf { EngineBuild.isForja(project) }?.let { m -> hash(version, listOf("core", "builder").map { File(project, "$it/src/main") }, File(m, "assets/motor")) }
        if (ke != null) task("motor", ke, engine) {
            val r = EngineBuild(project, kit, work, File(more, "assets/motor"), addedJars + localJars).run(File(engine, "assets/motor"), hash(version, localJars))
            val log = rel(r.log)
            if (!r.ok) throw Failure(log)
            print(log); note = r.note
        }
        val native = roots.map { File(it, "jniLibs") }
        val optimize = release && cfg.minify
        if (optimize) task("otimizar", hash(k2, min, cfg.rules.map { File(modules.last().dir, it) }), dex) { dex.deleteRecursively(); dex.mkdirs(); optimize(cfg, classes, dex, min) }
        else {
            if (addedJars.isNotEmpty()) task("bibliotecas", hash(version, min, addedJars.map { it.path }), addedJars.map { ready(it, min) }.let { l -> l.firstOrNull { !it.exists() } ?: l.last() }) { addedJars.forEach { library(it, min) } }
            task("dex", k2 + min + if (mode == Mode.DEPURAR) "d" else "", dex) {
                dex.deleteRecursively(); dex.mkdirs()
                val from = if (mode != Mode.DEPURAR) classes else File(work, "classes-depurar").also { to -> Instrument(sourceLines(), compilePath).use { it.all(classes, to) } }
                dex(from, dex, min, File(work, if (mode == Mode.DEPURAR) "dex-partes-depurar" else "dex-partes"), version)
            }
        }
        val all = dexes(dex).toMutableList()
        // o DEX da aplicação fica primeiro; o das bibliotecas já vem preparado
        if (!optimize) { addedJars.forEach { all += dexes(ready(it, min)) }; all += dexes(File(kit, "dex")) }
        if (!release) {
            // tudo o que entra no APK menos o código do projeto: se for igual ao que está instalado, basta enviar o código
            val rest = hash(k1, min, native, addedJars.map { it.path }, localJars, more, ke)
            println("@K $rest"); System.out.flush()
            if (only == rest) return
        }
        val k3 = hash(k1, k2, min, mode == Mode.DEPURAR, optimize, native, more, ke, File(modules.last().dir, "debug.keystore"))
        if (mode == Mode.AAB) { task("empacotar", k3, out) { Bundle(out).use { b -> content(base, all) { n, d, _ -> b.put(n, d) } } }; return }
        task("empacotar", k3, out) { pack(base, all, raw) }
        task("assinar", k3, out) { if (!raw.exists()) pack(base, all, raw); sign(raw, min) }
    }
    /** `com/exemplo/Main.kt` e o número de linhas. Conta o pacote declarado, que em Kotlin pode não ser o da pasta. */
    private fun sourceLines() = (files("kt", sources) + files("java", sources)).associate { f -> val t = f.readText(); (Regex("(?m)^\\s*package\\s+([\\w.]+)").find(t)?.groupValues?.get(1)?.replace('.', '/')?.plus("/") ?: "") + f.name to t.count { it == '\n' } + 1 }
    private fun dexes(d: File) = d.listFiles().orEmpty().filter { it.extension == "dex" }.sortedBy { it.name.filter(Char::isDigit).toIntOrNull() ?: 1 }
    /** Opções do `ksp { arg("nome", "valor") }`. */
    private fun kspOptions() = modules.flatMap { m -> Regex("\\barg\\s*\\(\\s*\"([^\"]+)\"\\s*,\\s*\"([^\"]*)\"").findAll(Gradle.clean(m.gradle)).map { it.groupValues[1] to it.groupValues[2] } }.toMap()

    // ---- recursos ----

    private fun aapt(vararg a: String) {
        val p = ProcessBuilder(listOf(File(kit, "bin/aapt2").path) + a).redirectErrorStream(true).start()
        val o = p.inputStream.bufferedReader().readText()
        if (p.waitFor() != 0) {
            val l = o.lines().filter { it.isNotBlank() }.joinToString("\n") { rel(it).removePrefix("error: ") }
            throw Failure(if (Regex("\\.xml:\\d+").containsMatchIn(l)) l else "* What went wrong:\n$l")
        }
    }

    private fun resources(cfg: Config, min: Int, apk: File, gen: File) {
        val manifest = File(work, "AndroidManifest.xml")
        manifest(cfg, manifest)
        val a = ArrayList(listOf(
            "link", "-o", apk.path, "-I", androidJar.path, "--manifest", manifest.path, "--java", gen.path, "--auto-add-overlay", "--non-final-ids", "--no-version-vectors",
            "--custom-package", cfg.namespace, "--rename-manifest-package", cfg.applicationId, "--extra-packages", (listOf(File(kit, "packages.txt").readText().trim()) + added.mapNotNull { it.dir }.mapNotNull { packageOf(File(it, "AndroidManifest.xml")) } + modules.dropLast(1).mapNotNull { it.namespace }).distinct().joinToString(":"),
            "--min-sdk-version", "$min", "--target-sdk-version", "${cfg.targetSdk}", "--version-code", "${cfg.versionCode}", "--version-name", cfg.versionName
        ))
        if (!release) a += "--debug-mode"
        if (mode == Mode.AAB) a += "--proto-format"
        if (release) a += listOf("--proguard", File(work, "recursos.pro").path)
        File(kit, "res").listFiles()!!.sortedBy { it.name }.forEach { a += listOf("-R", it.path) }
        // dos ficheiros de assets com o mesmo nome fica o primeiro: a variante, a app e só depois as bibliotecas
        roots.asReversed().map { File(it, "assets") }.filter { it.isDirectory }.forEach { a += listOf("-A", it.path) }
        added.mapNotNull { it.dir }.forEach { d ->
            val res = File(d, "res"); val z = File(d, "res.zip")
            if (res.walkTopDown().any { it.isFile }) { if (!z.exists()) { aapt("compile", "--dir", res.path, "-o", z.path + ".novo"); File(z.path + ".novo").renameTo(z) }; a += listOf("-R", z.path) }
            File(d, "assets").takeIf { it.isDirectory }?.let { a += listOf("-A", it.path) }
        }
        // nos recursos é ao contrário: o último substitui os anteriores
        roots.forEachIndexed { i, m ->
            val res = File(m, "res")
            if (res.walkTopDown().any { it.isFile }) {
                val z = File(work, if (m == main) "res.zip" else "res-$i.zip")
                aapt("compile", "--dir", res.path, "-o", z.path)
                a += listOf("-R", z.path)
            }
        }
        aapt(*a.toTypedArray())
    }

    private fun packageOf(f: File) = f.takeIf { it.isFile }?.let { Regex("<manifest[^>]*?\\spackage\\s*=\\s*\"([^\"]+)\"").find(it.readText())?.groupValues?.get(1) }

    /** A classe BuildConfig de cada módulo que a liga. */
    private fun buildConfig(cfg: Config, gen: File) = modules.forEachIndexed { i, m ->
        val t = Gradle.clean(m.gradle)
        if (!Regex("buildConfig\\s*=?\\s*true").containsMatchIn(t)) return@forEachIndexed
        val ns = m.namespace ?: return@forEachIndexed
        File(gen, ns.replace('.', '/') + "/BuildConfig.java").apply { parentFile.mkdirs() }.writeText("package $ns;\n\npublic final class BuildConfig {\n" +
            "  public static final boolean DEBUG = ${!release};\n  public static final String APPLICATION_ID = \"${cfg.applicationId}\";\n  public static final String BUILD_TYPE = \"${variants[i].type}\";\n  public static final int VERSION_CODE = ${cfg.versionCode};\n  public static final String VERSION_NAME = \"${cfg.versionName}\";\n" +
            variants[i].fields.joinToString("") { (a, b, c) -> "  public static final $a $b = $c;\n" } + "}\n")
    }

    private fun parse(s: String): Document = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }.newDocumentBuilder().parse(s.byteInputStream())

    private fun children(e: Element) = (0 until e.childNodes.length).map { e.childNodes.item(it) }.filterIsInstance<Element>()

    /** O manifesto de uma variante vale mais do que o de `main`: muda os atributos que repete e junta o resto. */
    private fun overlay(from: Element, into: Element, pkg: String) {
        fun key(e: Element) = e.tagName + e.getAttributeNS(ANDROID, "name").let { if (it.startsWith(".")) pkg + it else it }
        (0 until from.attributes.length).map { from.attributes.item(it) }.filter { it.namespaceURI == ANDROID || it.namespaceURI == TOOLS }.forEach { into.setAttributeNS(it.namespaceURI, it.nodeName, it.nodeValue) }
        for (c in children(from)) {
            // cada filtro é independente dos outros: juntar dois mudava o que aceitam
            val h = if (c.tagName == "intent-filter" || c.tagName == "queries") null else children(into).firstOrNull { key(it) == key(c) }
            if (h == null) into.appendChild(into.ownerDocument.importNode(c, true)) else overlay(c, h, pkg)
        }
    }

    /** Junta ao manifesto da aplicação o que as bibliotecas precisam, como os inicializadores do AndroidX. */
    private fun manifest(cfg: Config, to: File) {
        fun vars(s: String) = cfg.placeholders.entries.fold(s.replace("\${applicationId}", cfg.applicationId)) { t, (k, v) -> t.replace("\${$k}", v) }
        val f = File(main, "AndroidManifest.xml").takeIf { it.exists() } ?: wrong("Falta app/src/main/AndroidManifest.xml")
        val doc = try { parse(vars(f.readText())) } catch (e: org.xml.sax.SAXParseException) { throw Failure("app/src/main/AndroidManifest.xml:${e.lineNumber}: error: ${e.message}") }
        val root = doc.documentElement
        root.setAttribute("package", cfg.namespace)
        overlays.last().map { File(it, "AndroidManifest.xml") }.filter { it.isFile }.forEach { o ->
            val at = o.relativeTo(project).invariantSeparatorsPath
            overlay(try { parse(vars(o.readText())).documentElement } catch (e: org.xml.sax.SAXParseException) { throw Failure("$at:${e.lineNumber}: error: ${e.message}") }, root, cfg.namespace)
        }
        // só nas compilações da Forja: envia os registos desta app para o IDE
        if (!release) root.appendChild(doc.createElement("queries").apply { appendChild(doc.createElement("package").apply { setAttributeNS(ANDROID, "android:name", "pt.forja.ide") }) })
        val app = children(root).firstOrNull { it.tagName == "application" } ?: wrong("Falta <application> no manifesto")
        if (!release) app.appendChild(doc.createElement("provider").apply {
            setAttributeNS(ANDROID, "android:name", "pt.forja.registo.Registo"); setAttributeNS(ANDROID, "android:authorities", cfg.applicationId + ".forja-registo"); setAttributeNS(ANDROID, "android:exported", "false"); setAttributeNS(ANDROID, "android:initOrder", "1000")
        })
        fun key(e: Element) = e.tagName + e.getAttributeNS(ANDROID, "name")
        fun merge(from: Element, into: Element) {
            val have = children(into).associateBy { key(it) }
            for (c in children(from)) {
                if (c.tagName == "application" || c.tagName == "uses-sdk") continue
                val h = have[key(c)]
                if (h == null || c.tagName == "queries") into.appendChild(doc.importNode(c, true)) else merge(c, h)
            }
        }
        /** Junta o manifesto de uma biblioteca ou de um módulo. O que a app já declara fica como está. */
        fun join(extra: Element, pkg: String?) {
            // os nomes começados por ponto são relativos ao pacote de quem os escreveu
            if (pkg != null) { val l = extra.getElementsByTagName("*"); for (i in 0 until l.length) (l.item(i) as Element).let { e -> for (n in listOf("name", "targetActivity")) e.getAttributeNS(ANDROID, n).takeIf { it.startsWith(".") }?.let { e.setAttributeNS(ANDROID, "android:$n", pkg + it) } } }
            merge(extra, root)
            children(extra).firstOrNull { it.tagName == "application" }?.let { x ->
                merge(x, app)
                x.getAttributeNS(ANDROID, "appComponentFactory").takeIf { it.isNotEmpty() && !app.hasAttributeNS(ANDROID, "appComponentFactory") }?.let { app.setAttributeNS(ANDROID, "android:appComponentFactory", it) }
            }
        }
        modules.dropLast(1).forEachIndexed { i, m -> File(mains[i], "AndroidManifest.xml").takeIf { it.isFile }?.let { join(parse(vars(it.readText())).documentElement, m.namespace) } }
        join(parse(vars(File(kit, "manifest.xml").readText())).documentElement, null)
        added.mapNotNull { it.dir }.forEach { d -> File(d, "AndroidManifest.xml").takeIf { it.isFile }?.let { f -> join(parse(vars(f.readText()).trim()).documentElement, packageOf(f)) } }
        // instruções para o Gradle: o aapt2 não as conhece
        fun strip(e: Element) { (0 until e.attributes.length).map { e.attributes.item(it) }.filter { it.namespaceURI == TOOLS }.forEach { e.removeAttributeNode(it as org.w3c.dom.Attr) }; children(e).forEach { c -> if (c.getAttributeNS(TOOLS, "node") == "remove") e.removeChild(c) else strip(c) } }
        strip(root)
        to.outputStream().use { TransformerFactory.newInstance().newTransformer().transform(DOMSource(doc), StreamResult(it)) }
    }

    // ---- código ----

    private val sources get() = roots.flatMap { listOf(File(it, "java"), File(it, "kotlin")) }.filter { it.isDirectory }
    private val compilePath get() = listOf(androidJar) + libs + addedJars + localJars
    private fun files(ext: String, dirs: List<File>) = dirs.flatMap { d -> d.walkTopDown().filter { it.isFile && it.extension == ext } }

    /** Com [friends], o código vê também o que é `internal` nessas classes: é o caso dos testes. */
    private fun kotlin(cfg: Config, from: List<File>, classes: File, more: List<File>, friends: File? = null) {
        if (files("kt", from).isEmpty()) return
        compile(listOfNotNull(friends?.let { "-Xfriend-paths=" + it.path }) + cfg.compilerArgs, from, classes, compilePath + more, plugins)
    }
    private val plugins get() = listOf(File(kit, "tools/compose-plugin.jar")) + extra.filter { it.role == Libraries.PLUGIN }.flatMap { it.jars }

    /** O código da app: só o que mudou desde a última vez e o que depende disso. Ver [Incremental]. */
    private fun incremental(cfg: Config, key: String, from: List<File>, classes: File) {
        val all = files("kt", from)
        if (all.isEmpty()) { classes.deleteRecursively(); classes.mkdirs(); return }
        val r = Incremental(File(work, "incremental"), classes, key).compile(options(cfg.compilerArgs, compilePath, plugins), all, files("java", from))
        val log = rel(r.log)
        if (!r.ok) throw Failure(log)
        print(log)
        note = if (r.count == null) "${all.size} ficheiros" else "${r.count} de ${all.size} ficheiros"
    }

    /** Põe em [to] o mesmo que está em [from], sem voltar a copiar o que já lá está igual. */
    private fun join(from: File, to: File) {
        to.mkdirs()
        to.walkBottomUp().filter { it.isFile && !File(from, it.relativeTo(to).path).isFile }.forEach { it.delete() }
        from.walkTopDown().filter { it.isFile }.forEach { f ->
            val t = File(to, f.relativeTo(from).path)
            if (t.length() != f.length() || t.lastModified() != f.lastModified()) { t.parentFile.mkdirs(); f.copyTo(t, true); t.setLastModified(f.lastModified()) }
        }
    }

    /** As classes `R` e as outras que a Forja escreve. São muitas e não dependem do código do projeto. */
    private fun generated(version: String, gen: File): File {
        val to = File(work, "classes-geradas"); val key = hash(version, gen)
        if (done["geradas"] != key || !to.isDirectory) { done.remove("geradas"); save(); to.deleteRecursively(); to.mkdirs(); javac(files("java", listOf(gen)), to, listOf(to) + compilePath); done["geradas"] = key }
        return to
    }

    private fun options(args: List<String>, cp: List<File>, plugins: List<File>) = listOf("-cp", cp.joinToString(File.pathSeparator) { it.path }, "-no-jdk", "-no-stdlib", "-no-reflect", "-jvm-target", "17", "-module-name", "app_debug") +
        (if (plugins.isEmpty()) emptyList() else listOf("-Xplugin=" + plugins.joinToString(",") { it.path })) + args
    private fun compile(args: List<String>, from: List<File>, classes: File, cp: List<File>, plugins: List<File>) {
        if (files("kt", from).isEmpty()) return
        val a = listOf("-d", classes.path) + options(args, cp, plugins) + from.map { it.path }
        val o = ByteArrayOutputStream()
        val code = PrintStream(o, true, "UTF-8").use { K2JVMCompiler().exec(it, MessageRenderer.GRADLE_STYLE, *a.toTypedArray()) }
        val log = rel(o.toString("UTF-8"))
        if (code != ExitCode.OK) throw Failure(log) else print(log)
    }

    private fun javac(src: List<File>, to: File, cp: List<File>) {
        val jc = ToolProvider.getSystemJavaCompiler() ?: wrong("Falta o compilador de Java no pacote de ferramentas")
        val d = DiagnosticCollector<JavaFileObject>()
        jc.getStandardFileManager(d, null, Charsets.UTF_8).use { fm ->
            val ok = src.isEmpty() || jc.getTask(null, fm, d, listOf("-d", to.path, "-classpath", cp.joinToString(File.pathSeparator) { it.path }, "-source", "17", "-target", "17", "-nowarn", "-proc:none", "-g"), null, fm.getJavaFileObjectsFromFiles(src)).call()
            if (!ok) throw Failure(d.diagnostics.filter { it.kind == Diagnostic.Kind.ERROR }.joinToString("\n") { "${rel(it.source?.toUri()?.path ?: "")}:${it.lineNumber}: error: ${it.getMessage(null).replace('\n', ' ')}" })
        }
    }

    /**
     * As classes são repartidas por grupos, e só se convertem os grupos onde alguma mudou. Uma classe e as que estão
     * dentro dela ficam sempre juntas, porque o D8 precisa de as ver ao mesmo tempo. Cada grupo dá o seu DEX no APK.
     */
    private fun dex(classes: File, to: File, min: Int, parts: File, version: String) {
        val all = files("class", listOf(classes)).sortedBy { it.path }
        // num projeto pequeno não compensa: abrir as bibliotecas demora mais do que converter tudo
        var n = 1; while (n < 16 && all.size > n * 150) n *= 2
        val groups = all.groupBy { Math.floorMod(it.relativeTo(classes).invariantSeparatorsPath.removeSuffix(".class").substringBefore('$').hashCode(), n) }.toSortedMap().map { (i, l) -> "$n-$i" to l } +
            (if (localJars.isEmpty()) emptyList() else listOf("jars" to localJars))
        parts.listFiles().orEmpty().filter { d -> groups.none { it.first == d.name } }.forEach { it.deleteRecursively() }
        var made = 0; var k = 0
        for ((name, l) in groups) {
            val d = File(parts, name); val mark = File(d, "chave"); val key = hash(version, min, l)
            if (mark.takeIf { it.isFile }?.readText() != key) {
                d.deleteRecursively(); d.mkdirs(); made++
                D8.run(
                    D8Command.builder().addProgramFiles(l.map { it.toPath() })
                        .addLibraryFiles(androidJar.toPath()).addClasspathFiles((libs + addedJars + if (name == "jars") emptyList() else localJars + classes).map { it.toPath() })
                        .setMinApiLevel(min).setMode(if (release) CompilationMode.RELEASE else CompilationMode.DEBUG).setOutput(d.toPath(), OutputMode.DexIndexed).build()
                )
                mark.writeText(key)
            }
            dexes(d).forEach { f -> k++; f.copyTo(File(to, if (k == 1) "classes.dex" else "classes$k.dex")) }
        }
        note = "$made de ${groups.size} grupos"
    }

    /** O DEX de uma biblioteca fica ao lado dela: serve para todos os projetos. */
    private fun ready(jar: File, min: Int) = File(jar.path + ".dex$min")
    private fun library(jar: File, min: Int) {
        val to = ready(jar, min); if (to.isDirectory) return
        println("A preparar ${jar.parentFile.let { if (it.name.endsWith("-aar")) it.name.removeSuffix("-aar") else jar.nameWithoutExtension }}"); System.out.flush()
        val tmp = File(to.path + ".novo").apply { deleteRecursively(); mkdirs() }
        D8.run(D8Command.builder().addProgramFiles(jar.toPath()).addLibraryFiles(androidJar.toPath()).addClasspathFiles((libs + addedJars - jar).map { it.toPath() }).setMinApiLevel(min).setMode(CompilationMode.RELEASE).setOutput(tmp.toPath(), OutputMode.DexIndexed).build())
        if (!tmp.renameTo(to) && !to.isDirectory) wrong("Não foi possível guardar o DEX de ${jar.name}")
    }

    /** O R8 tira o que não se usa da app e das bibliotecas e encurta os nomes. */
    private fun optimize(cfg: Config, classes: File, to: File, min: Int) {
        val app = modules.last().dir
        val rules = ArrayList(cfg.rules.map { File(app, it) } + File(work, "recursos.pro") + added.mapNotNull { it.dir }.map { File(it, "proguard.txt") }).filter { it.isFile }
        val own = File(work, "forja.pro")
        // os serviços são procurados pelo nome escrito em META-INF/services
        val services = (listOf(File(kit, "resources.zip")) + addedJars + localJars).flatMap { z -> ZipFile(z).use { f -> f.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("META-INF/services/") }.flatMap { e -> f.getInputStream(e).bufferedReader().readLines().map { it.substringBefore('#').trim() } + e.name.substringAfterLast('/') }.toList() } }.filter { Regex("[\\w.$]+").matches(it) }.distinct()
        own.writeText(RULES + services.joinToString("") { "-keep class $it { <init>(); }\n" })
        R8.run(
            R8Command.builder().addProgramFiles(files("class", listOf(classes)).map { it.toPath() } + (localJars + addedJars + libs).map { it.toPath() }).addLibraryFiles(androidJar.toPath())
                .addProguardConfigurationFiles((rules + own).map { it.toPath() }).setProguardMapOutputPath(File(out.absoluteFile.parentFile.apply { mkdirs() }, "mapping.txt").toPath())
                .setMinApiLevel(min).setMode(CompilationMode.RELEASE).setOutput(to.toPath(), OutputMode.DexIndexed).build()
        )
    }

    // ---- testes unitários ----

    private fun tests(cfg: Config, classes: File) {
        val dirs = modules.flatMap { listOf(File(it.dir, "src/test/java"), File(it.dir, "src/test/kotlin")) }.filter { it.isDirectory }
        if (files("kt", dirs).isEmpty() && files("java", dirs).isEmpty()) wrong("Não há testes em app/src/test. Cria um com o + dessa pasta.")
        val jars = extra.filter { it.role == Libraries.TEST }.flatMap { it.jars }.filter { hasClasses(it) }
        if (jars.none { j -> ZipFile(j).use { it.getEntry("org/junit/runner/JUnitCore.class") != null } }) wrong("Falta o JUnit 4. Junta-o em Ferramentas, Bibliotecas, ou com testImplementation(\"junit:junit:4.13.2\").")
        val to = File(work, "classes-testes").apply { deleteRecursively(); mkdirs() }
        task("compilarTestes", "sempre" + System.nanoTime(), to) {
            kotlin(cfg, dirs, to, jars + classes, classes)
            val src = files("java", dirs)
            if (src.isNotEmpty()) javac(src, to, listOf(to, classes) + compilePath + jars)
        }
        println("@@ correrTestes"); System.out.flush()
        val resources = modules.map { File(it.dir, "src/test/resources") }.filter { it.isDirectory }
        if (!Tests(listOf(to, classes) + resources + addedJars + localJars + jars + libs + androidJar, to, only).run()) throw Failure("Há testes que falharam")
        out.absoluteFile.parentFile.mkdirs(); out.writeText("")
    }

    // ---- empacotamento ----

    /** Percorre tudo o que entra na app: nome, conteúdo e se deve ficar sem compressão. */
    private fun content(base: File, dex: List<File>, put: (String, ByteArray, Boolean) -> Unit) {
        fun zip(f: File, skip: (String) -> Boolean) = ZipFile(f).use { s ->
            s.entries().asSequence().filter { !it.isDirectory && !skip(it.name) }.forEach { e -> put(e.name, s.getInputStream(e).use { it.readBytes() }, e.method == ZipEntry.STORED) }
        }
        zip(base) { false }
        dex.forEachIndexed { i, f -> put(if (i == 0) "classes.dex" else "classes${i + 1}.dex", f.readBytes(), false) }
        // um serviço pode estar registado em várias bibliotecas: juntam-se as linhas
        val services = LinkedHashMap<String, StringBuilder>()
        val jars = localJars + added.flatMap { it.jars }
        fun java(f: File) = ZipFile(f).use { z -> z.entries().asSequence().filter { !it.isDirectory && !it.name.endsWith(".class") }.forEach { e ->
            val n = e.name
            if (n.startsWith("META-INF/services/")) services.getOrPut(n) { StringBuilder() }.append(z.getInputStream(e).bufferedReader().readText().trimEnd()).append('\n')
            else if (!n.startsWith("META-INF/") && !n.endsWith(".pro") && !n.endsWith(".proto") && n != "module-info.class") put(n, z.getInputStream(e).use { it.readBytes() }, false)
        } }
        java(File(kit, "resources.zip")); jars.forEach { java(it) }
        File(ksp, "resources").takeIf { it.isDirectory }?.let { d -> d.walkTopDown().filter { it.isFile }.forEach { f -> val n = f.relativeTo(d).invariantSeparatorsPath; if (!n.startsWith("META-INF/")) put(n, f.readBytes(), false) } }
        roots.asReversed().map { File(it, "resources") }.filter { it.isDirectory }.forEach { d -> d.walkTopDown().filter { it.isFile }.forEach { f -> put(f.relativeTo(d).invariantSeparatorsPath, f.readBytes(), false) } }
        services.forEach { (n, t) -> put(n, t.lines().filter { it.isNotBlank() }.distinct().joinToString("\n").toByteArray(), false) }
        (roots.map { File(it, "jniLibs") }.asReversed() + added.mapNotNull { it.dir }.map { File(it, "jni") }).filter { it.isDirectory }.forEach { d -> d.walkTopDown().filter { it.extension == "so" }.forEach { put("lib/" + it.relativeTo(d).invariantSeparatorsPath, it.readBytes(), true) } }
        listOfNotNull(engine.takeIf { more != null && EngineBuild.isForja(project) }, more).forEach { d -> d.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach { put(it.relativeTo(d).invariantSeparatorsPath, it.readBytes(), it.extension == "so") } }
    }

    private fun pack(base: File, dex: List<File>, to: File) {
        val seen = HashSet<String>()
        ZipOutputStream(to.outputStream().buffered()).use { z ->
            z.setLevel(if (release) 9 else 1)
            content(base, dex) { n, b, stored ->
                if (!seen.add(n)) return@content
                val e = ZipEntry(n).apply { time = 315532800000L }
                if (stored) { e.method = ZipEntry.STORED; e.size = b.size.toLong(); e.compressedSize = e.size; e.crc = CRC32().apply { update(b) }.value }
                z.putNextEntry(e); z.write(b); z.closeEntry()
            }
        }
    }

    private fun sign(raw: File, min: Int) {
        val f = File(modules.last().dir, "debug.keystore").takeIf { it.exists() } ?: File(kit, "debug.keystore")
        val pw = "android".toCharArray()
        val ks = KeyStore.getInstance("PKCS12").apply { f.inputStream().use { load(it, pw) } }
        val alias = ks.aliases().nextElement()
        val cfg = ApkSigner.SignerConfig.Builder("debug", ks.getKey(alias, pw) as PrivateKey, listOf(ks.getCertificate(alias) as X509Certificate)).build()
        out.absoluteFile.parentFile.mkdirs(); out.delete()
        ApkSigner.Builder(listOf(cfg)).setInputApk(raw).setOutputApk(out).setMinSdkVersion(min).setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(true).build().sign()
        raw.delete()
    }
}
