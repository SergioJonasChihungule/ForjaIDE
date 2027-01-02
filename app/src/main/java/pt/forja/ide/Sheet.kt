package pt.forja.ide

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pt.forja.core.Problem
import pt.forja.core.Severity

/** Espaço que fica sempre livre por cima da folha, para a barra de estado continuar ao alcance do dedo. */
private val PILL = 76.dp
/** Largada abaixo disto, a folha fecha. */
private val SMALLEST = 110.dp
private val FLING = 500.dp

/** Os painéis de baixo: uma folha que segue o dedo e fica onde for largada. */
@Stable
class Sheet {
    /** Altura atual, em píxeis. */
    var px by mutableFloatStateOf(0f)
    /** Altura que o editor e a folha dividem. */
    var area by mutableIntStateOf(0)
    var dragging by mutableStateOf(false)
    /** O teclado está a escrever dentro da folha (terminal, filtro, pesquisa). */
    var focused by mutableStateOf(false)
}

@Composable
fun rememberSheet(vm: IdeViewModel): Sheet {
    val s = remember { Sheet() }
    val density = LocalDensity.current
    val open = vm.panel != null
    LaunchedEffect(open, vm.sheetHeight, s.dragging, density) {
        if (!s.dragging) animate(s.px, if (open) with(density) { vm.sheetHeight.dp.toPx() } else 0f) { v, _ -> s.px = v }
    }
    return s
}

/** Arrastar para cima abre e aumenta; para baixo diminui e fecha. Um gesto rápido basta para abrir ou fechar. */
@Composable
fun Modifier.dragsSheet(vm: IdeViewModel, s: Sheet): Modifier {
    val density = LocalDensity.current
    val pill = with(density) { PILL.toPx() }
    val smallest = with(density) { SMALLEST.toPx() }
    val fling = with(density) { FLING.toPx() }
    fun limit(v: Float) = v.coerceIn(0f, (s.area - pill).coerceAtLeast(0f))
    return draggable(
        rememberDraggableState { d -> s.px = limit(s.px - d) }, Orientation.Vertical,
        onDragStarted = { s.px = limit(s.px); s.dragging = true; if (vm.panel == null) vm.panel = vm.tab },
        onDragStopped = { speed ->
            if (speed > fling || speed > -fling && s.px < smallest) vm.panel = null
            else { val dp = s.px / density.density; vm.sheetHeight = if (speed < -fling) maxOf(dp, vm.sheetHeight) else dp }
            s.dragging = false
        }
    )
}

/**
 * Dá à folha a altura dela sem recompor o editor a cada movimento do dedo.
 * [full]: ocupa tudo, quando se escreve dentro dela com o teclado aberto.
 */
@Composable
fun Modifier.sheetHeight(s: Sheet, full: Boolean): Modifier {
    val density = LocalDensity.current
    val pill = with(density) { PILL.roundToPx() }
    val smallest = with(density) { SMALLEST.roundToPx() }
    return clipToBounds().layout { m, c ->
        val h = if (full) c.maxHeight else s.px.toInt().coerceIn(0, (c.maxHeight - pill).coerceAtLeast(0))
        // quase fechada, desliza para fora do ecrã em vez de espremer o que tem dentro
        val inner = maxOf(h, smallest)
        val p = m.measure(c.copy(minHeight = inner, maxHeight = inner))
        layout(p.width, h) { p.place(0, 0) }
    }
}

fun allProblems(vm: IdeViewModel): List<Problem> {
    val editor = vm.tabs.flatMap { it.problems } + vm.otherProblems
    // os da última compilação só contam onde o editor ainda não diz o mesmo
    return editor + vm.buildProblems.filter { b -> editor.none { it.file == b.file && it.line == b.line && it.severity == b.severity } }
}

/** Barra flutuante com o estado da compilação. É também a pega da folha: arrasta-se ou toca-se. */
@Composable
fun StatusPill(vm: IdeViewModel, s: Sheet) {
    val cs = MaterialTheme.colorScheme
    val busy = vm.phase == BuildPhase.RUNNING || vm.deploying
    val problems = allProblems(vm)
    val errors = problems.count { it.severity == Severity.ERROR }
    val open = vm.panel != null
    val title = when {
        vm.buildStatus.isNotEmpty() -> vm.buildStatus
        errors > 0 -> if (errors == 1) tr(R.string.one_error) else tr(R.string.errors_x, errors)
        else -> tr(R.string.ready_to_build)
    }
    val hint = when {
        open -> tr(R.string.drag_to_change_the_height_tap_to)
        problems.isNotEmpty() -> (if (problems.size == 1) tr(R.string.one_problem) else tr(R.string.problems_x, problems.size)) + tr(R.string.swipe_up_to_see)
        else -> tr(R.string.swipe_up_to_see_the_output_the)
    }
    Surface(
        onClick = { vm.panel = if (open) null else vm.tab },
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp).widthIn(max = 560.dp).fillMaxWidth().dragsSheet(vm, s).semantics { contentDescription = tr(R.string.bottom_panel) },
        shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerHigh.copy(alpha = 0.95f), shadowElevation = 6.dp
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.padding(top = 6.dp).size(28.dp, 3.dp).background(cs.outline, CircleShape))
            Text(title, Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, color = if (!busy && (vm.phase == BuildPhase.FAILED || vm.buildStatus.isEmpty() && errors > 0)) cs.error else cs.onSurface)
            Text(hint, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, color = cs.onSurfaceVariant)
            if (busy) LinearProgressIndicator(progress = { vm.progress }, modifier = Modifier.fillMaxWidth().height(3.dp))
        }
    }
}
