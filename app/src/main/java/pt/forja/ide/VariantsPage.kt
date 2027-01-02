package pt.forja.ide

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pt.forja.core.AppConfig
import pt.forja.core.Variant

/** Escolhe que versão da app o botão de compilar faz. A lista sai do build.gradle.kts, tal como no Android Studio. */
@Composable
internal fun VariantsPage(vm: IdeViewModel, close: () -> Unit) {
    val l = vm.variants; val now = vm.variant
    var creating by remember { mutableStateOf(false) }
    if (l.isEmpty() || now == null) {
        Box(Modifier.padding(16.dp)) { Text(if (vm.console) tr(R.string.a_console_program_has_no_variants_it) else tr(R.string.could_not_find_the_variants_is_missing, AppConfig.GRADLE)) }
        return
    }
    val busy = vm.phase == BuildPhase.RUNNING || vm.deploying
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(l, key = { it.name }) { v -> VariantCard(v, v.name == now.name, !busy) { vm.choose(v) } }
            item { TextButton(onClick = { creating = true }, enabled = !busy) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Text(tr(R.string.new_variant), Modifier.padding(start = 8.dp)) } }
            item { TextButton(onClick = { vm.openFile(AppConfig.GRADLE); close() }) { Text(tr(R.string.open_build_gradle_kts)) } }
        }
        Button(onClick = { close(); vm.build() }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(12.dp)) { Text(tr(R.string.build_x, now.name), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    if (creating) NewVariant({ creating = false }) { n, flavor -> creating = false; vm.newVariant(n, flavor) }
}

@Composable
private fun VariantCard(v: Variant, on: Boolean, enabled: Boolean, choose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = if (on) cs.secondaryContainer else cs.surfaceContainer, border = BorderStroke(1.dp, if (on) cs.primary else cs.outlineVariant)) {
        Row(Modifier.selectable(on, enabled = enabled, role = Role.RadioButton, onClick = choose).padding(start = 4.dp, end = 14.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = on, onClick = null, modifier = Modifier.padding(horizontal = 10.dp), enabled = enabled)
            Column(Modifier.weight(1f)) {
                Text(v.name, style = MaterialTheme.typography.titleSmall)
                Small("${v.applicationId ?: tr(R.string.no_identifier)} · ${v.versionName}")
                Small(if (v.debuggable) tr(R.string.testing_with_logs_and_breakpoints) else if (v.minify) tr(R.string.release_optimized_with_r8_and_without_logs) else tr(R.string.release_without_logs))
            }
        }
    }
}

@Composable
private fun NewVariant(onClose: () -> Unit, onOk: (String, Boolean) -> Unit) {
    var name by remember { mutableStateOf("") }
    var flavor by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose, title = { Text(tr(R.string.new_variant)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(selected = !flavor, onClick = { flavor = false }, label = { Text(tr(R.string.test_type)) }); FilterChip(selected = flavor, onClick = { flavor = true }, label = { Text(tr(R.string.flavor)) }) }
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(tr(R.string.name)) }, placeholder = { Text(if (flavor) tr(R.string.free) else tr(R.string.staging)) })
                Small((if (flavor) tr(R.string.another_edition_of_the_app_like_free) else tr(R.string.a_copy_of_debug_with_its_own)) + tr(R.string.it_installs_next_to_the_others_code, name.trim().ifEmpty { tr(R.string.name_2) }))
            }
        },
        confirmButton = { TextButton(onClick = { onOk(name.trim(), flavor) }, enabled = name.isNotBlank()) { Text(tr(R.string.create)) } }, dismissButton = { TextButton(onClick = onClose) { Text(tr(R.string.cancel)) } }
    )
}
