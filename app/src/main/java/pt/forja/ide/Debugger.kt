package pt.forja.ide

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pt.forja.core.Bookmark
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue

class Variable(val name: String, val type: String, val value: String)
/** Onde a app está parada. [file] é o caminho no projeto. */
class Stop(val file: String?, val name: String, val line: Int, val thread: String, val variables: List<Variable>, val stack: List<String>)
class Recomposition(val name: String, val ran: Int, val skipped: Int)

/**
 * O lado do IDE do depurador. A app chama o [AppLogProvider] e a chamada só volta quando há uma resposta, por isso
 * uma app parada está apenas à espera que [answer] tenha alguma coisa.
 */
object DebugLink {
    var stop by mutableStateOf<Stop?>(null); private set
    var counts by mutableStateOf<List<Recomposition>>(emptyList()); private set
    /** Conta as paragens, para o IDE saltar para a linha também quando volta a parar na mesma. */
    var stops by mutableIntStateOf(0); private set
    /** `com/exemplo/Main.kt:12,…`, como a app os compara. */
    @Volatile var points = ""
    /** Converte o ficheiro que a app conhece no caminho do projeto. */
    @Volatile var locate: (String) -> String? = { null }
    private val answer = LinkedBlockingQueue<String>()
    private val waiting = ConcurrentHashMap<String, LinkedBlockingQueue<Bundle>>()
    private val main = Handler(Looper.getMainLooper())

    private fun accepted(ok: Boolean = true) = Bundle().apply { putBoolean("aceite", ok) }

    /** Corre numa thread do binder. Nulo se [method] não for daqui. */
    fun call(context: Context, pkg: String, expected: Boolean, method: String, b: Bundle?): Bundle? = when (method) {
        "arranque" -> {
            if (expected) { answer.clear(); main.post { stop = null; counts = emptyList() } }
            accepted().apply { putInt("remendo", Patch.files(context, pkg).size); putString("pontos", if (expected) points else "") }
        }
        "espera" -> {
            val q = LinkedBlockingQueue<Bundle>(); waiting.put(pkg, q)?.offer(accepted(false))
            try { b?.getBinder("vida")?.linkToDeath({ waiting.remove(pkg, q); q.offer(accepted(false)); main.post { dead(pkg) } }, 0) } catch (_: android.os.RemoteException) { }
            try { q.take() } catch (_: InterruptedException) { accepted(false) }
        }
        "parou" -> if (!expected || b == null) accepted(false).apply { putString("ordem", "continuar") } else {
            answer.clear()
            val name = b.getString("ficheiro") ?: ""
            val s = Stop(locate(name), name.substringAfterLast('/'), b.getInt("linha"), b.getString("fio") ?: "", b.getString("variaveis").orEmpty().lines().filter { it.isNotEmpty() }.map { l -> l.split('\t').let { Variable(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "" }) } }, b.getString("pilha").orEmpty().lines().filter { it.isNotEmpty() })
            main.post { stop = s; stops++ }
            val o = try { answer.take() } catch (_: InterruptedException) { "continuar" }
            main.post { if (stop === s) stop = null }
            accepted().apply { putString("ordem", o); putString("pontos", points) }
        }
        "recomposicoes" -> {
            if (expected) { val l = b?.getString("texto").orEmpty().lines().mapNotNull { x -> x.split('\t').let { if (it.size == 3) Recomposition(it[0], it[1].toInt(), it[2].toInt()) else null } }.sortedByDescending { it.ran }; main.post { counts = l } }
            accepted()
        }
        else -> null
    }

    fun order(o: String) { if (stop != null) { stop = null; answer.offer(o) } }
    /** Ao fechar o projeto, uma app parada não pode ficar presa. */
    fun release() { points = ""; if (stop != null) order("continuar"); counts = emptyList() }
    /** Envia os pontos de paragem à app que já está a correr. */
    fun send(pkg: String) { waiting.remove(pkg)?.offer(accepted().apply { putString("pontos", points) }) }

    private var onDeath: Pair<String, () -> Unit>? = null
    private fun dead(pkg: String) {
        // a chamada de uma app que morreu parada continuava à espera e ficava com a resposta seguinte
        if (stop != null) { stop = null; answer.offer("continuar") }
        onDeath?.takeIf { it.first == pkg }?.let { onDeath = null; it.second() } }
    /** Pede à app que termine e chama [then] depois. Se ela estiver congelada pelo Android, é preciso abri-la para receber a ordem. */
    fun restart(pkg: String, then: () -> Unit) {
        answer.offer("continuar")
        val q = waiting.remove(pkg) ?: run { then(); return }
        onDeath = pkg to then
        q.offer(accepted().apply { putString("ordem", "reiniciar") })
        main.postDelayed({ if (onDeath != null) then() }, 800)
        main.postDelayed({ onDeath = null }, 6000)
    }
}

/** Código novo para uma app já instalada, que ela vai buscar ao arrancar. */
object Patch {
    private fun dir(c: Context, pkg: String) = File(c.filesDir, "remendos/" + pkg.filter { it.isLetterOrDigit() || it == '.' || it == '_' })
    private fun installed(c: Context, pkg: String): Long = try { c.packageManager.getPackageInfo(pkg, 0).lastUpdateTime } catch (_: android.content.pm.PackageManager.NameNotFoundException) { 0 }
    private fun key(c: Context, pkg: String) = File(dir(c, pkg), "instalado")

    /** Os ficheiros a aplicar. Nenhum se a app foi reinstalada entretanto por outro lado. */
    fun files(c: Context, pkg: String): List<File> = if (marker(c, pkg) == null) emptyList() else dir(c, pkg).listFiles().orEmpty().filter { it.extension == "dex" }.sortedBy { it.name }
    /** O que identifica tudo o que está instalado menos o código do projeto. */
    fun marker(c: Context, pkg: String): String? = key(c, pkg).takeIf { it.isFile }?.readText()?.split(' ')?.takeIf { it.size == 2 && it[0] == "${installed(c, pkg)}" && it[0] != "0" }?.get(1)
    fun installed(c: Context, pkg: String, marker: String) { dir(c, pkg).let { it.deleteRecursively(); it.mkdirs() }; key(c, pkg).writeText("${installed(c, pkg)} $marker") }
    fun put(c: Context, pkg: String, dex: List<File>) {
        val d = dir(c, pkg); d.listFiles().orEmpty().filter { it.extension == "dex" }.forEach { it.delete() }
        dex.forEachIndexed { i, f -> f.copyTo(File(d, "%03d.dex".format(i)), true) }
    }
}

/** Pontos de paragem do projeto. Seguem o texto da linha quando se edita. */
class Breakpoints(private val vm: IdeViewModel) {
    var list by mutableStateOf<List<Bookmark>>(emptyList()); private set
    private fun file() = vm.project?.let { File(it.root, ".forja/paragens.json") }

    fun opened() {
        list = try { Bookmark.read(file()!!.readText()) } catch (_: Exception) { emptyList() }
        DebugLink.locate = { n -> vm.allTexts.keys.firstOrNull { name(it, vm.allTexts[it] ?: "") == n } }
        sync()
    }
    private fun name(path: String, text: String): String? = if (!path.endsWith(".kt") && !path.endsWith(".java")) null else (Regex("(?m)^\\s*package\\s+([\\w.]+)").find(text)?.groupValues?.get(1)?.replace('.', '/')?.plus("/") ?: "") + path.substringAfterLast('/')

    fun lines(f: OpenFile): Set<Int> = list.filter { it.file == f.path }.mapNotNull { it.locate(f.value.text) }.toSet()
    fun toggle(f: OpenFile, line: Int) {
        if ((!f.path.endsWith(".kt") && !f.path.endsWith(".java")) || "/main/" !in f.path) return
        val text = f.value.text.split('\n').getOrNull(line - 1)?.trim() ?: return
        val old = list.firstOrNull { it.file == f.path && it.locate(f.value.text) == line }
        if (old == null && (text.isEmpty() || text.startsWith("//") || text.startsWith("import ") || text.startsWith("package ") || text == "}")) { vm.message = tr(R.string.there_is_nothing_to_stop_at_on); return }
        list = if (old != null) list - old else list + Bookmark(f.path, line, text)
        try { file()?.let { it.parentFile?.mkdirs(); it.writeText(Bookmark.write(list)) } } catch (e: java.io.IOException) { vm.message = tr(R.string.could_not_save, e.message) }
        sync(); vm.appId?.let { DebugLink.send(it) }
        if (old == null && list.size == 1) vm.message = tr(R.string.breakpoint_on_line_build_to_use_it, line)
    }
    fun remove(b: Bookmark) { list = list - b; try { file()?.writeText(Bookmark.write(list)) } catch (_: java.io.IOException) { }; sync(); vm.appId?.let { DebugLink.send(it) } }
    /** As linhas valem para o código compilado, que é o de agora: chamar antes de compilar. */
    fun sync() { DebugLink.points = list.mapNotNull { b -> val t = vm.allTexts[b.file] ?: return@mapNotNull null; val l = b.locate(t) ?: return@mapNotNull null; name(b.file, t)?.let { "$it:$l" } }.joinToString(",") }
}

@Composable
fun DebugPanel(vm: IdeViewModel) {
    val s = DebugLink.stop; val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (s != null) { Button(onClick = { vm.debug("continuar") }) { Text(tr(R.string.continue_label)) }; TextButton(onClick = { vm.debug("seguinte") }) { Text(tr(R.string.step_over)) }; TextButton(onClick = { vm.debug("entrar") }) { Text(tr(R.string.step_into)) }; TextButton(onClick = { vm.debug("sair") }) { Text(tr(R.string.step_out)) } }
            else { FilterChip(selected = vm.counting, onClick = { vm.counting = !vm.counting }, label = { Text(tr(R.string.count_recompositions)) }); TextButton(onClick = { vm.build() }, enabled = vm.phase != BuildPhase.RUNNING) { Text(tr(R.string.build_and_debug)) } }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (s != null) {
                item { Text(tr(R.string.line_x, s.name, s.line, s.thread), Modifier.fillMaxWidth().clickable { s.file?.let { vm.openFile(it, s.line) } }.background(cs.tertiaryContainer).padding(horizontal = 12.dp, vertical = 8.dp), color = cs.onTertiaryContainer, style = MaterialTheme.typography.titleSmall) }
                items(s.variables) { v -> SelectionContainer { Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) { Text(v.name + if (v.type.isEmpty()) "" else ": ${v.type}", style = MaterialTheme.typography.labelMedium, color = cs.primary); Text(v.value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } }
                item { Text(tr(R.string.how_it_got_here), Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall) }
                items(s.stack) { l -> val mine = remember(l) { vm.logTarget(l) != null }; Text(l, Modifier.fillMaxWidth().clickable(enabled = mine) { vm.openFromLog(l) }.padding(horizontal = 12.dp, vertical = if (mine) 6.dp else 1.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = if (mine) cs.primary else cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            } else {
                if (DebugLink.counts.isNotEmpty()) {
                    item { Text(tr(R.string.recompositions), Modifier.padding(start = 12.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall) }
                    items(DebugLink.counts) { c -> Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) { Text(c.name, Modifier.weight(1f), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall); Text("${c.ran}×", color = if (c.ran > 50) cs.error else cs.onSurface, style = MaterialTheme.typography.bodySmall); Text(tr(R.string.skipped_x, c.skipped), color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) } }
                }
                item { Text(if (vm.breakpoints.list.isEmpty()) tr(R.string.tap_a_line_number_to_make_the) else tr(R.string.breakpoints), Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp), style = MaterialTheme.typography.titleSmall) }
                items(vm.breakpoints.list) { b -> Line(b.text, tr(R.string.line_x_2, b.file.substringAfterLast('/'), vm.allTexts[b.file]?.let { b.locate(it) } ?: b.line), end = { TextButton(onClick = { vm.breakpoints.remove(b) }) { Text(tr(R.string.remove)) } }) { vm.openFile(b.file, vm.allTexts[b.file]?.let { b.locate(it) } ?: b.line) } }
            }
        }
    }
}
