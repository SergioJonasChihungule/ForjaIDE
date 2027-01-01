package pt.forja.ide

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Linhas numeradas que seguem o fim enquanto o utilizador não subir. */
@Composable
private fun Lines(vm: IdeViewModel, lines: List<String>, modifier: Modifier) {
    val state = rememberLazyListState()
    val atEnd by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.lastOrNull()?.let { it.index >= state.layoutInfo.totalItemsCount - 3 } ?: true } }
    LaunchedEffect(lines.size) { if (atEnd && lines.isNotEmpty()) state.scrollToItem(lines.size - 1) }
    LazyColumn(modifier, state = state) {
        itemsIndexed(lines) { i, l ->
            Row(Modifier.fillMaxWidth().clickable { vm.openFromLog(l) }.padding(horizontal = 8.dp)) {
                Text("${i + 1}", Modifier.width(30.dp).padding(end = 6.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.End)
                Text(l, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = tone(l))
            }
        }
    }
}

@Composable
private fun tone(l: String) = when {
    l.startsWith("e: ") || "error:" in l || l.startsWith("ERRO") || l.startsWith("A COMPILAÇÃO FALHOU") || l.startsWith("NÃO INSTALADO") -> MaterialTheme.colorScheme.error
    l.startsWith("w: ") -> MaterialTheme.colorScheme.secondary
    l.startsWith("COMPILADO COM") || l.startsWith("Instalado") || l.startsWith("——") -> MaterialTheme.colorScheme.primary
    l.endsWith("SEM ALTERAÇÕES") -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.onSurface
}

@Composable
fun BuildPanel(vm: IdeViewModel) {
    val ctx = LocalContext.current
    val r = vm.result
    Column(Modifier.fillMaxSize()) {
        if (vm.output.isEmpty() && vm.buildStatus.isEmpty()) Text("O botão de compilar gera o APK neste telemóvel e instala-o. Só usa a Internet para descarregar bibliotecas que ainda faltem.", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (vm.output.isEmpty() && vm.buildStatus.isNotEmpty()) Text(vm.buildStatus, Modifier.padding(12.dp), color = if (vm.phase == BuildPhase.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        Lines(vm, vm.output.ifEmpty { if (r != null && !r.success) r.log.lines().takeLast(1500) else vm.steps.map { (if (it.conclusion == "success") "✓ " else if (it.conclusion == "failure") "✗ " else "… ") + it.name } }, Modifier.weight(1f).fillMaxWidth())
        if (r != null && !r.success && vm.buildProblems.isNotEmpty()) TextButton(onClick = { vm.panel = Panel.PROBLEMS }) { Text("Ver problemas e correções") }
        if (vm.noEngine || r != null && (r.success || r.url.isNotEmpty())) Row {
            // noutro projeto, o GitHub compilaria esse projeto e não a Forja
            if (vm.noEngine) { if (vm.appId == ctx.packageName) TextButton(onClick = { vm.installFromGitHub() }) { Text("Instalar a versão do GitHub") } else TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Tools.APKS))) }) { Text("Ver os APK da Forja no GitHub") } }
            else if (r == null) Unit
            else if (r.apk != null) TextButton(onClick = { vm.install() }, enabled = !vm.deploying) { Text("Instalar outra vez") }
            else if (r.success) TextButton(onClick = { vm.makeApk() }, enabled = !vm.deploying) { Text("Gerar APK") }
            if (r != null && r.url.isNotEmpty()) TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url))) }) { Text("Ver no GitHub") }
        }
    }
}
