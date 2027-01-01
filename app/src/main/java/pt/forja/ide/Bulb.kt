package pt.forja.ide

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay

enum class BulbKind { ERROR, WARNING, INTENTION }

/** Uma linha do menu da 💡. Com [children], abre um submenu. */
class BulbItem(val title: String, val kind: BulbKind, val children: List<BulbItem> = emptyList(), val run: () -> Unit = {})

/** O que a 💡 tem para oferecer. Só vale para o texto e a seleção com que foi calculado. */
class Bulb {
    var items by mutableStateOf<List<BulbItem>>(emptyList()); private set
    var open by mutableStateOf(false); private set
    var group by mutableStateOf<BulbItem?>(null); private set
    var chosen by mutableIntStateOf(0)
    private var text = ""
    private var at = TextRange.Zero
    val shown get() = group?.children ?: items

    fun set(l: List<BulbItem>, f: OpenFile) {
        // a mesma posição com novos erros do compilador: o menu aberto não se fecha
        if (!fits(f)) close()
        items = l; text = f.value.text; at = f.value.selection
        if (l.isEmpty()) close() else if (!open) chosen = 0 else if (group == null) chosen = chosen.coerceIn(l.indices)
    }
    fun fits(f: OpenFile) = f.value.selection == at && f.value.text == text
    fun show(f: OpenFile) { if (items.isEmpty() || !fits(f)) return; f.completions = emptyList(); group = null; chosen = 0; open = true }
    fun close() { open = false; group = null; chosen = 0 }
    fun pick(x: BulbItem) { if (x.children.isNotEmpty()) { group = x; chosen = 0 } else { close(); x.run() } }
    /** Volta ao menu anterior; no primeiro, fecha. */
    fun back() { val g = group; if (g == null) close() else { group = null; chosen = items.indexOf(g).coerceAtLeast(0) } }

    /** Teclado físico com o menu aberto. Devolve se a tecla foi usada. */
    fun key(k: Key, f: OpenFile): Boolean {
        if (!open || !fits(f)) return false
        val l = shown
        when (k) {
            Key.DirectionDown -> chosen = (chosen + 1) % l.size
            Key.DirectionUp -> chosen = (chosen + l.size - 1) % l.size
            Key.DirectionRight -> l.getOrNull(chosen)?.let { if (it.children.isNotEmpty()) pick(it) }
            Key.DirectionLeft -> if (group != null) back()
            Key.Enter, Key.NumPadEnter -> l.getOrNull(chosen)?.let { pick(it) }
            Key.Escape -> back()
            else -> { close(); return false }
        }
        return true
    }
}

private val ROW = 42.dp
private val YELLOW = Color(0xFFF2B33D)

/** A lâmpada na margem, na linha do cursor, e o menu que ela abre. Não tira o foco ao editor: o teclado fica onde está. */
@Composable
fun BoxScope.BulbLayer(vm: IdeViewModel, f: OpenFile, layout: () -> TextLayoutResult?, gutter: Int, line: Int) {
    val b = f.bulb
    LaunchedEffect(f, f.value.text, f.value.selection, f.problems) { delay(250); vm.lookAround(f) }
    val l = layout() ?: return
    if (b.items.isEmpty() || !b.fits(f) || f.window.height == 0 || line > l.lineCount || l.layoutInput.text.length != f.value.text.length) return
    val d = LocalDensity.current
    val pad = with(d) { 8.dp.toPx() }
    val top = (pad + l.getLineTop(line - 1) - f.vertical.value).toInt()
    val bottom = (pad + l.getLineBottom(line - 1) - f.vertical.value).toInt()
    // fora do ecrã não se vê nem se toca
    if (bottom <= 0 || top >= f.window.height) { LaunchedEffect(b) { b.close() }; return }
    val cs = MaterialTheme.colorScheme
    val error = b.items.any { it.kind == BulbKind.ERROR }
    val tint = if (error) cs.error else YELLOW

    if (b.open) {
        BackHandler { b.back() }
        Box(Modifier.matchParentSize().pointerInput(b) { detectTapGestures { b.close() } })
    }
    // a linha é mais baixa do que um dedo: a zona de toque passa dos limites dela
    val touch = with(d) { 40.dp.toPx() }.toInt().coerceAtLeast(bottom - top)
    val wide = maxOf(gutter + pad.toInt(), with(d) { 36.dp.toPx() }.toInt())
    Box(
        Modifier.offset { IntOffset(0, (top + bottom - touch) / 2) }.size(with(d) { wide.toDp() }, with(d) { touch.toDp() })
            .clickable(interactionSource = null, indication = null) { if (b.open) b.close() else b.show(f) },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(Modifier.size(with(d) { gutter.toDp() }, with(d) { (bottom - top).toDp() }).background(cs.surfaceContainerLow), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Lightbulb, if (error) "Corrigir erro" else "Ações para esta linha", Modifier.size(with(d) { (bottom - top).toDp() }.coerceAtMost(22.dp)), tint = tint)
        }
    }
    if (b.open) {
        val gap = with(d) { 4.dp.toPx() }.toInt()
        val want = with(d) { (ROW * (b.shown.size + if (b.group != null) 1 else 0) + 2.dp).toPx() }.toInt()
        val height = want.coerceIn(1, maxOf(1, f.window.height - 2 * gap))
        // por baixo da linha, por cima, ou onde couber: com o teclado aberto pode ter de a tapar
        val y = when { bottom + gap + height <= f.window.height -> bottom + gap; top - gap - height >= 0 -> top - gap - height; else -> f.window.height - height - gap }
        val x = gutter + gap
        val width = with(d) { 320.dp.toPx() }.toInt().coerceAtMost(f.window.width - x - gap)
        // janela própria para ficar acima da "gota" do cursor, que também é uma; sem foco, para o teclado não fechar
        Popup(offset = IntOffset(x, y), properties = PopupProperties(focusable = false, dismissOnClickOutside = false)) { Menu(b, Modifier.size(with(d) { width.toDp() }, with(d) { height.toDp() })) }
    }
}

@Composable
private fun Menu(b: Bulb, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val head = if (b.group != null) 1 else 0
    Surface(modifier = modifier.shadow(6.dp, RoundedCornerShape(8.dp)).border(1.dp, cs.outlineVariant, RoundedCornerShape(8.dp)), shape = RoundedCornerShape(8.dp), color = cs.surfaceContainerHigh) {
        // cada nível é uma lista nova: sem linhas reaproveitadas nem o deslocamento do anterior
        key(b.group) {
            val state = rememberLazyListState()
            LaunchedEffect(b.chosen) { state.scrollToItem(maxOf(0, b.chosen + head - 2)) }
            LazyColumn(state = state) {
                b.group?.let { g ->
                    item {
                        Row(Modifier.fillMaxWidth().clickable { b.back() }.height(ROW).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Voltar", Modifier.size(20.dp), tint = cs.onSurfaceVariant)
                            Text(g.title, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                        }
                    }
                }
                itemsIndexed(b.shown) { i, x ->
                    Row(
                        Modifier.fillMaxWidth().background(if (i == b.chosen) cs.secondaryContainer else Color.Transparent).clickable { b.pick(x) }.height(ROW).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val icon = if (x.kind == BulbKind.INTENTION) Icons.Default.AutoFixHigh else Icons.Default.Lightbulb
                        Icon(icon, null, Modifier.size(18.dp), tint = when (x.kind) { BulbKind.ERROR -> cs.error; BulbKind.WARNING -> YELLOW; BulbKind.INTENTION -> cs.onSurfaceVariant })
                        Text(x.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (x.children.isNotEmpty()) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = cs.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
