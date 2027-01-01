package pt.forja.builder

import com.android.apksig.ApkSigner
import com.android.tools.r8.CompilationMode
import com.android.tools.r8.D8
import com.android.tools.r8.D8Command
import com.android.tools.r8.OutputMode
import org.jetbrains.kotlin.cli.common.ExitCode
import org.jetbrains.kotlin.cli.common.messages.MessageRenderer
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import org.w3c.dom.Document
import org.w3c.dom.Element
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
private const val MIN_SDK = 24

class Failure(message: String) : Exception(message)

/** Uso: projeto pacote-de-ferramentas pasta-de-trabalho apk-de-saída */
fun main(args: Array<String>) {
    val code = try {
        Build(File(args[0]).canonicalFile, File(args[1]).canonicalFile, File(args[2]), File(args[3])).run(); 0
    } catch (e: Failure) {
        println(e.message); 1
    } catch (e: OutOfMemoryError) {
        println("* What went wrong:\nMemória insuficiente para compilar. Fecha outras aplicações e tenta de novo."); 1
    } catch (e: Throwable) {
        println("* What went wrong:\n$e"); e.printStackTrace(System.out); 1
    }
    System.out.flush()
    exitProcess(code)
}

private fun wrong(m: String): Nothing = throw Failure("* What went wrong:\n$m")

/** Lê do build.gradle.kts só o que é preciso. Não executa o ficheiro. */
class Config(text: String, bundled: Set<String>) {
    private val t = text.lines().joinToString("\n") { it.replace(Regex("^\\s*//.*$"), "") }
    private fun str(n: String) = Regex("\\b$n\\s*=\\s*\"([^\"]+)\"").find(t)?.groupValues?.get(1)
    private fun int(n: String) = Regex("\\b$n\\s*=\\s*(\\d+)").find(t)?.groupValues?.get(1)?.toInt()
    val namespace = str("namespace") ?: wrong("Falta 'namespace' em app/build.gradle.kts")
    val applicationId = (str("applicationId") ?: namespace) + (str("applicationIdSuffix") ?: "")
    val minSdk = int("minSdk") ?: MIN_SDK
    val targetSdk = int("targetSdk") ?: 35
    val versionCode = int("versionCode") ?: 1
    val versionName = str("versionName") ?: "1.0"
    val compilerArgs = Regex("\"(-(?:opt-in|X)[^\"]+)\"").findAll(t).map { it.groupValues[1] }.toList()
    val missing = Regex("(?m)^\\s*(?:implementation|api|debugImplementation|ksp|kapt)\\s*\\(\\s*(?:platform\\s*\\(\\s*)?\"([^:\"]+:[^:\"]+)").findAll(t)
        .map { it.groupValues[1] }.filter { it !in bundled }.toList()
}

class Build(private val project: File, private val kit: File, private val work: File, private val out: File) {
    private val main = File(project, "app/src/main")
    private val androidJar = File(kit, "android.jar")
    private val libs = File(kit, "libs").listFiles()!!.filter { it.extension == "jar" }.sortedBy { it.name }
    private val localJars = File(project, "app/libs").listFiles()?.filter { it.extension == "jar" } ?: emptyList()

    private fun step(s: String) { println("@@ $s"); System.out.flush() }
    private fun rel(s: String) = s.replace("file://" + project.path + "/", "").replace(project.path + "/", "")

    fun run() {
        work.deleteRecursively(); work.mkdirs()
        val gradle = File(project, "app/build.gradle.kts").takeIf { it.exists() } ?: wrong("Só são suportados projetos com app/build.gradle.kts")
        val cfg = Config(gradle.readText(), File(kit, "coordinates.txt").readLines().toSet())
        if (cfg.missing.isNotEmpty()) wrong("Estas bibliotecas não vêm com a Forja e não podem ser usadas sem Internet:\n" + cfg.missing.joinToString("\n") { "  $it" } + "\nRemove-as de app/build.gradle.kts ou compila no GitHub.")
        val min = maxOf(cfg.minSdk, MIN_SDK)
        step("Recursos")
        val base = File(work, "base.apk"); val gen = File(work, "gen").apply { mkdirs() }
        resources(cfg, min, base, gen)
        val classes = File(work, "classes").apply { mkdirs() }
        step("Kotlin")
        kotlin(cfg, gen, classes)
        step("Java")
        java(gen, classes)
        step("DEX")
        val dex = File(work, "dex").apply { mkdirs() }
        dex(classes, dex, min)
        step("APK")
        val raw = File(work, "raw.apk")
        pack(base, dex, raw)
        step("Assinatura")
        sign(raw, min)
        step("Concluído")
    }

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
            "--custom-package", cfg.namespace, "--rename-manifest-package", cfg.applicationId, "--extra-packages", File(kit, "packages.txt").readText().trim(),
            "--min-sdk-version", "$min", "--target-sdk-version", "${cfg.targetSdk}", "--version-code", "${cfg.versionCode}", "--version-name", cfg.versionName, "--debug-mode"
        ))
        File(kit, "res").listFiles()!!.sortedBy { it.name }.forEach { a += listOf("-R", it.path) }
        val res = File(main, "res")
        if (res.walkTopDown().any { it.isFile }) {
            val z = File(work, "res.zip")
            aapt("compile", "--dir", res.path, "-o", z.path)
            a += listOf("-R", z.path)
        }
        File(main, "assets").takeIf { it.isDirectory }?.let { a += listOf("-A", it.path) }
        aapt(*a.toTypedArray())
    }

    private fun parse(s: String): Document = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }.newDocumentBuilder().parse(s.byteInputStream())

    private fun children(e: Element) = (0 until e.childNodes.length).map { e.childNodes.item(it) }.filterIsInstance<Element>()

    /** Junta ao manifesto da aplicação o que as bibliotecas precisam, como os inicializadores do AndroidX. */
    private fun manifest(cfg: Config, to: File) {
        fun vars(s: String) = s.replace("\${applicationId}", cfg.applicationId)
        val f = File(main, "AndroidManifest.xml").takeIf { it.exists() } ?: wrong("Falta app/src/main/AndroidManifest.xml")
        val doc = try { parse(vars(f.readText())) } catch (e: org.xml.sax.SAXParseException) { throw Failure("app/src/main/AndroidManifest.xml:${e.lineNumber}: error: ${e.message}") }
        val root = doc.documentElement
        root.setAttribute("package", cfg.namespace)
        val app = children(root).firstOrNull { it.tagName == "application" } ?: wrong("Falta <application> no manifesto")
        val extra = parse(vars(File(kit, "manifest.xml").readText())).documentElement
        fun key(e: Element) = e.tagName + e.getAttributeNS(ANDROID, "name")
        fun merge(from: Element, into: Element) {
            val have = children(into).associateBy { key(it) }
            for (c in children(from)) {
                if (c.tagName == "application") continue
                val h = have[key(c)]
                if (h == null || c.tagName == "queries") into.appendChild(doc.importNode(c, true)) else merge(c, h)
            }
        }
        merge(extra, root)
        children(extra).firstOrNull { it.tagName == "application" }?.let { x ->
            merge(x, app)
            x.getAttributeNS(ANDROID, "appComponentFactory").takeIf { it.isNotEmpty() && !app.hasAttributeNS(ANDROID, "appComponentFactory") }?.let { app.setAttributeNS(ANDROID, "android:appComponentFactory", it) }
        }
        to.outputStream().use { TransformerFactory.newInstance().newTransformer().transform(DOMSource(doc), StreamResult(it)) }
    }

    // ---- código ----

    private val sources get() = listOf(File(main, "java"), File(main, "kotlin")).filter { it.isDirectory }
    private fun files(ext: String, dirs: List<File>) = dirs.flatMap { d -> d.walkTopDown().filter { it.isFile && it.extension == ext } }

    private fun kotlin(cfg: Config, gen: File, classes: File) {
        if (files("kt", sources).isEmpty()) return
        val cp = (listOf(androidJar) + libs + localJars).joinToString(File.pathSeparator) { it.path }
        val a = listOf(
            "-d", classes.path, "-cp", cp, "-no-jdk", "-no-stdlib", "-no-reflect", "-jvm-target", "17", "-module-name", "app_debug",
            "-Xplugin=" + File(kit, "tools/compose-plugin.jar").path
        ) + cfg.compilerArgs + sources.map { it.path } + gen.path
        val o = ByteArrayOutputStream()
        val code = PrintStream(o, true, "UTF-8").use { K2JVMCompiler().exec(it, MessageRenderer.GRADLE_STYLE, *a.toTypedArray()) }
        val log = rel(o.toString("UTF-8"))
        if (code != ExitCode.OK) throw Failure(log) else print(log)
    }

    private fun java(gen: File, classes: File) {
        val src = files("java", sources + gen)
        val jc = ToolProvider.getSystemJavaCompiler() ?: wrong("Falta o compilador de Java no pacote de ferramentas")
        val d = DiagnosticCollector<JavaFileObject>()
        jc.getStandardFileManager(d, null, Charsets.UTF_8).use { fm ->
            val cp = (listOf(classes, androidJar) + libs + localJars).joinToString(File.pathSeparator) { it.path }
            val ok = jc.getTask(null, fm, d, listOf("-d", classes.path, "-classpath", cp, "-source", "17", "-target", "17", "-nowarn", "-proc:none", "-g"), null, fm.getJavaFileObjectsFromFiles(src)).call()
            if (!ok) throw Failure(d.diagnostics.filter { it.kind == Diagnostic.Kind.ERROR }.joinToString("\n") { "${rel(it.source?.toUri()?.path ?: "")}:${it.lineNumber}: error: ${it.getMessage(null).replace('\n', ' ')}" })
        }
    }

    private fun dex(classes: File, to: File, min: Int) {
        D8.run(
            D8Command.builder().addProgramFiles(files("class", listOf(classes)).map { it.toPath() } + localJars.map { it.toPath() })
                .addLibraryFiles(androidJar.toPath()).addClasspathFiles(libs.map { it.toPath() })
                .setMinApiLevel(min).setMode(CompilationMode.DEBUG).setOutput(to.toPath(), OutputMode.DexIndexed).build()
        )
    }

    // ---- empacotamento ----

    private fun pack(base: File, dex: File, to: File) {
        val seen = HashSet<String>()
        ZipOutputStream(to.outputStream().buffered()).use { z ->
            z.setLevel(1)
            fun put(n: String, b: ByteArray, stored: Boolean) {
                if (!seen.add(n)) return
                val e = ZipEntry(n).apply { time = 315532800000L }
                if (stored) { e.method = ZipEntry.STORED; e.size = b.size.toLong(); e.compressedSize = e.size; e.crc = CRC32().apply { update(b) }.value }
                z.putNextEntry(e); z.write(b); z.closeEntry()
            }
            fun zip(f: File, skip: (String) -> Boolean) = ZipFile(f).use { s ->
                s.entries().asSequence().filter { !it.isDirectory && !skip(it.name) }.forEach { e -> put(e.name, s.getInputStream(e).use { it.readBytes() }, e.method == ZipEntry.STORED) }
            }
            zip(base) { false }
            // o DEX da aplicação fica primeiro; o das bibliotecas já vem preparado
            val own = dex.listFiles()!!.filter { it.extension == "dex" }.sortedBy { it.name.filter(Char::isDigit).toIntOrNull() ?: 1 }
            val ready = File(kit, "dex").listFiles()!!.sortedBy { it.name.filter(Char::isDigit).toIntOrNull() ?: 1 }
            (own + ready).forEachIndexed { i, f -> put(if (i == 0) "classes.dex" else "classes${i + 1}.dex", f.readBytes(), false) }
            zip(File(kit, "resources.zip")) { false }
            localJars.forEach { j -> zip(j) { it.endsWith(".class") || it.startsWith("META-INF/") && !it.startsWith("META-INF/services/") } }
            val native = File(main, "jniLibs")
            if (native.isDirectory) native.walkTopDown().filter { it.extension == "so" }.forEach { put("lib/" + it.relativeTo(native).invariantSeparatorsPath, it.readBytes(), true) }
        }
    }

    private fun sign(raw: File, min: Int) {
        val f = File(project, "app/debug.keystore").takeIf { it.exists() } ?: File(kit, "debug.keystore")
        val pw = "android".toCharArray()
        val ks = KeyStore.getInstance("PKCS12").apply { f.inputStream().use { load(it, pw) } }
        val alias = ks.aliases().nextElement()
        val cfg = ApkSigner.SignerConfig.Builder("debug", ks.getKey(alias, pw) as PrivateKey, listOf(ks.getCertificate(alias) as X509Certificate)).build()
        out.absoluteFile.parentFile.mkdirs(); out.delete()
        ApkSigner.Builder(listOf(cfg)).setInputApk(raw).setOutputApk(out).setMinSdkVersion(min).setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(true).build().sign()
        raw.delete()
    }
}
