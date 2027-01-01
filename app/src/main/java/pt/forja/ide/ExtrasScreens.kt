package pt.forja.ide

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.FormatPaint
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import pt.forja.core.JsonToKotlin
import pt.forja.core.Palette
import pt.forja.core.Resources
import pt.forja.core.Scaffold
import pt.forja.core.StackTrace
import pt.forja.core.Translations

internal val TOOL_GROUPS = listOf(
    "Procurar e corrigir" to listOf(Tool.SEARCH, Tool.REPLACE, Tool.INSPECT, Tool.CRASH, Tool.TODO, Tool.BOOKMARKS),
    "Criar" to listOf(Tool.NEW, Tool.JSON, Tool.THEME, Tool.COLOR, Tool.VECTOR),
    "Recursos e configuração" to listOf(Tool.RESOURCES, Tool.TRANSLATE, Tool.CONFIG),
    "Projeto" to listOf(Tool.LIBRARIES, Tool.TESTS, Tool.GIT, Tool.ASSISTANT),
    "Publicar" to listOf(Tool.SIGN, Tool.APK)
)

internal fun extraIcon(t: Tool): ImageVector = when (t) {
    Tool.NEW -> Icons.AutoMirrored.Filled.NoteAdd; Tool.JSON -> Icons.Default.DataObject; Tool.THEME -> Icons.Default.FormatPaint
    Tool.TRANSLATE -> Icons.Default.Translate; Tool.CRASH -> Icons.Default.BugReport; Tool.LIBRARIES, Tool.TESTS, Tool.GIT, Tool.ASSISTANT -> workIcon(t); else -> Icons.Default.VerifiedUser
}

@Composable
internal fun ExtraPage(vm: IdeViewModel, t: Tool) {
    when (t) {
        Tool.NEW -> NewPage(vm)
        Tool.JSON -> JsonPage(vm)
        Tool.THEME -> ThemePage(vm)
        Tool.TRANSLATE -> TranslatePage(vm)
        Tool.CRASH -> CrashPage(vm)
        Tool.SIGN -> SignPage(vm)
        Tool.LIBRARIES -> LibrariesPage(vm)
        Tool.TESTS -> TestsPage(vm)
        Tool.GIT -> GitPage(vm)
        Tool.ASSISTANT -> AssistantPage(vm)
        else -> {}
    }
}

@Composable internal fun Small(s: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Text(s, style = MaterialTheme.typography.bodySmall, color = color)

// ---- novo a partir de modelo ----

@Composable
private fun NewPage(vm: IdeViewModel) {
    var pick by remember { mutableStateOf<Scaffold.Kind?>(null) }
    LazyColumn(Modifier.fillMaxSize()) { items(Scaffold.able(vm.allTexts)) { k -> Line(k.title, k.about) { pick = k } } }
    pick?.let { k ->
        var name by remember(k) { mutableStateOf(k.suggestion) }
        var sub by remember(k) { mutableStateOf("") }
        val root = remember(vm.allTexts) { Scaffold.folder(vm.allTexts)?.let { Scaffold.packageOf(it) } ?: "" }
        AlertDialog(
            onDismissRequest = { pick = null }, title = { Text(k.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it.trim() }, singleLine = true, label = { Text("Nome") }, supportingText = { Text("Sem Screen nem ViewModel no fim: isso é acrescentado") })
                    OutlinedTextField(value = sub, onValueChange = { sub = it.trim() }, singleLine = true, label = { Text("Subpacote (opcional)") }, supportingText = { Text("$root${if (sub.isEmpty()) "" else ".$sub"}") })
                }
            },
            confirmButton = { TextButton(onClick = { pick = null; vm.studio.extras.scaffold(k, name, sub) }, enabled = name.isNotEmpty()) { Text("Criar") } }, dismissButton = { TextButton(onClick = { pick = null }) { Text("Cancelar") } }
        )
    }
}

// ---- JSON para Kotlin ----

@Composable
private fun JsonPage(vm: IdeViewModel) {
    val clip = LocalClipboardManager.current
    var json by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("Resposta") }
    var reader by remember { mutableStateOf(true) }
    var out by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val dir = remember(vm.allTexts) { Scaffold.folder(vm.allTexts) }
    LaunchedEffect(json, name, reader, dir) {
        if (json.isBlank()) { out = ""; error = null; return@LaunchedEffect }
        delay(250)
        try { out = withContext(Dispatchers.Default) { JsonToKotlin.convert(json, name, Scaffold.packageOf(dir ?: ""), reader) }; error = null } catch (e: IllegalArgumentException) { out = ""; error = e.message }
    }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = name, onValueChange = { name = it.trim() }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nome da classe") })
        OutlinedTextField(value = json, onValueChange = { json = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 240.dp), label = { Text("Exemplo de JSON") }, isError = error != null, supportingText = error?.let { { Text(it) } }, textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        Row(Modifier.fillMaxWidth().clickable { reader = !reader }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Juntar fromJson"); Small("Usa org.json, que já vem no Android: compila offline") }
            Switch(reader, { reader = it })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { clip.getText()?.let { json = it.text } }) { Text("Colar") }
            OutlinedButton(onClick = { clip.setText(AnnotatedString(out)); vm.message = "Código copiado" }, enabled = out.isNotEmpty()) { Text("Copiar") }
            Button(onClick = { vm.studio.extras.create("$dir/$name.kt", out) }, enabled = out.isNotEmpty() && dir != null) { Text("Criar ficheiro") }
        }
        if (out.isNotEmpty()) SelectionContainer(Modifier.padding(bottom = 16.dp)) { Text(out, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).horizontalScroll(rememberScrollState()).padding(12.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, softWrap = false) }
    }
}

// ---- tema ----

@Composable
private fun ThemePage(vm: IdeViewModel) {
    val path = remember(vm.allTexts) { Palette.themeFile(vm.allTexts) }
    if (path == null) { Text("O projeto não tem um ficheiro Kotlin com lightColorScheme e darkColorScheme. Cria primeiro um tema.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    var seed by remember { mutableLongStateOf(Palette.current(vm.allTexts[path]!!) ?: 0xFF474FB8) }
    var mood by remember { mutableStateOf(Palette.Mood.EXACT) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Small("Escolhe uma cor. As outras 32 de cada esquema, claro e escuro, são calculadas para o texto se ler sempre bem.")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Palette.Mood.entries.forEach { m -> FilterChip(selected = mood == m, onClick = { mood = m }, label = { Text(m.label) }) } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Sample("Claro", Palette.scheme(seed, mood, false), Modifier.weight(1f)); Sample("Escuro", Palette.scheme(seed, mood, true), Modifier.weight(1f)) }
        ColorPicker(seed, alpha = false) { seed = it }
        Button(onClick = { vm.studio.extras.theme(seed, mood) }, modifier = Modifier.fillMaxWidth()) { Text("Aplicar em ${path.substringAfterLast('/')}") }
    }
}

/** Um ecrã em miniatura com as cores novas. */
@Composable
private fun Sample(title: String, s: Map<String, Long>, modifier: Modifier) {
    fun c(n: String) = Color(s.getValue(n).toInt())
    @Composable fun Chip(n: String, label: String) { val on = "on" + n.replaceFirstChar { it.uppercase() }; Text(label, Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(c(n)).padding(horizontal = 8.dp, vertical = 6.dp), color = c(on), style = MaterialTheme.typography.labelMedium, maxLines = 1) }
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(c("surface")).border(1.dp, c("outlineVariant"), RoundedCornerShape(16.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = c("onSurface"), style = MaterialTheme.typography.titleSmall)
        Chip("primary", "Principal"); Chip("primaryContainer", "Destaque"); Chip("secondaryContainer", "Secundária"); Chip("tertiaryContainer", "Terciária"); Chip("error", "Erro")
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(c("surfaceContainer")).padding(8.dp)) { Text("Cartão", color = c("onSurface"), style = MaterialTheme.typography.labelMedium); Text("Detalhe", color = c("onSurfaceVariant"), style = MaterialTheme.typography.labelSmall) }
    }
}

// ---- traduções ----

@Composable
private fun TranslatePage(vm: IdeViewModel) {
    val x = vm.studio.extras; val t = vm.allTexts
    val langs = remember(t) { Translations.languages(t) }
    var chosen by remember { mutableStateOf<String?>(null) }
    val code = chosen?.takeIf { it in langs } ?: langs.firstOrNull()
    var adding by remember { mutableStateOf(false) }
    var todo by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Translations.Row?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            langs.forEach { l -> FilterChip(selected = l == code, onClick = { chosen = l }, label = { Text(Translations.label(l)) }) }
            AssistChip(onClick = { adding = true }, label = { Text("Nova língua") }, leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(18.dp)) })
        }
        if (code == null) Text("A app só tem uma língua. Junta outra e traduz aqui os textos: o Android escolhe a certa em cada telemóvel.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else {
            val rows = remember(t, code) { Translations.rows(t, code) }
            val orphans = remember(t, code) { Translations.orphans(t, code) }
            val bad = rows.count { it.problem != null }
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (bad == 0) "${rows.size} textos, tudo traduzido" else "${rows.size - bad} de ${rows.size} prontos", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                FilterChip(selected = todo, onClick = { todo = !todo }, label = { Text("Só o que falta") })
            }
            if (orphans.isNotEmpty()) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${orphans.joinToString(limit = 3)}: já não existe no original", Modifier.weight(1f), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall); TextButton(onClick = { x.removeOrphans(code) }) { Text("Limpar") }
            }
            LazyColumn(Modifier.weight(1f)) {
                items(rows.filter { !todo || it.problem != null }, key = { it.name }) { r ->
                    Line(r.value?.let { Resources.unescape(it) } ?: Resources.unescape(r.base), if (r.value == null) "${r.name}, por traduzir" else r.problem ?: r.name, if (r.problem != null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface) { edit = r }
                }
            }
        }
    }
    if (adding) {
        var c by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false }, title = { Text("Nova língua") },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    OutlinedTextField(value = c, onValueChange = { c = it.trim() }, singleLine = true, label = { Text("Código, como en ou pt-rBR") })
                    Translations.COMMON.filter { it !in langs }.forEach { l -> Text("${Translations.label(l)} ($l)", Modifier.fillMaxWidth().clickable { adding = false; chosen = l; x.addLanguage(l) }.padding(vertical = 12.dp)) }
                }
            },
            confirmButton = { TextButton(onClick = { adding = false; chosen = c; x.addLanguage(c) }, enabled = Translations.validCode(c)) { Text("Juntar") } }, dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancelar") } }
        )
    }
    edit?.let { r ->
        var v by remember(r) { mutableStateOf(r.value?.let { Resources.unescape(it) } ?: "") }
        AlertDialog(
            onDismissRequest = { edit = null }, title = { Text(r.name) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Text(Resources.unescape(r.base)); OutlinedTextField(value = v, onValueChange = { v = it }, label = { Text(Translations.label(code!!)) }, supportingText = { if ('%' in r.base) Text("Mantém os parâmetros, como %1\$s") }) } },
            confirmButton = { TextButton(onClick = { edit = null; x.translate(code!!, r.name, v) }) { Text("Guardar") } }, dismissButton = { TextButton(onClick = { edit = null }) { Text("Cancelar") } }
        )
    }
}

// ---- analisar erro ----

@Composable
private fun CrashPage(vm: IdeViewModel) {
    val clip = LocalClipboardManager.current
    var text by remember { mutableStateOf(vm.studio.extras.crash) }
    val r by produceState<StackTrace?>(null, text, vm.allTexts) { value = withContext(Dispatchers.Default) { StackTrace.parse(text, vm.allTexts) } }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp, max = 180.dp), label = { Text("Erro copiado do Logcat ou enviado por alguém") }, textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton(onClick = { clip.getText()?.let { text = it.text } }) { Text("Colar") }; TextButton(onClick = { text = "" }, enabled = text.isNotEmpty()) { Text("Limpar") } }
        val t = r
        if (t == null) { if (text.isNotBlank()) Small("Não encontrei aqui nenhum erro de Java ou Kotlin. Copia também as linhas que começam por at.") } else {
            Text(t.root.simple, style = MaterialTheme.typography.titleMedium, color = cs.error)
            if (t.root.message.isNotEmpty()) Text(t.root.message)
            t.hint?.let { Text(it, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cs.secondaryContainer).padding(12.dp), color = cs.onSecondaryContainer) }
            val c = t.culprit
            if (c != null) Button(onClick = { vm.studio.hide(); vm.openFile(c.file!!, c.line) }, modifier = Modifier.fillMaxWidth()) { Text("Abrir ${c.file!!.substringAfterLast('/')}, linha ${c.line}") }
            else Small("Nenhuma destas linhas é deste projeto.")
            t.causes.asReversed().forEachIndexed { i, x ->
                Text((if (i == 0) "Origem: " else "Causou: ") + x.simple, style = MaterialTheme.typography.titleSmall)
                x.frames.take(40).forEach { f ->
                    Text(f.text, Modifier.fillMaxWidth().clickable(enabled = f.file != null) { vm.studio.hide(); vm.openFile(f.file!!, f.line) }.padding(vertical = if (f.file != null) 8.dp else 1.dp), color = if (f.file != null) cs.primary else cs.onSurfaceVariant, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

// ---- assinar ----

@Composable
internal fun Password(v: String, label: String, error: String? = null, on: (String) -> Unit) = OutlinedTextField(
    value = v, onValueChange = on, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), isError = error != null, supportingText = error?.let { { Text(it) } }
)

@Composable
private fun SignPage(vm: IdeViewModel) {
    val x = vm.studio.extras; val a = x.target; val cs = MaterialTheme.colorScheme
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) x.pickKey(u) }
    val saveKey = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-pkcs12")) { u: Uri? -> if (u != null) x.exportKey(u) }
    val saveApk = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { u: Uri? -> if (u != null) x.exportSigned(u) }
    val saveAab = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u: Uri? -> if (u != null) x.exportSigned(u) }
    var changing by remember { mutableStateOf(false) }
    LaunchedEffect(x.hasKey) { changing = false }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (a == null) { Text("Não consegui ler app/build.gradle.kts.", color = cs.error); return@Column }
        Text("${a.id}, versão ${a.version}", style = MaterialTheme.typography.titleMedium)
        if (!x.hasKey || changing) {
            var name by remember { mutableStateOf("") }
            var org by remember { mutableStateOf("") }
            var p1 by remember { mutableStateOf("") }
            var p2 by remember { mutableStateOf("") }
            Text(if (changing) "Com outra chave, quem já tem a app não a consegue atualizar: tem de a desinstalar. Fá-lo só se a app ainda não foi publicada." else "A chave prova que as atualizações são tuas. Cria-se uma vez e usa-se sempre a mesma.", color = if (changing) cs.error else cs.onSurface)
            OutlinedTextField(value = name, onValueChange = { name = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("O teu nome ou marca") })
            OutlinedTextField(value = org, onValueChange = { org = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Organização (opcional)") })
            Password(p1, "Palavra-passe", if (p1.isNotEmpty() && p1.length < 6) "6 caracteres ou mais" else null) { p1 = it }
            Password(p2, "Repetir a palavra-passe", if (p2.isNotEmpty() && p1 != p2) "Não são iguais" else null) { p2 = it }
            Button(onClick = { x.createKey(name, org, p1) }, modifier = Modifier.fillMaxWidth(), enabled = !x.busy && name.isNotBlank() && p1.length >= 6 && p1 == p2) { Text("Criar chave") }
            OutlinedButton(onClick = { open.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth(), enabled = !x.busy) { Text("Usar uma chave que já tenho (.p12)") }
            if (changing) TextButton(onClick = { changing = false }) { Text("Manter a chave atual") }
        } else {
            var p by remember { mutableStateOf("") }
            if (!x.keyCopied) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cs.errorContainer).padding(12.dp)) {
                Text("Guarda uma cópia da chave fora da Forja. Se desinstalares a Forja ou perderes o telemóvel sem cópia, nunca mais consegues atualizar esta app.", color = cs.onErrorContainer)
                TextButton(onClick = { saveKey.launch("${a.id}.p12") }) { Text("Guardar cópia", color = cs.onErrorContainer) }
            }
            Password(p, "Palavra-passe da chave") { p = it }
            Button(onClick = { x.sign(p) }, modifier = Modifier.fillMaxWidth(), enabled = !x.busy && p.isNotEmpty()) { Text("Compilar e assinar") }
            OutlinedButton(onClick = { x.sign(p, true) }, modifier = Modifier.fillMaxWidth(), enabled = !x.busy && p.isNotEmpty()) { Text("Gerar .aab para o Google Play") }
            if (x.busy && vm.phase == BuildPhase.RUNNING) { LinearProgressIndicator(progress = { vm.progress }, modifier = Modifier.fillMaxWidth()); Small(vm.buildStatus) } else Small("Compila o código atual sem o modo de testes e sem o envio de registos para a Forja.")
            x.signed?.let { s ->
                Text("${s.name} está assinado e verificado.", style = MaterialTheme.typography.titleSmall)
                SelectionContainer { Small("No projeto: ${s.path}") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(onClick = { if (s.name.endsWith(".aab")) saveAab.launch(s.name) else saveApk.launch(s.name) }) { Text("Guardar") }; OutlinedButton(onClick = { x.share() }) { Text("Partilhar") } }
                if (s.name.endsWith(".apk")) Small("Neste telemóvel, desinstala primeiro a versão de testes: o Android não deixa trocar de assinatura por cima.")
                SelectionContainer { Small("SHA-256 do certificado: ${s.fingerprint}") }
            }
            Row { if (x.keyCopied) TextButton(onClick = { saveKey.launch("${a.id}.p12") }) { Text("Outra cópia da chave") }; TextButton(onClick = { changing = true }) { Text("Mudar de chave") } }
        }
        Small("O APK serve para distribuir diretamente ou em lojas que o aceitam. O Google Play pede o .aab, que não se instala diretamente. Com isMinifyEnabled = true, o R8 reduz os dois: experimenta a app antes de publicar.")
        Spacer(Modifier.height(16.dp))
    }
    if (x.importing != null) {
        var p by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { x.importing = null }, title = { Text("Palavra-passe da chave") }, text = { Password(p, "Palavra-passe") { p = it } }, confirmButton = { TextButton(onClick = { x.importKey(p) }, enabled = p.isNotEmpty() && !x.busy) { Text("Importar") } }, dismissButton = { TextButton(onClick = { x.importing = null }) { Text("Cancelar") } })
    }
}
