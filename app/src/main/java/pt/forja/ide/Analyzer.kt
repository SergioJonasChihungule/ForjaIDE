package pt.forja.ide

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pt.forja.core.Change
import pt.forja.core.Completion
import pt.forja.core.Editing
import pt.forja.core.Fix
import pt.forja.core.Json
import pt.forja.core.Kind
import pt.forja.core.Problem
import pt.forja.core.Severity
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class AnalysisState(val label: String) { OFF("Análise rápida: instala as ferramentas para veres também os erros de tipos."), STARTING("A iniciar a análise com o compilador…"), READY("Análise com o compilador de Kotlin ativa."), NO_ENGINE("Esta Forja veio sem o motor de compilação. Instala por cima o APK feito pelo GitHub. Até lá, só há análise rápida."), FAILED("A análise com o compilador parou. Continua a análise rápida.") }

class CursorInfo(val signature: String?, val params: List<String>, val active: Int, val file: String?, val pos: Int)

/** Fala com o processo que corre o compilador de Kotlin em segundo plano ([pt.forja.builder.Server]). */
class Analyzer(private val context: Context, private val scope: CoroutineScope, private val tools: Tools) {
    var state by mutableStateOf(AnalysisState.OFF); private set
    private var process: Process? = null
    private val waiting = ConcurrentHashMap<Long, CompletableDeferred<Map<String, Any?>?>>()
    private val ids = AtomicLong()
    private var sent: Map<String, String> = emptyMap()
    private var crashes = 0
    private var onReady: () -> Unit = {}
    private val writing = Any()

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
                        if (m["ready"] == true) withContext(Dispatchers.Main) { if (process === p) { state = AnalysisState.READY; onReady() } }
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

    /** Envia os ficheiros que mudaram e o pedido. Devolve null se a análise não estiver disponível. */
    private suspend fun request(op: String, files: Map<String, String>, extra: Map<String, Any?> = emptyMap(), limit: Long = 30_000): Map<String, Any?>? {
        val p = process ?: return null
        if (state != AnalysisState.READY) return null
        val id = ids.incrementAndGet()
        val changed = HashMap<String, String?>()
        files.forEach { (k, v) -> if (sent[k] !== v && sent[k] != v) changed[k] = v }
        sent.keys.forEach { if (it !in files) changed[it] = null }
        sent = files
        val d = CompletableDeferred<Map<String, Any?>?>()
        waiting[id] = d
        // `sent` já conta com isto: se uma análise nova cancelasse o envio, o compilador ficava com o texto antigo para sempre
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            val s = Json.write(mapOf("id" to id, "op" to op, "files" to changed) + extra) + "\n"
            try { synchronized(writing) { p.outputStream.write(s.toByteArray()); p.outputStream.flush() } } catch (_: IOException) { d.complete(null) }
        }
        return withTimeoutOrNull(limit) { d.await() }.also { waiting.remove(id) }
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun check(files: Map<String, String>): List<Problem>? {
        val m = request("check", files, limit = 90_000) ?: return null
        return withContext(Dispatchers.Default) {
            (m["problems"] as List<Map<String, Any?>>).map { p ->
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
        val m = request("complete", files - path, mapOf("path" to path, "text" to text, "at" to at), 15_000).also { sent = sent - path } ?: return null
        var a = at
        while (a > 0 && (text[a - 1].isLetterOrDigit() || text[a - 1] == '_')) a--
        val ind = text.substring(Editing.lineStart(text, a), a).takeWhile { it == ' ' }
        return (m["items"] as List<Map<String, Any?>>).map { Completion(it["label"] as String, it["tail"] as String, (it["insert"] as String).replace("\n", "\n$ind"), it["import"] as? String, it["kind"] as String, it["type"] as String) }
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun info(files: Map<String, String>, path: String, text: String, at: Int): CursorInfo? {
        val m = request("info", files - path, mapOf("path" to path, "text" to text, "at" to at), 15_000).also { sent = sent - path } ?: return null
        return CursorInfo(m["signature"] as? String, m["params"] as? List<String> ?: emptyList(), (m["active"] as? Number)?.toInt() ?: -1, m["file"] as? String, (m["pos"] as? Number)?.toInt() ?: 0)
    }

    suspend fun warm(files: Map<String, String>) { request("warm", files, limit = 120_000) }
}
