package pt.forja.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pt.forja.core.Completion
import pt.forja.core.Editing
import pt.forja.core.Style

/** Letra e cor do ícone de cada tipo de sugestão. */
@Composable
private fun badge(c: Completion): Pair<String, Color> {
    val k = LocalCode.current
    return when (c.kind) {
        "composable" -> "C" to k[Style.COMPOSABLE]
        "fun" -> "f" to k[Style.FUNCTION]
        "ext" -> "e" to k[Style.FUNCTION]
        "class", "interface", "object" -> c.kind.take(1).uppercase() to k[Style.NUMBER]
        "enum" -> "E" to k[Style.ANNOTATION]
        "var", "param" -> "v" to k[Style.PROPERTY]
        "prop" -> "p" to k[Style.PROPERTY]
        // um parâmetro obrigatório
        "arg" -> if (c.detail == "*") "*" to MaterialTheme.colorScheme.error else "=" to k[Style.KEYWORD]
        "tag" -> "<" to k[Style.TAG]
        "attr" -> "a" to k[Style.ATTR]
        "value" -> "=" to k[Style.STRING]
        "res" -> "@" to k[Style.PROPERTY]
        "package" -> "·" to MaterialTheme.colorScheme.outline
        else -> "›" to MaterialTheme.colorScheme.outline
    }
}

/** Lista de sugestões junto ao cursor. */
@Composable
fun CompletionList(vm: IdeViewModel, f: OpenFile, modifier: Modifier) {
    val list = f.completions
    val state = rememberLazyListState()
    LaunchedEffect(f.chosen, list) { if (f.chosen in list.indices) state.scrollToItem(maxOf(0, f.chosen - 2)) }
    Surface(modifier = modifier.shadow(6.dp, RoundedCornerShape(8.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)), shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        LazyColumn(state = state) {
            itemsIndexed(list) { i, c ->
                Row(
                    Modifier.fillMaxWidth().background(if (i == f.chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent).clickable { vm.accept(f, c) }.heightIn(min = 40.dp).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val (letter, color) = badge(c)
                    val swatch = if (c.kind == "color") pt.forja.core.ColorCode.parse(c.type) else null
                    if (swatch != null) Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(Color(swatch)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(3.dp)))
                    else Text(letter, Modifier.width(14.dp), color = color, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        buildAnnotatedString {
                            append(c.label)
                            val tail = if (c.kind.isEmpty() || c.kind == "arg") "" else c.detail
                            if (tail.isNotEmpty()) { val a = length; append(tail); addStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant), a, length) }
                        },
                        Modifier.weight(1f), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    val right = c.type.ifEmpty { if (c.kind.isEmpty()) c.detail else "" }.ifEmpty { c.import?.substringBeforeLast('.') ?: "" }
                    if (right.isNotEmpty()) Text(right, Modifier.widthIn(max = 110.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Parâmetros da chamada onde está o cursor, com o atual a negrito. */
@Composable
fun ParameterHint(i: CursorInfo, modifier: Modifier) {
    val scroll = rememberScrollState()
    Surface(modifier = modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp)), shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Text(
            buildAnnotatedString {
                // começa perto do parâmetro atual quando há muitos
                val from = if (i.active > 1) i.active - 1 else 0
                if (from > 0) append("… ")
                i.params.drop(from).forEachIndexed { k, p ->
                    if (k > 0) append(", ")
                    val a = length; append(p)
                    if (k + from == i.active) addStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary), a, length)
                }
            },
            Modifier.horizontalScroll(scroll).padding(horizontal = 10.dp, vertical = 5.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 1
        )
    }
}

@Composable
private fun Input(value: String, hint: String, onValue: (String) -> Unit, modifier: Modifier, onDone: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface).heightIn(min = 40.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) Text(hint, color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.bodyMedium)
        BasicTextField(
            value = value, onValueChange = onValue, modifier = Modifier.fillMaxWidth(), singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onDone() })
        )
    }
}

@Composable
fun FindBar(vm: IdeViewModel, f: OpenFile) {
    var with by remember { mutableStateOf("") }
    var replacing by remember { mutableStateOf(false) }
    val n = remember(f.value.text, vm.findText, vm.findCase) { vm.matches(f.value.text).size }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 8.dp, top = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Input(vm.findText, tr(R.string.search), { vm.findText = it }, Modifier.weight(1f)) { vm.findNext(f, true) }
            Text("$n", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { vm.findNext(f, false) }, enabled = n > 0) { Icon(Icons.Default.KeyboardArrowUp, tr(R.string.previous)) }
            IconButton(onClick = { vm.findNext(f, true) }, enabled = n > 0) { Icon(Icons.Default.KeyboardArrowDown, tr(R.string.next)) }
            IconButton(onClick = { vm.finding = false }) { Icon(Icons.Default.Close, tr(R.string.close_search)) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = vm.findCase, onClick = { vm.findCase = !vm.findCase }, label = { Text("Aa") })
            if (!replacing) TextButton(onClick = { replacing = true }) { Text(tr(R.string.replace)) } else {
                Input(with, tr(R.string.replace_with), { with = it }, Modifier.width(150.dp)) { vm.replaceOne(f, with) }
                TextButton(onClick = { vm.replaceOne(f, with) }, enabled = n > 0) { Text(tr(R.string.one)) }
                TextButton(onClick = { vm.replaceAll(f, with) }, enabled = n > 0) { Text(tr(R.string.all)) }
            }
        }
    }
}

@Composable
fun SurroundDialog(vm: IdeViewModel, f: OpenFile, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose, title = { Text(tr(R.string.surround_with)) }, confirmButton = { TextButton(onClick = onClose) { Text(tr(R.string.cancel)) } },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Editing.SURROUND.forEach { (n, t) -> Text(n, Modifier.fillMaxWidth().clickable { vm.apply(f) { Editing.surround(it, t) }; onClose() }.padding(vertical = 12.dp), fontFamily = FontFamily.Monospace) } } }
    )
}
