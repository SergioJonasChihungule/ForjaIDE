package pt.forja.ide

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import pt.forja.core.AppConfig
import pt.forja.core.Assistant
import pt.forja.core.Gradle
import pt.forja.core.Library
import pt.forja.core.Recipe
import pt.forja.core.UiNode
import pt.forja.core.Visual

internal fun workIcon(t: Tool): ImageVector = when (t) { Tool.LIBRARIES -> Icons.AutoMirrored.Filled.LibraryBooks; Tool.TESTS -> Icons.Default.TaskAlt; Tool.GIT -> Icons.Default.AccountTree; else -> Icons.Default.AutoAwesome }
internal val GREEN = Color(0xFF4CAF7A)

@Composable private fun Head(s: String) = Text(s, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
@Composable internal fun Progress(w: Workbench) { if (w.busy && w.progress.isNotEmpty()) Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { Small(w.progress) } }

// ---- bibliotecas ----

@Composable
internal fun LibrariesPage(vm: IdeViewModel) {
    val w = vm.studio.work
    var q by remember { mutableStateOf("") }
    val texts = vm.allTexts
    val deps = remember(texts[AppConfig.GRADLE]) { Gradle.dependencies(texts[AppConfig.GRADLE] ?: "", texts["gradle/libs.versions.toml"]?.let { Gradle.catalog(it) } ?: Gradle.Catalog.EMPTY) }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = q, onValueChange = { q = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("Procurar no Maven") }, placeholder = { Text("coil, ou androidx.camera") })
            IconButton(onClick = { w.search(q) }, enabled = q.trim().length > 2 && !w.busy) { Icon(Icons.Default.Search, "Procurar") }
        }
        if (w.missing && !w.busy) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Small("Há bibliotecas por descarregar. Depois disso ficam disponíveis sem Internet.") }; TextButton(onClick = { w.download() }) { Text("Descarregar") }
        }
        Progress(w)
        LazyColumn(Modifier.fillMaxSize()) {
            w.found?.let { l ->
                item { Head(if (l.isEmpty()) "Sem resultados" else "Resultados") }
                items(l) { f -> Line("${f.name} ${f.version}", f.group, end = { TextButton(onClick = { w.add(f, "ksp") }, enabled = !w.busy) { Text("KSP") }; TextButton(onClick = { w.add(f, "implementation") }, enabled = !w.busy) { Text("Juntar") } }) { } }
                item { Box(Modifier.padding(horizontal = 16.dp)) { Small("A versão mais recente pode pedir um Kotlin mais novo do que o ${Gradle.KOTLIN} da Forja. Se não compilar, escolhe uma anterior em app/build.gradle.kts.") } }
            }
            Recipe.ALL.groupBy { it.group }.forEach { (g, l) ->
                item(key = g) { Head(g) }
                items(l, key = { it.title }) { r ->
                    val on = remember(texts[AppConfig.GRADLE]) { r.applied(texts) }
                    Line(r.title, r.about, end = { if (on) Text("No projeto", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.labelMedium, color = GREEN) else TextButton(onClick = { w.add(r) }, enabled = !w.busy) { Text("Juntar") } }) { }
                }
            }
            item(key = "proj") { Head("Neste projeto") }
            items(deps) { d -> Line(d.name + (d.version?.let { " $it" } ?: ""), "${d.config}, ${d.group}", end = { IconButton(onClick = { w.remove(d) }, enabled = !w.busy) { Icon(Icons.Default.Delete, "Tirar ${d.name}") } }) { } }
        }
    }
}

// ---- testes ----

@Composable
internal fun TestsPage(vm: IdeViewModel) {
    val w = vm.studio.work; val l = w.tests
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { w.test() }, enabled = !w.busy && vm.phase != BuildPhase.RUNNING) { Text("Correr todos") }
            if (w.busy) { OutlinedButton(onClick = { vm.cancelBuild() }) { Text("Parar") }; Small(vm.buildStatus) }
            else if (l.isNotEmpty()) { val bad = l.count { it.result == "falhou" }; Text(if (bad == 0) "${l.size} passaram" else "$bad de ${l.size} falharam", color = if (bad == 0) GREEN else MaterialTheme.colorScheme.error) }
        }
        if (l.isEmpty() && !w.busy) Box(Modifier.padding(16.dp)) { Small("Corre os testes de src/test neste telemóvel, com JUnit 4. Junta o JUnit em Bibliotecas e cria um teste com o + da pasta src/test/java.") }
        LazyColumn(Modifier.fillMaxSize()) {
            items(l) { t ->
                val color = when (t.result) { "ok" -> GREEN; "falhou" -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.onSurfaceVariant }
                Line(t.method.ifEmpty { t.cls.substringAfterLast('.') }, (if (t.result == "falhou") t.message.lines().first() + " · " else if (t.result == "saltado") "Saltado · " else "") + t.cls.substringAfterLast('.') + " · ${t.ms} ms", color, end = {
                    IconButton(onClick = { w.test(t.cls + if (t.method.isEmpty()) "" else "#" + t.method) }, enabled = !w.busy) { Icon(Icons.Default.PlayArrow, "Correr ${t.method}") }
                }) { w.openTest(t) }
            }
        }
    }
}

// ---- assistente ----

@Composable
internal fun AssistantPage(vm: IdeViewModel) {
    val w = vm.studio.work; val cs = MaterialTheme.colorScheme; val ctx = LocalContext.current
    var key by remember { mutableStateOf(vm.store.aiKey != null) }
    var model by remember { mutableStateOf(vm.store.model) }
    var text by remember { mutableStateOf("") }
    if (!key) {
        var k by remember { mutableStateOf("") }
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("O assistente usa a API da Anthropic com a tua própria chave. Cada pergunta é cobrada na tua conta.")
            Text("Ao perguntar, são enviados para a Anthropic o código do projeto, os erros e o fim da última compilação falhada. Nada é enviado sem perguntares.")
            TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.anthropic.com/settings/keys"))) }) { Text("Criar uma chave") }
            Password(k, "Chave da API") { k = it.trim() }
            Button(onClick = { vm.store.aiKey = k; key = true }, enabled = k.length > 20) { Text("Guardar neste telemóvel") }
            Small("A chave fica cifrada no telemóvel e só é enviada para api.anthropic.com.")
        }
        return
    }
    val state = rememberLazyListState()
    LaunchedEffect(w.turns.size, w.thinking, w.unanswered) { val n = w.turns.size; if (n > 0) state.animateScrollToItem(if (w.thinking || w.unanswered != null) n else n - 1) }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Assistant.MODELS.forEach { (id, n) -> FilterChip(selected = model == id, onClick = { model = id; vm.store.model = id }, label = { Text(n.substringBefore(',')) }) }
            TextButton(onClick = { vm.store.aiKey = null; key = false }) { Text("Apagar chave") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (w.turns.isEmpty()) items(listOf("Explica os erros atuais e corrige-os", "Explica o que faz o ficheiro aberto", "Cria um ecrã de definições e liga-o à navegação")) { s -> OutlinedButton(onClick = { w.ask(s) }, modifier = Modifier.fillMaxWidth()) { Text(s) } }
            items(w.turns) { t ->
                val files = remember(t) { if (t.user) emptyList() else Assistant.proposals(t.text) }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (t.user) cs.primaryContainer else cs.surfaceContainer).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectionContainer { Text(if (t.user) t.text else Assistant.prose(t.text), color = if (t.user) cs.onPrimaryContainer else cs.onSurface, style = MaterialTheme.typography.bodyMedium) }
                    files.forEach { f ->
                        val old = vm.allTexts[f.path]
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(f.path.substringAfterLast('/'), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge); Small(if (old == null) "novo" else if (old == f.code) "aplicado" else "${old.lines().size} → ${f.code.trimEnd().lines().size} linhas") }
                    }
                    if (files.any { vm.allTexts[it.path] != it.code }) Button(onClick = { w.apply(files) }, enabled = !w.busy) { Text(if (files.size == 1) "Aplicar alteração" else "Aplicar ${files.size} ficheiros") }
                }
            }
            if (w.thinking) item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainer).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (w.live.isBlank()) Small("A pensar…") else Text(remember(w.live) { Assistant.partial(w.live) }, color = cs.onSurface, style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            w.unanswered?.let { why ->
                item {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cs.errorContainer).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SelectionContainer { Text(why, color = cs.onErrorContainer, style = MaterialTheme.typography.bodyMedium) }
                        Button(onClick = { w.retry() }) { Text("Tentar de novo") }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.weight(1f), maxLines = 5, placeholder = { Text("Pergunta ou pede uma mudança") })
            if (w.thinking) IconButton(onClick = { w.stop() }) { Icon(Icons.Default.Stop, "Parar") } else IconButton(onClick = { w.ask(text); text = "" }, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Enviar") }
        }
    }
}

// ---- edição visual ----

private val COLORS = listOf("primary", "secondary", "tertiary", "error", "onSurface", "onSurfaceVariant", "surfaceVariant", "primaryContainer", "secondaryContainer", "tertiaryContainer")
private const val THEME = "androidx.compose.material3.MaterialTheme"
private const val L = "androidx.compose.foundation.layout."

/** Controlos para o elemento escolhido na pré-visualização. Cada toque muda o código. */
@Composable
internal fun VisualEditor(vm: IdeViewModel, n: UiNode) {
    val s = vm.allTexts[n.file] ?: return
    val c = remember(s, n.pos) { Visual.call(s, n.pos) }
    if (c == null || c.name != n.name) return
    val params = Library.COMPOSABLES[n.name].orEmpty()
    fun put(p: String, code: String?, vararg i: String) = vm.visual(n.file, n.pos, { Visual.set(it, n.pos, p, code, i.toList()) })
    fun mod(op: String, a: String?, vararg i: String) = vm.visual(n.file, n.pos, { Visual.modifier(it, n.pos, op, a, i.toList()) })
    Column(Modifier.heightIn(max = 230.dp).verticalScroll(rememberScrollState())) {
        // em cima: num ecrã pequeno, o resto só se vê deslocando
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            fun move(by: Int) { var to = n.pos; vm.visual(n.file, n.pos, { t -> Visual.move(t, n.pos, by)?.let { to = it.second; it.first } }, { to }) }
            TextButton(onClick = { move(-1) }) { Text("Subir") }; TextButton(onClick = { move(1) }) { Text("Descer") }
            TextButton(onClick = { vm.visual(n.file, n.pos, { Visual.duplicate(it, n.pos) }) }) { Text("Duplicar") }
            TextButton(onClick = { vm.visual(n.file, n.pos, { Visual.delete(it, n.pos) }, { -1 }) }) { Text("Apagar", color = MaterialTheme.colorScheme.error) }
        }
        if ("text" in params) Visual.literal(Visual.get(s, n.pos, "text"))?.let { t ->
            var v by remember(n.pos, t) { mutableStateOf(t) }
            Row(verticalAlignment = Alignment.CenterVertically) { OutlinedTextField(value = v, onValueChange = { v = it }, modifier = Modifier.weight(1f), label = { Text("Texto") }, maxLines = 3); TextButton(onClick = { put("text", Visual.quote(v)) }, enabled = v != t) { Text("Mudar") } }
        }
        if ("fontSize" in params) Stepper("Letra", Visual.number(Visual.get(s, n.pos, "fontSize")), 16f, 1f, 6f) { put("fontSize", it?.let { x -> "$x.sp" }, Visual.SP) }
        if ("modifier" in params) {
            fun size(label: String, op: String, start: Float, step: Float = 4f) = Triple(label, op, start to step)
            (if (n.name == "Spacer") listOf(size("Altura", "height", 8f), size("Largura", "width", 8f)) else listOf(size("Margem", "padding", 8f), size("Altura", "height", 56f, 8f), size("Largura", "width", 120f, 8f))).forEach { (label, op, x) ->
                val now = Visual.modifierArgs(s, n.pos, op)
                // padding(horizontal = …) e outras formas ficam para o código
                if (now == null || Visual.number(now) != null) Stepper(label, Visual.number(now), x.first, x.second, 0f) { mod(op, it?.let { v -> "$v.dp" }, L + op, Visual.DP) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, op) in listOf("Largura toda" to "fillMaxWidth", "Altura toda" to "fillMaxHeight")) { val on = Visual.modifierArgs(s, n.pos, op) != null; FilterChip(selected = on, onClick = { mod(op, if (on) null else "", L + op) }, label = { Text(label) }) }
            }
        }
        val color = listOf("color", "tint", "containerColor").firstOrNull { it in params }
        val back = color == null && n.name in setOf("Column", "Row", "Box", "LazyColumn", "LazyRow", "FlowRow")
        if (color != null || back) Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Small(if (back) "Fundo" else "Cor")
            val now = if (back) Visual.modifierArgs(s, n.pos, "background") else Visual.get(s, n.pos, color!!)
            COLORS.forEach { k ->
                val code = "MaterialTheme.colorScheme.$k"
                Box(Modifier.size(32.dp).clip(CircleShape).background(shade(k)).border(if (now == code) 3.dp else 1.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable(onClickLabel = k) { if (back) mod("background", code, "androidx.compose.foundation.background", THEME) else put(color!!, code, THEME) })
            }
            if (now != null) TextButton(onClick = { if (back) mod("background", null) else put(color!!, null) }) { Text("Tirar") }
        }
    }
}

@Composable
private fun shade(n: String): Color = MaterialTheme.colorScheme.run {
    when (n) { "primary" -> primary; "secondary" -> secondary; "tertiary" -> tertiary; "error" -> error; "onSurface" -> onSurface; "onSurfaceVariant" -> onSurfaceVariant; "surfaceVariant" -> surfaceVariant; "primaryContainer" -> primaryContainer; "secondaryContainer" -> secondaryContainer; else -> tertiaryContainer }
}

@Composable
private fun Stepper(label: String, value: Float?, start: Float, step: Float, min: Float, on: (String?) -> Unit) {
    fun t(f: Float) = if (f % 1f == 0f) "${f.toInt()}" else "$f"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(72.dp), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { on(t((value!! - step).coerceAtLeast(min))) }, enabled = value != null && value > min) { Text("−") }
        Text(value?.let { t(it) } ?: "auto", Modifier.widthIn(min = 36.dp), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { on(t(value?.plus(step) ?: start)) }) { Text("+") }
        if (value != null) TextButton(onClick = { on(null) }) { Text("Tirar") }
    }
}
