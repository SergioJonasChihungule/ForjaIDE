package pt.forja.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class Side(val label: String, val title: String, internal val icon: ImageVector) {
    FILES("Ficheiros", "", Icons.Default.Folder), GIT("Git", "Controlo de versões", Icons.Default.AccountTree), AI("IA", "Assistente de IA", Icons.Default.AutoAwesome),
    VARIANTS("Variantes", "Variantes de compilação", Icons.Default.Category), SETTINGS("Definições", "Definições", Icons.Default.Settings)
}

/** O menu lateral: uma página de cada vez, com a barra em baixo para trocar e para fechar o projeto. [shown] diz se está à vista, porque a gaveta fechada continua composta. */
@Composable
internal fun SidePanel(vm: IdeViewModel, shown: Boolean, modifier: Modifier, close: () -> Unit) {
    val side = vm.side; val w = vm.studio.work
    val focus = LocalFocusManager.current
    LaunchedEffect(shown, side, vm.project) { if (side != Side.FILES) { focus.clearFocus(); if (shown && side == Side.GIT) w.peek() } }
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // a árvore fica por baixo, para não esquecer as pastas abertas
            FileTree(vm, Modifier.fillMaxSize(), close)
            if (side != Side.FILES) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(side.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        if (side == Side.GIT && w.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                    when (side) {
                        Side.GIT -> GitPage(vm, close)
                        Side.AI -> AssistantPage(vm)
                        Side.VARIANTS -> VariantsPage(vm, close)
                        else -> SettingsContent(vm, Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {}
                    }
                }
            }
        }
        if (!WindowInsets.isImeVisible) SideBar(vm)
    }
}

/**
 * Seis destinos não cabem numa `NavigationBar` com a largura do menu: cada um ocupa aqui só o que o nome pede.
 * Com a letra do sistema aumentada, a barra desliza.
 */
@Composable
private fun SideBar(vm: IdeViewModel) {
    var asking by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).widthIn(min = maxWidth).padding(horizontal = 4.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Side.entries.forEach { s -> SideItem(s.label, s.icon, vm.side == s, Modifier.selectable(vm.side == s, role = Role.Tab) { vm.side = s }) }
            // compila-se em segundo plano: fechar a meio deitava fora o trabalho sem avisar
            SideItem("Fechar", Icons.Default.PowerSettingsNew, false, Modifier.clickable(onClickLabel = "Fechar o projeto", role = Role.Button) { if (vm.phase == BuildPhase.RUNNING || vm.deploying) asking = true else vm.close() }, MaterialTheme.colorScheme.error)
        }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false }, title = { Text("Fechar o projeto?") }, text = { Text("Há uma compilação em curso e vai ser parada. O código fica guardado.") },
        confirmButton = { TextButton(onClick = { asking = false; vm.close() }) { Text("Parar e fechar") } }, dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancelar") } }
    )
}

@Composable
private fun SideItem(label: String, icon: ImageVector, on: Boolean, action: Modifier, tint: Color? = null) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.clip(MaterialTheme.shapes.medium).then(action).widthIn(min = 46.dp).heightIn(min = 52.dp).padding(horizontal = 1.dp, vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        Box(Modifier.size(44.dp, 28.dp).clip(CircleShape).background(if (on) cs.secondaryContainer else Color.Transparent), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(22.dp), tint = tint ?: if (on) cs.onSecondaryContainer else cs.onSurfaceVariant) }
        Text(label, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp), color = if (on) cs.onSurface else cs.onSurfaceVariant, maxLines = 1, softWrap = false)
    }
}
