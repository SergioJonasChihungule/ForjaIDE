package pt.forja.ide

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.system.Os
import pt.forja.core.BuildLog
import pt.forja.core.BuildResult
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * Compila no próprio telemóvel. As ferramentas (Java, Kotlin, aapt2, D8) vêm dentro do APK e são
 * extraídas na primeira utilização; correm num processo à parte, para não gastar a memória do editor.
 */
class OfflineBuilder(private val context: Context) {
    private val root = File(context.filesDir, "ferramentas")
    @Volatile private var process: Process? = null
    @Volatile private var cancelled = false

    fun cancel() { cancelled = true; process?.destroyForcibly() }

    /** Extrai as ferramentas, se ainda não estiverem prontas, e devolve a pasta. */
    fun prepare(onProgress: (Int) -> Unit): File {
        val (id, size) = try {
            context.assets.open("toolchain.txt").bufferedReader().use { it.readText() }.trim().split(' ')
        } catch (_: IOException) { throw IOException("Esta versão da Forja não traz o compilador offline") }
        val total = size.toLong()
        val dir = File(root, id)
        if (File(dir, "pronto").exists()) return dir
        root.deleteRecursively()
        if (context.filesDir.usableSpace < total + 200_000_000) throw IOException("Não há espaço livre. O compilador precisa de ${(total + 200_000_000) / 1_000_000} MB na primeira utilização.")
        var done = 0L
        var shown = -1
        ZipInputStream(context.assets.open("toolchain.zip").buffered(1 shl 16)).use { z ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val e = z.nextEntry ?: break
                val f = File(dir, e.name)
                if (!f.canonicalPath.startsWith(dir.canonicalPath + File.separator)) throw IOException("Pacote de ferramentas inválido")
                f.parentFile!!.mkdirs()
                f.outputStream().use { o ->
                    while (true) {
                        if (cancelled) throw IOException("Cancelado")
                        val n = z.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n); done += n
                        val p = (done * 100 / total).toInt()
                        if (p != shown) { shown = p; onProgress(p) }
                    }
                }
            }
        }
        (File(dir, "jre/bin").listFiles().orEmpty().toList() + File(dir, "bin/aapt2") + File(dir, "jre/lib/jspawnhelper")).filter { it.exists() }.forEach { Os.chmod(it.path, 448) }
        File(dir, "pronto").writeText(id)
        return dir
    }

    fun build(project: File, out: File, onStep: (String) -> Unit): BuildResult {
        val kit = prepare { onStep("A preparar o compilador, só na primeira vez: $it%") }
        val work = File(context.cacheDir, "compilar").apply { mkdirs() }
        val tmp = File(context.cacheDir, "tmp").apply { mkdirs() }
        val jre = File(kit, "jre")
        val ram = ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }.totalMem / 1_000_000
        val heap = (ram / 3).coerceIn(512, 1536)
        val cmd = listOf(
            File(jre, "bin/java").path, "-Xmx${heap}m", "-Xss4m", "-XX:+UseSerialGC", "-XX:-UsePerfData", "-XX:TieredStopAtLevel=1",
            "-Djava.io.tmpdir=${tmp.path}", "-Duser.home=${tmp.path}", "-Djdk.lang.Process.launchMechanism=VFORK", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Djava.awt.headless=true",
            "-cp", File(kit, "tools").listFiles()!!.sortedBy { it.name }.joinToString(":") { it.path },
            "pt.forja.builder.MainKt", project.path, kit.path, work.path, out.path
        )
        val log = StringBuilder()
        val code = try {
            if (cancelled) throw IOException("Cancelado")
            val p = ProcessBuilder(cmd).redirectErrorStream(true).directory(work.parentFile).apply {
                environment().apply {
                    remove("LD_PRELOAD")
                    put("LD_LIBRARY_PATH", listOf(File(jre, "lib"), File(jre, "lib/server"), File(kit, "native")).joinToString(":") { it.path })
                    put("HOME", tmp.path); put("TMPDIR", tmp.path); put("LANG", "C.UTF-8")
                }
            }.start()
            process = p
            p.inputStream.bufferedReader().useLines { ls ->
                for (l in ls) if (l.startsWith("@@ ")) onStep(l.drop(3)) else if (log.length < 400_000) log.append(l).append('\n')
            }
            p.waitFor()
        } finally { process = null; work.deleteRecursively() }
        if (cancelled) throw IOException("Cancelado")
        val text = log.toString()
        if (code == 0) return BuildResult(true, out, text, BuildLog.problems(text), "")
        if (code == 137 || code == 9) throw IOException("O Android parou o compilador por falta de memória. Fecha outras aplicações e tenta de novo.")
        return BuildResult(false, null, text.ifBlank { "O compilador terminou com o código $code (${Build.SUPPORTED_ABIS.joinToString()})" }, BuildLog.problems(text), "")
    }
}
