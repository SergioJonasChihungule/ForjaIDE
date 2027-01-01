package pt.forja.ide

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import pt.forja.core.BuildLog
import pt.forja.core.BuildResult
import java.io.File
import java.io.IOException

/**
 * Compila no próprio telemóvel com as ferramentas instaladas por [Tools]. Correm num processo à parte,
 * para não gastar a memória do editor.
 */
class OfflineBuilder(private val context: Context) {
    @Volatile private var process: Process? = null
    @Volatile private var cancelled = false

    fun cancel() { cancelled = true; process?.destroyForcibly() }

    fun build(project: File, out: File, onStep: (String) -> Unit): BuildResult {
        val kit = Tools(context).installed() ?: throw IOException("Faltam as ferramentas de compilação")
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
