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

private enum class GitTab(private val short: Int, private val long: Int, val icon: ImageVector) {
    CHANGES(R.string.changes, R.string.not_committed, Icons.Default.Edit), HISTORY(R.string.history, R.string.commit_history, Icons.Default.History), BRANCHES(R.string.branches, R.string.branches_and_tags, Icons.Default.AccountTree), REMOTES(R.string.remotes, R.string.server, Icons.Default.Cloud), SETTINGS(R.string.settings, R.string.git_settings, Icons.Default.Settings);

    val label: String get() = tr(short)
    val title: String get() = tr(long)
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
        dismissButton = { TextButton(onClick = close) { Text(tr(R.string.cancel)) } }
    )
}

@Composable
private fun Menu(what: String, enabled: Boolean, l: List<Act>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, enabled = enabled) { Icon(Icons.Default.MoreVert, tr(R.string.more_x, what)) }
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
                    Small(if (s === NOTHING) tr(R.string.reading_the_repository) else s.branch + " · " + if (s.remote == null) tr(R.string.only_on_this_phone) else if (!s.tracked) tr(R.string.branch_not_pushed_yet) else if (s.ahead + s.behind == 0) tr(R.string.same_as_the_server) else listOfNotNull(tr(R.string.to_push_x, s.ahead).takeIf { s.ahead > 0 }, tr(R.string.to_pull_x, s.behind).takeIf { s.behind > 0 }).joinToString(" · "))
                }
                if (!full) IconButton(onClick = { w.reload() }, enabled = !w.busy && !w.seeking) { if (w.seeking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Refresh, tr(R.string.refresh)) }
            }
            if (full) {
                val x = w.trouble
                if (s.remote != null && x != null) Small(tr(R.string.server_not_confirmed, x), MaterialTheme.colorScheme.error)
                else if (s.remote != null && w.seen > 0) Small(tr(R.string.server_checked_at) + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(w.seen)))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { w.reload() }, enabled = !w.busy && !w.seeking, contentPadding = PaddingValues(end = 8.dp)) {
                        if (w.seeking) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                        Text(if (w.seeking) tr(R.string.checking_the_server) else tr(R.string.refresh), Modifier.padding(start = 8.dp))
                    }
                    if (s.behind > 0) Button(onClick = { w.pull(vm.store.gitRebase) }, enabled = on) { Text(tr(R.string.pull_x, s.behind)) }
                    if (s.ahead > 0 && s.remote != null) FilledTonalButton(onClick = { w.push(false) }, enabled = on) { Text(tr(R.string.push_x, s.ahead)) }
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

private val NOTHING = Git.Status("", emptyList(), 0, 0, null, false)

@Composable
internal fun GitPage(vm: IdeViewModel, close: () -> Unit = {}) {
    val w = vm.studio.work
    // ainda sem nada lido, o painel aparece na mesma e vai-se enchendo
    val s = w.status ?: NOTHING
    var tab by remember { mutableStateOf(GitTab.CHANGES) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    if (w.known && !w.hasGit) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (w.busy) Small(w.progress.ifEmpty { tr(R.string.reading_the_repository) }) else { Text(tr(R.string.this_project_has_no_git_history_yet)); Button(onClick = { w.start() }) { Text(tr(R.string.create_repository)) } }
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
            w.failed?.let { x -> Tile(line = MaterialTheme.colorScheme.error) { Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f).padding(vertical = 8.dp)) { Small(x, MaterialTheme.colorScheme.error) }; TextButton(onClick = { w.failed = null }) { Text(tr(R.string.close)) } } } }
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
        Small(if (left > 0) (if (left == 1) tr(R.string.one_file_with_conflicts_open_it_or) else tr(R.string.files_with_conflicts_open_them_or_choose, left)) else if (d == Git.Doing.REBASE) tr(R.string.conflicts_resolved_you_can_continue) else tr(R.string.conflicts_resolved_commit_to_finish), MaterialTheme.colorScheme.onErrorContainer)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (d == Git.Doing.REBASE) {
                TextButton(onClick = { w.proceed(false) }, enabled = !w.busy && left == 0) { Text(tr(R.string.continue_label)) }
                TextButton(onClick = { ask(Ask(tr(R.string.skip_this_commit), tr(R.string.the_changes_in_this_commit_are_left), tr(R.string.skip), true) { w.proceed(true) }) }, enabled = !w.busy) { Text(tr(R.string.skip)) }
            }
            TextButton(onClick = { ask(Ask(tr(R.string.cancel_2), tr(R.string.the_project_goes_back_to_how_it), tr(R.string.cancel_operation), true) { w.abort() }) }, enabled = !w.busy) { Text(tr(R.string.cancel_operation)) }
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
        if (s.changes.isEmpty()) item { Box(Modifier.padding(16.dp)) { Small(tr(if (w.listed) R.string.nothing_has_changed_since_the_last_commit else R.string.reading_the_repository)) } }
        else item {
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { w.stageAll() }, enabled = !w.busy && s.unstaged.isNotEmpty()) { Text(tr(R.string.stage_all)) }
                Menu(tr(R.string.all_changes), !w.busy && last != null && s.doing == null, listOf(
                    Act(tr(R.string.stash)) { ask(Ask(tr(R.string.stash), tr(R.string.everything_you_changed_leaves_the_project_an), tr(R.string.save), field = tr(R.string.name_optional), optional = true) { w.stash(it) }) },
                    Act(tr(R.string.discard_all), true) { ask(Ask(tr(R.string.discard_all_2), tr(R.string.the_files_go_back_to_the_last, s.changes.size), tr(R.string.discard_all), true) { w.discardAll() }) }
                ))
            }
        }
        changes(tr(R.string.staged), s.staged, true, w, vm, close, ask); changes(tr(R.string.not_staged), s.unstaged, false, w, vm, close, ask)
        if (w.stashes.isNotEmpty()) {
            item { Section(tr(R.string.stashed), w.stashes.size, null, false) {} }
            items(w.stashes, key = { "g${it.index}" }) { x ->
                Tile { Line(x.message, day(x.time), end = { Menu(x.message, !w.busy, listOf(
                    Act(tr(R.string.restore)) { w.unstash(x.index, true) }, Act(tr(R.string.restore_and_keep_stashed)) { w.unstash(x.index, false) },
                    Act(tr(R.string.delete), true) { ask(Ask(tr(R.string.delete_what_you_stashed), tr(R.string.can_no_longer_be_restored, x.message), tr(R.string.delete), true) { w.dropStash(x.index) }) }
                )) }) { w.show(x) } }
            }
        }
    }
    if (s.doing != Git.Doing.REBASE) Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        OutlinedTextField(value = message, onValueChange = { w.draft = it }, modifier = Modifier.fillMaxWidth(), label = { Text(if (amend) tr(R.string.corrected_message) else tr(R.string.what_changed)) }, maxLines = 4)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (last != null && s.doing == null) Row(Modifier.weight(1f).clickable { amend = !amend; if (amend && message.isBlank()) w.draft = last.message else if (!amend && message == last.message) w.draft = "" }, verticalAlignment = Alignment.CenterVertically) { Checkbox(amend, null, Modifier.padding(12.dp)); Small(tr(R.string.amend_the_last_one)) } else Spacer(Modifier.weight(1f))
            fun go(push: Boolean) { w.commitStaged(message, amend, push) { w.draft = ""; amend = false } }
            val ready = !w.busy && message.isNotBlank() && (amend || s.staged.isNotEmpty() || s.doing != null)
            Button(onClick = { go(false) }, enabled = ready) { Text("Commit") }
            Menu("commit", ready && s.remote != null && !amend, listOf(Act(tr(R.string.commit_and_push)) { go(true) }))
        }
        if (amend && s.tracked && s.ahead == 0) Small(tr(R.string.this_commit_was_already_pushed_amending_it), MaterialTheme.colorScheme.error)
    }
}

private fun LazyListScope.changes(title: String, l: List<Git.Change>, staged: Boolean, w: Workbench, vm: IdeViewModel, close: () -> Unit, ask: (Ask) -> Unit) {
    if (l.isEmpty()) return
    item(key = title) { Section(title, l.size, if (staged) tr(R.string.unstage_all) else null, !w.busy) { w.unstage(l.map { it.path }) } }
    items(l, key = { title + it.path }) { c ->
        val conflict = c.state == Git.State.CONFLICT
        Tile(line = if (conflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant) { Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Letter(c.state)
            Box(Modifier.weight(1f)) { Line(name(c.path), if (conflict) tr(R.string.in_conflict) else c.path.substringBeforeLast('/', ""), if (conflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, end = { Row {
                IconButton(onClick = { if (staged) w.unstage(listOf(c.path)) else w.stage(listOf(c.path)) }, enabled = !w.busy) { Icon(if (staged) Icons.Default.Remove else Icons.Default.Add, (if (staged) tr(R.string.unstage) else tr(R.string.stage)) + name(c.path)) }
                Menu(name(c.path), !w.busy, buildList {
                    if (c.state != Git.State.DELETED) add(Act(tr(R.string.open)) { vm.studio.hide(); vm.openFile(c.path); close() })
                    if (conflict) { add(Act(tr(R.string.keep_my_version)) { w.resolve(c.path, true) }); add(Act(tr(R.string.keep_the_incoming_version)) { w.resolve(c.path, false) }) }
                    if (c.state != Git.State.NEW) add(Act(tr(R.string.file_history)) { w.look(path = c.path) })
                    if (c.state == Git.State.NEW && !staged) add(Act(tr(R.string.ignore)) { w.ignore(c.path) })
                    if (!conflict) add(Act(tr(R.string.discard), true) { ask(Ask(tr(R.string.discard_changes_in, name(c.path)), if (c.state == Git.State.NEW) tr(R.string.the_file_is_new_and_will_be) else tr(R.string.it_goes_back_to_the_version_in), tr(R.string.discard), true) { w.discard(c.path) }) })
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
                if (c.side == Git.Side.IN) Chip(tr(R.string.to_pull), m.primaryContainer, m.onPrimaryContainer) else if (c.side == Git.Side.OUT) Chip(tr(R.string.to_push), AMBER.copy(alpha = 0.2f), m.onSurface)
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
        item(key = "cabeca") { Summary(vm, s, GitTab.HISTORY) }
        item(key = "filtros") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = w.onlyPath == null && w.onlyBranch == null, onClick = { w.look() }, label = { Text(tr(R.string.all_2)) })
                val p = w.onlyPath ?: open
                if (p != null) FilterChip(selected = w.onlyPath != null, onClick = { w.look(path = p) }, label = { Text(name(p)) })
                w.onlyBranch?.let { FilterChip(selected = true, onClick = { w.look() }, label = { Text(tr(R.string.branch_x, it)) }) }
                if (p != null) AssistChip(onClick = { w.blame(p) }, enabled = !w.busy, label = { Text(tr(R.string.who_changed_each_line)) })
            }
        }
        if (l.isEmpty() && !w.busy) item { Box(Modifier.padding(16.dp)) { Small(tr(if (w.reading) R.string.reading_the_repository else R.string.no_commits_yet)) } }
        items(l, key = { it.id }) { c ->
            val first = c.id == w.last?.id; val into = c.side == Git.Side.IN
            CommitCard(c, { w.show(c) }) { Menu(c.id.take(7), !w.busy, buildList {
                if (w.onlyBranch != null) add(Act(tr(R.string.cherry_pick_to, s.branch)) { w.pick(c.id) })
                add(Act(tr(R.string.create_branch_here)) { ask(Ask(tr(R.string.new_branch), tr(R.string.starts_at_x, c.id.take(7)), tr(R.string.create), field = tr(R.string.name)) { w.branchAt(it, c.id) }) })
                add(Act(tr(R.string.create_tag)) { ask(Ask(tr(R.string.new_tag), tr(R.string.marks_this_commit_for_example_as_a), tr(R.string.create), field = tr(R.string.name)) { w.tag(it, c.id) }) })
                add(Act(tr(R.string.copy_identifier)) { clip.setText(AnnotatedString(c.id)); vm.message = tr(R.string.identifier_copied) })
                // um commit por receber ainda não está nos ficheiros: não há o que anular
                if (w.onlyBranch == null && !into) {
                    if (c.parents < 2) add(Act(tr(R.string.revert_with_a_new_commit)) { w.revert(c.id) })
                    if (first && c.parents > 0) add(Act(tr(R.string.undo_the_commit_and_keep_the_changes)) { w.undo() })
                    if (!first) add(Act(tr(R.string.go_back_to_this_commit), true) { reset = c })
                }
            }) }
        }
        if (w.more) item { TextButton(onClick = { w.older() }, enabled = !w.busy, modifier = Modifier.fillMaxWidth()) { Text(tr(R.string.show_older)) } }
    }
    reset?.let { c ->
        var mode by remember { mutableStateOf(Git.Reset.MIXED) }
        AlertDialog(
            onDismissRequest = { reset = null }, title = { Text(tr(R.string.go_back_to, c.id.take(7))) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Git.Reset.entries.forEach { m -> Row(Modifier.fillMaxWidth().clickable { mode = m }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { RadioButton(mode == m, null, Modifier.padding(end = 12.dp)); Column { Text(m.label, color = if (m == Git.Reset.HARD) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface); Small(m.about) } } } } },
            confirmButton = { TextButton(onClick = { reset = null; w.reset(c.id, mode) }) { Text(tr(R.string.go_back), color = if (mode == Git.Reset.HARD) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) } }, dismissButton = { TextButton(onClick = { reset = null }) { Text(tr(R.string.cancel)) } }
        )
    }
}

@Composable
private fun ColumnScope.BranchesTab(vm: IdeViewModel, s: Git.Status, history: () -> Unit, ask: (Ask) -> Unit) {
    val w = vm.studio.work
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        item { Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { Button(onClick = { ask(Ask(tr(R.string.new_branch), tr(R.string.starts_from_the_current_state_of, s.branch), tr(R.string.create), field = tr(R.string.name)) { w.checkout(it, true) }) }, enabled = !w.busy && w.last != null && s.doing == null) { Text(tr(R.string.create_branch)) } } }
        for ((title, l) in listOf(tr(R.string.on_this_phone) to w.branches.filter { !it.remote }, tr(R.string.on_the_server) to w.branches.filter { it.remote })) if (l.isNotEmpty()) {
            item(key = title) { Section(title, l.size, null, false) {} }
            items(l, key = { "$title/${it.name}" }) { b ->
                val move = listOfNotNull(tr(R.string.to_push_x, b.ahead).takeIf { b.ahead > 0 }, tr(R.string.to_pull_x, b.behind).takeIf { b.behind > 0 })
                Tile(line = if (b.current) GREEN else MaterialTheme.colorScheme.outlineVariant) { Line(b.name, (listOfNotNull(tr(R.string.current).takeIf { b.current }) + move + b.message).joinToString(" · "), if (b.current) GREEN else MaterialTheme.colorScheme.onSurface, end = { Menu(b.name, !w.busy, buildList {
                    add(Act(tr(R.string.view_history)) { w.look(branch = b.name); history() })
                    if (!b.current) {
                        add(Act(tr(R.string.switch_to_this_one)) { w.checkout(if (b.remote) b.name.substringAfter('/') else b.name, false) })
                        add(Act(tr(R.string.merge_into_x, s.branch)) { w.merge(b.name) })
                        add(Act(tr(R.string.put_on_top_of_this_one, s.branch)) { ask(Ask(tr(R.string.rebase_x, s.branch), tr(R.string.the_commits_of_are_redone_on_top, s.branch, b.name), tr(R.string.rebase)) { w.rebase(b.name) }) })
                    }
                    if (!b.remote) add(Act(tr(R.string.rename_2)) { ask(Ask(tr(R.string.rename_2), "", tr(R.string.change), field = tr(R.string.name), initial = b.name) { if (it != b.name) w.renameBranch(b.name, it) }) })
                    if (b.remote) add(Act(tr(R.string.delete_from_the_server), true) { ask(Ask(tr(R.string.delete_from_the_server_2, b.name), tr(R.string.it_will_no_longer_exist_for_anyone), tr(R.string.delete), true) { w.deleteRemoteBranch(b.name) }) })
                    else if (!b.current) add(Act(tr(R.string.delete), true) { ask(Ask(tr(R.string.delete_x, b.name), if (b.merged) tr(R.string.the_commits_of_this_branch_are_already, s.branch) else tr(R.string.this_branch_has_commits_that_are_not, s.branch), tr(R.string.delete), true) { w.deleteBranch(b.name, !b.merged) }) })
                }) }) { w.look(branch = b.name); history() } }
            }
        }
        if (w.tags.isNotEmpty()) {
            item { Section(tr(R.string.tags), w.tags.size, if (s.remote != null) tr(R.string.push_all) else null, !w.busy) { w.pushTags() } }
            items(w.tags, key = { "t/" + it.name }) { t -> Tile { Line(t.name, t.commit.take(7), end = { Menu(t.name, !w.busy, listOf(
                Act(tr(R.string.create_branch_here)) { ask(Ask(tr(R.string.new_branch), tr(R.string.starts_at_x, t.name), tr(R.string.create), field = tr(R.string.name)) { w.branchAt(it, t.commit) }) },
                Act(tr(R.string.delete), true) { ask(Ask(tr(R.string.delete_x, t.name), tr(R.string.it_is_deleted_only_on_this_phone), tr(R.string.delete), true) { w.deleteTag(t.name) }) }
            )) }) { w.show(t) } } }
        }
    }
}

@Composable
private fun ColumnScope.RemotesTab(vm: IdeViewModel, s: Git.Status, history: () -> Unit, ask: (Ask) -> Unit) {
    val w = vm.studio.work; val on = !w.busy && s.remote != null && s.doing == null
    val start = "https://github.com/" + vm.store.login.ifEmpty { tr(R.string.owner) } + "/"
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { w.push(false) }, enabled = on, modifier = Modifier.weight(1f)) { Text(tr(R.string.push) + if (s.ahead > 0) " ${s.ahead}" else "") }
                    Menu("enviar", on, listOf(Act(tr(R.string.force_push), true) { ask(Ask(tr(R.string.force_push_2), tr(R.string.on_the_server_becomes_the_same_as, s.branch), tr(R.string.force_push), true) { w.push(true) }) }, Act(tr(R.string.push_tags)) { w.pushTags() }))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { w.pull(vm.store.gitRebase) }, enabled = on, modifier = Modifier.weight(1f)) { Text(tr(R.string.pull) + if (s.behind > 0) " ${s.behind}" else "") }
                    Menu("receber", on, listOf(Act(tr(R.string.pull_and_merge)) { w.pull(false) }, Act(tr(R.string.pull_and_rebase)) { w.pull(true) }))
                }
                OutlinedButton(onClick = { w.news(); history() }, enabled = !w.busy && s.remote != null, modifier = Modifier.fillMaxWidth()) { Text(tr(R.string.check_for_what_is_new)) }
            }
        }
        item { Section(tr(R.string.repositories), w.remotes.size, null, false) {} }
        items(w.remotes, key = { it.name }) { r -> Tile { Line(r.name, r.url.removePrefix("https://"), end = { Menu(r.name, !w.busy, listOf(
            Act(tr(R.string.change_address)) { ask(Ask(r.name, "", tr(R.string.save), field = tr(R.string.https_address), initial = r.url) { w.remote(it, r.name) }) },
            Act(tr(R.string.remove_2), true) { ask(Ask(tr(R.string.remove_x, r.name), tr(R.string.the_project_is_no_longer_linked_to), tr(R.string.remove_2), true) { w.removeRemote(r.name) }) }
        )) }) { ask(Ask(r.name, "", tr(R.string.save), field = tr(R.string.https_address), initial = r.url) { w.remote(it, r.name) }) } } }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    if (w.remotes.isEmpty()) ask(Ask(tr(R.string.link_to_a_repository), tr(R.string.first_create_an_empty_repository_on_github), tr(R.string.save), field = tr(R.string.https_address), initial = start) { w.remote(it, "origin") })
                    else ask(Ask(tr(R.string.another_repository), tr(R.string.give_it_a_short_name_the_address), tr(R.string.next), field = tr(R.string.name), initial = "upstream") { n -> if (w.remotes.any { it.name == n }) vm.message = tr(R.string.there_is_already_a_remote_called, n) else w.naming = n })
                }, enabled = !w.busy && w.hasGit) { Text(tr(R.string.link_repository)) }
                if (vm.store.login.isEmpty()) Small(tr(R.string.to_push_or_to_use_private_repositories))
            }
        }
    }
    w.naming?.let { n -> AskDialog(remember(n) { Ask(tr(R.string.address_of_x, n), "", tr(R.string.save), field = tr(R.string.https_address), initial = "https://github.com/") { w.remote(it, n) } }) { w.naming = null } }
}

@Composable
private fun ColumnScope.SettingsTab(vm: IdeViewModel, close: () -> Unit) {
    val w = vm.studio.work
    var name by remember { mutableStateOf(vm.store.gitName) }
    var email by remember { mutableStateOf(vm.store.gitEmail) }
    var rebase by remember { mutableStateOf(vm.store.gitRebase) }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr(R.string.who_signs_the_commits), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(tr(R.string.name)) }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = email, onValueChange = { email = it }, singleLine = true, label = { Text(tr(R.string.email)) }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { vm.store.gitName = name; vm.store.gitEmail = email; vm.message = tr(R.string.saved_it_applies_to_the_next_commits) }, enabled = name.trim() != vm.store.gitName || email.trim() != vm.store.gitEmail) { Text(tr(R.string.save)) }
        Small(tr(R.string.the_email_is_visible_in_the_commits))
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().clickable { rebase = !rebase; vm.store.gitRebase = rebase }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(tr(R.string.pull_without_merges)); Small(tr(R.string.when_you_pull_your_commits_go_on)) }
            Switch(rebase, null, Modifier.padding(start = 12.dp))
        }
        HorizontalDivider()
        Text("GitHub", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Small(if (vm.store.login.isEmpty()) tr(R.string.no_account_connected) else tr(R.string.connected_as_x, vm.store.login))
        OutlinedButton(onClick = { vm.askToken = true }) { Text(if (vm.store.login.isEmpty()) tr(R.string.connect_account) else tr(R.string.change_token)) }
        HorizontalDivider()
        OutlinedButton(onClick = { w.openIgnore(); close() }) { Text(tr(R.string.open_gitignore)) }
        Small(tr(R.string.says_which_files_git_does_not_see))
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun DiffDialog(title: String, text: String, close: () -> Unit) = AlertDialog(
    onDismissRequest = close, title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) }, confirmButton = { TextButton(onClick = close) { Text(tr(R.string.close)) } },
    text = {
        val l = remember(text) { text.lines().filterNot { it.startsWith("index ") || it.startsWith("--- ") || it.startsWith("+++ ") } }
        if (text.isBlank()) Text(tr(R.string.no_differences_in_the_text)) else LazyColumn(Modifier.heightIn(max = 480.dp).horizontalScroll(rememberScrollState())) {
            items(l) { x -> Text(x.ifEmpty { " " }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, softWrap = false, color = when { x.startsWith("+") -> GREEN; x.startsWith("-") -> MaterialTheme.colorScheme.error; x.startsWith("@@") || x.startsWith("diff ") -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.onSurface }) }
        }
    }
)

@Composable
private fun BlameDialog(title: String, l: List<Git.Blame>, close: () -> Unit) = AlertDialog(
    onDismissRequest = close, title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, confirmButton = { TextButton(onClick = close) { Text(tr(R.string.close)) } },
    text = {
        LazyColumn(Modifier.heightIn(max = 480.dp).horizontalScroll(rememberScrollState())) {
            items(l.size) { i ->
                val b = l[i]
                // o autor só aparece na primeira linha de cada bloco
                if (i == 0 || l[i - 1].commit != b.commit) Text(if (b.commit == null) tr(R.string.not_committed) else "${b.commit!!.take(7)} · ${b.author} · ${day(b.time)}", Modifier.padding(top = 8.dp), softWrap = false, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text("${i + 1}".padStart(4) + "  " + b.text, fontFamily = FontFamily.Monospace, softWrap = false, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
)
