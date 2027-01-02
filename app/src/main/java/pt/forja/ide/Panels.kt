package pt.forja.ide

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/** Uma linha maior do que isto é cortada no painel: o Compose não mede larguras sem fim. */
private const val LONGEST = 2000

/** O texto de uma linha tal como se desenha: numa só linha, com as tabulações em espaços. */
private fun shown(l: String) = l.replace("\t", "    ").let { if (it.length > LONGEST) it.take(LONGEST) + "…" else it }

/** Colunas que o texto ocupa. Os símbolos podem vir de outro tipo de letra, mais largo. */
private fun columns(l: String) = shown(l).sumOf { c -> if (c.code < 0x2000) 1L else 2L }.toInt()

/**
 * Linhas numeradas que seguem o fim enquanto o utilizador não subir. Nenhuma quebra: deslizam todas juntas
 * para o lado e o número fica sempre à vista.
 */
@Composable
private fun Lines(vm: IdeViewModel, lines: List<String>, modifier: Modifier) {
    val state = rememberLazyListState()
    val side = rememberScrollState()
    val atEnd by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.lastOrNull()?.let { it.index >= state.layoutInfo.totalItemsCount - 3 } ?: true } }
    LaunchedEffect(lines.size) { if (atEnd && lines.isNotEmpty()) state.scrollToItem(lines.size - 1) }
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    val measurer = rememberTextMeasurer()
    val letter = with(LocalDensity.current) { remember(measurer, style, this) { measurer.measure("0".repeat(100), style, softWrap = false).size.width / 100f }.toDp() }
    val gutter = letter * maxOf(3, "${lines.size}".length) + 14.dp
    BoxWithConstraints(modifier) {
        // a largura é a da linha mais comprida de todas, e não só das que se veem: assim não muda ao subir e descer
        val width = maxOf(maxWidth, gutter + letter * (lines.maxOfOrNull { columns(it) } ?: 0) + 24.dp)
        LazyColumn(Modifier.fillMaxHeight().horizontalScroll(side).width(width), state = state) {
            itemsIndexed(lines) { i, l ->
                Box(Modifier.fillMaxWidth().clickable { vm.openFromLog(l) }) {
                    Text(shown(l), Modifier.padding(start = gutter), style = style, color = tone(l), softWrap = false)
                    Text("${i + 1}", Modifier.offset { IntOffset(side.value, 0) }.width(gutter).background(MaterialTheme.colorScheme.surfaceContainer).padding(end = 6.dp), style = style, color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.End, softWrap = false)
                }
            }
        }
    }
}

/** O princípio de uma linha escrita pela Forja, até ao primeiro valor: serve em qualquer língua. */
private fun start(text: Int) = tr(text).substringBefore('%')

@Composable
private fun tone(l: String) = when {
    l.startsWith("e: ") || "error:" in l || l.startsWith("ERRO") || l.startsWith(start(R.string.build_failed_in_s)) -> MaterialTheme.colorScheme.error
    l.startsWith("w: ") -> MaterialTheme.colorScheme.secondary
    l.startsWith(start(R.string.build_successful_in_s)) || l.startsWith(start(R.string.installed_x)) || l.startsWith("——") -> MaterialTheme.colorScheme.primary
    l.endsWith(tr(R.string.up_to_date_2)) -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.onSurface
}

@Composable
fun BuildPanel(vm: IdeViewModel) {
    val ctx = LocalContext.current
    val r = vm.result
    Column(Modifier.fillMaxSize()) {
        if (vm.output.isEmpty() && vm.buildStatus.isEmpty()) Text(tr(R.string.the_build_button_generates_the_apk_on), Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (vm.output.isEmpty() && vm.buildStatus.isNotEmpty()) Text(vm.buildStatus, Modifier.padding(12.dp), color = if (vm.phase == BuildPhase.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        Lines(vm, vm.output.ifEmpty { if (r != null && !r.success) r.log.lines().takeLast(1500) else vm.steps.map { (if (it.conclusion == "success") "✓ " else if (it.conclusion == "failure") "✗ " else "… ") + it.name } }, Modifier.weight(1f).fillMaxWidth())
        if (r != null && !r.success && vm.buildProblems.isNotEmpty()) TextButton(onClick = { vm.panel = Panel.PROBLEMS }) { Text(tr(R.string.view_problems_and_fixes)) }
        if (vm.noEngine || r != null && (r.success || r.url.isNotEmpty())) Row {
            // noutro projeto, o GitHub compilaria esse projeto e não a Forja
            if (vm.noEngine) { if (vm.appId == ctx.packageName) TextButton(onClick = { vm.installFromGitHub() }) { Text(tr(R.string.install_the_github_version)) } else TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Tools.APKS))) }) { Text(tr(R.string.see_the_forja_apks_on_github)) } }
            else if (r == null) Unit
            else if (r.apk != null) TextButton(onClick = { vm.install() }, enabled = !vm.deploying) { Text(tr(R.string.install_again)) }
            else if (r.success) TextButton(onClick = { vm.makeApk() }, enabled = !vm.deploying) { Text(tr(R.string.generate_apk)) }
            if (r != null && r.url.isNotEmpty()) TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url))) }) { Text(tr(R.string.view_on_github)) }
        }
    }
}
