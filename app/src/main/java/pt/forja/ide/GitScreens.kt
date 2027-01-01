package pt.forja.ide

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pt.forja.core.Git
import java.text.DateFormat
import java.util.Date

private enum class GitTab(val label: String, val title: String, val icon: ImageVector) {
    CHANGES("Alterações", "Por gravar", Icons.Default.Edit), HISTORY("Histórico", "Histórico de commits", Icons.Default.History), BRANCHES("Ramos", "Ramos e etiquetas", Icons.Default.AccountTree), REMOTES("Remotos", "Servidor", Icons.Default.Cloud), SETTINGS("Definições", "Definições do Git", Icons.Default.Settings)
}

/** Uma pergunta antes de fazer. Com [field], pede também um texto. */
private class Ask(val title: String, val text: String, val action: String, val danger: Boolean = false, val field: String? = null, val initial: String = "", val optional: Boolean = false, val run: (String) -> Unit)
private class Act(val label: String, val danger: Boolean = false, val run: () -> Unit)

private fun day(t: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(t))
private fun name(path: String) = path.substringAfterLast('/')
private val AMBER = Color(0xFFE0A030)

@Composable
private fun AskDialog(a: Ask, close: () -> Unit) {
    var v by remember(a) { mutableStateOf(a.initial) }
    AlertDialog(
        onDismissRequest = close, title = { Text(a.title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { if (a.text.isNotEmpty()) Text(a.text); if (a.field != null) OutlinedTextField(value = v, onValueChange = { v = it }, singleLine = true, label = { Text(a.field) }) } },
        confirmButton = { TextButton(onClick = { close(); a.run(v.trim()) }, enabled = a.field == null || a.optional || v.isNotBlank()) { Text(a.action, color = if (a.danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) } },
        dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }
    )
}

@Composable
private fun Menu(what: String, enabled: Boolean, l: List<Act>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, enabled = enabled) { Icon(Icons.Default.MoreVert, "Mais: $what") }
        DropdownMenu(open, { open = false }) { l.forEach { a -> DropdownMenuItem(text = { Text(a.label, color = if (a.danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }, onClick = { open = false; a.run() }) } }
    }
}

/** O cartão em que assenta tudo no Git. */
@Composable
private fun Tile(modifier: Modifier = Modifier, line: Color = MaterialTheme.colorScheme.outlineVariant, content: @Composable () -> Unit) =
    Surface(modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, border = BorderStroke(1.dp, line), content = content)

@Composable
private fun Chip(s: String, back: Color = MaterialTheme.colorScheme.secondaryContainer, front: Color = MaterialTheme.colorScheme.onSecondaryContainer, mono: Boolean = false) =
    Text(s, Modifier.clip(RoundedCornerShape(6.dp)).background(back).padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, color = front, fontFamily = if (mono) FontFamily.Monospace else null, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** Em que ramo se está e se bate certo com o servidor. No histórico traz também os botões para o pôr em dia. */
@Composable
private fun Summary(vm: IdeViewModel, s: Git.Status, tab: GitTab) {
    val w = vm.studio.work; val full = tab == GitTab.HISTORY; val on = !w.busy && s.remote != null && s.doing == null
    Tile {
        Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tab.title, style = MaterialTheme.typography.titleMedium)
                    Small(s.branch + " · " + if (s.remote == null) "só neste telemóvel" else if (!s.tracked) "ramo ainda por enviar" else if (s.ahead + s.behind == 0) "igual ao servidor" else listOfNotNull("${s.ahead} por enviar".takeIf { s.ahead > 0 }, "${s.behind} por receber".takeIf { s.behind > 0 }).joinToString(" · "))
                }
                if (!full) IconButton(onClick = { w.reload() }, enabled = !w.busy && !w.seeking) { if (w.seeking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Refresh, "Atualizar") }
            }
            if (full) {
                val x = w.trouble
                if (s.remote != null && x != null) Small("Servidor por confirmar: $x", MaterialTheme.colorScheme.error)
                else if (s.remote != null && w.seen > 0) Small("Servidor visto às " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(w.seen)))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { w.reload() }, enabled = !w.busy && !w.seeking, contentPadding = PaddingValues(end = 8.dp)) {
                        if (w.seeking) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                        Text(if (w.seeking) "A ver o servidor" else "Atualizar", Modifier.padding(start = 8.dp))
                    }
                    if (s.behind > 0) Button(onClick = { w.pull(vm.store.gitRebase) }, enabled = on) { Text("Receber ${s.behind}") }
                    if (s.ahead > 0 && s.remote != null) FilledTonalButton(onClick = { w.push(false) }, enabled = on) { Text("Enviar ${s.ahead}") }
                }
            }
        }
    }
}

@Composable
private fun Letter(s: Git.State) {
    val c = when (s) { Git.State.NEW -> GREEN; Git.State.CHANGED -> AMBER; else -> MaterialTheme.colorScheme.error }
    Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(c.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) { Text(s.letter.toString(), color = c, style = MaterialTheme.typography.labelLarge) }
}

@Composable
internal fun GitPage(vm: IdeViewModel, close: () -> Unit = {}) {
    val w = vm.studio.work; val s = w.status
    var tab by remember { mutableStateOf(GitTab.CHANGES) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    if (!w.hasGit || s == null) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (w.busy) Small(w.progress.ifEmpty { "A ler o repositório" }) else { Text("Este projeto ainda não tem histórico no Git. Com ele podes voltar atrás, comparar versões e trabalhar com o GitHub."); Button(onClick = { w.start() }) { Text("Criar repositório") } }
        }
        return
    }
    Row(Modifier.fillMaxSize().imePadding()) {
        // a escrever, a barra dá o lugar ao texto
        if (!WindowInsets.isImeVisible) Column(Modifier.width(80.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GitTab.entries.forEach { t ->
                NavigationRailItem(
                    selected = tab == t, onClick = { tab = t }, label = { Text(t.label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                    icon = {
                        val n = when (t) { GitTab.CHANGES -> s.changes.size; GitTab.REMOTES -> s.ahead + s.behind; else -> 0 }
                        BadgedBox(badge = { if (n > 0) Badge { Text(if (n > 99) "99+" else "$n") } }) { Icon(t.icon, null) }
                    }
                )
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            // no histórico rola com a lista, para sobrar ecrã
            if (tab != GitTab.HISTORY) Summary(vm, s, tab)
            s.doing?.let { Halted(w, it, s) { a -> ask = a } }
            Progress(w)
            w.failed?.let { x -> Tile(line = MaterialTheme.colorScheme.error) { Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f).padding(vertical = 8.dp)) { Small(x, MaterialTheme.colorScheme.error) }; TextButton(onClick = { w.failed = null }) { Text("Fechar") } } } }
            when (tab) {
                GitTab.CHANGES -> ChangesTab(vm, s, close) { ask = it }
                GitTab.HISTORY -> HistoryTab(vm, s) { ask = it }
                GitTab.BRANCHES -> BranchesTab(vm, s, { tab = GitTab.HISTORY }) { ask = it }
                GitTab.REMOTES -> RemotesTab(vm, s, { tab = GitTab.HISTORY }) { ask = it }
                GitTab.SETTINGS -> SettingsTab(vm, close)
            }
        }
    }
    w.diff?.let { (title, text) -> DiffDialog(title, text) { w.diff = null } }
    w.blame?.let { (path, l) -> BlameDialog(name(path), l) { w.blame = null } }
    ask?.let { AskDialog(it) { ask = null } }
}

/** Uma junção, reaplicação ou cópia que parou em conflitos. */
@Composable
private fun Halted(w: Workbench, d: Git.Doing, s: Git.Status, ask: (Ask) -> Unit) {
    val left = s.unstaged.count { it.state == Git.State.CONFLICT }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.errorContainer).padding(12.dp)) {
        Text("${d.label} a meio", color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.titleSmall)
        Small(if (left > 0) "$left ${if (left == 1) "ficheiro" else "ficheiros"} com conflitos. Abre-os, ou escolhe uma das versões." else if (d == Git.Doing.REBASE) "Conflitos resolvidos. Já podes continuar." else "Conflitos resolvidos. Faz commit para terminar.", MaterialTheme.colorScheme.onErrorContainer)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (d == Git.Doing.REBASE) {
                TextButton(onClick = { w.proceed(false) }, enabled = !w.busy && left == 0) { Text("Continuar") }
                TextButton(onClick = { ask(Ask("Saltar este commit?", "As mudanças deste commit ficam de fora do ramo.", "Saltar", true) { w.proceed(true) }) }, enabled = !w.busy) { Text("Saltar") }
            }
            TextButton(onClick = { ask(Ask("Cancelar?", "O projeto volta a como estava antes. O que já resolveste nos conflitos perde-se.", "Cancelar operação", true) { w.abort() }) }, enabled = !w.busy) { Text("Cancelar operação") }
        }
    }
}

@Composable
private fun Section(title: String, count: Int, action: String?, enabled: Boolean, run: () -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text("$title ($count)", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    if (action != null && count > 0) TextButton(onClick = run, enabled = enabled) { Text(action) }
}

@Composable
private fun ColumnScope.ChangesTab(vm: IdeViewModel, s: Git.Status, close: () -> Unit, ask: (Ask) -> Unit) {
    val w = vm.studio.work
    val message = w.draft
    var amend by remember { mutableStateOf(false) }
    val last = w.last
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        if (s.changes.isEmpty()) item { Box(Modifier.padding(16.dp)) { Small("Nada mudou desde o último commit.") } }
        else item {
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { w.stageAll() }, enabled = !w.busy && s.unstaged.isNotEmpty()) { Text("Adicionar tudo") }
                Menu("todas as alterações", !w.busy && last != null && s.doing == null, listOf(
                    Act("Guardar de lado") { ask(Ask("Guardar de lado", "Tudo o que mudaste sai do projeto e fica guardado, para o repores quando quiseres.", "Guardar", field = "Nome (opcional)", optional = true) { w.stash(it) }) },
                    Act("Desfazer tudo", true) { ask(Ask("Desfazer tudo?", "Os ${s.changes.size} ficheiros voltam ao último commit e os novos são apagados. Não dá para anular.", "Desfazer tudo", true) { w.discardAll() }) }
                ))
            }
        }
        changes("Preparado", s.staged, true, w, vm, close, ask); changes("Por preparar", s.unstaged, false, w, vm, close, ask)
        if (w.stashes.isNotEmpty()) {
            item { Section("Guardado de lado", w.stashes.size, null, false) {} }
            items(w.stashes, key = { "g${it.index}" }) { x ->
                Tile { Line(x.message, day(x.time), end = { Menu(x.message, !w.busy, listOf(
                    Act("Repor") { w.unstash(x.index, true) }, Act("Repor e manter guardado") { w.unstash(x.index, false) },
                    Act("Apagar", true) { ask(Ask("Apagar o que guardaste?", "“${x.message}” deixa de se poder repor.", "Apagar", true) { w.dropStash(x.index) }) }
                )) }) { w.show(x) } }
            }
        }
    }
    if (s.doing != Git.Doing.REBASE) Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        OutlinedTextField(value = message, onValueChange = { w.draft = it }, modifier = Modifier.fillMaxWidth(), label = { Text(if (amend) "Mensagem corrigida" else "O que mudou") }, maxLines = 4)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (last != null && s.doing == null) Row(Modifier.weight(1f).clickable { amend = !amend; if (amend && message.isBlank()) w.draft = last.message else if (!amend && message == last.message) w.draft = "" }, verticalAlignment = Alignment.CenterVertically) { Checkbox(amend, null, Modifier.padding(12.dp)); Small("Refazer o último") } else Spacer(Modifier.weight(1f))
            fun go(push: Boolean) { w.commitStaged(message, amend, push) { w.draft = ""; amend = false } }
            val ready = !w.busy && message.isNotBlank() && (amend || s.staged.isNotEmpty() || s.doing != null)
            Button(onClick = { go(false) }, enabled = ready) { Text("Commit") }
            Menu("commit", ready && s.remote != null && !amend, listOf(Act("Commit e enviar") { go(true) }))
        }
        if (amend && s.tracked && s.ahead == 0) Small("Este commit já foi enviado. Refazê-lo obriga a enviar à força.", MaterialTheme.colorScheme.error)
    }
}

private fun LazyListScope.changes(title: String, l: List<Git.Change>, staged: Boolean, w: Workbench, vm: IdeViewModel, close: () -> Unit, ask: (Ask) -> Unit) {
    if (l.isEmpty()) return
    item(key = title) { Section(title, l.size, if (staged) "Tirar tudo" else null, !w.busy) { w.unstage(l.map { it.path }) } }
    items(l, key = { title + it.path }) { c ->
        val conflict = c.state == Git.State.CONFLICT
        Tile(line = if (conflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant) { Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Letter(c.state)
            Box(Modifier.weight(1f)) { Line(name(c.path), if (conflict) "em conflito" else c.path.substringBeforeLast('/', ""), if (conflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, end = { Row {
                IconButton(onClick = { if (staged) w.unstage(listOf(c.path)) else w.stage(listOf(c.path)) }, enabled = !w.busy) { Icon(if (staged) Icons.Default.Remove else Icons.Default.Add, (if (staged) "Tirar " else "Adicionar ") + name(c.path)) }
                Menu(name(c.path), !w.busy, buildList {
                    if (c.state != Git.State.DELETED) add(Act("Abrir") { vm.studio.hide(); vm.openFile(c.path); close() })
                    if (conflict) { add(Act("Ficar com a minha versão") { w.resolve(c.path, true) }); add(Act("Ficar com a que chegou") { w.resolve(c.path, false) }) }
                    if (c.state != Git.State.NEW) add(Act("Histórico do ficheiro") { w.look(path = c.path) })
                    if (c.state == Git.State.NEW && !staged) add(Act("Ignorar") { w.ignore(c.path) })
                    if (!conflict) add(Act("Desfazer", true) { ask(Ask("Desfazer ${name(c.path)}?", if (c.state == Git.State.NEW) "O ficheiro é novo e vai ser apagado." else "Volta à versão do último commit. O que mudaste desde então perde-se.", "Desfazer", true) { w.discard(c.path) }) })
                })
            } }) { w.compare(c.path, staged) } }
        } }
    }
}

/** Um commit: a mensagem em cima, o identificador e a data a seguir e, por fim, o autor e os ramos que lá estão. */
@Composable
private fun CommitCard(c: Git.Commit, open: () -> Unit, menu: @Composable () -> Unit) {
    val m = MaterialTheme.colorScheme
    Tile(line = when (c.side) { Git.Side.IN -> m.primary; Git.Side.OUT -> AMBER; Git.Side.BOTH -> m.outlineVariant }) {
        Column(Modifier.fillMaxWidth().clickable(onClick = open).padding(start = 14.dp, top = 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text(c.message.lines().first(), Modifier.weight(1f).padding(top = 10.dp), style = MaterialTheme.typography.titleSmall, color = m.onSurface, maxLines = 6, overflow = TextOverflow.Ellipsis)
                menu()
            }
            FlowRow(Modifier.fillMaxWidth().padding(end = 14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Chip(c.id.take(7), m.surfaceContainerHighest, m.secondary, mono = true)
                Text(day(c.time), Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.labelMedium, color = m.onSurfaceVariant)
            }
            Small(c.author)
            if (c.side != Git.Side.BOTH || c.refs.isNotEmpty()) FlowRow(Modifier.padding(end = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (c.side == Git.Side.IN) Chip("Por receber", m.primaryContainer, m.onPrimaryContainer) else if (c.side == Git.Side.OUT) Chip("Por enviar", AMBER.copy(alpha = 0.2f), m.onSurface)
                c.refs.forEach { Chip(it) }
            }
        }
    }
}

@Composable
private fun ColumnScope.HistoryTab(vm: IdeViewModel, s: Git.Status, ask: (Ask) -> Unit) {
    val w = vm.studio.work; val clip = LocalClipboardManager.current
    var reset by remember { mutableStateOf<Git.Commit?>(null) }
    val open = vm.current?.path
    val l = w.shown
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
        item(key = "cabeça") { Summary(vm, s, GitTab.HISTORY) }
        item(key = "filtros") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = w.onlyPath == null && w.onlyBranch == null, onClick = { w.look() }, label = { Text("Tudo") })
                val p = w.onlyPath ?: open
                if (p != null) FilterChip(selected = w.onlyPath != null, onClick = { w.look(path = p) }, label = { Text(name(p)) })
                w.onlyBranch?.let { FilterChip(selected = true, onClick = { w.look() }, label = { Text("Ramo $it") }) }
                if (p != null) AssistChip(onClick = { w.blame(p) }, enabled = !w.busy, label = { Text("Quem mudou cada linha") })
            }
        }
        if (l.isEmpty() && !w.busy) item { Box(Modifier.padding(16.dp)) { Small("Ainda não há commits.") } }
        items(l, key = { it.id }) { c ->
            val first = c.id == w.last?.id; val into = c.side == Git.Side.IN
            CommitCard(c, { w.show(c) }) { Menu(c.id.take(7), !w.busy, buildList {
                if (w.onlyBranch != null) add(Act("Copiar para ${s.branch}") { w.pick(c.id) })
                add(Act("Criar ramo aqui") { ask(Ask("Ramo novo", "Começa em ${c.id.take(7)}.", "Criar", field = "Nome") { w.branchAt(it, c.id) }) })
                add(Act("Criar etiqueta") { ask(Ask("Etiqueta nova", "Marca este commit, por exemplo como uma versão.", "Criar", field = "Nome") { w.tag(it, c.id) }) })
                add(Act("Copiar identificador") { clip.setText(AnnotatedString(c.id)); vm.message = "Identificador copiado" })
                // um commit por receber ainda não está nos ficheiros: não há o que anular
                if (w.onlyBranch == null && !into) {
                    if (c.parents < 2) add(Act("Anular com um commit novo") { w.revert(c.id) })
                    if (first && c.parents > 0) add(Act("Desfazer o commit e manter as mudanças") { w.undo() })
                    if (!first) add(Act("Voltar a este commit", true) { reset = c })
                }
            }) }
        }
        if (w.more) item { TextButton(onClick = { w.older() }, enabled = !w.busy, modifier = Modifier.fillMaxWidth()) { Text("Mostrar mais antigos") } }
    }
    reset?.let { c ->
        var mode by remember { mutableStateOf(Git.Reset.MIXED) }
        AlertDialog(
            onDismissRequest = { reset = null }, title = { Text("Voltar a ${c.id.take(7)}") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Git.Reset.entries.forEach { m -> Row(Modifier.fillMaxWidth().clickable { mode = m }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { RadioButton(mode == m, null, Modifier.padding(end = 12.dp)); Column { Text(m.label, color = if (m == Git.Reset.HARD) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface); Small(m.about) } } } } },
            confirmButton = { TextButton(onClick = { reset = null; w.reset(c.id, mode) }) { Text("Voltar atrás", color = if (mode == Git.Reset.HARD) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) } }, dismissButton = { TextButton(onClick = { reset = null }) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun ColumnScope.BranchesTab(vm: IdeViewModel, s: Git.Status, history: () -> Unit, ask: (Ask) -> Unit) {
    val w = vm.studio.work
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        item { Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { Button(onClick = { ask(Ask("Ramo novo", "Começa no estado atual de ${s.branch}.", "Criar", field = "Nome") { w.checkout(it, true) }) }, enabled = !w.busy && w.last != null && s.doing == null) { Text("Criar ramo") } } }
        for ((title, l) in listOf("Neste telemóvel" to w.branches.filter { !it.remote }, "No servidor" to w.branches.filter { it.remote })) if (l.isNotEmpty()) {
            item(key = title) { Section(title, l.size, null, false) {} }
            items(l, key = { "$title/${it.name}" }) { b ->
                val move = listOfNotNull("${b.ahead} por enviar".takeIf { b.ahead > 0 }, "${b.behind} por receber".takeIf { b.behind > 0 })
                Tile(line = if (b.current) GREEN else MaterialTheme.colorScheme.outlineVariant) { Line(b.name, (listOfNotNull("Atual".takeIf { b.current }) + move + b.message).joinToString(" · "), if (b.current) GREEN else MaterialTheme.colorScheme.onSurface, end = { Menu(b.name, !w.busy, buildList {
                    add(Act("Ver histórico") { w.look(branch = b.name); history() })
                    if (!b.current) {
                        add(Act("Mudar para este") { w.checkout(if (b.remote) b.name.substringAfter('/') else b.name, false) })
                        add(Act("Juntar a ${s.branch}") { w.merge(b.name) })
                        add(Act("Pôr ${s.branch} por cima deste") { ask(Ask("Reaplicar ${s.branch}?", "Os commits de ${s.branch} são refeitos por cima de ${b.name}. Se já os enviaste, vai ser preciso enviar à força.", "Reaplicar") { w.rebase(b.name) }) })
                    }
                    if (!b.remote) add(Act("Mudar o nome") { ask(Ask("Mudar o nome", "", "Mudar", field = "Nome", initial = b.name) { if (it != b.name) w.renameBranch(b.name, it) }) })
                    if (b.remote) add(Act("Apagar do servidor", true) { ask(Ask("Apagar ${b.name} do servidor?", "Deixa de existir para todos os que usam este repositório.", "Apagar", true) { w.deleteRemoteBranch(b.name) }) })
                    else if (!b.current) add(Act("Apagar", true) { ask(Ask("Apagar ${b.name}?", if (b.merged) "Os commits deste ramo já estão em ${s.branch}: nada se perde." else "Este ramo tem commits que não estão em ${s.branch} e que se podem perder.", "Apagar", true) { w.deleteBranch(b.name, !b.merged) }) })
                }) }) { w.look(branch = b.name); history() } }
            }
        }
        if (w.tags.isNotEmpty()) {
            item { Section("Etiquetas", w.tags.size, if (s.remote != null) "Enviar todas" else null, !w.busy) { w.pushTags() } }
            items(w.tags, key = { "t/" + it.name }) { t -> Tile { Line(t.name, t.commit.take(7), end = { Menu(t.name, !w.busy, listOf(
                Act("Criar ramo aqui") { ask(Ask("Ramo novo", "Começa em ${t.name}.", "Criar", field = "Nome") { w.branchAt(it, t.commit) }) },
                Act("Apagar", true) { ask(Ask("Apagar ${t.name}?", "Só é apagada neste telemóvel. Os commits ficam.", "Apagar", true) { w.deleteTag(t.name) }) }
            )) }) { w.show(t) } } }
        }
    }
}

@Composable
private fun ColumnScope.RemotesTab(vm: IdeViewModel, s: Git.Status, history: () -> Unit, ask: (Ask) -> Unit) {
    val w = vm.studio.work; val on = !w.busy && s.remote != null && s.doing == null
    val start = "https://github.com/" + vm.store.login.ifEmpty { "dono" } + "/"
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { w.push(false) }, enabled = on, modifier = Modifier.weight(1f)) { Text("Enviar" + if (s.ahead > 0) " ${s.ahead}" else "") }
                    Menu("enviar", on, listOf(Act("Enviar à força", true) { ask(Ask("Enviar à força?", "${s.branch} no servidor passa a ser igual ao deste telemóvel, e os commits que só lá estão desaparecem. Se alguém enviou algo que ainda não viste, é recusado.", "Enviar à força", true) { w.push(true) }) }, Act("Enviar etiquetas") { w.pushTags() }))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { w.pull(vm.store.gitRebase) }, enabled = on, modifier = Modifier.weight(1f)) { Text("Receber" + if (s.behind > 0) " ${s.behind}" else "") }
                    Menu("receber", on, listOf(Act("Receber e juntar") { w.pull(false) }, Act("Receber e reaplicar por cima") { w.pull(true) }))
                }
                OutlinedButton(onClick = { w.news(); history() }, enabled = !w.busy && s.remote != null, modifier = Modifier.fillMaxWidth()) { Text("Ver o que há de novo") }
            }
        }
        item { Section("Repositórios", w.remotes.size, null, false) {} }
        items(w.remotes, key = { it.name }) { r -> Tile { Line(r.name, r.url.removePrefix("https://"), end = { Menu(r.name, !w.busy, listOf(
            Act("Mudar o endereço") { ask(Ask(r.name, "", "Guardar", field = "Endereço https", initial = r.url) { w.remote(it, r.name) }) },
            Act("Remover", true) { ask(Ask("Remover ${r.name}?", "O projeto deixa de estar ligado a este repositório. No servidor nada é apagado.", "Remover", true) { w.removeRemote(r.name) }) }
        )) }) { ask(Ask(r.name, "", "Guardar", field = "Endereço https", initial = r.url) { w.remote(it, r.name) }) } } }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    if (w.remotes.isEmpty()) ask(Ask("Ligar a um repositório", "Cria primeiro um repositório vazio no GitHub, sem README.", "Guardar", field = "Endereço https", initial = start) { w.remote(it, "origin") })
                    else ask(Ask("Outro repositório", "Dá-lhe um nome curto. A seguir pede-se o endereço.", "Seguinte", field = "Nome", initial = "upstream") { n -> if (w.remotes.any { it.name == n }) vm.message = "Já existe um remoto $n" else w.naming = n })
                }, enabled = !w.busy) { Text("Ligar repositório") }
                if (vm.store.login.isEmpty()) Small("Para enviar, ou para usar repositórios privados, liga também a tua conta em Definições.")
            }
        }
    }
    w.naming?.let { n -> AskDialog(remember(n) { Ask("Endereço de $n", "", "Guardar", field = "Endereço https", initial = "https://github.com/") { w.remote(it, n) } }) { w.naming = null } }
}

@Composable
private fun ColumnScope.SettingsTab(vm: IdeViewModel, close: () -> Unit) {
    val w = vm.studio.work
    var name by remember { mutableStateOf(vm.store.gitName) }
    var email by remember { mutableStateOf(vm.store.gitEmail) }
    var rebase by remember { mutableStateOf(vm.store.gitRebase) }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Quem assina os commits", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Nome") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = email, onValueChange = { email = it }, singleLine = true, label = { Text("Email") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { vm.store.gitName = name; vm.store.gitEmail = email; vm.message = "Guardado. Vale para os próximos commits." }, enabled = name.trim() != vm.store.gitName || email.trim() != vm.store.gitEmail) { Text("Guardar") }
        Small("O email fica visível nos commits que enviares.")
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().clickable { rebase = !rebase; vm.store.gitRebase = rebase }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Receber sem junções"); Small("Ao receber, os teus commits ficam por cima dos que chegaram, e o histórico fica a direito.") }
            Switch(rebase, null, Modifier.padding(start = 12.dp))
        }
        HorizontalDivider()
        Text("GitHub", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Small(if (vm.store.login.isEmpty()) "Sem conta ligada." else "Ligado como ${vm.store.login}")
        OutlinedButton(onClick = { vm.askToken = true }) { Text(if (vm.store.login.isEmpty()) "Ligar conta" else "Mudar token") }
        HorizontalDivider()
        OutlinedButton(onClick = { w.openIgnore(); close() }) { Text("Abrir .gitignore") }
        Small("Diz que ficheiros o Git não vê.")
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun DiffDialog(title: String, text: String, close: () -> Unit) = AlertDialog(
    onDismissRequest = close, title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) }, confirmButton = { TextButton(onClick = close) { Text("Fechar") } },
    text = {
        val l = remember(text) { text.lines().filterNot { it.startsWith("index ") || it.startsWith("--- ") || it.startsWith("+++ ") } }
        if (text.isBlank()) Text("Sem diferenças no texto.") else LazyColumn(Modifier.heightIn(max = 480.dp).horizontalScroll(rememberScrollState())) {
            items(l) { x -> Text(x.ifEmpty { " " }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, softWrap = false, color = when { x.startsWith("+") -> GREEN; x.startsWith("-") -> MaterialTheme.colorScheme.error; x.startsWith("@@") || x.startsWith("diff ") -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.onSurface }) }
        }
    }
)

@Composable
private fun BlameDialog(title: String, l: List<Git.Blame>, close: () -> Unit) = AlertDialog(
    onDismissRequest = close, title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, confirmButton = { TextButton(onClick = close) { Text("Fechar") } },
    text = {
        LazyColumn(Modifier.heightIn(max = 480.dp).horizontalScroll(rememberScrollState())) {
            items(l.size) { i ->
                val b = l[i]
                // o autor só aparece na primeira linha de cada bloco
                if (i == 0 || l[i - 1].commit != b.commit) Text(if (b.commit == null) "Por gravar" else "${b.commit!!.take(7)} · ${b.author} · ${day(b.time)}", Modifier.padding(top = 8.dp), softWrap = false, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text("${i + 1}".padStart(4) + "  " + b.text, fontFamily = FontFamily.Monospace, softWrap = false, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
)
