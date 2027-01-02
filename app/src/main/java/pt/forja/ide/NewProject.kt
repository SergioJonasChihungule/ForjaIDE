package pt.forja.ide

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pt.forja.core.ProjectIndex
import pt.forja.core.Templates

/** Um motor de pré-visualização por modelo, guardado enquanto a galeria estiver aberta. */
private class Gallery(private val scope: CoroutineScope) {
    private val engines = HashMap<String, PreviewEngine>()
    fun engine(t: Templates.Template) = engines.getOrPut(t.id) { PreviewEngine(scope) {} }
}

/** Escolher um ecrã de partida, experimentá-lo e dar nome ao projeto. */
@Composable
fun NewProjectScreen(onClose: () -> Unit, onCreate: (String, String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    val gallery = remember { Gallery(scope) }
    val grids = Templates.Group.entries.associateWith { rememberLazyGridState() }
    var group by rememberSaveable { mutableStateOf(Templates.Group.COMPOSE) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler { if (chosen != null) chosen = null else onClose() }
    val t = chosen?.let { Templates.find(it) }
    if (t != null) { Details(t, gallery.engine(t), { chosen = null }) { n, k -> onCreate(n, k, t.id) }; return }
    Column(Modifier.fillMaxSize()) {
        Header(tr(R.string.choose_a_template), onClose)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Templates.Group.entries.forEachIndexed { i, g -> SegmentedButton(selected = group == g, onClick = { group = g }, shape = SegmentedButtonDefaults.itemShape(i, Templates.Group.entries.size)) { Text(g.title) } }
        }
        key(group) {
            LazyVerticalGrid(
                // cabem dois cartões por fila mesmo num ecrã de 320 dp
                GridCells.Adaptive(132.dp), Modifier.weight(1f), state = grids.getValue(group), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) { Text(group.about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(Templates.ALL.filter { it.group == group }, key = { it.id }) { x -> Tile(x, gallery.engine(x)) { chosen = x.id } }
            }
        }
    }
}

@Composable
private fun Header(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 20.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.back)) }
        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Tile(t: Templates.Template, e: PreviewEngine, go: () -> Unit) {
    OutlinedCard(onClick = go) {
        Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(vertical = 14.dp), contentAlignment = Alignment.Center) { Phone(t, e, 190, go) }
        // as linhas reservadas deixam os cartões de cada fila com a mesma altura
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(t.title, style = MaterialTheme.typography.titleSmall, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(t.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, minLines = 4, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** O ecrã do modelo com [height] dp de altura. Com [onTap] é só uma imagem: o toque não chega aos botões lá dentro. */
@Composable
private fun Phone(t: Templates.Template, e: PreviewEngine, height: Int, onTap: (() -> Unit)?) {
    LaunchedEffect(e) {
        if (e.previews.isEmpty()) e.load(withContext(Dispatchers.Default) { ProjectIndex().also { it.update(Templates.sample(t)) }.files() }, emptyMap(), emptyMap(), null)
    }
    Box(if (onTap != null) Modifier.clearAndSetSemantics { } else Modifier) {
        DeviceScreen(e, height / e.height.toFloat())
        if (onTap != null) Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null, onClick = onTap))
    }
}

@Composable
private fun Details(t: Templates.Template, e: PreviewEngine, onBack: () -> Unit, onCreate: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(tr(R.string.my_app)) }
    var pkg by rememberSaveable { mutableStateOf("com.exemplo.minhaapp") }
    var edited by rememberSaveable { mutableStateOf(false) }
    val valid = Templates.validPackage(pkg.trim())
    val compose = t.group == Templates.Group.COMPOSE
    Column(Modifier.fillMaxSize()) {
        Header(t.title, onBack)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // sem Compose é uma amostra, e uma calculadora que não faz contas só confundia
            Phone(t, e, 400, if (compose) null else { {} })
            Row(Modifier.widthIn(max = 480.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (compose) tr(R.string.it_is_running_tap_the_screen_to) else if (t.console) tr(R.string.runs_in_the_forja_terminal_with_no) else tr(R.string.approximate_image_the_real_screen_uses_andro),
                    Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
                )
                if (compose) IconButton(onClick = { e.toggleDark() }) { Icon(if (e.dark) Icons.Default.LightMode else Icons.Default.DarkMode, if (e.dark) tr(R.string.light_theme) else tr(R.string.dark_theme)) }
            }
            Text(t.description, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                t.learn.forEach { x -> Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) { Text(x, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium) } }
            }
            OutlinedTextField(value = name, onValueChange = { name = it; if (!edited) pkg = packageFor(it) }, modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(), label = { Text(tr(R.string.name)) }, singleLine = true)
            OutlinedTextField(
                value = pkg, onValueChange = { pkg = it; edited = true }, modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(), label = { Text(tr(R.string.package_label)) }, singleLine = true,
                isError = !valid, supportingText = if (valid) null else { { Text(tr(R.string.use_lowercase_letters_and_a_dot_like)) } }
            )
        }
        Button(onClick = { onCreate(name.trim(), pkg.trim()) }, modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), enabled = name.isNotBlank() && valid) { Text(tr(R.string.create_project)) }
    }
}

/** Um pacote possível a partir do nome: sem acentos, espaços nem algarismos à cabeça. */
private fun packageFor(name: String) = "com.exemplo." + java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.trimStart { it.isDigit() }.ifEmpty { "app" }
