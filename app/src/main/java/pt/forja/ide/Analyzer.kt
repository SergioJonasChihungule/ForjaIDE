package pt.forja.ide

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pt.forja.core.Change
import pt.forja.core.Completion
import pt.forja.core.Editing
import pt.forja.core.Fix
import pt.forja.core.Json
import pt.forja.core.Kind
import pt.forja.core.Problem
import pt.forja.core.Parameter
import pt.forja.core.Severity
import pt.forja.core.Signatures
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class AnalysisState(private val text: Int) { OFF(R.string.quick_analysis_install_the_tools_to_see), STARTING(R.string.starting_compiler_analysis), READY(R.string.kotlin_compiler_analysis_is_on), NO_ENGINE(R.string.this_copy_of_forja_came_without_the), FAILED(R.string.compiler_analysis_stopped_quick_analysis_is); val label: String get() = tr(text) }

/** [named] diz se a função aceita `nome = valor`: as de Java não aceitam. [versions] são os parâmetros de cada versão que a chamada ainda pode ser. */
class CursorInfo(val signature: String?, val params: List<String>, val active: Int, val file: String?, val pos: Int, val named: Boolean = false, val versions: List<List<Parameter>> = emptyList())

/** Porque não há documentação: o motor é anterior a ela, o compilador não respondeu ou não conhece o nome. */
enum class DocTrouble(val text: Int) { OLD_ENGINE(R.string.doc_old_engine), SILENT(R.string.doc_no_answer), UNKNOWN(R.string.doc_unknown_name) }
/** Uma declaração e a sua documentação. [fetch] é a biblioteca a que falta o código-fonte, de onde a documentação vem. */
class DocInfo(val name: String, val head: String, val owner: String, val function: Boolean, val file: String?, val pos: Int, val text: String?, val fetch: String?, val trouble: DocTrouble? = null) {
    val doc = text?.let { pt.forja.core.Docs.parse(it) }?.takeIf { !it.empty }
}

/** Fala com o processo que corre o compilador de Kotlin em segundo plano ([pt.forja.builder.Server]). */
class Analyzer(private val context: Context, private val scope: CoroutineScope, private val tools: Tools) {
    var state by mutableStateOf(AnalysisState.OFF); private set
    private var process: Process? = null
    private val waiting = ConcurrentHashMap<Long, CompletableDeferred<Map<String, Any?>?>>()
    private val ids = AtomicLong()
    private var sent: Map<String, String> = emptyMap()
    private var crashes = 0
    private var onReady: () -> Unit = {}
    private val sending = Mutex()
    /** Onde o motor guarda as funções das bibliotecas. Existe depois de [warm]. */
    var index: File? = null; private set

    fun start(project: File, ready: () -> Unit) {
        stop()
        onReady = ready
        val kit = tools.installed() ?: run { state = AnalysisState.OFF; return }
        state = AnalysisState.STARTING
        scope.launch(Dispatchers.IO) {
            val p = try { tools.java(kit, 640, "pt.forja.builder.Server", project.path, kit.path).redirectError(File(context.cacheDir, "analise.log")).start() } catch (e: IOException) { withContext(Dispatchers.Main) { state = if (e is NoEngine) AnalysisState.NO_ENGINE else AnalysisState.FAILED }; return@launch }
            withContext(Dispatchers.Main) { process = p; sent = emptyMap() }
            try {
                p.inputStream.bufferedReader().useLines { ls ->
                    for (l in ls) {
                        @Suppress("UNCHECKED_CAST") val m = try { Json.parse(l) as Map<String, Any?> } catch (_: Exception) { continue }
                        if (m["ready"] == true) withContext(Dispatchers.Main) { if (process === p) { index = (m["index"] as? String)?.let(::File); state = AnalysisState.READY; onReady() } }
                        else (m["id"] as? Number)?.toLong()?.let { waiting.remove(it)?.complete(if (m["failure"] != null) null else m) }
                    }
                }
            } catch (_: IOException) { }
            withContext(Dispatchers.Main) {
                if (process === p) {
                    // terminou sozinho: o Android pode tê-lo parado por falta de memória
                    process = null; drain()
                    if (++crashes <= 3) start(project, onReady) else state = AnalysisState.FAILED
                }
            }
        }
    }

    fun stop() {
        val p = process
        process = null; drain()
        if (state != AnalysisState.OFF) state = AnalysisState.OFF
        p?.destroy()
    }
    private fun drain() { waiting.values.forEach { it.complete(null) }; waiting.clear() }

    /**
     * Envia os ficheiros que mudaram e o pedido. Só o envio é à vez; a resposta espera-se fora da fila, para uma sugestão
     * poder interromper a verificação que está a correr. Devolve null se a análise não estiver disponível.
     */
    private suspend fun request(op: String, files: Map<String, String>, extra: Map<String, Any?> = emptyMap(), limit: Long = 30_000): Map<String, Any?>? {
        val id = ids.incrementAndGet()
        val d = CompletableDeferred<Map<String, Any?>?>()
        sending.withLock {
            val p = process ?: return null
            if (state != AnalysisState.READY) return null
            val changed = HashMap<String, String?>()
            files.forEach { (k, v) -> if (sent[k] !== v && sent[k] != v) changed[k] = v }
            sent.keys.forEach { if (it !in files) changed[it] = null }
            sent = files
            waiting[id] = d
            // `sent` já conta com isto: se uma análise nova cancelasse o envio, o compilador ficava com o texto antigo para sempre
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                val s = Json.write(mapOf("id" to id, "op" to op, "files" to changed) + extra) + "\n"
                try { p.outputStream.write(s.toByteArray()); p.outputStream.flush() } catch (_: IOException) { d.complete(null) }
            }
        }
        try { return withTimeoutOrNull(limit) { d.await() } } finally { waiting.remove(id) }
    }
    private fun canceled(m: Map<String, Any?>) = m["canceled"] == true

    @Suppress("UNCHECKED_CAST")
    suspend fun check(files: Map<String, String>): List<Problem>? {
        var m = request("check", files, limit = 90_000) ?: return null
        // deu a vez a uma sugestão: se o texto tivesse mudado, quem pediu já tinha desistido
        while (canceled(m)) { delay(300); m = request("check", files, limit = 90_000) ?: return null }
        val found = m["problems"] as? List<Map<String, Any?>> ?: return null
        return withContext(Dispatchers.Default) {
            found.map { p ->
                val f = p["file"] as String
                val a = (p["start"] as Number).toInt()
                val text = files[f] ?: ""
                val raw = p["fixes"] as List<Map<String, Any?>>
                val imports = raw.count { (it["title"] as String).startsWith("Importar ") }
                Problem(f, a, (p["end"] as Number).toInt(), Editing.lineOf(text, a), p["message"] as String, if (p["error"] == true) Severity.ERROR else Severity.WARNING, kind = Kind.COMPILER, name = p["code"] as? String ?: "",
                    fixes = raw.map { x ->
                        val title = x["title"] as String
                        val changes = (x["edits"] as List<List<Any?>>).map { Change((it[0] as Number).toInt(), (it[1] as Number).toInt(), it[2] as String) }
                        val fq = title.removePrefix("Importar ").takeIf { title.startsWith("Importar ") && ' ' !in it && '.' in it }
                        if (fq == null) Fix(title, text, changes) else Fix("Importar ${fq.substringAfterLast('.')}" + if (imports > 1) " (${fq.substringBeforeLast('.')})" else "", text, emptyList(), fq, imports == 1)
                    })
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun complete(files: Map<String, String>, path: String, text: String, at: Int): List<Completion>? {
        val m = request("complete", files - path, mapOf("path" to path, "text" to text, "at" to at), 15_000)?.takeIf { !canceled(it) } ?: return null
        var a = at
        while (a > 0 && (text[a - 1].isLetterOrDigit() || text[a - 1] == '_')) a--
        val ind = text.substring(Editing.lineStart(text, a), a).takeWhile { it == ' ' }
        return (m["items"] as List<Map<String, Any?>>).map { Completion(it["label"] as String, it["tail"] as String, (it["insert"] as String).replace("\n", "\n$ind"), it["import"] as? String, it["kind"] as String, it["type"] as String) }
    }

    /** A definição e a assinatura do que está no cursor. */
    suspend fun info(files: Map<String, String>, path: String, text: String, at: Int): CursorInfo? = look("info", files, path, text, at)
    /** Os parâmetros da chamada à volta do cursor. Prepara também as sugestões desse sítio. */
    suspend fun params(files: Map<String, String>, path: String, text: String, at: Int): CursorInfo? = look("params", files, path, text, at)

    @Suppress("UNCHECKED_CAST")
    private suspend fun look(op: String, files: Map<String, String>, path: String, text: String, at: Int): CursorInfo? {
        val m = request(op, files - path, mapOf("path" to path, "text" to text, "at" to at), 15_000)?.takeIf { !canceled(it) } ?: return null
        return CursorInfo(m["signature"] as? String, m["params"] as? List<String> ?: emptyList(), (m["active"] as? Number)?.toInt() ?: -1, m["file"] as? String, (m["pos"] as? Number)?.toInt() ?: 0, m["named"] == true, (m["versions"] as? List<List<String>>).orEmpty().map { l -> l.mapNotNull { Signatures.param(it) } })
    }

    /** A documentação do que está em [at]. Null se entretanto se pediu outra coisa; quando falha, [DocInfo.trouble] diz porquê. */
    suspend fun doc(files: Map<String, String>, path: String, text: String, at: Int): DocInfo? {
        val m = request("doc", files - path, mapOf("path" to path, "text" to text, "at" to at), 45_000)
        fun fail(t: DocTrouble, head: String = "") = DocInfo("", head, "", true, null, 0, null, null, t)
        if (m == null) return fail(DocTrouble.SILENT)
        if (canceled(m)) return null
        val head = m["head"] as? String
        // uma Forja compilada no telemóvel leva o motor da que a compilou, que pode não conhecer este pedido: a assinatura ele sabe dar
        if (head == null) return if (m["known"] == true) fail(DocTrouble.UNKNOWN) else fail(DocTrouble.OLD_ENGINE, info(files, path, text, at)?.signature ?: "")
        return DocInfo(m["name"] as? String ?: "", head, m["owner"] as? String ?: "", m["function"] == true, m["file"] as? String, (m["pos"] as? Number)?.toInt() ?: 0, m["doc"] as? String, m["fetch"] as? String)
    }

    suspend fun warm(files: Map<String, String>) { request("warm", files, limit = 120_000) }
}
