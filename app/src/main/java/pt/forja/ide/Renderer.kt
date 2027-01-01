package pt.forja.ide

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import pt.forja.core.ColorV
import pt.forja.core.Fn
import pt.forja.core.ModV
import pt.forja.core.PagerV
import pt.forja.core.Rec
import pt.forja.core.Sym
import pt.forja.core.UiNode
import pt.forja.core.Dp as DpV
import pt.forja.core.Sp as SpV

/** Liga a árvore interpretada aos componentes reais do Material 3. */
class RenderHost(val engine: PreviewEngine) {
    val bounds = HashMap<Long, Pair<Rect, UiNode>>()
}
val LocalHost = staticCompositionLocalOf<RenderHost> { error("Sem RenderHost") }
private val LocalScaffoldPadding = compositionLocalOf { PaddingValues(0.dp) }
val OVERLAYS = setOf("AlertDialog", "Dialog", "ModalBottomSheet")

@Composable
fun Nodes(l: List<UiNode>?, scope: Any? = null) { l?.forEach { n -> key(n.key) { Node(n, scope) } } }

private fun UiNode.has(s: String) = slots.containsKey(s)
@Composable private fun Slot(n: UiNode, s: String, scope: Any? = null) = Nodes(n.slots[s], scope)
private fun slot(n: UiNode, s: String): (@Composable () -> Unit)? = if (n.has(s)) { { Slot(n, s) } } else null
private fun UiNode.bool(k: String, d: Boolean) = args[k] as? Boolean ?: d
private fun UiNode.num(k: String): Float? = (args[k] as? Number)?.toFloat()
private fun UiNode.str(k: String) = args[k]?.toString() ?: ""

@Composable
private fun UiNode.click(k: String = "onClick"): () -> Unit { val h = LocalHost.current; val f = args[k]; return { h.engine.send(f) } }

// ---- conversão de valores ----

private fun dp(v: Any?): Dp? = when (v) { is DpV -> v.v.dp; is Sym -> if (v.path.endsWith("Infinity")) Dp.Infinity else null; else -> null }
private fun sp(v: Any?): TextUnit = when (v) { is SpV -> if (v.em) v.v.em else v.v.sp; else -> TextUnit.Unspecified }
private fun f(v: Any?): Float? = (v as? Number)?.toFloat()

@Composable
private fun color(v: Any?): Color? = resolve(v, MaterialTheme.colorScheme, LocalContentColor.current)

private fun resolve(v: Any?, c: ColorScheme, content: Color): Color? = when (v) {
    is ColorV -> Color(v.argb.toInt())
    is Sym -> if (v.path == "LocalContentColor.current") content else if (".colorScheme." in v.path) when (v.path.substringAfterLast('.')) {
        "primary" -> c.primary; "onPrimary" -> c.onPrimary; "primaryContainer" -> c.primaryContainer; "onPrimaryContainer" -> c.onPrimaryContainer
        "secondary" -> c.secondary; "onSecondary" -> c.onSecondary; "secondaryContainer" -> c.secondaryContainer; "onSecondaryContainer" -> c.onSecondaryContainer
        "tertiary" -> c.tertiary; "onTertiary" -> c.onTertiary; "tertiaryContainer" -> c.tertiaryContainer; "onTertiaryContainer" -> c.onTertiaryContainer
        "background" -> c.background; "onBackground" -> c.onBackground; "surface" -> c.surface; "onSurface" -> c.onSurface
        "surfaceVariant" -> c.surfaceVariant; "onSurfaceVariant" -> c.onSurfaceVariant; "surfaceContainer" -> c.surfaceContainer
        "surfaceContainerLow" -> c.surfaceContainerLow; "surfaceContainerLowest" -> c.surfaceContainerLowest; "surfaceContainerHigh" -> c.surfaceContainerHigh
        "surfaceContainerHighest" -> c.surfaceContainerHighest; "inverseSurface" -> c.inverseSurface; "inverseOnSurface" -> c.inverseOnSurface
        "error" -> c.error; "onError" -> c.onError; "errorContainer" -> c.errorContainer; "onErrorContainer" -> c.onErrorContainer
        "outline" -> c.outline; "outlineVariant" -> c.outlineVariant; "scrim" -> c.scrim; else -> null
    } else null
    is Rec -> if (v.name.endsWith(".copy")) resolve(Sym(v.name.removeSuffix(".copy")), c, content)?.let { b -> f(v.arg("alpha", 0))?.let { b.copy(alpha = it.coerceIn(0f, 1f)) } ?: b } else null
    else -> null
}

private fun scheme(v: Any?, base: ColorScheme): ColorScheme {
    val r = v as? Rec ?: return base
    val b = when (r.name) { "darkColorScheme", "dynamicDarkColorScheme" -> darkColorScheme(); "lightColorScheme", "dynamicLightColorScheme" -> lightColorScheme(); else -> base }
    fun g(n: String, d: Color) = resolve(r[n], b, d) ?: d
    return b.copy(
        primary = g("primary", b.primary), onPrimary = g("onPrimary", b.onPrimary), primaryContainer = g("primaryContainer", b.primaryContainer), onPrimaryContainer = g("onPrimaryContainer", b.onPrimaryContainer),
        secondary = g("secondary", b.secondary), onSecondary = g("onSecondary", b.onSecondary), secondaryContainer = g("secondaryContainer", b.secondaryContainer), onSecondaryContainer = g("onSecondaryContainer", b.onSecondaryContainer),
        tertiary = g("tertiary", b.tertiary), onTertiary = g("onTertiary", b.onTertiary), tertiaryContainer = g("tertiaryContainer", b.tertiaryContainer), onTertiaryContainer = g("onTertiaryContainer", b.onTertiaryContainer),
        background = g("background", b.background), onBackground = g("onBackground", b.onBackground), surface = g("surface", b.surface), onSurface = g("onSurface", b.onSurface),
        surfaceVariant = g("surfaceVariant", b.surfaceVariant), onSurfaceVariant = g("onSurfaceVariant", b.onSurfaceVariant), error = g("error", b.error), onError = g("onError", b.onError),
        outline = g("outline", b.outline), outlineVariant = g("outlineVariant", b.outlineVariant), surfaceContainer = g("surfaceContainer", b.surfaceContainer),
        surfaceContainerLow = g("surfaceContainerLow", b.surfaceContainerLow), surfaceContainerHigh = g("surfaceContainerHigh", b.surfaceContainerHigh), surfaceContainerHighest = g("surfaceContainerHighest", b.surfaceContainerHighest)
    )
}

private fun styleOf(v: Any?, t: Typography, c: ColorScheme): TextStyle? = when (v) {
    is Sym -> when (v.path.substringAfterLast('.')) {
        "displayLarge" -> t.displayLarge; "displayMedium" -> t.displayMedium; "displaySmall" -> t.displaySmall
        "headlineLarge" -> t.headlineLarge; "headlineMedium" -> t.headlineMedium; "headlineSmall" -> t.headlineSmall
        "titleLarge" -> t.titleLarge; "titleMedium" -> t.titleMedium; "titleSmall" -> t.titleSmall
        "bodyLarge" -> t.bodyLarge; "bodyMedium" -> t.bodyMedium; "bodySmall" -> t.bodySmall
        "labelLarge" -> t.labelLarge; "labelMedium" -> t.labelMedium; "labelSmall" -> t.labelSmall
        else -> null
    }
    is Rec -> (if (v.name.endsWith(".copy")) styleOf(Sym(v.name.removeSuffix(".copy")), t, c) else TextStyle()).let { b ->
        (b ?: TextStyle()).merge(TextStyle(
            color = resolve(v["color"], c, Color.Unspecified) ?: Color.Unspecified, fontSize = sp(v["fontSize"]), fontWeight = weight(v["fontWeight"]), fontStyle = italic(v["fontStyle"]),
            fontFamily = family(v["fontFamily"]), letterSpacing = sp(v["letterSpacing"]), textDecoration = decoration(v["textDecoration"]), textAlign = align(v["textAlign"]) ?: TextAlign.Unspecified, lineHeight = sp(v["lineHeight"])
        ))
    }
    else -> null
}
private fun typography(v: Any?, b: Typography, c: ColorScheme): Typography {
    val r = v as? Rec ?: return b
    fun g(n: String, d: TextStyle) = styleOf(r[n], b, c)?.let { d.merge(it) } ?: d
    return b.copy(
        displayLarge = g("displayLarge", b.displayLarge), displayMedium = g("displayMedium", b.displayMedium), displaySmall = g("displaySmall", b.displaySmall),
        headlineLarge = g("headlineLarge", b.headlineLarge), headlineMedium = g("headlineMedium", b.headlineMedium), headlineSmall = g("headlineSmall", b.headlineSmall),
        titleLarge = g("titleLarge", b.titleLarge), titleMedium = g("titleMedium", b.titleMedium), titleSmall = g("titleSmall", b.titleSmall),
        bodyLarge = g("bodyLarge", b.bodyLarge), bodyMedium = g("bodyMedium", b.bodyMedium), bodySmall = g("bodySmall", b.bodySmall),
        labelLarge = g("labelLarge", b.labelLarge), labelMedium = g("labelMedium", b.labelMedium), labelSmall = g("labelSmall", b.labelSmall)
    )
}

private fun last(v: Any?) = (v as? Sym)?.path?.substringAfterLast('.')
private fun weight(v: Any?): FontWeight? = if (v is Rec) (v.pos(0) as? Int)?.let { FontWeight(it.coerceIn(1, 1000)) } else when (last(v)) {
    "Thin", "W100" -> FontWeight.Thin; "ExtraLight", "W200" -> FontWeight.ExtraLight; "Light", "W300" -> FontWeight.Light; "Normal", "W400" -> FontWeight.Normal
    "Medium", "W500" -> FontWeight.Medium; "SemiBold", "W600" -> FontWeight.SemiBold; "Bold", "W700" -> FontWeight.Bold; "ExtraBold", "W800" -> FontWeight.ExtraBold; "Black", "W900" -> FontWeight.Black
    else -> null
}
private fun italic(v: Any?): FontStyle? = when (last(v)) { "Italic" -> FontStyle.Italic; "Normal" -> FontStyle.Normal; else -> null }
private fun family(v: Any?): FontFamily? = when (last(v)) { "Monospace" -> FontFamily.Monospace; "Serif" -> FontFamily.Serif; "SansSerif" -> FontFamily.SansSerif; "Cursive" -> FontFamily.Cursive; else -> null }
private fun decoration(v: Any?): TextDecoration? = when (last(v)) { "Underline" -> TextDecoration.Underline; "LineThrough" -> TextDecoration.LineThrough; "None" -> TextDecoration.None; else -> null }
private fun align(v: Any?): TextAlign? = when (last(v)) { "Center" -> TextAlign.Center; "End" -> TextAlign.End; "Start" -> TextAlign.Start; "Left" -> TextAlign.Left; "Right" -> TextAlign.Right; "Justify" -> TextAlign.Justify; else -> null }

private fun shape(v: Any?, s: Shapes): Shape? = when (v) {
    is Sym -> when (v.path.substringAfterLast('.')) {
        "CircleShape" -> CircleShape; "RectangleShape" -> RectangleShape
        "extraSmall" -> s.extraSmall; "small" -> s.small; "medium" -> s.medium; "large" -> s.large; "extraLarge" -> s.extraLarge; else -> null
    }
    is Rec -> {
        val cut = v.name == "CutCornerShape"
        val a = v.pos(0)
        val pct = (a as? Int) ?: (v["percent"] as? Int)
        if (v.name != "RoundedCornerShape" && !cut) null
        else if (pct != null) pct.coerceIn(0, 100).let { if (cut) CutCornerShape(it) else RoundedCornerShape(it) }
        else {
            val one = v.args.size == 1 && v.args[0].first == null
            fun c(n: String, i: Int) = (if (one) dp(a) else dp(v.arg(n, i))) ?: 0.dp
            if (cut) CutCornerShape(c("topStart", 0), c("topEnd", 1), c("bottomEnd", 2), c("bottomStart", 3)) else RoundedCornerShape(c("topStart", 0), c("topEnd", 1), c("bottomEnd", 2), c("bottomStart", 3))
        }
    }
    else -> null
}

private fun brush(v: Any?, c: ColorScheme): Brush? {
    val r = v as? Rec ?: return null
    if (!r.name.startsWith("Brush.")) return null
    val l = ((r["colors"] ?: r.pos(0)) as? List<*>)?.mapNotNull { resolve(it, c, Color.Unspecified) } ?: return null
    val cs = if (l.size < 2) List(2) { l.firstOrNull() ?: Color.Transparent } else l
    return when (r.name.removePrefix("Brush.")) { "horizontalGradient" -> Brush.horizontalGradient(cs); "linearGradient" -> Brush.linearGradient(cs); "radialGradient" -> Brush.radialGradient(cs); "sweepGradient" -> Brush.sweepGradient(cs); else -> Brush.verticalGradient(cs) }
}

private fun padding(r: Rec): PaddingValues {
    fun g(n: String) = (dp(r[n]) ?: 0.dp).coerceAtLeast(0.dp)
    val p = r.args.filter { it.first == null }.map { (dp(it.second) ?: 0.dp).coerceAtLeast(0.dp) }
    if (r["all"] != null) return PaddingValues(g("all"))
    return when (p.size) {
        1 -> if (r.args.size == 1) PaddingValues(p[0]) else PaddingValues(p[0], g("top").coerceAtLeast(g("vertical")), g("end"), g("bottom").coerceAtLeast(g("vertical")))
        2 -> PaddingValues(p[0], p[1])
        4 -> PaddingValues(p[0], p[1], p[2], p[3])
        else -> PaddingValues(start = g("start") + g("horizontal"), top = g("top") + g("vertical"), end = g("end") + g("horizontal"), bottom = g("bottom") + g("vertical"))
    }
}
private fun pad(v: Any?): PaddingValues? = if (v is Rec && v.name == "PaddingValues") padding(v) else null

private fun alignment(v: Any?): Alignment? = when (last(v)) {
    "TopStart" -> Alignment.TopStart; "TopCenter" -> Alignment.TopCenter; "TopEnd" -> Alignment.TopEnd; "CenterStart" -> Alignment.CenterStart; "Center" -> Alignment.Center
    "CenterEnd" -> Alignment.CenterEnd; "BottomStart" -> Alignment.BottomStart; "BottomCenter" -> Alignment.BottomCenter; "BottomEnd" -> Alignment.BottomEnd; else -> null
}
private fun horizontal(v: Any?): Alignment.Horizontal = when (last(v)) { "CenterHorizontally" -> Alignment.CenterHorizontally; "End" -> Alignment.End; else -> Alignment.Start }
private fun vertical(v: Any?, d: Alignment.Vertical = Alignment.Top): Alignment.Vertical = when (last(v)) { "CenterVertically" -> Alignment.CenterVertically; "Bottom" -> Alignment.Bottom; "Top" -> Alignment.Top; else -> d }
private fun vArr(v: Any?): Arrangement.Vertical = when {
    v is Rec && v.name.endsWith("spacedBy") -> v.args.getOrNull(1)?.let { Arrangement.spacedBy(dp(v.arg("space", 0)) ?: 0.dp, vertical(it.second)) } ?: Arrangement.spacedBy(dp(v.arg("space", 0)) ?: 0.dp)
    else -> when (last(v)) { "Center" -> Arrangement.Center; "Bottom" -> Arrangement.Bottom; "SpaceBetween" -> Arrangement.SpaceBetween; "SpaceAround" -> Arrangement.SpaceAround; "SpaceEvenly" -> Arrangement.SpaceEvenly; else -> Arrangement.Top }
}
private fun hArr(v: Any?): Arrangement.Horizontal = when {
    v is Rec && v.name.endsWith("spacedBy") -> v.args.getOrNull(1)?.let { Arrangement.spacedBy(dp(v.arg("space", 0)) ?: 0.dp, horizontal(it.second)) } ?: Arrangement.spacedBy(dp(v.arg("space", 0)) ?: 0.dp)
    else -> when (last(v)) { "Center" -> Arrangement.Center; "End" -> Arrangement.End; "SpaceBetween" -> Arrangement.SpaceBetween; "SpaceAround" -> Arrangement.SpaceAround; "SpaceEvenly" -> Arrangement.SpaceEvenly; else -> Arrangement.Start }
}
@Composable private fun border(v: Any?): BorderStroke? = (v as? Rec)?.takeIf { it.name == "BorderStroke" }?.let { r -> val b = r["brush"] ?: r["color"]; BorderStroke(dp(r["width"]) ?: 1.dp, color(b) ?: Color.Gray) }

private val iconCache = HashMap<String, ImageVector?>()
/** Procura o ícone por reflexão, para suportar toda a biblioteca material-icons-extended. */
private fun icon(v: Any?): ImageVector? {
    val p = (v as? Sym)?.path ?: return null
    if (!p.startsWith("Icons.")) return null
    return iconCache.getOrPut(p) {
        try {
            val parts = p.split('.').map { if (it == "Default") "Filled" else it }
            val name = parts.last()
            val group = parts.drop(1).dropLast(1)
            val holder = Class.forName("androidx.compose.material.icons.Icons$" + group.joinToString("$"))
            val cls = Class.forName("androidx.compose.material.icons." + group.joinToString(".") { it.lowercase() } + "." + name + "Kt")
            cls.getMethod("get$name", holder).invoke(null, holder.getField("INSTANCE").get(null)) as? ImageVector
        } catch (_: Exception) { null }
    }
}

// ---- modificadores ----

/** Um scroll dentro de outro receberia altura infinita e deitava a aplicação abaixo; aqui fica limitado. */
private fun Modifier.bounded(vertical: Boolean) = layout { m, c ->
    val max = 1500.dp.roundToPx()
    val k = if (vertical && !c.hasBoundedHeight) Constraints(c.minWidth, c.maxWidth, c.minHeight.coerceAtMost(max), max) else if (!vertical && !c.hasBoundedWidth) Constraints(c.minWidth.coerceAtMost(max), max, c.minHeight, c.maxHeight) else c
    val p = m.measure(k)
    layout(p.width, p.height) { p.place(0, 0) }
}

@Composable
private fun mod(n: UiNode, scope: Any?): Modifier {
    val host = LocalHost.current
    var m: Modifier = Modifier
    if (host.engine.inspect) m = m.onGloballyPositioned { host.bounds[n.key] = it.boundsInRoot() to n }
    val ops = (n.args["modifier"] as? ModV)?.ops ?: return m
    for (r in ops) m = op(m, r, scope, host)
    return m
}

@Composable
private fun op(m: Modifier, r: Rec, scope: Any?, host: RenderHost): Modifier {
    val cs = MaterialTheme.colorScheme
    val shapes = MaterialTheme.shapes
    val content = LocalContentColor.current
    val scaffold = LocalScaffoldPadding.current
    val scroll = rememberScrollState()
    fun col(v: Any?) = resolve(v, cs, content)
    val a = r.pos(0)
    return try {
        when (r.name) {
            "padding" -> m.padding(if (a is Sym && a.path == "@scaffoldPadding" || r["paddingValues"] is Sym) scaffold else (a as? Rec)?.let { pad(it) } ?: padding(r))
            "fillMaxSize" -> m.fillMaxSize(f(r.arg("fraction", 0)) ?: 1f)
            "fillMaxWidth" -> m.fillMaxWidth(f(r.arg("fraction", 0)) ?: 1f)
            "fillMaxHeight" -> m.fillMaxHeight(f(r.arg("fraction", 0)) ?: 1f)
            "size" -> { val w = dp(r.arg("width", 0) ?: r["size"]); val h = dp(r.arg("height", 1)); if (w == null) m else if (h == null) m.size(w) else m.size(w, h) }
            "requiredSize" -> dp(a)?.let { m.requiredSize(it) } ?: m
            "width" -> dp(a)?.let { m.width(it) } ?: m
            "height" -> dp(a)?.let { m.height(it) } ?: m
            "widthIn" -> m.widthIn(dp(r.arg("min", 0)) ?: Dp.Unspecified, dp(r.arg("max", 1)) ?: Dp.Unspecified)
            "heightIn" -> m.heightIn(dp(r.arg("min", 0)) ?: Dp.Unspecified, dp(r.arg("max", 1)) ?: Dp.Unspecified)
            "defaultMinSize" -> m.defaultMinSize(dp(r.arg("minWidth", 0)) ?: Dp.Unspecified, dp(r.arg("minHeight", 1)) ?: Dp.Unspecified)
            "wrapContentSize" -> m.wrapContentSize(alignment(a) ?: Alignment.Center)
            "wrapContentHeight" -> m.wrapContentHeight(vertical(a, Alignment.CenterVertically))
            "wrapContentWidth" -> m.wrapContentWidth()
            "aspectRatio" -> f(r.arg("ratio", 0))?.let { m.aspectRatio(it) } ?: m
            "offset" -> m.offset(dp(r.arg("x", 0)) ?: 0.dp, dp(r.arg("y", 1)) ?: 0.dp)
            "background" -> {
                val s = shape(r["shape"] ?: r.pos(1), shapes) ?: RectangleShape
                val b = brush(r["brush"] ?: a, cs)
                if (b != null) m.background(b, s) else m.background(col(r["color"] ?: a) ?: Color.Transparent, s)
            }
            "clip" -> m.clip(shape(r.arg("shape", 0), shapes) ?: RectangleShape)
            "border" -> {
                val s = r.args.firstNotNullOfOrNull { shape(it.second, shapes) } ?: RectangleShape
                val bs = a as? Rec ?: r["border"] as? Rec
                if (bs != null && bs.name == "BorderStroke") m.border(dp(bs["width"]) ?: 1.dp, col(bs["brush"] ?: bs["color"]) ?: Color.Gray, s) else m.border(dp(r.arg("width", 0)) ?: 1.dp, col(r["color"] ?: r.pos(1)) ?: Color.Gray, s)
            }
            "shadow" -> m.shadow(dp(r.arg("elevation", 0)) ?: 0.dp, shape(r.arg("shape", 1), shapes) ?: RectangleShape)
            "clickable", "combinedClickable", "selectable", "toggleable" -> { val fn = r["onClick"] ?: r["onValueChange"] ?: r.args.lastOrNull { it.second is Fn }?.second; m.clickable(enabled = r["enabled"] as? Boolean ?: true) { host.engine.send(fn) } }
            "alpha" -> m.alpha((f(a ?: r["alpha"]) ?: 1f).coerceIn(0f, 1f))
            "rotate" -> m.rotate(f(a ?: r["degrees"]) ?: 0f)
            "scale" -> m.scale(f(a ?: r["scale"]) ?: 1f)
            "verticalScroll" -> m.bounded(true).verticalScroll(scroll)
            "horizontalScroll" -> m.bounded(false).horizontalScroll(scroll)
            "weight" -> { val w = f(r.arg("weight", 0)) ?: 1f; val fill = (r.arg("fill", 1) as? Boolean) ?: true; when (scope) { is ColumnScope -> with(scope) { m.weight(w, fill) }; is RowScope -> with(scope) { m.weight(w, fill) }; else -> m } }
            "align" -> when (scope) { is ColumnScope -> with(scope) { m.align(horizontal(a)) }; is RowScope -> with(scope) { m.align(vertical(a)) }; is BoxScope -> with(scope) { m.align(alignment(a) ?: Alignment.TopStart) }; else -> m }
            "matchParentSize" -> if (scope is BoxScope) with(scope) { m.matchParentSize() } else m
            else -> m
        }
    } catch (_: IllegalArgumentException) { m }
}

// ---- componentes ----

@Composable
private fun buttonColors(v: Any?, d: ButtonColors): ButtonColors {
    val r = v as? Rec ?: return d
    val c = color(r.arg("containerColor", 0)); val k = color(r.arg("contentColor", 1))
    return d.copy(containerColor = c ?: d.containerColor, contentColor = k ?: d.contentColor)
}

/** Campo de texto com estado local, para o cursor não saltar enquanto o interpretador responde. */
@Composable
private fun Field(n: UiNode, scope: Any?) {
    val h = LocalHost.current
    val value = n.str("value")
    var local by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    var sent by remember { mutableStateOf(value) }
    LaunchedEffect(value) { if (value != sent && value != local.text) local = TextFieldValue(value, TextRange(value.length)); sent = value }
    val change: (TextFieldValue) -> Unit = { v -> val old = local.text; local = v; if (v.text != old) { sent = v.text; h.engine.send(n.args["onValueChange"], v.text) } }
    val vt = if (n.args["visualTransformation"].let { it is Rec && it.name == "PasswordVisualTransformation" }) PasswordVisualTransformation() else VisualTransformation.None
    val single = n.bool("singleLine", false)
    val lines = (n.args["maxLines"] as? Int)?.coerceAtLeast(1) ?: if (single) 1 else Int.MAX_VALUE
    val min = ((n.args["minLines"] as? Int) ?: 1).coerceIn(1, lines)
    val style = styleOf(n.args["textStyle"], MaterialTheme.typography, MaterialTheme.colorScheme)?.let { LocalTextStyle.current.merge(it) } ?: LocalTextStyle.current
    when (n.name) {
        "OutlinedTextField" -> OutlinedTextField(
            value = local, onValueChange = change, modifier = mod(n, scope), enabled = n.bool("enabled", true), readOnly = n.bool("readOnly", false), textStyle = style, label = slot(n, "label"), placeholder = slot(n, "placeholder"),
            leadingIcon = slot(n, "leadingIcon"), trailingIcon = slot(n, "trailingIcon"), prefix = slot(n, "prefix"), suffix = slot(n, "suffix"), supportingText = slot(n, "supportingText"), isError = n.bool("isError", false),
            visualTransformation = vt, singleLine = single, maxLines = lines, minLines = min, shape = shape(n.args["shape"], MaterialTheme.shapes) ?: OutlinedTextFieldDefaults.shape
        )
        "BasicTextField" -> BasicTextField(value = local, onValueChange = change, modifier = mod(n, scope), enabled = n.bool("enabled", true), textStyle = style.copy(color = style.color.takeIf { it != Color.Unspecified } ?: LocalContentColor.current), singleLine = single, maxLines = lines, minLines = min)
        else -> TextField(
            value = local, onValueChange = change, modifier = mod(n, scope), enabled = n.bool("enabled", true), readOnly = n.bool("readOnly", false), textStyle = style, label = slot(n, "label"), placeholder = slot(n, "placeholder"),
            leadingIcon = slot(n, "leadingIcon"), trailingIcon = slot(n, "trailingIcon"), prefix = slot(n, "prefix"), suffix = slot(n, "suffix"), supportingText = slot(n, "supportingText"), isError = n.bool("isError", false),
            visualTransformation = vt, singleLine = single, maxLines = lines, minLines = min, shape = shape(n.args["shape"], MaterialTheme.shapes) ?: TextFieldDefaults.shape
        )
    }
}

@Composable
private fun Placeholder(m: Modifier, text: String) {
    Box(m.defaultMinSize(64.dp, 48.dp).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (text.isEmpty()) Icon(Icons.Default.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) else Text(text, Modifier.padding(8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CardNode(n: UiNode, scope: Any?) {
    val r = n.args["colors"] as? Rec
    val base = when (n.name) { "ElevatedCard" -> CardDefaults.elevatedCardColors(); "OutlinedCard" -> CardDefaults.outlinedCardColors(); else -> CardDefaults.cardColors() }
    val container = color(r?.arg("containerColor", 0)) ?: base.containerColor
    val on = color(r?.arg("contentColor", 1)) ?: contentColorFor(container).takeIf { it != Color.Unspecified } ?: base.contentColor
    val sh = shape(n.args["shape"], MaterialTheme.shapes) ?: MaterialTheme.shapes.medium
    val el = dp((n.args["elevation"] as? Rec)?.arg("defaultElevation", 0)) ?: if (n.name == "ElevatedCard") 1.dp else 0.dp
    val bd = border(n.args["border"]) ?: if (n.name == "OutlinedCard") BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null
    val body: @Composable () -> Unit = { Column { Nodes(n.children, this) } }
    if (n.args["onClick"] != null) Surface(onClick = n.click(), modifier = mod(n, scope), shape = sh, color = container, contentColor = on, shadowElevation = el, border = bd, content = body)
    else Surface(modifier = mod(n, scope), shape = sh, color = container, contentColor = on, shadowElevation = el, border = bd, content = body)
}

@Composable
private fun PagerNode(n: UiNode, scope: Any?) {
    val h = LocalHost.current
    val p = n.args["state"] as? PagerV ?: return
    val pages = n.children
    if (pages.isEmpty()) return
    val st = rememberPagerState(initialPage = p.page.coerceIn(0, pages.size - 1)) { pages.size }
    LaunchedEffect(st.settledPage) { if (p.page != st.settledPage) h.engine.change { p.page = st.settledPage } }
    LaunchedEffect(p.page) { if (p.page != st.currentPage && p.page in pages.indices) st.animateScrollToPage(p.page) }
    val pd = pad(n.args["contentPadding"]) ?: PaddingValues(0.dp)
    if (n.name == "HorizontalPager") HorizontalPager(state = st, modifier = mod(n, scope).bounded(false), contentPadding = pd) { i -> Column { Nodes(pages.getOrNull(i)?.children, this) } }
    else VerticalPager(state = st, modifier = mod(n, scope).bounded(true), contentPadding = pd) { i -> Column { Nodes(pages.getOrNull(i)?.children, this) } }
}

private fun offset(v: Any?, d: Offset) = (v as? Rec)?.let { Offset(f(it.arg("x", 0)) ?: 0f, f(it.arg("y", 1)) ?: 0f) } ?: if ((v as? Sym)?.path == "Offset.Zero") Offset.Zero else d
private fun size(v: Any?, d: Size) = (v as? Rec)?.let { Size(f(it.arg("width", 0)) ?: 0f, f(it.arg("height", 1)) ?: 0f) } ?: d
private fun DrawScope.command(r: Rec, cs: ColorScheme) {
    val c = resolve(r["color"] ?: r.pos(0), cs, Color.Black) ?: Color.Black
    val b = brush(r["brush"] ?: r.pos(0), cs) ?: androidx.compose.ui.graphics.SolidColor(c)
    val st: DrawStyle = (r["style"] as? Rec)?.takeIf { it.name == "Stroke" }?.let { Stroke(width = f(it["width"]) ?: 1f, cap = if (last(it["cap"]) == "Round") StrokeCap.Round else StrokeCap.Butt) } ?: Fill
    val al = (f(r["alpha"]) ?: 1f).coerceIn(0f, 1f)
    when (r.name) {
        "drawCircle" -> drawCircle(b, radius = f(r.arg("radius", 1)) ?: (size.minDimension / 2), center = offset(r.arg("center", 2), center), alpha = al, style = st)
        "drawRect" -> { val o = offset(r.arg("topLeft", 1), Offset.Zero); drawRect(b, o, size(r.arg("size", 2), Size(size.width - o.x, size.height - o.y)), al, st) }
        "drawRoundRect" -> { val o = offset(r.arg("topLeft", 1), Offset.Zero); val k = r.arg("cornerRadius", 3) as? Rec; drawRoundRect(b, o, size(r.arg("size", 2), Size(size.width - o.x, size.height - o.y)), k?.let { val x = f(it.arg("x", 0)) ?: 0f; CornerRadius(x, f(it.arg("y", 1)) ?: x) } ?: CornerRadius.Zero, al, st) }
        "drawOval" -> { val o = offset(r.arg("topLeft", 1), Offset.Zero); drawOval(b, o, size(r.arg("size", 2), Size(size.width - o.x, size.height - o.y)), al, st) }
        "drawLine" -> drawLine(b, offset(r.arg("start", 1), Offset.Zero), offset(r.arg("end", 2), Offset.Zero), strokeWidth = f(r.arg("strokeWidth", 3)) ?: 1f, cap = if (last(r["cap"]) == "Round") StrokeCap.Round else StrokeCap.Butt, alpha = al)
        "drawArc" -> { val o = offset(r.arg("topLeft", 4), Offset.Zero); drawArc(b, f(r.arg("startAngle", 1)) ?: 0f, f(r.arg("sweepAngle", 2)) ?: 360f, r.arg("useCenter", 3) == true, o, size(r.arg("size", 5), Size(size.width - o.x, size.height - o.y)), al, st) }
    }
}

@Composable
fun Node(n: UiNode, scope: Any?) {
    val h = LocalHost.current
    val cs = MaterialTheme.colorScheme
    val shapes = MaterialTheme.shapes
    val a = n.args
    when (n.name) {
        "Item" -> Nodes(n.children, scope)
        in OVERLAYS -> {}
        "Text", "BasicText" -> Text(
            n.str("text"), mod(n, scope), color = color(a["color"]) ?: Color.Unspecified, fontSize = sp(a["fontSize"]), fontStyle = italic(a["fontStyle"]), fontWeight = weight(a["fontWeight"]), fontFamily = family(a["fontFamily"]),
            letterSpacing = sp(a["letterSpacing"]), textDecoration = decoration(a["textDecoration"]), textAlign = align(a["textAlign"]), lineHeight = sp(a["lineHeight"]),
            overflow = when (last(a["overflow"])) { "Ellipsis" -> TextOverflow.Ellipsis; "Visible" -> TextOverflow.Visible; else -> TextOverflow.Clip }, softWrap = n.bool("softWrap", true),
            maxLines = (a["maxLines"] as? Int)?.coerceAtLeast(1) ?: Int.MAX_VALUE, style = styleOf(a["style"], MaterialTheme.typography, cs)?.let { LocalTextStyle.current.merge(it) } ?: LocalTextStyle.current
        )
        "Column" -> Column(mod(n, scope), verticalArrangement = vArr(a["verticalArrangement"]), horizontalAlignment = horizontal(a["horizontalAlignment"])) { Nodes(n.children, this) }
        "Row" -> Row(mod(n, scope), horizontalArrangement = hArr(a["horizontalArrangement"]), verticalAlignment = vertical(a["verticalAlignment"])) { Nodes(n.children, this) }
        "Box" -> Box(mod(n, scope), contentAlignment = alignment(a["contentAlignment"]) ?: Alignment.TopStart) { Nodes(n.children, this) }
        "FlowRow" -> FlowRow(mod(n, scope), horizontalArrangement = hArr(a["horizontalArrangement"]), verticalArrangement = vArr(a["verticalArrangement"])) { Nodes(n.children, this) }
        "FlowColumn" -> FlowColumn(mod(n, scope), verticalArrangement = vArr(a["verticalArrangement"]), horizontalArrangement = hArr(a["horizontalArrangement"])) { Nodes(n.children, this) }
        "Spacer" -> Spacer(mod(n, scope))
        "LazyColumn" -> LazyColumn(mod(n, scope).bounded(true), contentPadding = pad(a["contentPadding"]) ?: lazyPad(a["contentPadding"]), reverseLayout = n.bool("reverseLayout", false), verticalArrangement = vArr(a["verticalArrangement"]), horizontalAlignment = horizontal(a["horizontalAlignment"])) {
            items(n.children.size) { i -> Nodes(n.children[i].children) }
        }
        "LazyRow" -> LazyRow(mod(n, scope).bounded(false), contentPadding = pad(a["contentPadding"]) ?: lazyPad(a["contentPadding"]), reverseLayout = n.bool("reverseLayout", false), horizontalArrangement = hArr(a["horizontalArrangement"]), verticalAlignment = vertical(a["verticalAlignment"])) {
            items(n.children.size) { i -> Nodes(n.children[i].children) }
        }
        "LazyVerticalGrid" -> LazyVerticalGrid(cells(a["columns"]), mod(n, scope).bounded(true), contentPadding = pad(a["contentPadding"]) ?: lazyPad(a["contentPadding"]), verticalArrangement = vArr(a["verticalArrangement"]), horizontalArrangement = hArr(a["horizontalArrangement"])) {
            items(n.children.size, span = { i -> if (n.children[i].args["full"] == true) GridItemSpan(maxLineSpan) else GridItemSpan(1) }) { i -> Box { Nodes(n.children[i].children, this) } }
        }
        "LazyHorizontalGrid" -> LazyHorizontalGrid(cells(a["rows"]), mod(n, scope).bounded(false).heightIn(max = 600.dp), contentPadding = pad(a["contentPadding"]) ?: lazyPad(a["contentPadding"]), horizontalArrangement = hArr(a["horizontalArrangement"]), verticalArrangement = vArr(a["verticalArrangement"])) {
            items(n.children.size) { i -> Box { Nodes(n.children[i].children, this) } }
        }
        "HorizontalPager", "VerticalPager" -> PagerNode(n, scope)
        "Button", "ElevatedButton", "FilledTonalButton", "OutlinedButton", "TextButton" -> {
            val m = mod(n, scope); val on = n.click(); val en = n.bool("enabled", true)
            val sh = shape(a["shape"], shapes) ?: ButtonDefaults.shape
            val pd = pad(a["contentPadding"]) ?: if (n.name == "TextButton") ButtonDefaults.TextButtonContentPadding else ButtonDefaults.ContentPadding
            val content: @Composable RowScope.() -> Unit = { Nodes(n.children, this) }
            when (n.name) {
                "ElevatedButton" -> ElevatedButton(on, m, en, sh, buttonColors(a["colors"], ButtonDefaults.elevatedButtonColors()), contentPadding = pd, content = content)
                "FilledTonalButton" -> FilledTonalButton(on, m, en, sh, buttonColors(a["colors"], ButtonDefaults.filledTonalButtonColors()), contentPadding = pd, content = content)
                "OutlinedButton" -> OutlinedButton(on, m, en, sh, buttonColors(a["colors"], ButtonDefaults.outlinedButtonColors()), border = border(a["border"]) ?: ButtonDefaults.outlinedButtonBorder(en), contentPadding = pd, content = content)
                "TextButton" -> TextButton(on, m, en, sh, buttonColors(a["colors"], ButtonDefaults.textButtonColors()), contentPadding = pd, content = content)
                else -> Button(on, m, en, sh, buttonColors(a["colors"], ButtonDefaults.buttonColors()), border = border(a["border"]), contentPadding = pd, content = content)
            }
        }
        "IconButton" -> IconButton(n.click(), mod(n, scope), n.bool("enabled", true)) { Nodes(n.children) }
        "FilledIconButton" -> FilledIconButton(n.click(), mod(n, scope), n.bool("enabled", true)) { Nodes(n.children) }
        "FilledTonalIconButton" -> FilledTonalIconButton(n.click(), mod(n, scope), n.bool("enabled", true)) { Nodes(n.children) }
        "OutlinedIconButton" -> OutlinedIconButton(n.click(), mod(n, scope), n.bool("enabled", true)) { Nodes(n.children) }
        "FloatingActionButton", "SmallFloatingActionButton", "LargeFloatingActionButton" -> {
            val c = color(a["containerColor"]) ?: FloatingActionButtonDefaults.containerColor; val k = color(a["contentColor"]) ?: contentColorFor(c)
            when (n.name) {
                "SmallFloatingActionButton" -> SmallFloatingActionButton(n.click(), mod(n, scope), containerColor = c, contentColor = k) { Nodes(n.children) }
                "LargeFloatingActionButton" -> LargeFloatingActionButton(n.click(), mod(n, scope), containerColor = c, contentColor = k) { Nodes(n.children) }
                else -> FloatingActionButton(n.click(), mod(n, scope), shape = shape(a["shape"], shapes) ?: FloatingActionButtonDefaults.shape, containerColor = c, contentColor = k) { Nodes(n.children) }
            }
        }
        "ExtendedFloatingActionButton" -> ExtendedFloatingActionButton(onClick = n.click(), modifier = mod(n, scope)) { Slot(n, "icon", this); if (n.has("icon")) Spacer(Modifier.width(12.dp)); Slot(n, "text", this); Nodes(n.children, this) }
        "Icon" -> {
            val v = icon(a["imageVector"] ?: a["painter"])
            val t = color(a["tint"]) ?: if ((a["tint"] as? Sym)?.path == "Color.Unspecified") Color.Unspecified else LocalContentColor.current
            Icon(v ?: Icons.Default.HelpOutline, a["contentDescription"] as? String, mod(n, scope), t)
        }
        "Image", "AsyncImage" -> { val v = icon(a["imageVector"] ?: a["painter"]); if (v != null) Icon(v, null, mod(n, scope)) else Placeholder(mod(n, scope), "") }
        "Card", "ElevatedCard", "OutlinedCard" -> CardNode(n, scope)
        "Surface" -> {
            val c = color(a["color"]) ?: cs.surface; val k = color(a["contentColor"]) ?: contentColorFor(c).takeIf { it != Color.Unspecified } ?: LocalContentColor.current
            val s = shape(a["shape"], shapes) ?: RectangleShape
            if (a["onClick"] != null) Surface(onClick = n.click(), modifier = mod(n, scope), shape = s, color = c, contentColor = k, tonalElevation = dp(a["tonalElevation"]) ?: 0.dp, shadowElevation = dp(a["shadowElevation"]) ?: 0.dp, border = border(a["border"])) { Nodes(n.children) }
            else Surface(modifier = mod(n, scope), shape = s, color = c, contentColor = k, tonalElevation = dp(a["tonalElevation"]) ?: 0.dp, shadowElevation = dp(a["shadowElevation"]) ?: 0.dp, border = border(a["border"])) { Nodes(n.children) }
        }
        "Scaffold" -> Scaffold(
            mod(n, scope).bounded(true), topBar = { Slot(n, "topBar") }, bottomBar = { Slot(n, "bottomBar") }, floatingActionButton = { Slot(n, "floatingActionButton") },
            floatingActionButtonPosition = when (last(a["floatingActionButtonPosition"])) { "Center" -> FabPosition.Center; "Start" -> FabPosition.Start; else -> FabPosition.End },
            containerColor = color(a["containerColor"]) ?: cs.background, contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { p -> CompositionLocalProvider(LocalScaffoldPadding provides p) { Nodes(n.children) } }
        "TopAppBar", "CenterAlignedTopAppBar", "MediumTopAppBar", "LargeTopAppBar" -> {
            val r = a["colors"] as? Rec
            val d = TopAppBarDefaults.topAppBarColors()
            val c = TopAppBarDefaults.topAppBarColors(containerColor = color(r?.arg("containerColor", 0)) ?: d.containerColor, titleContentColor = color(r?.get("titleContentColor")) ?: d.titleContentColor, navigationIconContentColor = color(r?.get("navigationIconContentColor")) ?: d.navigationIconContentColor, actionIconContentColor = color(r?.get("actionIconContentColor")) ?: d.actionIconContentColor)
            val title: @Composable () -> Unit = { Slot(n, "title") }; val nav: @Composable () -> Unit = { Slot(n, "navigationIcon") }; val act: @Composable RowScope.() -> Unit = { Slot(n, "actions", this) }
            val none = WindowInsets(0, 0, 0, 0); val m = mod(n, scope)
            when (n.name) {
                "CenterAlignedTopAppBar" -> CenterAlignedTopAppBar(title = title, modifier = m, navigationIcon = nav, actions = act, windowInsets = none, colors = c)
                "MediumTopAppBar" -> MediumTopAppBar(title = title, modifier = m, navigationIcon = nav, actions = act, windowInsets = none, colors = c)
                "LargeTopAppBar" -> LargeTopAppBar(title = title, modifier = m, navigationIcon = nav, actions = act, windowInsets = none, colors = c)
                else -> TopAppBar(title = title, modifier = m, navigationIcon = nav, actions = act, windowInsets = none, colors = c)
            }
        }
        "BottomAppBar" -> BottomAppBar(modifier = mod(n, scope), containerColor = color(a["containerColor"]) ?: cs.surfaceContainer, windowInsets = WindowInsets(0, 0, 0, 0)) { Nodes(n.children, this) }
        "NavigationBar" -> NavigationBar(modifier = mod(n, scope), containerColor = color(a["containerColor"]) ?: cs.surfaceContainer, windowInsets = WindowInsets(0, 0, 0, 0)) { Nodes(n.children, this) }
        "NavigationBarItem" -> if (scope is RowScope) with(scope) { NavigationBarItem(n.bool("selected", false), n.click(), { Slot(n, "icon") }, mod(n, scope), n.bool("enabled", true), slot(n, "label"), n.bool("alwaysShowLabel", true)) }
        "NavigationRail" -> NavigationRail(modifier = mod(n, scope), windowInsets = WindowInsets(0, 0, 0, 0)) { Slot(n, "header", this); Nodes(n.children, this) }
        "NavigationRailItem" -> NavigationRailItem(n.bool("selected", false), n.click(), { Slot(n, "icon") }, mod(n, scope), n.bool("enabled", true), slot(n, "label"))
        "TextField", "OutlinedTextField", "BasicTextField" -> Field(n, scope)
        "Checkbox" -> { val v = a["onCheckedChange"]; Checkbox(n.bool("checked", false), if (v != null) { { x -> h.engine.send(v, x) } } else null, mod(n, scope), n.bool("enabled", true)) }
        "Switch" -> { val v = a["onCheckedChange"]; Switch(n.bool("checked", false), if (v != null) { { x -> h.engine.send(v, x) } } else null, mod(n, scope), slot(n, "thumbContent"), n.bool("enabled", true)) }
        "RadioButton" -> RadioButton(n.bool("selected", false), if (a["onClick"] != null) n.click() else null, mod(n, scope), n.bool("enabled", true))
        "Slider" -> {
            val r = a["valueRange"] as? ClosedFloatingPointRange<*>
            val lo = f(r?.start) ?: 0f; val hi = (f(r?.endInclusive) ?: 1f).coerceAtLeast(lo + 0.0001f)
            val v = (n.num("value") ?: 0f).coerceIn(lo, hi)
            var local by remember(v) { mutableFloatStateOf(v) }
            Slider(value = local, onValueChange = { local = it; h.engine.send(a["onValueChange"], it) }, modifier = mod(n, scope), enabled = n.bool("enabled", true), valueRange = lo..hi, steps = ((a["steps"] as? Int) ?: 0).coerceAtLeast(0), onValueChangeFinished = { h.engine.send(a["onValueChangeFinished"]) })
        }
        "CircularProgressIndicator" -> { val p = n.num("progress"); val c = color(a["color"]) ?: cs.primary; val w = dp(a["strokeWidth"]) ?: 4.dp; if (p != null) CircularProgressIndicator(progress = { p }, modifier = mod(n, scope), color = c, strokeWidth = w) else CircularProgressIndicator(modifier = mod(n, scope), color = c, strokeWidth = w) }
        "LinearProgressIndicator" -> { val p = n.num("progress"); val c = color(a["color"]) ?: cs.primary; if (p != null) LinearProgressIndicator(progress = { p }, modifier = mod(n, scope), color = c) else LinearProgressIndicator(modifier = mod(n, scope), color = c) }
        "HorizontalDivider", "Divider" -> HorizontalDivider(mod(n, scope), dp(a["thickness"]) ?: 1.dp, color(a["color"]) ?: cs.outlineVariant)
        "VerticalDivider" -> VerticalDivider(mod(n, scope), dp(a["thickness"]) ?: 1.dp, color(a["color"]) ?: cs.outlineVariant)
        "ListItem" -> { val c = color((a["colors"] as? Rec)?.arg("containerColor", 0)); ListItem({ Slot(n, "headlineContent") }, mod(n, scope), slot(n, "overlineContent"), slot(n, "supportingContent"), slot(n, "leadingContent"), slot(n, "trailingContent"), if (c != null) ListItemDefaults.colors(containerColor = c) else ListItemDefaults.colors()) }
        "AssistChip" -> AssistChip(onClick = n.click(), label = { Slot(n, "label") }, modifier = mod(n, scope), enabled = n.bool("enabled", true), leadingIcon = slot(n, "leadingIcon"), trailingIcon = slot(n, "trailingIcon"))
        "SuggestionChip" -> SuggestionChip(onClick = n.click(), label = { Slot(n, "label") }, modifier = mod(n, scope), enabled = n.bool("enabled", true), icon = slot(n, "icon"))
        "FilterChip" -> FilterChip(selected = n.bool("selected", false), onClick = n.click(), label = { Slot(n, "label") }, modifier = mod(n, scope), enabled = n.bool("enabled", true), leadingIcon = slot(n, "leadingIcon"), trailingIcon = slot(n, "trailingIcon"))
        "InputChip" -> InputChip(selected = n.bool("selected", false), onClick = n.click(), label = { Slot(n, "label") }, modifier = mod(n, scope), enabled = n.bool("enabled", true), leadingIcon = slot(n, "leadingIcon"), avatar = slot(n, "avatar"), trailingIcon = slot(n, "trailingIcon"))
        "Badge" -> Badge(mod(n, scope), containerColor = color(a["containerColor"]) ?: BadgeDefaults.containerColor, content = if (n.children.isEmpty()) null else { { Nodes(n.children, this) } })
        "BadgedBox" -> BadgedBox(badge = { Slot(n, "badge", this) }, modifier = mod(n, scope)) { Nodes(n.children, this) }
        "TabRow", "PrimaryTabRow", "SecondaryTabRow" -> if (n.children.isNotEmpty()) TabRow(((a["selectedTabIndex"] as? Int) ?: 0).coerceIn(0, n.children.size - 1), mod(n, scope)) { Nodes(n.children) }
        "ScrollableTabRow" -> if (n.children.isNotEmpty()) ScrollableTabRow(((a["selectedTabIndex"] as? Int) ?: 0).coerceIn(0, n.children.size - 1), mod(n, scope)) { Nodes(n.children) }
        "Tab" -> Tab(selected = n.bool("selected", false), onClick = n.click(), modifier = mod(n, scope), enabled = n.bool("enabled", true), text = slot(n, "text"), icon = slot(n, "icon"))
        "DropdownMenu" -> DropdownMenu(n.bool("expanded", false), n.click("onDismissRequest"), mod(n, scope)) { Nodes(n.children, this) }
        "DropdownMenuItem" -> DropdownMenuItem(text = { Slot(n, "text") }, onClick = n.click(), modifier = mod(n, scope), leadingIcon = slot(n, "leadingIcon"), trailingIcon = slot(n, "trailingIcon"), enabled = n.bool("enabled", true))
        "SnackbarHost" -> {}
        "Snackbar" -> Snackbar(mod(n, scope), action = slot(n, "action")) { Nodes(n.children) }
        "Canvas" -> { val fn = a["onDraw"]; Canvas(mod(n, scope)) { h.engine.draw(fn, size.width, size.height, density).forEach { command(it, cs) } } }
        "MaterialTheme" -> { val s = scheme(a["colorScheme"], cs); MaterialTheme(colorScheme = s, typography = typography(a["typography"], MaterialTheme.typography, s)) { CompositionLocalProvider(LocalContentColor provides s.onBackground) { Nodes(n.children, scope) } } }
        "AnimatedVisibility" -> AnimatedVisibility(visible = n.bool("visible", true), modifier = mod(n, scope)) { Column { Nodes(n.children, this) } }
        "AnimatedContent", "Crossfade", "SelectionContainer", "NavHost" -> Box(mod(n, scope)) { Nodes(n.children, this) }
        "CompositionLocalProvider" -> {
            val c = (a["values"] as? List<*>)?.filterIsInstance<Rec>()?.firstOrNull { (it.pos(0) as? Sym)?.path == "LocalContentColor" }?.pos(1)
            CompositionLocalProvider(LocalContentColor provides (color(c) ?: LocalContentColor.current)) { Nodes(n.children, scope) }
        }
        else -> Placeholder(mod(n, scope), n.name)
    }
}

@Composable private fun lazyPad(v: Any?): PaddingValues = if ((v as? Sym)?.path == "@scaffoldPadding") LocalScaffoldPadding.current else PaddingValues(0.dp)
private fun cells(v: Any?): GridCells { val r = v as? Rec; return if (r?.name == "GridCells.Adaptive") GridCells.Adaptive((dp(r.arg("minSize", 0)) ?: 100.dp).coerceAtLeast(1.dp)) else GridCells.Fixed(((r?.arg("count", 0) as? Int) ?: 2).coerceAtLeast(1)) }

/** Diálogos e folhas são desenhados por cima do ecrã simulado e não numa janela do sistema. */
@Composable
fun Overlay(n: UiNode) {
    val dismiss = n.click("onDismissRequest")
    val sheet = n.name == "ModalBottomSheet"
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).clickable { dismiss() }, contentAlignment = if (sheet) Alignment.BottomCenter else Alignment.Center) {
        Surface(
            modifier = (if (sheet) Modifier.fillMaxWidth() else Modifier.padding(24.dp).widthIn(280.dp, 560.dp)).clickable(enabled = false) { },
            shape = if (sheet) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) else RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            if (n.name != "AlertDialog") Column(Modifier.padding(if (sheet) 16.dp else 0.dp)) { Nodes(n.children, this) }
            else Column(Modifier.padding(24.dp)) {
                if (n.has("icon")) Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 16.dp)) { Slot(n, "icon") }
                if (n.has("title")) ProvideTextStyle(MaterialTheme.typography.headlineSmall) { Box(Modifier.padding(bottom = 16.dp)) { Slot(n, "title") } }
                if (n.has("text")) ProvideTextStyle(MaterialTheme.typography.bodyMedium) { Box(Modifier.padding(bottom = 24.dp)) { Slot(n, "text") } }
                Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Slot(n, "dismissButton", this); Slot(n, "confirmButton", this) }
            }
        }
    }
}
