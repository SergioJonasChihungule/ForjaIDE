package pt.forja.ide

import android.content.Context
import android.os.Build
import android.system.Os
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

class Download(val url: String, val sha256: String, val size: Long)

/** Esta Forja não traz `assets/motor`: foi compilada no telemóvel por uma versão que ainda não o juntava (ver [Tools.self]) e instalada por fora. */
class NoEngine : IOException(tr(R.string.this_copy_of_forja_was_installed_without))

/**
 * Ferramentas de compilação. São descarregadas uma vez, na primeira abertura, e só são aceites se
 * corresponderem exatamente às assinaturas gravadas aqui.
 */
class Tools(private val context: Context) {
    private val root = File(context.filesDir, "ferramentas")
    val bin = File(context.filesDir, "bin")
    @Volatile var cancelled = false

    private val abi = Build.SUPPORTED_ABIS.firstOrNull { it in KITS }
    val supported get() = abi != null
    val downloadSize get() = (KITS[abi]?.size ?: 0) + PLATFORM.size

    /** Pasta das ferramentas prontas a usar, incluindo as extraídas pela versão 0.2. */
    fun installed(): File? = root.listFiles()?.firstOrNull { File(it, "pronto").exists() }

    fun install(print: (String) -> Unit): File {
        cancelled = false
        val kit = KITS[abi] ?: throw IOException(tr(R.string.the_compiler_is_only_available_for_64_2, Build.SUPPORTED_ABIS.joinToString()))
        installed()?.let { wrappers(it); print(tr(R.string.the_tools_are_already_installed)); return it }
        val dir = File(root, "v$VERSION")
        // extrações a meio não se aproveitam; descarregas a meio sim
        root.listFiles()?.filter { it.isDirectory }?.forEach { it.deleteRecursively() }
        root.mkdirs()
        val free = context.filesDir.usableSpace
        if (free < NEEDED) throw IOException(tr(R.string.you_need_mb_free_and_there_are, NEEDED / 1_000_000, free / 1_000_000))
        val a = File(root, "ferramentas.zip"); val b = File(root, "android.zip")
        print(BANNER)
        info(print, tr(R.string.processor_x, BOLD, abi, RESET))
        info(print, tr(R.string.free_space_mb, BOLD, free / 1_000_000, RESET))
        info(print, tr(R.string.downloading_mb_x, BOLD, downloadSize / 1_000_000, RESET))
        step(print, tr(R.string.openjdk_17_kotlin_2_0_21_aapt2)); download(kit, a, print)
        step(print, "Android SDK 35"); download(PLATFORM, b, print)
        step(print, tr(R.string.extracting))
        unzip(a, print) { File(dir, it) }
        unzip(b, print) { n -> if (n == "android-35/android.jar") File(dir, "android.jar") else null }
        if (!File(dir, "android.jar").exists()) throw IOException(tr(R.string.the_android_sdk_package_does_not_include))
        (File(dir, "jre/bin").listFiles().orEmpty().toList() + File(dir, "bin/aapt2") + File(dir, "jre/lib/jspawnhelper")).filter { it.exists() }.forEach { Os.chmod(it.path, 448) }
        step(print, tr(R.string.verifying))
        wrappers(dir)
        check("java", "-version", print); check("aapt2", "version", print)
        File(dir, "pronto").writeText("$VERSION")
        a.delete(); b.delete()
        print(tr(R.string.tools_ready_you_can_now_build_without, GREEN, RESET))
        return dir
    }

    /** Descarrega [d], confirma a assinatura e extrai para onde [where] disser, sempre dentro de [base]. */
    internal fun fetchZip(name: String, d: Download, zip: File, base: File, print: (String) -> Unit, where: (String) -> File?) { step(print, name); download(d, zip, print); unzip(zip, print, base, where) }

    private fun info(print: (String) -> Unit, s: String) = print("\u001B[90m[${SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())}]$RESET $GREEN[INFO]$RESET $s\n")
    private fun step(print: (String) -> Unit, s: String) = print("$CYAN==>$RESET $BOLD$s$RESET\n")

    /** O compilador e a análise vêm no APK, para evoluírem sem nova descarga; as bibliotecas grandes estão nas ferramentas. */
    private fun engine(): List<File> {
        val stamp = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        val dir = File(context.filesDir, "motor")
        val own = context.assets.list("motor").orEmpty()
        synchronized(LOCK) {
            // sem motor no APK, o que ficou da versão anterior ainda serve: não se apaga
            if (own.isNotEmpty() && File(dir, "versao").takeIf { it.exists() }?.readText() != stamp) {
                dir.deleteRecursively(); dir.mkdirs()
                own.forEach { n -> context.assets.open("motor/$n").use { i -> File(dir, n).outputStream().use { i.copyTo(it) } } }
                File(dir, "versao").writeText(stamp)
            }
        }
        val jars = dir.listFiles().orEmpty().filter { it.extension == "jar" }.sortedBy { it.name }
        if (ENGINE.any { n -> jars.none { it.name == n } }) throw NoEngine()
        return jars
    }

    /**
     * O que o Gradle junta ao APK da Forja e o compilador do telemóvel não sabe fazer: o motor, o catálogo de XML e a parte
     * nativa do terminal. Vai daqui, desta Forja, para a que se compila nela não ficar sem compilar.
     */
    fun self(): File = synchronized(LOCK) {
        val stamp = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        val dir = File(context.filesDir, "propria"); val mark = File(context.filesDir, "propria.versao")
        // só se refaz com a Forja atualizada: uma data nova obrigava a empacotar outra vez
        if (mark.takeIf { it.exists() }?.readText() != stamp || !dir.isDirectory) {
            mark.delete(); dir.deleteRecursively()
            engine().forEach { it.copyTo(File(dir, "assets/motor/${it.name}")) }
            ZipFile(context.applicationInfo.sourceDir).use { z ->
                z.entries().asSequence().filter { it.name == "assets/xml/android.txt" || PTY.matches(it.name) }.forEach { e ->
                    val to = File(dir, e.name); to.parentFile?.mkdirs(); z.getInputStream(e).use { i -> to.outputStream().use { i.copyTo(it) } }
                }
            }
            mark.writeText(stamp)
        }
        dir
    }

    /** Prepara um processo Java com as ferramentas de [kit]. */
    fun java(kit: File, heap: Long, main: String, vararg args: String): ProcessBuilder {
        val jre = File(kit, "jre")
        val tmp = File(context.cacheDir, "tmp").apply { mkdirs() }
        val parts = engine()
        val own = parts.filter { !it.name.startsWith("forja-java-") }
        fun part(n: String) = parts.first { it.name == "forja-java-$n.jar" }.path
        val cp = own + File(kit, "tools").listFiles().orEmpty().sortedBy { it.name }
        val cmd = listOf(
            File(jre, "bin/java").path, "-Xmx${heap}m", "-Xss4m", "-XX:+UseSerialGC", "-XX:-UsePerfData", "-XX:TieredStopAtLevel=1",
            "-Djava.io.tmpdir=${tmp.path}", "-Duser.home=${tmp.path}", "-Djdk.lang.Process.launchMechanism=VFORK", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Djava.awt.headless=true",
            // o que falta ao Java das ferramentas: ver SqlGenerator e DesktopGenerator no builder
            "-Xbootclasspath/a:" + part("sql"), "--add-exports=java.base/jdk.internal.reflect=ALL-UNNAMED", "--patch-module=java.desktop=" + part("desktop"),
            "-cp", cp.joinToString(":") { it.path }, main
        ) + args
        return ProcessBuilder(cmd).directory(context.cacheDir).apply {
            environment().apply {
                remove("LD_PRELOAD")
                put("LD_LIBRARY_PATH", listOf(File(jre, "lib"), File(jre, "lib/server"), File(kit, "native")).joinToString(":") { it.path })
                put("HOME", tmp.path); put("TMPDIR", tmp.path); put("LANG", "C.UTF-8")
            }
        }
    }

    private fun check(tool: String, arg: String, print: (String) -> Unit) {
        val p = ProcessBuilder(File(bin, tool).path, arg).redirectErrorStream(true).start()
        val o = p.inputStream.bufferedReader().readText().lines().filter { it.isNotBlank() && !it.contains("linker") }.joinToString("\n")
        val code = p.waitFor()
        print("$o\n")
        if (code == 0) print("$GREEN[ok]$RESET $tool\n")
        if (code != 0) throw IOException(tr(R.string.does_not_start_on_this_phone_code, tool, code))
    }

    private fun bar(done: Long, total: Long, what: String): String {
        val n = (done * 20 / total).toInt().coerceIn(0, 20)
        return "\r\u001B[K$CYAN[" + "#".repeat(n) + "-".repeat(20 - n) + "]$RESET $BOLD${done * 100 / total}%$RESET $what"
    }

    private fun download(d: Download, to: File, print: (String) -> Unit) {
        for (attempt in 1..2) {
            fetch(d, to, print)
            val h = MessageDigest.getInstance("SHA-256")
            to.inputStream().use { s -> val buf = ByteArray(1 shl 16); while (true) { val n = s.read(buf); if (n < 0) break; h.update(buf, 0, n) } }
            if (h.digest().joinToString("") { "%02x".format(it) } == d.sha256) { print(tr(R.string.ok_sha_256_signature_confirmed, GREEN, RESET)); return }
            to.delete()
            print(tr(R.string.the_file_arrived_damaged, RED, RESET, if (attempt == 1) tr(R.string.downloading_again) else ""))
        }
        throw IOException(tr(R.string.the_file_signature_does_not_match))
    }

    private fun fetch(d: Download, to: File, print: (String) -> Unit) {
        var failures = 0
        while (to.length() < d.size) {
            val have = to.length()
            try {
                val c = URL(d.url).openConnection() as HttpURLConnection
                c.connectTimeout = 20_000; c.readTimeout = 30_000
                if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
                try {
                    val code = c.responseCode
                    if (code !in 200..299) throw HttpFailure(tr(R.string.the_server_answered, code))
                    val append = code == 206
                    var done = if (append) have else 0
                    var shown = -1L
                    FileOutputStream(to, append).use { o ->
                        c.inputStream.use { s ->
                            val buf = ByteArray(1 shl 16)
                            while (true) {
                                if (cancelled) throw InterruptedException(tr(R.string.installation_stopped_next_time_it_continues))
                                val n = s.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n); done += n
                                if (done > d.size) throw HttpFailure(tr(R.string.the_file_is_larger_than_expected))
                                val mb = done / 1_000_000
                                if (mb != shown) { shown = mb; print(bar(done, d.size, "$mb/${d.size / 1_000_000} MB")) }
                            }
                        }
                    }
                    if (to.length() > have) failures = 0
                } finally { c.disconnect() }
            } catch (e: HttpFailure) { print("\n"); to.delete(); throw e } catch (e: IOException) {
                if (++failures > 4) { print("\n"); throw IOException(tr(R.string.no_connection_to_the_server_what_was, e.message)) }
                print("\r\u001B[K" + tr(R.string.connection_lost_retry_of_4, failures))
                Thread.sleep(2000L * failures)
            }
        }
        print(bar(d.size, d.size, "${d.size / 1_000_000} MB") + "\n")
    }
    private class HttpFailure(m: String) : Exception(m)

    private fun unzip(zip: File, print: (String) -> Unit, base: File = root, where: (String) -> File?) {
        val total = zip.length()
        val raw = zip.inputStream()
        var shown = -1L
        ZipInputStream(raw.buffered(1 shl 16)).use { z ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                if (cancelled) throw InterruptedException(tr(R.string.installation_stopped))
                val e = z.nextEntry ?: break
                val f = (if (e.isDirectory) null else where(e.name)) ?: continue
                if (!f.canonicalPath.startsWith(base.canonicalPath + File.separator)) throw IOException(tr(R.string.invalid_package))
                f.parentFile!!.mkdirs()
                f.outputStream().use { o -> while (true) { val n = z.read(buf); if (n < 0) break; o.write(buf, 0, n) } }
                val p = raw.channel.position() * 100 / total
                if (p != shown) { shown = p; print(bar(raw.channel.position(), total, e.name.substringAfterLast('/').take(28))) }
            }
        }
        print(bar(1, 1, "") + "\n")
    }

    /** Comandos para o terminal. As bibliotecas do Java não podem ficar visíveis para os programas do sistema. */
    private fun wrappers(kit: File) {
        bin.mkdirs()
        val env = "export LD_LIBRARY_PATH=$kit/jre/lib:$kit/jre/lib/server:$kit/native\n"
        val java = "exec $kit/jre/bin/java -Xmx768m -XX:-UsePerfData -XX:+UseSerialGC -Djava.io.tmpdir=\${TMPDIR:-${context.cacheDir}} -Djdk.lang.Process.launchMechanism=VFORK"
        val cp = File(kit, "tools").listFiles().orEmpty().joinToString(":") { it.path }
        val libs = File(kit, "libs").listFiles().orEmpty().filter { it.name.contains("kotlin-stdlib") }.joinToString(":") { it.path }
        mapOf(
            "java" to "$java \"\$@\"", "aapt2" to "exec $kit/bin/aapt2 \"\$@\"",
            "kotlinc" to "$java -cp $cp org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -cp $libs \"\$@\"",
            "d8" to "$java -cp $cp com.android.tools.r8.D8 --lib $kit/android.jar \"\$@\"",
            // as linhas só com `git` são tratadas pela Forja (GitCommand); aqui só chegam as que o misturam com outras coisas
            "git" to "echo '" + tr(R.string.the_forja_git_runs_alone_on_the).replace("'", "") + "' >&2; exit 1"
        ).forEach { (n, s) -> File(bin, n).apply { writeText("#!/system/bin/sh\n$env$s\n"); Os.chmod(path, 448) } }
    }
    fun refresh() { installed()?.let { wrappers(it) } }

    companion object {
        const val VERSION = 1
        private val LOCK = Any()
        /** O que a tarefa `copyEngine` do Gradle põe em `assets/motor`. */
        private val PTY = Regex("lib/[^/]+/libforjapty\\.so")
        private val ENGINE = listOf("forja-core.jar", "forja-builder.jar", "forja-java-sql.jar", "forja-java-desktop.jar")
        /** Onde o fluxo `apk.yml` deixa cada APK da Forja. */
        const val APKS = "https://github.com/SergioJonasChihungule/ForjaIDE/actions/workflows/apk.yml"
        private const val NEEDED = 900_000_000L
        private const val BOLD = "\u001B[1m"; private const val RESET = "\u001B[0m"; private const val GREEN = "\u001B[32m"; private const val RED = "\u001B[31m"; private const val CYAN = "\u001B[36m"
        private const val BANNER = "\u001B[1;32m" +
            " _____ ___  ____      _   _\n" +
            "|  ___/ _ \\|  _ \\    | | / \\\n" +
            "| |_ | | | | |_) |_  | |/ _ \\\n" +
            "|  _|| |_| |  _ <| |_| / ___ \\\n" +
            "|_|   \\___/|_| \\_\\\\___/_/   \\_\\$RESET\n\n"
        private const val BASE = "https://github.com/SergioJonasChihungule/ForjaIDE/releases/download/ferramentas-$VERSION/"
        private val KITS = mapOf(
            "arm64-v8a" to Download(BASE + "ferramentas-aarch64.zip", "ff6d0565f8e1d8356f5755515b532abc2abc8e6a21b514189c777879880da4e6", 195_002_493),
            "x86_64" to Download(BASE + "ferramentas-x86_64.zip", "5a5b5792c86a4d62a40ed6a22c621bfa96588f06f98a83914235cbc56bb14a95", 194_869_880)
        )
        internal val PLATFORM = Download("https://dl.google.com/android/repository/platform-35_r02.zip", "0988cacad01b38a18a47bac14a0695f246bc76c1b06c0eeb8eb0dc825ab0c8e0", 64_273_788)
    }
}
