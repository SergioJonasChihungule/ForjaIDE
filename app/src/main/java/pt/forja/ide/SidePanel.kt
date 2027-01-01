package pt.forja.ide

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp

enum class Side(val label: String, internal val icon: ImageVector) { FILES("Ficheiros", Icons.Default.Folder), GIT("Git", Icons.Default.AccountTree) }

/** O menu lateral: os ficheiros e o Git, com a barra em baixo para trocar. [shown] diz se está à vista, porque a gaveta fechada continua composta. */
@Composable
internal fun SidePanel(vm: IdeViewModel, shown: Boolean, modifier: Modifier, close: () -> Unit) {
    val git = vm.side == Side.GIT; val w = vm.studio.work
    val focus = LocalFocusManager.current
    LaunchedEffect(shown, git, vm.project) { if (git) { focus.clearFocus(); if (shown) w.peek() } }
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // a árvore fica por baixo, para não esquecer as pastas abertas
            FileTree(vm, Modifier.fillMaxSize(), close)
            if (git) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Controlo de versões", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        if (w.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                    GitPage(vm, close)
                }
            }
        }
        if (!WindowInsets.isImeVisible) NavigationBar(windowInsets = WindowInsets(0, 0, 0, 0)) {
            Side.entries.forEach { s -> NavigationBarItem(selected = vm.side == s, onClick = { vm.side = s }, icon = { Icon(s.icon, null) }, label = { Text(s.label) }) }
        }
    }
}
