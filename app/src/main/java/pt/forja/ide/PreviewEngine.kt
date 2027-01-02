package pt.forja.ide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.forja.core.InterpError
import pt.forja.core.Interpreter
import pt.forja.core.KtFile
import pt.forja.core.PreviewConfig
import pt.forja.core.PreviewInfo
import pt.forja.core.Rec
import pt.forja.core.UiNode
import java.util.concurrent.Executors

class Device(private val text: Int, val w: Int, val h: Int) { val label: String get() = tr(text) }
val DEVICES = listOf(Device(R.string.phone, 360, 740), Device(R.string.large_phone, 412, 892), Device(R.string.foldable, 673, 841), Device(R.string.tablet, 800, 1280))

/** Corre o interpretador numa thread própria, com pilha grande, e publica a árvore a desenhar. */
class PreviewEngine(private val scope: CoroutineScope, private val onMessage: (String) -> Unit) {
    private val lock = Any()
    private var interp: Interpreter? = null
    private var sources: Triple<List<KtFile>, Map<String, String>, Map<String, Long>>? = null

    var previews by mutableStateOf<List<PreviewInfo>>(emptyList()); private set
    var selected by mutableStateOf<PreviewInfo?>(null); private set
    var tree by mutableStateOf<List<UiNode>>(emptyList()); private set
    var error by mutableStateOf<InterpError?>(null); private set
    var warnings by mutableStateOf<List<String>>(emptyList()); private set
    var dark by mutableStateOf(false); private set
    var device by mutableStateOf(DEVICES[0]); private set
    var landscape by mutableStateOf(false); private set
    var fontScale by mutableFloatStateOf(1f)
    var inspect by mutableStateOf(false)
    var inspected by mutableStateOf<UiNode?>(null)

    private var following: Pair<String, Int>? = null
    /** Depois de uma mudança visual, o mesmo elemento continua escolhido na árvore nova. */
    fun follow(file: String, pos: Int) { following = file to pos }

    val width get() = selected?.widthDp ?: if (landscape) device.h else device.w
    val height get() = selected?.heightDp ?: if (landscape) device.w else device.h

    fun clear() { sources = null; interp = null; previews = emptyList(); selected = null; tree = emptyList(); error = null }

    fun load(files: List<KtFile>, strings: Map<String, String>, colors: Map<String, Long>, current: String?) {
        // com erros de sintaxe mantém-se a última árvore válida
        files.firstOrNull { it.errors.isNotEmpty() }?.let { f ->
            val e = f.errors[0]
            error = InterpError(e.message ?: tr(R.string.syntax_error), f.path, e.pos); return
        }
        // sem alterações mantém-se o estado do ecrã em pré-visualização
        sources?.let { (f, s, c) -> if (error == null && f.toSet() == files.toSet() && s == strings && c == colors && (current == null || selected?.file == current || previews.none { it.file == current })) return }
        sources = Triple(files, strings, colors)
        restart(current)
    }

    private fun restart(current: String? = null) {
        val (files, strings, colors) = sources ?: return
        val i = Interpreter(files, PreviewConfig(selected?.dark ?: dark, width, height, strings, colors))
        i.onMessage = { m -> scope.launch { onMessage(m) } }
        val all = i.previews()
        previews = all
        val keep = all.firstOrNull { it.function == selected?.function && it.title == selected?.title }
        val next = if (current != null && keep?.file != current) all.firstOrNull { it.file == current } ?: keep ?: all.firstOrNull() else keep ?: all.firstOrNull()
        val changed = next?.dark != selected?.dark || next?.widthDp != selected?.widthDp
        selected = next
        if (changed) { restart(); return }
        interp = i; if (following == null) inspected = null
        execute { }
    }

    fun select(p: PreviewInfo) { selected = p; restart() }
    fun toggleDark() { dark = !dark; restart() }
    fun choose(d: Device) { device = d; restart() }
    fun rotate() { landscape = !landscape; restart() }
    fun reset() { error = null; restart() }

    /** Envia um evento da pré-visualização para o código interpretado e volta a compor. */
    fun send(fn: Any?, vararg args: Any?) { val i = interp ?: return; execute { i.event(fn, *args) } }
    fun change(block: () -> Unit) = execute(block)

    private fun execute(before: () -> Unit) {
        val i = interp ?: return
        val f = selected?.function ?: run { tree = emptyList(); error = null; return }
        scope.launch {
            val r = withContext(thread) {
                synchronized<Result<Pair<List<UiNode>, List<String>>>>(lock) { try { before(); Result.success(i.compose(f) to i.warnings.toList()) } catch (e: InterpError) { Result.failure(e) } }
            }
            if (interp !== i) return@launch
            r.onSuccess {
                following?.let { (f, p) -> following = null; var n: UiNode? = null; it.first.forEach { r -> r.walk { x, _ -> if (n == null && x.file == f && x.pos == p) n = x } }; inspected = n }
                tree = it.first; warnings = it.second; error = null }.onFailure { error = it as InterpError }
        }
    }

    fun draw(fn: Any?, w: Float, h: Float, density: Float): List<Rec> = synchronized(lock) { try { interp?.draw(fn, w, h, density) ?: emptyList() } catch (_: InterpError) { emptyList() } }

    private companion object {
        /** Um só fio para todos: a galeria de modelos tem um motor por cada ecrã. */
        private val thread = Executors.newSingleThreadExecutor { r -> Thread(null, r, "preview", 64L * 1024 * 1024).apply { isDaemon = true } }.asCoroutineDispatcher()
    }
}
