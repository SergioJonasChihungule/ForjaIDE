package pt.forja.core

/**
 * Muda uma chamada do Compose no código a partir do elemento tocado na pré-visualização.
 * As posições são sempre a do nome do componente, que é o que a pré-visualização conhece.
 */
object Visual {
    /** Um argumento: [name] é nulo se vier só pela ordem; [from] até [to] é o valor. */
    class Arg(val name: String?, val start: Int, val from: Int, val to: Int)
    /** [open] e [close] são os parênteses, ou -1 se a chamada só tiver a lambda; [end] é onde acaba tudo. */
    class Call(val name: String, val start: Int, val nameEnd: Int, val open: Int, val close: Int, val args: List<Arg>, val end: Int)
    class Change(val code: String, val imports: List<String> = emptyList()) { fun on(s: String) = imports.fold(code) { t, i -> Editing.addImport(t, i) } }

    /** Salta texto entre aspas ou um comentário que comece em [i]. Devolve [i] se não for nenhum. */
    private fun skip(s: String, i: Int): Int = when {
        s.startsWith("\"\"\"", i) -> s.indexOf("\"\"\"", i + 3).let { if (it < 0) s.length else it + 3 }
        s[i] == '"' -> { var k = i + 1; while (k < s.length && s[k] != '"') { if (s[k] == '\\') k++ else if (s.startsWith("\${", k)) k = match(s, k + 1) ?: s.length; k++ }; k + 1 }
        s[i] == '\'' -> { var k = i + 1; while (k < s.length && s[k] != '\'') { if (s[k] == '\\') k++; k++ }; k + 1 }
        s.startsWith("//", i) -> s.indexOf('\n', i).let { if (it < 0) s.length else it }
        s.startsWith("/*", i) -> s.indexOf("*/", i).let { if (it < 0) s.length else it + 2 }
        else -> i
    }
    /** Onde fecha o parêntese, chaveta ou parêntese reto aberto em [i]. */
    private fun match(s: String, i: Int): Int? {
        var d = 0; var k = i
        while (k < s.length) {
            val n = skip(s, k); if (n != k) { k = n; continue }
            if (s[k] in "([{") d++ else if (s[k] in ")]}") { if (--d == 0) return k }
            k++
        }
        return null
    }
    private fun blank(s: String, i: Int): Int { var k = i; while (k < s.length && s[k].isWhitespace()) k++; return k }

    fun call(s: String, pos: Int): Call? {
        if (pos !in s.indices || !s[pos].isLetter()) return null
        var e = pos; while (e < s.length && (s[e].isLetterOrDigit() || s[e] == '_')) e++
        val name = s.substring(pos, e)
        var open = -1; var close = -1; var end = e; val args = ArrayList<Arg>()
        var k = e; while (k < s.length && s[k] == ' ') k++
        if (k < s.length && s[k] == '(') {
            open = k; close = match(s, k) ?: return null; end = close + 1
            var i = open + 1
            while (true) {
                i = blank(s, i); while (i < close) { val n = skip(s, i); if (n == i || s[i] != '/') break; i = blank(s, n) }
                if (i >= close) break
                var j = i; var d = 0
                while (j < close) { val n = skip(s, j); if (n != j) { j = n; continue }; if (s[j] in "([{") d++ else if (s[j] in ")]}") d-- else if (s[j] == ',' && d == 0) break; j++ }
                val m = Regex("^(\\w+)\\s*=(?!=)\\s*").find(s.substring(i, j))
                val from = i + (m?.value?.length ?: 0); var to = j; while (to > from && s[to - 1].isWhitespace()) to--
                args += Arg(m?.groupValues?.get(1), i, from, to)
                i = j + 1
            }
        }
        k = end; while (k < s.length && s[k] == ' ') k++
        if (k < s.length && s[k] == '{') end = (match(s, k) ?: return null) + 1
        return if (open < 0 && end == e) null else Call(name, pos, e, open, close, args, end)
    }

    private fun Call.arg(param: String): Arg? = args.firstOrNull { it.name == param } ?: Library.COMPOSABLES[name]?.indexOf(param)?.let { i -> args.getOrNull(i)?.takeIf { it.name == null && args.take(i).all { a -> a.name == null } } }
    fun get(s: String, pos: Int, param: String): String? = call(s, pos)?.arg(param)?.let { s.substring(it.from, it.to) }

    /** Põe [param] com o valor [code]; nulo tira o argumento. */
    fun set(s: String, pos: Int, param: String, code: String?, imports: List<String> = emptyList()): Change? {
        val c = call(s, pos) ?: return null
        val a = c.arg(param)
        if (code == null) {
            if (a == null || a.name == null) return null // sem nome, tirar um argumento trocava o sentido dos seguintes
            val i = c.args.indexOf(a)
            val from = if (i > 0) c.args[i - 1].to else a.start
            val to = if (i > 0) a.to else c.args.getOrNull(1)?.start ?: a.to
            return Change(s.removeRange(from, to))
        }
        if (a != null) return Change(s.replaceRange(a.from, a.to, code), imports)
        if (c.open < 0) return Change(s.replaceRange(c.nameEnd, c.nameEnd, "($param = $code)"), imports)
        if (c.args.isEmpty()) return Change(s.replaceRange(c.open + 1, c.close, "$param = $code"), imports)
        val last = c.args.last()
        // com um argumento por linha, o novo fica também na sua
        val line = s.substring(s.lastIndexOf('\n', last.start - 1).coerceAtLeast(c.open), last.start)
        val sep = if (line.startsWith("\n") && line.isBlank()) ",$line" else ", "
        return Change(s.replaceRange(last.to, last.to, "$sep$param = $code"), imports)
    }

    /** Uma operação do Modifier, como `padding`. [args] nulo tira-a; vazio põe-na sem argumentos. */
    fun modifier(s: String, pos: Int, op: String, args: String?, imports: List<String> = emptyList()): Change? {
        val c = call(s, pos) ?: return null
        val a = c.arg("modifier") ?: return if (args == null) null else set(s, pos, "modifier", "Modifier.$op($args)", imports + MODIFIER)
        val hit = operation(s, a, op)
        if (hit != null) {
            if (args != null) return Change(s.replaceRange(hit.second + 1, hit.third, args), imports)
            val out = s.removeRange(hit.first, hit.third + 1)
            return if (get(out, pos, "modifier") == "Modifier") set(out, pos, "modifier", null) ?: Change(out) else Change(out)
        }
        return if (args == null) null else Change(s.replaceRange(a.to, a.to, ".$op($args)"), imports)
    }
    fun modifierArgs(s: String, pos: Int, op: String): String? = call(s, pos)?.arg("modifier")?.let { a -> operation(s, a, op)?.let { s.substring(it.second + 1, it.third) } }
    /** Ponto, parêntese que abre e parêntese que fecha da operação, só no primeiro nível. */
    private fun operation(s: String, a: Arg, op: String): Triple<Int, Int, Int>? {
        var i = a.from
        while (i < a.to) {
            val n = skip(s, i); if (n != i) { i = n; continue }
            if (s[i] == '(' || s[i] == '{') { i = (match(s, i) ?: return null) + 1; continue }
            if (s[i] == '.') { val m = Regex("^\\.\\s*$op\\s*\\(").find(s.substring(i, a.to)); if (m != null) { val o = i + m.value.length - 1; return Triple(i, o, match(s, o) ?: return null) } }
            i++
        }
        return null
    }

    /** O elemento com a linha inteira, se não houver mais nada nela. */
    private fun whole(s: String, c: Call): IntRange {
        val a = s.lastIndexOf('\n', c.start - 1) + 1; val b = s.indexOf('\n', c.end).let { if (it < 0) s.length else it + 1 }
        return if (s.substring(a, c.start).isBlank() && s.substring(c.end, b).isBlank()) a until b else c.start until c.end
    }
    fun delete(s: String, pos: Int): Change? = call(s, pos)?.let { c -> Change(s.removeRange(whole(s, c))) }
    fun duplicate(s: String, pos: Int): Change? = call(s, pos)?.let { c ->
        val r = whole(s, c)
        if (r.first == c.start) null else { val t = s.substring(r).let { if (it.endsWith("\n")) it else it + "\n" }; Change(s.substring(0, r.first) + t + s.substring(r.first)) }
    }
    /** Troca com o elemento de cima (-1) ou de baixo (1). Devolve também a nova posição. */
    fun move(s: String, pos: Int, by: Int): Pair<Change, Int>? {
        val c = call(s, pos) ?: return null; val r = whole(s, c); if (r.first == c.start) return null
        val pad = s.substring(r.first, c.start)
        if (by > 0) {
            val n = blank(s, r.last + 1); if (n >= s.length || s.substring(s.lastIndexOf('\n', n - 1) + 1, n) != pad) return null
            val o = call(s, n) ?: return null; val q = whole(s, o); if (q.first == o.start || !s[n].isUpperCase()) return null
            val gap = s.substring(r.last + 1, q.first)
            return Change(s.substring(0, r.first) + s.substring(q) + gap + s.substring(r) + s.substring(q.last + 1)) to r.first + (q.last + 1 - q.first) + gap.length + pad.length
        }
        // o de cima começa na linha anterior com a mesma margem
        var l = r.first
        while (l > 0) {
            l = s.lastIndexOf('\n', l - 2) + 1
            val t = s.substring(l, s.indexOf('\n', l)); if (t.isBlank()) { if (l == 0) return null; continue }
            val m = t.takeWhile { it.isWhitespace() }
            if (m.length < pad.length) return null
            if (m == pad && t[m.length].isUpperCase()) { val o = call(s, l + m.length) ?: return null; if (blank(s, o.end) != c.start) return null; return move(s, l + m.length, 1)?.let { it.first to l + m.length } }
            if (l == 0) return null
        }
        return null
    }

    private const val MODIFIER = "androidx.compose.ui.Modifier"
    const val DP = "androidx.compose.ui.unit.dp"
    const val SP = "androidx.compose.ui.unit.sp"
    /** Texto entre aspas simples de ler, sem `$` nem concatenações. */
    fun literal(code: String?): String? = code?.takeIf { it.length > 1 && it[0] == '"' && it.last() == '"' && !it.startsWith("\"\"\"") && skip(it, 0) == it.length && !Regex("(?<!\\\\)\\$").containsMatchIn(it) }?.drop(1)?.dropLast(1)?.replace("\\n", "\n")?.replace("\\\"", "\"")?.replace("\\$", "$")?.replace("\\\\", "\\")
    fun quote(t: String) = "\"" + t.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("\n", "\\n") + "\""
    /** O número de `16.dp` ou `18.sp`. */
    fun number(code: String?): Float? = code?.let { Regex("^(?:all\\s*=\\s*)?(\\d+(?:\\.\\d+)?)f?\\.(?:dp|sp)$").find(it.trim())?.groupValues?.get(1)?.toFloat() }
}
