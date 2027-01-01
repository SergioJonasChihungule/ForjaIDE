package pt.forja.core

import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * Esquema de cores do Material 3 a partir de uma só cor. Tal como no Theme Builder, cada papel tem um tom fixo de 0 a 100
 * e é isso que garante o contraste. O matiz vem do espaço OKLab, onde um azul clareado não fica roxo.
 */
object Palette {
    enum class Mood(val label: String, val primary: Double, val secondary: Double, val tertiary: Double, val neutral: Double) {
        SOFT("Suave", 0.09, 0.035, 0.06, 0.006), BRIGHT("Vivo", 0.19, 0.07, 0.12, 0.012), EXACT("Fiel", -1.0, 0.045, 0.07, 0.008), GREY("Neutro", 0.02, 0.012, 0.025, 0.002)
    }

    private fun linear(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    private fun gamma(v: Double) = if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055

    /** Claridade, croma e matiz em radianos. */
    private fun lch(c: Long): DoubleArray {
        val r = linear((c shr 16 and 255) / 255.0); val g = linear((c shr 8 and 255) / 255.0); val b = linear((c and 255) / 255.0)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b); val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b); val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val x = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s; val y = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        return doubleArrayOf(0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s, hypot(x, y), kotlin.math.atan2(y, x))
    }
    private fun rgb(l0: Double, c: Double, h: Double): DoubleArray {
        val a = c * cos(h); val b = c * sin(h)
        val l = (l0 + 0.3963377774 * a + 0.2158037573 * b).pow(3); val m = (l0 - 0.1055613458 * a - 0.0638541728 * b).pow(3); val s = (l0 - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        return doubleArrayOf(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s, -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s, -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s)
    }
    private fun lum(c: DoubleArray) = 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]

    /** A cor deste matiz com a luminância exata do [tone], com a maior croma que o ecrã consegue mostrar até [chroma]. */
    fun tone(hue: Double, chroma: Double, tone: Double): Long {
        val want = if (tone > 8) ((tone + 16) / 116).pow(3) else tone / 903.3
        fun at(c: Double): DoubleArray { var a = 0.0; var b = 1.0; repeat(40) { val m = (a + b) / 2; if (lum(rgb(m, c, hue)) < want) a = m else b = m }; return rgb((a + b) / 2, c, hue) }
        fun fits(x: DoubleArray) = x.all { it in -0.0005..1.0005 }
        var best = at(chroma)
        if (!fits(best)) { var a = 0.0; var b = chroma; repeat(30) { val m = (a + b) / 2; if (fits(at(m))) a = m else b = m }; best = at(a) }
        return best.fold(0xFFL) { acc, v -> (acc shl 8) or Math.round(gamma(v.coerceIn(0.0, 1.0)) * 255) }
    }

    /** Cores por papel, na ordem em que o Theme Builder as escreve. */
    fun scheme(seed: Long, mood: Mood, dark: Boolean): LinkedHashMap<String, Long> {
        val (_, c, h) = lch(seed)
        // um cinzento não tem matiz: fica neutro em vez de ganhar uma cor ao acaso
        val k = if (c < 0.01) 0.0 else 1.0
        val turn = Math.toRadians(60.0)
        val p = { t: Int -> tone(h, if (mood.primary < 0) c else mood.primary * k, t.toDouble()) }
        val s = { t: Int -> tone(h, mood.secondary * k, t.toDouble()) }
        val x = { t: Int -> tone(h + turn, mood.tertiary * k, t.toDouble()) }
        val e = { t: Int -> tone(Math.toRadians(27.0), 0.19, t.toDouble()) }
        val n = { t: Int -> tone(h, mood.neutral * k, t.toDouble()) }
        val v = { t: Int -> tone(h, mood.neutral * 2.5 * k, t.toDouble()) }
        val out = LinkedHashMap<String, Long>()
        for ((name, f) in listOf("primary" to p, "secondary" to s, "tertiary" to x, "error" to e)) {
            val u = name.replaceFirstChar { it.uppercase() }
            out[name] = f(if (dark) 80 else 40); out["on$u"] = f(if (dark) 20 else 100); out["${name}Container"] = f(if (dark) 30 else 90); out["on${u}Container"] = f(if (dark) 90 else 10)
        }
        for ((name, l, d) in listOf(
            Triple("background", 98, 6), Triple("onBackground", 10, 90), Triple("surface", 98, 6), Triple("onSurface", 10, 90), Triple("inverseSurface", 20, 90), Triple("inverseOnSurface", 95, 20),
            Triple("surfaceContainerLowest", 100, 4), Triple("surfaceContainerLow", 96, 10), Triple("surfaceContainer", 94, 12), Triple("surfaceContainerHigh", 92, 17), Triple("surfaceContainerHighest", 90, 22)
        )) out[name] = n(if (dark) d else l)
        for ((name, l, d) in listOf(Triple("surfaceVariant", 90, 30), Triple("onSurfaceVariant", 30, 80), Triple("outline", 50, 60), Triple("outlineVariant", 80, 30))) out[name] = v(if (dark) d else l)
        out["inversePrimary"] = p(if (dark) 40 else 80)
        return out
    }

    /** O ficheiro Kotlin onde o projeto define o tema. */
    fun themeFile(files: Map<String, String>): String? = files.entries.filter { it.key.endsWith(".kt") && "src/main/" in it.key && call(it.value, "lightColorScheme") != null && call(it.value, "darkColorScheme") != null }.minByOrNull { it.key.length }?.key

    /** Posição de `nome(…)`, da primeira letra ao parêntese que fecha. */
    private fun call(s: String, name: String): IntRange? {
        val k = Lexer.lex(s)
        val i = k.indices.firstOrNull { k[it].text == name && k.getOrNull(it + 1)?.text == "(" } ?: return null
        var d = 0
        for (j in i + 1 until k.size) when (k[j].text) { "(" -> d++; ")" -> if (--d == 0) return k[i].start until k[j].end }
        return null
    }
    /** A cor principal que o tema usa agora. */
    fun current(src: String): Long? = call(src, "lightColorScheme")?.let { Regex("\\bprimary\\s*=\\s*Color\\(0x([0-9A-Fa-f]{8})\\)").find(src.substring(it))?.groupValues?.get(1)?.toLong(16) }

    /** Troca só as cores. O resto do ficheiro, como a tipografia e as formas, fica igual. */
    fun write(src: String, seed: Long, mood: Mood): String {
        var out = src
        for ((fn, dark) in listOf("lightColorScheme" to false, "darkColorScheme" to true)) {
            val r = requireNotNull(call(out, fn)) { "Não encontrei $fn no ficheiro do tema" }
            val pad = out.substring(Editing.lineStart(out, r.first)).takeWhile { it == ' ' }
            out = out.replaceRange(r, "$fn(\n" + scheme(seed, mood, dark).entries.joinToString(",\n") { (k, c) -> "$pad    $k = Color(0x%08X)".format(c) } + "\n$pad)")
        }
        return Editing.addImport(out, "androidx.compose.ui.graphics.Color")
    }
}
