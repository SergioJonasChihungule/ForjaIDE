package pt.forja.ide

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import pt.forja.core.BuildLog
import pt.forja.core.BuildResult
import pt.forja.core.Libraries
import pt.forja.core.Variants
import java.io.File
import java.io.IOException

/**
 * Compila no próprio telemóvel com as ferramentas instaladas por [Tools]. Correm num processo à parte,
 * para não gastar a memória do editor.
 */
class OfflineBuilder(private val context: Context) {
    @Volatile private var process: Process? = null
    @Volatile private var cancelled = false

    /** Identifica o que foi compilado, menos o código do projeto; ver [Patch]. */
    @Volatile var marker: String? = null; private set
    /** O código do projeto já convertido. Vazio se foi preciso fazer o APK inteiro. */
    var code: List<File> = emptyList(); private set

    fun cancel() { cancelled = true; process?.destroyForcibly() }

    fun build(project: File, out: File, onStep: (String, Boolean) -> Unit, onLine: (String) -> Unit = {}, mode: String = "testar", only: String = ""): BuildResult {
        val tools = Tools(context)
        val kit = tools.installed() ?: throw IOException("Faltam as ferramentas de compilação")
        val release = mode == "publicar" || mode == "aab"
        // a variante escolhida diz que sabores entram; para publicar conta a de publicação dela, e para testar a de testes
        val all = Variants.read(project)
        val variant = if (all.isEmpty()) "" else Variants.pick(all, Variants.chosen(project)).let { if (release) Variants.publishing(all, it) else Variants.testing(all, it) }.name
        val work = File(context.cacheDir, (if (release) "publicar/" else "compilar/") + project.name).apply { mkdirs() }
        // se esta falhar, não pode ficar o ficheiro da vez anterior
        if (release) out.delete()
        try {
            if (Libraries.needed(project, kit)) { if (!Libraries.ready(project, kit)) onStep("descarregarBibliotecas", true); libraries(context, project, kit, onLine) }
        } catch (e: IllegalArgumentException) { return BuildResult(false, null, "* What went wrong:\n${e.message}", BuildLog.problems("* What went wrong:\n${e.message}"), "") }
        val ram = ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }.totalMem / 1_000_000
        // o R8 lê a app e todas as bibliotecas de uma vez
        val heap = if (release) (ram / 2).coerceIn(768, 3072) else (ram / 3).coerceIn(512, 1536)
        val log = StringBuilder()
        val code = try {
            if (cancelled) throw IOException("Cancelado")
            // a própria Forja: sem isto saía uma app que não compila
            val own = if (File(project, "builder/src/main/kotlin/pt/forja/builder/Main.kt").isFile) arrayOf(tools.self().path) else emptyArray()
            val p = tools.java(kit, heap, "pt.forja.builder.MainKt", project.path, kit.path, work.path, out.path, mode, only, variant, *own).redirectErrorStream(true).start()
            process = p
            p.inputStream.bufferedReader().useLines { ls ->
                for (l in ls) if (l.startsWith("@K ")) marker = l.drop(3) else if (l.startsWith("@@ ")) onStep(l.drop(3), true) else if (l.startsWith("@= ")) onStep(l.drop(3), false) else { onLine(l); if (log.length < 400_000) log.append(l).append('\n') }
            }
            p.waitFor()
        } finally { process = null; if (release) work.deleteRecursively() }
        if (cancelled) throw IOException("Cancelado")
        val text = log.toString()
        if (code == 0 && !release && only.isNotEmpty() && marker == only) this.code = File(work, "dex").listFiles().orEmpty().filter { it.extension == "dex" }.sortedBy { it.name.filter(Char::isDigit).toIntOrNull() ?: 1 }
        if (code == 0) return BuildResult(true, if (this.code.isEmpty()) out else null, text, BuildLog.problems(text), "")
        if (code == 4 && release) return BuildResult(false, null, text.trimEnd() + "\nA otimização com o R8 precisa de muita memória. Fecha outras apps, ou põe isMinifyEnabled = false em app/build.gradle.kts, ou compila no GitHub.", emptyList(), "")
        if (code == 137 || code == 9) throw IOException("O Android parou o compilador por falta de memória. Fecha outras aplicações e tenta de novo.")
        return BuildResult(false, null, text.ifBlank { "O compilador terminou com o código $code (${Build.SUPPORTED_ABIS.joinToString()})" }, BuildLog.problems(text), "")
    }

    companion object {
        private val ONE = Any()
        /** Descarrega o que falta para a memória da app, onde serve para todos os projetos. */
        fun libraries(context: Context, project: File, kit: File, say: (String) -> Unit) = synchronized(ONE) { Libraries.prepare(project, kit, File(context.filesDir, "bibliotecas"), say = say).forEach { say("AVISO: $it") } }
    }
}
