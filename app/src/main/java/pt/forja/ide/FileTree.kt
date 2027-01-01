package pt.forja.ide

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import pt.forja.core.ProjectTree

/** A árvore do projeto. [ProjectTree] decide o que aparece e onde; aqui só se desenha e se trata dos toques. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileTree(vm: IdeViewModel, modifier: Modifier, onOpen: () -> Unit) {
    var view by remember { mutableStateOf(vm.store.treeView) }
    val name = vm.project?.name ?: ""
    val nodes = remember(vm.tree, vm.folders, view, name) { ProjectTree.nodes(view, name, vm.tree, vm.folders) }
    val open = remember(vm.project) { mutableStateListOf<String>() }
    var ready by remember(vm.project) { mutableStateOf(false) }
    /** O que tem de ficar à vista assim que aparecer na árvore: uma pasta nova só lá chega depois de gravada. */
    var wanted by remember(vm.project) { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<ProjectTree.Node?>(null) }
    var action by remember { mutableStateOf<String?>(null) }
    /** Pasta onde se carregou no "+"; vazio é a raiz do projeto. */
    var creating by remember(vm.project) { mutableStateOf<String?>(null) }

    LaunchedEffect(vm.current, view) { wanted = vm.current?.path }
    LaunchedEffect(nodes, wanted) {
        if (!ready && nodes.isNotEmpty()) { open.addAll(ProjectTree.initial(nodes) - open.toSet()); ready = true }
        wanted?.let { w -> ProjectTree.reveal(nodes, w)?.let { l -> open.addAll(l - open.toSet()); wanted = null } }
    }
    val rows = remember(nodes, open.toList()) { ProjectTree.rows(nodes, open.toSet()) }

    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            var menu by remember { mutableStateOf(false) }
            Box(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth().clickable { menu = true }.heightIn(min = 52.dp).padding(start = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(view.label, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Text(name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Default.KeyboardArrowDown, "Mudar a vista", Modifier.padding(start = 4.dp).size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(menu, { menu = false }) {
                    ProjectTree.View.entries.forEach { v ->
                        DropdownMenuItem(
                            text = { Column { Text(v.label, color = if (v == view) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface); Text(v.about, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                            onClick = { menu = false; if (v != view) { view = v; vm.store.treeView = v; ready = false } }
                        )
                    }
                }
            }
            IconButton(onClick = { creating = "" }) { Icon(Icons.Default.Add, "Criar no projeto") }
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f)) {
            items(rows, key = { it.node.key }) { r ->
                val n = r.node
                Box {
                    TreeRow(r, n.key in open, n.path != null && n.path == vm.current?.path,
                        onClick = { if (!n.dir) { vm.openFile(n.path!!); onOpen() } else if (n.key in open) open.remove(n.key) else open.add(n.key) },
                        onLong = { if (n.path != null || n.folder != null) { target = n; action = null } },
                        onAdd = { creating = n.folder })
                    DropdownMenu(target?.key == n.key && action == null, { target = null }) {
                        n.folder?.let { f -> DropdownMenuItem(text = { Text("Criar ficheiro ou pasta") }, onClick = { target = null; creating = f }) }
                        n.also.forEach { f -> DropdownMenuItem(text = { Text("Criar em ${short(f)}") }, onClick = { target = null; creating = f }) }
                        if (n.path != null) {
                            DropdownMenuItem(text = { Text("Mudar nome") }, onClick = { action = "rename" })
                            DropdownMenuItem(text = { Text("Apagar") }, onClick = { action = "delete" })
                        }
                    }
                }
            }
        }
        Text("Toque longo para mais ações", Modifier.padding(12.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    creating?.let { NewDialog(vm, it, onFolder = { f -> wanted = f }, onFile = onOpen) { creating = null } }
    val t = target; val path = t?.path
    val done = { target = null; action = null }
    if (t != null && path != null) when (action) {
        // com.exemplo.app é uma linha só, mas o nome que muda é o da última pasta
        "rename" -> NameDialog("Mudar nome", path.substringAfterLast('/'), "Mudar nome", done) { vm.renameFile(path, it) }
        "delete" -> AlertDialog(
            onDismissRequest = done, title = { Text("Apagar ${path.substringAfterLast('/')}?") },
            text = { Text(path + "\n\n" + if (t.dir) "A pasta e todos os ficheiros lá dentro são apagados." else "O ficheiro é apagado do projeto.") },
            confirmButton = { TextButton(onClick = { vm.deleteFile(path); done() }) { Text("Apagar") } }, dismissButton = { TextButton(onClick = done) { Text("Cancelar") } }
        )
    }
}

/** `src/debug/res` e `src/test/java` só se distinguem pelo caminho; o resto pela última pasta. */
private fun short(f: String) = Regex("src/(\\w+)/(java|kotlin|res|assets|aidl|cpp|jniLibs)$").find(f)?.let { "${it.groupValues[2]} (${it.groupValues[1]})" } ?: f.substringAfterLast('/')

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TreeRow(r: ProjectTree.Row, open: Boolean, selected: Boolean, onClick: () -> Unit, onLong: () -> Unit, onAdd: () -> Unit) {
    val n = r.node; val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().background(if (selected) c.secondaryContainer else c.surfaceContainerLow).combinedClickable(onLongClick = onLong, onClick = onClick)
            .padding(start = (8 + r.depth * 14).dp, end = if (n.folder != null) 2.dp else 8.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        if (n.dir) Icon(if (open) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = c.outline) else Spacer(Modifier.width(18.dp))
        val (icon, tint) = look(n)
        Icon(icon, null, Modifier.padding(start = 2.dp, end = 8.dp).size(18.dp), tint = tint)
        Text(
            buildAnnotatedString {
                append(n.name)
                n.note?.let { withStyle(SpanStyle(color = c.onSurfaceVariant, fontSize = MaterialTheme.typography.labelMedium.fontSize)) { append("  ($it)") } }
            },
            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = c.onSurface,
            fontWeight = if (n.kind == ProjectTree.Kind.MODULE) FontWeight.SemiBold else null
        )
        // um IconButton obrigava a linha a ter 48 dp e a árvore ficava aos saltos
        if (n.folder != null) Box(Modifier.size(46.dp, 40.dp).clip(CircleShape).clickable(onClick = onAdd), contentAlignment = Alignment.Center) { Icon(Icons.Default.Add, "Criar em ${n.name}", Modifier.size(20.dp), tint = c.onSurfaceVariant) }
    }
}

@Composable
private fun look(n: ProjectTree.Node): Pair<ImageVector, Color> {
    val c = MaterialTheme.colorScheme
    return when (n.kind) {
        ProjectTree.Kind.MODULE -> Icons.Default.Smartphone to c.primary
        ProjectTree.Kind.MANIFESTS, ProjectTree.Kind.CODE -> Icons.Default.Folder to c.primary
        ProjectTree.Kind.RES, ProjectTree.Kind.SOURCES -> Icons.Default.Folder to c.tertiary
        ProjectTree.Kind.GRADLE -> Icons.Default.Build to c.secondary
        ProjectTree.Kind.VARIANTS -> Icons.Default.Category to c.tertiary
        ProjectTree.Kind.PACKAGE, ProjectTree.Kind.RES_TYPE, ProjectTree.Kind.OTHERS, ProjectTree.Kind.FOLDER -> Icons.Default.Folder to c.outline
        ProjectTree.Kind.FILE -> fileLook(n.name, n.path.orEmpty())
    }
}

/** O ícone de um ficheiro, igual na árvore e nos separadores. */
@Composable
internal fun fileLook(name: String, path: String): Pair<ImageVector, Color> {
    val c = MaterialTheme.colorScheme
    return when {
        name == "AndroidManifest.xml" -> Icons.Default.Android to c.primary
        name.endsWith(".gradle.kts") || name.endsWith(".gradle") -> Icons.Default.Build to c.secondary
        name in setOf("colors.xml", "themes.xml") -> Icons.Default.Palette to c.tertiary
        else -> when (name.substringAfterLast('.', "").lowercase()) {
            "kt", "kts", "java" -> Icons.Default.Code to c.primary
            "png", "webp", "jpg", "jpeg", "gif", "svg" -> Icons.Default.Image to c.tertiary
            "properties", "pro" -> Icons.Default.Settings to c.outline
            "toml" -> Icons.AutoMirrored.Filled.LibraryBooks to c.secondary
            "sh", "bat" -> Icons.Default.Terminal to c.outline
            "xml" -> (if (listOf("/res/drawable", "/res/mipmap").any { it in path }) Icons.Default.Image else Icons.Default.DataObject) to c.tertiary
            else -> Icons.Default.DataObject to c.outline
        }
    }
}
