package pt.forja.ide

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/** Duração de uma passagem, em milissegundos. */
private const val PASS = 1900
private val HEAD = CubicBezierEasing(0.2f, 0f, 0.8f, 1f)
private val TAIL = CubicBezierEasing(0.4f, 0f, 1f, 1f)

/** Onda por baixo da barra de ações enquanto se compila ou instala. Flutua: não empurra nada do que está por baixo. */
@Composable
fun BuildWave(vm: IdeViewModel, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        vm.phase == BuildPhase.RUNNING || vm.deploying, modifier,
        enter = fadeIn() + expandVertically(expandFrom = Alignment.Top), exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top)
    ) { Wave(Modifier.fillMaxWidth().height(8.dp).semantics { contentDescription = tr(R.string.build_in_progress); progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) }
}

/** Uma onda ténue a toda a largura, percorrida por dois troços vivos que esticam e encolhem. */
@Composable
private fun Wave(modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    // com as animações desligadas no Android, fica uma onda parada e inteira
    val moving = remember { ValueAnimator.areAnimatorsEnabled() }
    val loop = rememberInfiniteTransition(label = "onda")
    val shift by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "ondular")
    val time by loop.animateFloat(0f, PASS.toFloat(), infiniteRepeatable(tween(PASS, easing = LinearEasing)), label = tr(R.string.progress))
    val path = remember { Path() }
    // shift e time só são lidos ao desenhar: a animação nunca recompõe nada
    Canvas(modifier) {
        val length = 20.dp.toPx(); val tall = 1.5.dp.toPx(); val step = 1.dp.toPx()
        val middle = size.height / 2
        val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val offset = if (moving) shift else 0f
        // a altura depende só de x e do instante, para os troços vivos assentarem na onda ténue
        fun y(x: Float) = middle + tall * sin(2 * PI.toFloat() * (x / length - offset))
        fun part(from: Float, to: Float) {
            path.rewind()
            if (to <= from) return
            path.moveTo(from, y(from))
            var x = from + step
            while (x < to) { path.lineTo(x, y(x)); x += step }
            path.lineTo(to, y(to))
        }
        val live = Brush.horizontalGradient(listOf(cs.primary, cs.tertiary))
        part(0f, size.width); drawPath(path, cs.primary, alpha = 0.22f, style = stroke)
        if (!moving) { drawPath(path, live, style = stroke); return@Canvas }
        fun at(start: Int, length: Int) = ((time - start) / length).coerceIn(0f, 1f)
        part(TAIL.transform(at(300, 900)) * size.width, HEAD.transform(at(0, 1000)) * size.width); drawPath(path, live, style = stroke)
        part(TAIL.transform(at(1000, 900)) * size.width, HEAD.transform(at(750, 900)) * size.width); drawPath(path, live, style = stroke)
    }
}
