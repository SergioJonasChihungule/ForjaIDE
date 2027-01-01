package pt.forja.ide

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** Linhas numeradas que seguem o fim enquanto o utilizador não subir. */
@Composable
private fun Lines(vm: IdeViewModel, lines: List<String>, numbers: Boolean, modifier: Modifier) {
    val state = rememberLazyListState()
    val atEnd by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.lastOrNull()?.let { it.index >= state.layoutInfo.totalItemsCount - 3 } ?: true } }
    LaunchedEffect(lines.size) { if (atEnd && lines.isNotEmpty()) state.scrollToItem(lines.size - 1) }
    LazyColumn(modifier, state = state) {
        itemsIndexed(lines) { i, l ->
            Row(Modifier.fillMaxWidth().clickable { vm.openFromLog(l) }.padding(horizontal = 8.dp)) {
                if (numbers) Text("${i + 1}", Modifier.width(30.dp).padding(end = 6.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.End)
                Text(l, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = tone(l))
            }
        }
    }
}

private val LEVEL = Regex("^\\d\\d-\\d\\d [\\d:.]+\\s+\\d+\\s+\\d+ ([VDIWEF]) ")
private fun level(l: String): Char = LEVEL.find(l)?.groupValues?.get(1)?.first() ?: if (l.startsWith("E ")) 'E' else 'I'

@Composable
private fun tone(l: String) = when {
    l.startsWith("e: ") || "error:" in l || l.startsWith("ERRO") || l.startsWith("A COMPILAÇÃO FALHOU") || level(l) in "EF" -> MaterialTheme.colorScheme.error
    l.startsWith("w: ") || level(l) == 'W' -> MaterialTheme.colorScheme.secondary
    l.startsWith("COMPILADO COM") || l.startsWith("Instalado") || l.startsWith("——") -> MaterialTheme.colorScheme.primary
    l.endsWith("SEM ALTERAÇÕES") || level(l) in "VD" -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.onSurface
}

@Composable
fun BuildPanel(vm: IdeViewModel) {
    val ctx = LocalContext.current
    // com o ecrã desligado o Android pode parar o compilador a meio
    val view = LocalView.current
    DisposableEffect(vm.phase) { view.keepScreenOn = vm.phase == BuildPhase.RUNNING; onDispose { view.keepScreenOn = false } }
    val r = vm.result
    Column(Modifier.fillMaxSize()) {
        if (vm.output.isEmpty() && vm.buildStatus.isEmpty()) Text("O botão de compilar gera o APK neste telemóvel, sem Internet, e instala-o.", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (vm.output.isEmpty() && vm.buildStatus.isNotEmpty()) Text(vm.buildStatus, Modifier.padding(12.dp), color = if (vm.phase == BuildPhase.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        Lines(vm, vm.output.ifEmpty { if (r != null && !r.success) r.log.lines().takeLast(1500) else vm.steps.map { (if (it.conclusion == "success") "✓ " else if (it.conclusion == "failure") "✗ " else "… ") + it.name } }, true, Modifier.weight(1f).fillMaxWidth())
        if (r != null && !r.success && vm.buildProblems.isNotEmpty()) TextButton(onClick = { vm.panel = Panel.PROBLEMS }) { Text("Ver problemas e correções") }
        if (r != null && (r.success || r.url.isNotEmpty())) Row {
            if (r.success) TextButton(onClick = { vm.install() }, enabled = !vm.deploying) { Text("Instalar outra vez") }
            if (r.url.isNotEmpty()) TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url))) }) { Text("Ver no GitHub") }
        }
    }
}

/** Registos da app em desenvolvimento, recebidos diretamente dela, ou o logcat que o Android deixa ver. */
@Composable
fun AppLogPanel(vm: IdeViewModel) {
    var filter by remember { mutableStateOf("") }
    var min by remember { mutableStateOf('V') }
    var system by remember { mutableStateOf(false) }
    val logcat = remember { mutableStateListOf<String>() }
    if (system) LaunchedEffect(Unit) {
        flow {
            val p = ProcessBuilder("logcat", "-v", "threadtime", "-T", "200").redirectErrorStream(true).start()
            try {
                val rd = p.inputStream.bufferedReader(); val batch = ArrayList<String>()
                // sem bloquear: assim a leitura termina quando o painel é fechado
                while (true) { while (rd.ready() && batch.size < 500) batch.add(rd.readLine() ?: break); if (batch.isNotEmpty()) { emit(batch.toList()); batch.clear() }; delay(250) }
            } finally { p.destroy() }
        }.flowOn(Dispatchers.IO).let { fl -> try { fl.collect { b -> logcat.addAll(b); if (logcat.size > 3000) logcat.removeRange(0, logcat.size - 2500) } } catch (e: java.io.IOException) { logcat.add("E Não foi possível ler o logcat: ${e.message}") } }
    }
    val order = "VDIWEF"
    val source = if (system) logcat else AppLog.lines
    val shown = source.filter { (order.indexOf(level(it)) >= order.indexOf(min)) && (filter.isBlank() || it.contains(filter, true)) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = !system, onClick = { system = false }, label = { Text("App") })
            FilterChip(selected = system, onClick = { system = true }, label = { Text("Sistema") })
            listOf('V' to "Tudo", 'I' to "Info", 'W' to "Avisos", 'E' to "Erros").forEach { (c, l) -> FilterChip(selected = min == c, onClick = { min = c }, label = { Text(l) }) }
            IconButton(onClick = { source.clear() }) { Icon(Icons.Default.DeleteSweep, "Limpar os registos") }
        }
        OutlinedTextField(value = filter, onValueChange = { filter = it }, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp), singleLine = true, placeholder = { Text("Filtrar por etiqueta ou texto") })
        if (source.isEmpty()) Text(if (system) "Sem registos." else "Abre a app a partir da Forja para veres aqui os registos dela. Toca numa linha de erro para ir ao código.", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Lines(vm, shown, false, Modifier.weight(1f).fillMaxWidth())
    }
}
