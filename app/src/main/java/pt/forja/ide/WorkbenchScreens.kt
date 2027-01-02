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
            OutlinedTextField(value = q, onValueChange = { q = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text(tr(R.string.search_maven)) }, placeholder = { Text(tr(R.string.coil_or_androidx_camera)) })
            IconButton(onClick = { w.search(q) }, enabled = q.trim().length > 2 && !w.busy) { Icon(Icons.Default.Search, tr(R.string.search)) }
        }
        if (w.missing && !w.busy) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Small(tr(R.string.some_libraries_still_have_to_be_downloaded)) }; TextButton(onClick = { w.download() }) { Text(tr(R.string.download)) }
        }
        Progress(w)
        LazyColumn(Modifier.fillMaxSize()) {
            w.found?.let { l ->
                item { Head(if (l.isEmpty()) tr(R.string.no_results_2) else tr(R.string.results)) }
                items(l) { f -> Line("${f.name} ${f.version}", f.group, end = { TextButton(onClick = { w.add(f, "ksp") }, enabled = !w.busy) { Text("KSP") }; TextButton(onClick = { w.add(f, "implementation") }, enabled = !w.busy) { Text(tr(R.string.add)) } }) { } }
                item { Box(Modifier.padding(horizontal = 16.dp)) { Small(tr(R.string.the_latest_version_may_need_a_newer, Gradle.KOTLIN)) } }
            }
            Recipe.ALL.groupBy { it.group }.forEach { (g, l) ->
                item(key = g) { Head(g) }
                items(l, key = { it.title }) { r ->
                    val on = remember(texts[AppConfig.GRADLE]) { r.applied(texts) }
                    Line(r.title, r.about, end = { if (on) Text(tr(R.string.in_the_project_3), Modifier.padding(end = 12.dp), style = MaterialTheme.typography.labelMedium, color = GREEN) else TextButton(onClick = { w.add(r) }, enabled = !w.busy) { Text(tr(R.string.add)) } }) { }
                }
            }
            item(key = "proj") { Head(tr(R.string.in_this_project)) }
            items(deps) { d -> Line(d.name + (d.version?.let { " $it" } ?: ""), "${d.config}, ${d.group}", end = { IconButton(onClick = { w.remove(d) }, enabled = !w.busy) { Icon(Icons.Default.Delete, tr(R.string.remove_x_2, d.name)) } }) { } }
        }
    }
}

// ---- testes ----

@Composable
internal fun TestsPage(vm: IdeViewModel) {
    val w = vm.studio.work; val l = w.tests
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { w.test() }, enabled = !w.busy && vm.phase != BuildPhase.RUNNING) { Text(tr(R.string.run_all)) }
            if (w.busy) { OutlinedButton(onClick = { vm.cancelBuild() }) { Text(tr(R.string.stop)) }; Small(vm.buildStatus) }
            else if (l.isNotEmpty()) { val bad = l.count { it.result == "falhou" }; Text(if (bad == 0) tr(R.string.passed_x, l.size) else tr(R.string.of_failed_x, bad, l.size), color = if (bad == 0) GREEN else MaterialTheme.colorScheme.error) }
        }
        if (l.isEmpty() && !w.busy) Box(Modifier.padding(16.dp)) { Small(tr(R.string.runs_the_tests_in_src_test_on)) }
        LazyColumn(Modifier.fillMaxSize()) {
            items(l) { t ->
                val color = when (t.result) { "ok" -> GREEN; "falhou" -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.onSurfaceVariant }
                Line(t.method.ifEmpty { t.cls.substringAfterLast('.') }, (if (t.result == "falhou") t.message.lines().first() + " · " else if (t.result == "saltado") tr(R.string.skipped) else "") + t.cls.substringAfterLast('.') + " · ${t.ms} ms", color, end = {
                    IconButton(onClick = { w.test(t.cls + if (t.method.isEmpty()) "" else "#" + t.method) }, enabled = !w.busy) { Icon(Icons.Default.PlayArrow, tr(R.string.run_x, t.method)) }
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
            Text(tr(R.string.the_assistant_uses_the_anthropic_api_with))
            Text(tr(R.string.when_you_ask_the_project_code_the))
            TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.anthropic.com/settings/keys"))) }) { Text(tr(R.string.create_a_key)) }
            Password(k, tr(R.string.api_key)) { k = it.trim() }
            Button(onClick = { vm.store.aiKey = k; key = true }, enabled = k.length > 20) { Text(tr(R.string.save_on_this_phone)) }
            Small(tr(R.string.the_key_is_encrypted_on_the_phone))
        }
        return
    }
    val state = rememberLazyListState()
    LaunchedEffect(w.turns.size, w.thinking, w.unanswered) { val n = w.turns.size; if (n > 0) state.animateScrollToItem(if (w.thinking || w.unanswered != null) n else n - 1) }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Assistant.MODELS.forEach { (id, n) -> FilterChip(selected = model == id, onClick = { model = id; vm.store.model = id }, label = { Text(n.substringBefore(',')) }) }
            TextButton(onClick = { vm.store.aiKey = null; key = false }) { Text(tr(R.string.delete_key)) }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (w.turns.isEmpty()) items(listOf(tr(R.string.explain_the_current_errors_and_fix_them), tr(R.string.explain_what_the_open_file_does), tr(R.string.create_a_settings_screen_and_connect_it))) { s -> OutlinedButton(onClick = { w.ask(s) }, modifier = Modifier.fillMaxWidth()) { Text(s) } }
            items(w.turns) { t ->
                val files = remember(t) { if (t.user) emptyList() else Assistant.proposals(t.text) }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (t.user) cs.primaryContainer else cs.surfaceContainer).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectionContainer { Text(if (t.user) t.text else Assistant.prose(t.text), color = if (t.user) cs.onPrimaryContainer else cs.onSurface, style = MaterialTheme.typography.bodyMedium) }
                    files.forEach { f ->
                        val old = vm.allTexts[f.path]
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(f.path.substringAfterLast('/'), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge); Small(if (old == null) tr(R.string.new_label) else if (old == f.code) tr(R.string.applied) else tr(R.string.lines_x, old.lines().size, f.code.trimEnd().lines().size)) }
                    }
                    if (files.any { vm.allTexts[it.path] != it.code }) Button(onClick = { w.apply(files) }, enabled = !w.busy) { Text(if (files.size == 1) tr(R.string.apply_change) else tr(R.string.apply_files_x, files.size)) }
                }
            }
            if (w.thinking) item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainer).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (w.live.isBlank()) Small(tr(R.string.thinking)) else Text(remember(w.live) { Assistant.partial(w.live) }, color = cs.onSurface, style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            w.unanswered?.let { why ->
                item {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cs.errorContainer).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SelectionContainer { Text(why, color = cs.onErrorContainer, style = MaterialTheme.typography.bodyMedium) }
                        Button(onClick = { w.retry() }) { Text(tr(R.string.try_again)) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.weight(1f), maxLines = 5, placeholder = { Text(tr(R.string.ask_or_request_a_change)) })
            if (w.thinking) IconButton(onClick = { w.stop() }) { Icon(Icons.Default.Stop, tr(R.string.stop)) } else IconButton(onClick = { w.ask(text); text = "" }, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, tr(R.string.send)) }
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
            TextButton(onClick = { move(-1) }) { Text(tr(R.string.move_up)) }; TextButton(onClick = { move(1) }) { Text(tr(R.string.move_down)) }
            TextButton(onClick = { vm.visual(n.file, n.pos, { Visual.duplicate(it, n.pos) }) }) { Text(tr(R.string.duplicate)) }
            TextButton(onClick = { vm.visual(n.file, n.pos, { Visual.delete(it, n.pos) }, { -1 }) }) { Text(tr(R.string.delete), color = MaterialTheme.colorScheme.error) }
        }
        if ("text" in params) Visual.literal(Visual.get(s, n.pos, "text"))?.let { t ->
            var v by remember(n.pos, t) { mutableStateOf(t) }
            Row(verticalAlignment = Alignment.CenterVertically) { OutlinedTextField(value = v, onValueChange = { v = it }, modifier = Modifier.weight(1f), label = { Text(tr(R.string.text)) }, maxLines = 3); TextButton(onClick = { put("text", Visual.quote(v)) }, enabled = v != t) { Text(tr(R.string.change)) } }
        }
        if ("fontSize" in params) Stepper(tr(R.string.font_size), Visual.number(Visual.get(s, n.pos, "fontSize")), 16f, 1f, 6f) { put("fontSize", it?.let { x -> "$x.sp" }, Visual.SP) }
        if ("modifier" in params) {
            fun size(label: String, op: String, start: Float, step: Float = 4f) = Triple(label, op, start to step)
            (if (n.name == "Spacer") listOf(size(tr(R.string.height), "height", 8f), size(tr(R.string.width), "width", 8f)) else listOf(size(tr(R.string.padding), "padding", 8f), size(tr(R.string.height), "height", 56f, 8f), size(tr(R.string.width), "width", 120f, 8f))).forEach { (label, op, x) ->
                val now = Visual.modifierArgs(s, n.pos, op)
                // padding(horizontal = …) e outras formas ficam para o código
                if (now == null || Visual.number(now) != null) Stepper(label, Visual.number(now), x.first, x.second, 0f) { mod(op, it?.let { v -> "$v.dp" }, L + op, Visual.DP) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, op) in listOf(tr(R.string.full_width) to "fillMaxWidth", tr(R.string.full_height) to "fillMaxHeight")) { val on = Visual.modifierArgs(s, n.pos, op) != null; FilterChip(selected = on, onClick = { mod(op, if (on) null else "", L + op) }, label = { Text(label) }) }
            }
        }
        val color = listOf("color", "tint", "containerColor").firstOrNull { it in params }
        val back = color == null && n.name in setOf("Column", "Row", "Box", "LazyColumn", "LazyRow", "FlowRow")
        if (color != null || back) Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Small(if (back) tr(R.string.background) else tr(R.string.color))
            val now = if (back) Visual.modifierArgs(s, n.pos, "background") else Visual.get(s, n.pos, color!!)
            COLORS.forEach { k ->
                val code = "MaterialTheme.colorScheme.$k"
                Box(Modifier.size(32.dp).clip(CircleShape).background(shade(k)).border(if (now == code) 3.dp else 1.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable(onClickLabel = k) { if (back) mod("background", code, "androidx.compose.foundation.background", THEME) else put(color!!, code, THEME) })
            }
            if (now != null) TextButton(onClick = { if (back) mod("background", null) else put(color!!, null) }) { Text(tr(R.string.remove)) }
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
        if (value != null) TextButton(onClick = { on(null) }) { Text(tr(R.string.remove)) }
    }
}
