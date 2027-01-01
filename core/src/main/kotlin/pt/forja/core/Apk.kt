package pt.forja.core

import java.io.File
import java.util.zip.ZipFile

/** Conteúdo de um APK por categorias, como no APK Analyzer. */
class Apk(val size: Long, val entries: List<Entry>, val methods: Int, val classes: Int) {
    class Entry(val name: String, val raw: Long, val packed: Long)
    class Group(val label: String, val entries: List<Entry>) { val packed = entries.sumOf { it.packed }; val raw = entries.sumOf { it.raw } }

    val groups: List<Group> = entries.groupBy { group(it.name) }.map { (k, l) -> Group(k, l.sortedByDescending { it.packed }) }.sortedByDescending { it.packed }

    companion object {
        private fun group(n: String) = when {
            n.endsWith(".dex") && '/' !in n -> "Código (DEX)"
            n.startsWith("res/") || n == "resources.arsc" -> "Recursos"
            n.startsWith("lib/") -> "Bibliotecas nativas"
            n.startsWith("assets/") -> "Assets"
            n.startsWith("META-INF/") -> "META-INF"
            n == "AndroidManifest.xml" -> "Manifesto"
            else -> "Outros"
        }
        fun read(f: File): Apk = ZipFile(f).use { z ->
            val l = z.entries().asSequence().filter { !it.isDirectory }.map { Entry(it.name, it.size, it.compressedSize) }.toList()
            var methods = 0; var classes = 0
            for (e in l) if (group(e.name) == "Código (DEX)") {
                val h = ByteArray(112)
                java.io.DataInputStream(z.getInputStream(z.getEntry(e.name))).use { it.readFully(h) }
                fun u4(o: Int) = (0..3).sumOf { (h[o + it].toInt() and 255) shl (8 * it) }
                require(h[0] == 'd'.code.toByte() && h[1] == 'e'.code.toByte()) { "Ficheiro DEX inválido: ${e.name}" }
                methods += u4(88); classes += u4(96)
            }
            Apk(f.length(), l, methods, classes)
        }
    }
}

/** Diferenças entre duas versões de um ficheiro, linha a linha. */
object Diff {
    /** [kind]: ' ' igual, '+' só na nova, '-' só na antiga, '…' linhas iguais escondidas. */
    class Line(val kind: Char, val text: String, val number: Int)

    fun lines(old: String, new: String, context: Int = 3): List<Line> {
        val a = old.split('\n'); val b = new.split('\n')
        var p = 0; while (p < a.size && p < b.size && a[p] == b[p]) p++
        var q = 0; while (q < a.size - p && q < b.size - p && a[a.size - 1 - q] == b[b.size - 1 - q]) q++
        val x = a.subList(p, a.size - q); val y = b.subList(p, b.size - q)
        val all = ArrayList<Line>()
        for (i in 0 until p) all.add(Line(' ', b[i], i + 1))
        if (x.size.toLong() * y.size > 4_000_000) { x.forEachIndexed { i, s -> all.add(Line('-', s, p + i + 1)) }; y.forEachIndexed { i, s -> all.add(Line('+', s, p + i + 1)) } } else {
            val m = Array(x.size + 1) { IntArray(y.size + 1) }
            for (i in x.size - 1 downTo 0) for (j in y.size - 1 downTo 0) m[i][j] = if (x[i] == y[j]) m[i + 1][j + 1] + 1 else maxOf(m[i + 1][j], m[i][j + 1])
            var i = 0; var j = 0
            while (i < x.size || j < y.size) when {
                i < x.size && j < y.size && x[i] == y[j] -> { all.add(Line(' ', y[j], p + j + 1)); i++; j++ }
                i < x.size && (j == y.size || m[i + 1][j] >= m[i][j + 1]) -> { all.add(Line('-', x[i], p + i + 1)); i++ }
                else -> { all.add(Line('+', y[j], p + j + 1)); j++ }
            }
        }
        for (i in b.size - q until b.size) all.add(Line(' ', b[i], i + 1))
        val near = BooleanArray(all.size)
        all.forEachIndexed { i, l -> if (l.kind != ' ') for (k in maxOf(0, i - context)..minOf(all.size - 1, i + context)) near[k] = true }
        val out = ArrayList<Line>(); var hidden = 0
        all.forEachIndexed { i, l -> if (near[i]) { if (hidden > 0) out.add(Line('…', "$hidden ${if (hidden == 1) "linha igual" else "linhas iguais"}", 0)); hidden = 0; out.add(l) } else hidden++ }
        if (hidden > 0 && out.isNotEmpty()) out.add(Line('…', "$hidden ${if (hidden == 1) "linha igual" else "linhas iguais"}", 0))
        return out
    }
}

/** Pesquisa por aproximação: `MaAc` ou `mainact` encontram `MainActivity`. */
object Finder {
    /** Quanto menor, melhor; null se não corresponder. */
    fun score(name: String, q: String): Int? {
        if (q.isEmpty()) return 0
        if (name.equals(q, true)) return 0
        if (name.startsWith(q, true)) return 1
        val caps = name.filterIndexed { i, c -> i == 0 || c.isUpperCase() || !name[i - 1].isLetterOrDigit() }
        if (q.length > 1 && caps.startsWith(q, true)) return 2
        val at = name.indexOf(q, ignoreCase = true)
        if (at >= 0) return if (!name[at - 1].isLetterOrDigit() || name[at].isUpperCase()) 3 else 4
        if (q.length < 3) return null
        var i = 0
        for (c in name) if (i < q.length && c.equals(q[i], true)) i++
        return if (i == q.length) 5 else null
    }
    fun <X> rank(items: List<X>, q: String, limit: Int, name: (X) -> String): List<X> {
        val t = q.trim()
        return items.mapNotNull { x -> score(name(x), t)?.let { it to x } }.sortedWith(compareBy({ it.first }, { name(it.second).length }, { name(it.second) })).take(limit).map { it.second }
    }
}

/** Marcador numa linha. Guarda o texto dela para a voltar a encontrar depois de o ficheiro mudar. */
class Bookmark(val file: String, val line: Int, val text: String) {
    /** Linha atual, ou null se o texto marcado já não existir. */
    fun locate(src: String): Int? {
        val l = src.split('\n')
        return l.indices.filter { l[it].trim() == text }.minByOrNull { Math.abs(it + 1 - line) }?.plus(1)
    }
    companion object {
        fun write(l: List<Bookmark>): String = Json.write(l.map { mapOf("file" to it.file, "line" to it.line.toLong(), "text" to it.text) })
        fun read(s: String): List<Bookmark> = (Json.parse(s) as? List<*>).orEmpty().mapNotNull { x -> val m = x as? Map<*, *>; Bookmark(m?.get("file") as? String ?: return@mapNotNull null, (m["line"] as? Number)?.toInt() ?: 1, m["text"] as? String ?: "") }
    }
}

/** Substituição em todo o projeto. Devolve só os ficheiros que mudam. */
fun ProjectIndex.replaceAll(files: Map<String, String>, q: String, regex: Boolean, case: Boolean, with: String): Map<String, String> {
    if (q.isEmpty()) return emptyMap()
    val opts = if (case) emptySet() else setOf(RegexOption.IGNORE_CASE)
    val r = try { Regex(if (regex) q else Regex.escape(q), opts) } catch (_: java.util.regex.PatternSyntaxException) { throw IllegalArgumentException("Expressão regular inválida") }
    return try { files.mapValues { (_, s) -> r.replace(s, if (regex) with else Regex.escapeReplacement(with)) }.filter { (k, v) -> files[k] != v } } catch (e: RuntimeException) { throw IllegalArgumentException("Substituição inválida: ${e.message}") }
}
