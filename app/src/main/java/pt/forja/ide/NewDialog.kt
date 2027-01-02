package pt.forja.ide

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import pt.forja.core.NewFile
import pt.forja.core.Scaffold as Generator

private enum class Step { ASK, TYPES, NAME, FOLDER }

/** O "+" de uma pasta: pergunta se é ficheiro ou pasta, propõe o que faz sentido ali e mostra o que vai ser criado. */
@Composable
fun NewDialog(vm: IdeViewModel, folder: String, onFolder: (String) -> Unit, onFile: () -> Unit, onClose: () -> Unit) {
    val files = vm.allTexts; val tree = vm.tree
    val place = remember(files, tree, folder) { NewFile.place(files, tree, folder) }
    var step by remember { mutableStateOf(Step.ASK) }
    var option by remember { mutableStateOf<NewFile.Option?>(null) }
    var from by remember { mutableStateOf(Step.ASK) }
    var name by remember { mutableStateOf(TextFieldValue()) }
    fun pick(o: NewFile.Option) {
        // selecionado, para se poder escrever logo por cima
        option = o; from = step; name = NewFile.suggest(files, tree, folder, o).let { TextFieldValue(it, TextRange(0, it.length)) }; step = Step.NAME
    }
    val o = option
    val plan = remember(step, o, name.text, files, tree) { if (step == Step.NAME && o != null) attempt { NewFile.plan(files, tree, folder, o, name.text) } else null }
    val path = remember(step, name.text, vm.folders) { if (step == Step.FOLDER) attempt { NewFile.folderPath(files, vm.folders, folder, name.text) } else null }
    val where = folder.substringAfterLast('/').ifEmpty { vm.project?.name ?: "" }
    AlertDialog(
        onDismissRequest = onClose,
        // por omissão a janela não encolhe com o teclado, e em ecrãs pequenos ele tapava o botão Criar
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false), modifier = Modifier.safeDrawingPadding().padding(horizontal = 24.dp, vertical = 8.dp),
        title = {
            Column {
                Text(when (step) { Step.ASK, Step.TYPES -> tr(R.string.create_in_x, where); Step.NAME -> o?.title ?: ""; Step.FOLDER -> tr(R.string.new_folder_in, where) }, style = MaterialTheme.typography.titleLarge)
                if (folder.isNotEmpty()) Text(Generator.packageOf(folder).ifEmpty { folder }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            when (step) {
                Step.ASK -> Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val no = NewFile.noFolders(folder)
                    Choice(Icons.AutoMirrored.Filled.NoteAdd, tr(R.string.file), if (place.best.isEmpty()) tr(R.string.choose_the_name_and_extension) else tr(R.string.already_with_the_right_structure_for_this)) { if (place.best.isEmpty() && place.more.size == 1) pick(place.more[0]) else step = Step.TYPES }
                    Choice(Icons.Default.CreateNewFolder, tr(R.string.folder), no ?: if (Generator.packageOf(folder).isEmpty()) tr(R.string.inside_x, where) else tr(R.string.a_new_package_inside, where), no == null) { name = TextFieldValue(); step = Step.FOLDER }
                    if (place.best.isNotEmpty()) {
                        Text(tr(R.string.most_used_here), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { place.best.take(4).forEach { x -> AssistChip(onClick = { pick(x) }, label = { Text(x.title) }) } }
                    }
                }
                Step.TYPES -> LazyColumn(Modifier.fillMaxWidth()) {
                    if (place.best.isNotEmpty() && place.more.isNotEmpty()) item { Header(tr(R.string.for_this_folder)) }
                    items(place.best, key = { it.id }) { x -> Type(x) { pick(x) } }
                    if (place.more.isNotEmpty()) item { Header(tr(R.string.others)) }
                    items(place.more, key = { it.id }) { x -> Type(x) { pick(x) } }
                }
                Step.NAME -> Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (o != null && o.fixed == null) Name(name, { name = it }, if (o == NewFile.FREE) tr(R.string.name_with_extension) else tr(R.string.name), plan?.exceptionOrNull()?.message)
                    else plan?.exceptionOrNull()?.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    plan?.getOrNull()?.let { m ->
                        for (p in m.files.keys) {
                            // noutra pasta que não esta, mostra-se o caminho: nada é criado às escondidas
                            val short = if (p in files) p.substringAfterLast('/') else if (folder.isEmpty()) p else p.removePrefix("$folder/")
                            Text((if (p in files) tr(R.string.changes_2) else tr(R.string.creates)) + short, style = MaterialTheme.typography.bodyMedium, color = if (p in files) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                        }
                        Code(m.files[m.open]!!)
                    }
                }
                Step.FOLDER -> Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val l = remember(files, vm.folders) { NewFile.folders(files, vm.folders, folder) }
                    // com sugestões basta um toque: o teclado só abre se se quiser outro nome
                    Name(name, { name = it }, tr(R.string.name), path?.exceptionOrNull()?.message, l.isEmpty())
                    l.forEach { x ->
                        Row(Modifier.fillMaxWidth().clickable { name = TextFieldValue(x.name, TextRange(x.name.length)) }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(x.name, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)); Text(x.about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (step == Step.NAME) TextButton(onClick = { vm.create(folder, o!!, name.text); onClose(); onFile() }, enabled = plan?.isSuccess == true) { Text(tr(R.string.create)) }
            if (step == Step.FOLDER) TextButton(onClick = { path?.getOrNull()?.let { vm.createFolder(it); onFolder(it) }; onClose() }, enabled = path?.isSuccess == true) { Text(tr(R.string.create)) }
        },
        dismissButton = { if (step == Step.ASK) TextButton(onClick = onClose) { Text(tr(R.string.cancel)) } else TextButton(onClick = { step = if (step == Step.NAME) from else Step.ASK }) { Text(tr(R.string.back)) } }
    )
}

private fun <T> attempt(f: () -> T): Result<T> = try { Result.success(f()) } catch (e: IllegalArgumentException) { Result.failure(e) }

@Composable
private fun Choice(icon: ImageVector, title: String, about: String, on: Boolean = true, go: () -> Unit) {
    OutlinedCard(onClick = go, enabled = on, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(icon, null, tint = if (on) MaterialTheme.colorScheme.primary else LocalContentColor.current)
            Column { Text(title, style = MaterialTheme.typography.titleMedium); Text(about, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun Header(s: String) = Text(s, Modifier.padding(top = 8.dp, bottom = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Type(o: NewFile.Option, go: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = go).padding(vertical = 10.dp)) {
        Text(o.title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface); Text(o.about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Name(v: TextFieldValue, set: (TextFieldValue) -> Unit, label: String, error: String?, write: Boolean = true) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (write) focus.requestFocus() }
    val bad = error != null && v.text.isNotBlank()
    OutlinedTextField(value = v, onValueChange = set, modifier = Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, label = { Text(label) }, isError = bad, supportingText = if (bad) { { Text(error!!) } } else null)
}

/** O princípio do ficheiro, tal como vai ficar. */
@Composable
private fun Code(s: String) {
    if (s.isBlank()) { Text(tr(R.string.starts_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    val l = s.trimEnd().lines()
    // os imports ocupavam a amostra toda sem dizer nada
    val shown = l.filterNot { it.startsWith("import ") }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").lines()
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
        Text(shown.take(14).joinToString("\n") + if (shown.size > 14) "\n…" else "", Modifier.horizontalScroll(rememberScrollState()).padding(10.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, softWrap = false)
    }
}
