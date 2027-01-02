package pt.forja.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdsClick
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import pt.forja.core.Fn
import pt.forja.core.ModV
import pt.forja.core.Scaffold as Generator
import pt.forja.core.UiNode

@Composable
fun PreviewPane(vm: IdeViewModel, modifier: Modifier = Modifier) {
    val e = vm.preview
    var devices by remember { mutableStateOf(false) }
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                TextButton(onClick = { devices = true }) { Text(e.device.label) }
                DropdownMenu(devices, { devices = false }) {
                    DEVICES.forEach { d -> DropdownMenuItem(text = { Text("${d.label} (${d.w} × ${d.h})") }, onClick = { devices = false; e.choose(d) }) }
                    listOf(0.85f, 1f, 1.3f, 1.6f, 2f).forEach { s -> DropdownMenuItem(text = { Text(tr(R.string.text_at_x, (s * 100).toInt(), if (e.fontScale == s) tr(R.string.in_use) else "")) }, onClick = { devices = false; e.fontScale = s }) }
                }
            }
            IconButton(onClick = { e.rotate() }) { Icon(Icons.Default.ScreenRotation, tr(R.string.rotate)) }
            IconButton(onClick = { e.toggleDark() }) { Icon(if (e.dark) Icons.Default.LightMode else Icons.Default.DarkMode, if (e.dark) tr(R.string.light_theme) else tr(R.string.dark_theme)) }
            IconToggleButton(checked = e.inspect, onCheckedChange = { e.inspect = it; e.inspected = null }) { Icon(Icons.Default.AdsClick, tr(R.string.inspect_elements)) }
            IconButton(onClick = { e.reset() }) { Icon(Icons.Default.Refresh, tr(R.string.reset_state)) }
        }
        if (e.previews.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            e.previews.forEach { p -> FilterChip(selected = p === e.selected, onClick = { e.select(p) }, label = { Text(p.title) }) }
        }
        e.error?.let { x ->
            Column(Modifier.fillMaxWidth().clickable(enabled = x.file.isNotEmpty()) { vm.goTo(x.file, x.pos) }.background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp)) {
                Text(x.message ?: tr(R.string.error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                if (x.file.isNotEmpty()) Text(tr(R.string.tap_to_open, x.file.substringAfterLast('/')), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (e.warnings.isNotEmpty()) Text(e.warnings.first() + if (e.warnings.size > 1) tr(R.string.and_more_x, e.warnings.size - 1) else "", Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (e.selected == null && e.error == null) Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Text(if (Generator.usesCompose(vm.allTexts)) tr(R.string.create_a_function_with_preview_to_see) else if (vm.console) tr(R.string.a_console_program_has_no_screen_tap) else tr(R.string.this_project_is_pure_kotlin_without_compose)) }
        else BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
            val scale = minOf(maxWidth.value / e.width, maxHeight.value / e.height, 1f).coerceAtLeast(0.1f)
            DeviceScreen(e, scale)
        }
        e.inspected?.let { Inspector(vm, it) }
    }
}

/** O ecrã em miniatura, a funcionar. Também é o que a galeria de modelos mostra. */
@Composable
fun DeviceScreen(e: PreviewEngine, scale: Float) {
    val host = remember(e) { RenderHost(e) }
    val outer = LocalDensity.current
    val dark = e.selected?.dark ?: e.dark
    val accent = MaterialTheme.colorScheme.primary
    Box(Modifier.size((e.width * scale).dp, (e.height * scale).dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))) {
        // Reduzir a densidade dá um ecrã em miniatura com o layout de tamanho real
        CompositionLocalProvider(LocalDensity provides Density(outer.density * scale, e.fontScale), LocalHost provides host) {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    // ao mudar de pré-visualização os estados dos componentes não podem ser reaproveitados
                    key(e.selected?.function, e.selected?.title) { Box(Modifier.fillMaxSize()) { Nodes(e.tree, this) } }
                    val overlays = remember(e.tree) { ArrayList<UiNode>().also { l -> e.tree.forEach { n -> n.walk { x, _ -> if (x.name in OVERLAYS) l.add(x) } } } }
                    overlays.forEach { n -> key(n.key) { Overlay(n) } }
                }
            }
        }
        if (e.inspect) {
            var origin by remember { mutableStateOf(Offset.Zero) }
            val sel = e.inspected?.let { host.bounds[it.key]?.first }
            Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.drawBehind { if (sel != null) drawRect(accent, sel.topLeft - origin, sel.size, style = Stroke(2.dp.toPx())) }.pointerInput(e) {
                detectTapGestures { p ->
                    val live = HashSet<Long>(); e.tree.forEach { n -> n.walk { x, _ -> live.add(x.key) } }
                    e.inspected = host.bounds.values.filter { it.second.key in live && it.first.contains(p + origin) }.minByOrNull { it.first.width * it.first.height }?.second
                }
            })
        }
    }
}

@Composable
private fun Inspector(vm: IdeViewModel, n: UiNode) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(n.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { vm.goTo(n.file, n.pos) }) { Text(tr(R.string.go_to_code)) }
        }
        VisualEditor(vm, n)
        n.args.filter { it.value !is Fn && it.value != null }.entries.take(6).forEach { (k, v) ->
            Text("$k = ${if (v is ModV) v.ops.joinToString(".") else v}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
