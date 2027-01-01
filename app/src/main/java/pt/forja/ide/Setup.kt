package pt.forja.ide

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> vm.storageAnswered(ok); if (ok) vm.setupPage = 2 }
    val view = LocalView.current
    DisposableEffect(vm.installing) { view.keepScreenOn = vm.installing; onDispose { view.keepScreenOn = false } }
    BackHandler(enabled = vm.setupPage in 1..2) { vm.setupPage-- }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Steps(vm.setupPage)
        when (vm.setupPage) {
            0 -> Page(Icons.Default.Code, "Bem-vindo à Forja", "Cria, pré-visualiza e compila apps Android com Kotlin e Compose, tudo neste dispositivo.", "Começar", { vm.setupPage = 1 })
            1 -> Page(
                Icons.Default.Folder, "Armazenamento", "Com esta permissão, os projetos ficam na pasta ForjaProjetos da memória do telemóvel: podes abri-los noutras apps e não se perdem ao desinstalar a Forja.",
                if (vm.storage) "Continuar" else "Conceder permissão", { if (vm.storage) vm.setupPage = 2 else ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) }, if (vm.storage) null else "Agora não", { vm.setupPage = 2 }
            )
            2 -> Page(
                Icons.Default.Terminal, "Ambiente de desenvolvimento", "Descarrega o que é preciso para compilar sem Internet. São ${vm.tools.downloadSize / 1_000_000} MB, uma única vez, e precisa de 900 MB livres.",
                if (vm.toolsReady) "Concluir" else "Instalar ambiente", { if (vm.toolsReady) vm.leaveSetup() else vm.installTools() }, if (vm.toolsReady) null else "Mais tarde", { vm.leaveSetup() }, enabled = vm.toolsReady || vm.tools.supported
            ) {
                Component(Icons.Default.Coffee, "OpenJDK 17", "Java para correr as ferramentas", vm.toolsReady)
                Component(Icons.Default.Android, "Android SDK 35", "Descarregado da Google", vm.toolsReady)
                Component(Icons.Default.Build, "Kotlin 2.0.21 e Compose", "Compilador, aapt2, D8 e bibliotecas", vm.toolsReady)
                Text(
                    if (vm.tools.supported) "Ao instalar, aceitas a licença do Android SDK em developer.android.com/studio/terms." else "O compilador só existe para processadores de 64 bits. Neste dispositivo podes editar, pré-visualizar e compilar no GitHub.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            else -> {
                TerminalView(vm.terminal, 11, Modifier.weight(1f).fillMaxWidth(), readOnly = true)
                when {
                    vm.toolsReady -> Main("Concluir", true) { vm.leaveSetup() }
                    vm.installing -> Main("Parar", true) { vm.stopInstall() }
                    else -> { TextButton(onClick = { vm.leaveSetup() }) { Text("Mais tarde") }; Main("Tentar de novo", true) { vm.installTools() } }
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
            if (done) Icon(Icons.Default.CheckCircle, "Instalado", tint = MaterialTheme.colorScheme.primary)
        }
    }
}
