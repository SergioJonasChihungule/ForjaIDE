package pt.forja.ide

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Coffee
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Primeira abertura: boas-vindas, armazenamento, ambiente e instalação no terminal. */
@Composable
fun SetupScreen(vm: IdeViewModel) {
    val ask = rememberStorageRequest { ok -> vm.storageAnswered(); if (ok) vm.setupPage = 2 }
    val view = LocalView.current
    DisposableEffect(vm.installing) { view.keepScreenOn = vm.installing; onDispose { view.keepScreenOn = false } }
    BackHandler(enabled = vm.setupPage in 1..2) { vm.setupPage-- }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Steps(vm.setupPage)
        when (vm.setupPage) {
            0 -> Page(Icons.Default.Code, tr(R.string.welcome_to_forja), tr(R.string.create_preview_and_build_android_apps_with), tr(R.string.get_started), { vm.setupPage = 1 })
            1 -> Page(
                Icons.Default.Folder, tr(R.string.storage), tr(R.string.on_the_next_page_turn_on_access),
                if (vm.fullStorage) tr(R.string.continue_label) else tr(R.string.grant_permission), { if (vm.fullStorage) vm.setupPage = 2 else ask() }, if (vm.fullStorage) null else tr(R.string.not_now), { vm.setupPage = 2 }
            )
            2 -> Page(
                Icons.Default.Terminal, tr(R.string.development_environment), tr(R.string.download_what_is_needed_to_build_without, vm.tools.downloadSize / 1_000_000),
                if (vm.toolsReady) tr(R.string.finish) else tr(R.string.install_environment), { if (vm.toolsReady) vm.leaveSetup() else vm.installTools() }, if (vm.toolsReady) null else tr(R.string.later), { vm.leaveSetup() }, enabled = vm.toolsReady || vm.tools.supported
            ) {
                Component(Icons.Default.Coffee, "OpenJDK 17", tr(R.string.java_to_run_the_tools), vm.toolsReady)
                Component(Icons.Default.Android, "Android SDK 35", tr(R.string.downloaded_from_google), vm.toolsReady)
                Component(Icons.Default.Build, tr(R.string.kotlin_2_0_21_and_compose), tr(R.string.compiler_aapt2_d8_and_libraries), vm.toolsReady)
                Text(
                    if (vm.tools.supported) tr(R.string.by_installing_you_accept_the_android_sdk) else tr(R.string.the_compiler_is_only_available_for_64),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            else -> {
                TerminalView(vm.terminal, 11, Modifier.weight(1f).fillMaxWidth(), readOnly = true)
                when {
                    vm.toolsReady -> Main(tr(R.string.finish), true) { vm.leaveSetup() }
                    vm.installing -> Main(tr(R.string.stop), true) { vm.stopInstall() }
                    else -> { TextButton(onClick = { vm.leaveSetup() }) { Text(tr(R.string.later)) }; Main(tr(R.string.try_again), true) { vm.installTools() } }
                }
            }
        }
    }
}

@Composable
private fun Steps(now: Int) {
    Row(Modifier.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0..3) {
            val c = if (i <= now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest
            if (i > 0) Box(Modifier.width(36.dp).height(2.dp).background(c))
            Box(Modifier.size(11.dp).background(c, CircleShape))
        }
    }
}

@Composable
private fun ColumnScope.Page(icon: ImageVector, title: String, text: String, action: String, onAction: () -> Unit, other: String? = null, onOther: () -> Unit = {}, enabled: Boolean = true, content: @Composable ColumnScope.() -> Unit = {}) {
    Column(Modifier.weight(1f).widthIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.padding(vertical = 16.dp).size(96.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary) }
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        content()
    }
    if (other != null) TextButton(onClick = onOther) { Text(other) }
    Main(action, enabled, onAction)
}

@Composable
private fun Main(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp).height(56.dp), enabled = enabled, shape = RoundedCornerShape(16.dp)) { Text(text, style = MaterialTheme.typography.titleMedium) }
}

@Composable
private fun Component(icon: ImageVector, name: String, detail: String, done: Boolean) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) { Text(name, style = MaterialTheme.typography.titleMedium); Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (done) Icon(Icons.Default.CheckCircle, tr(R.string.installed), tint = MaterialTheme.colorScheme.primary)
        }
    }
}
