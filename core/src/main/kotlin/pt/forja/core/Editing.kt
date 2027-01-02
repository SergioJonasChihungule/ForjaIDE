package pt.forja.core

/** Texto com seleção, independente do Android para poder ser testado. */
data class Edit(val text: String, val start: Int, val end: Int = start)

object Editing {
    private const val UNIT = "    "

    /** Diz se [at] está entre os parênteses de uma chamada, `nome(…`. */
    fun insideCall(s: String, at: Int): Boolean {
        var d = 0
        for (i in at - 1 downTo maxOf(0, at - 2000)) when (s[i]) {
            ')', '}', ']' -> d++
            '{', '[' -> { if (d == 0) return false; d-- }
            '(' -> { if (d == 0) return i > 0 && (s[i - 1].isLetterOrDigit() || s[i - 1] == '>') && !HEAD.containsMatchIn(s.substring(maxOf(0, i - 60), i)); d-- }
        }
        return false
    }
    /** Entre uma vírgula e o cursor só há espaços, e não é dentro de um texto nem de um comentário. */
    fun afterComma(s: String, at: Int): Boolean {
        var i = at - 1
        while (i >= 0 && s[i].isWhitespace()) i--
        if (i < 0 || s[i] != ',') return false
        val t = Lexer.lex(s.substring(0, at), true).lastOrNull { it.type != T.EOF } ?: return false
        return t.type == T.OP && t.text == ","
    }
    private val HEAD = Regex("\\b(?:fun\\s+(?:<[^>]*>\\s*)?[\\w.<>]+|if|while|for|when|catch|class\\s+\\w+)$")

    private fun blank(s: String, a: Int, b: Int) = s.substring(a, b).isBlank()

    /** Envolve as linhas selecionadas. Em [template], `#` é o código e `|` o cursor. */
    fun surround(e: Edit, template: String): Edit {
        val a = lineStart(e.text, minOf(e.start, e.end))
        var z = maxOf(e.start, e.end)
        if (z > a && e.start != e.end && e.text[z - 1] == '\n') z--
        val b = lineEnd(e.text, z)
        val body = e.text.substring(a, b)
        val ind = body.lines().filter { it.isNotBlank() }.minOfOrNull { l -> l.length - l.trimStart().length } ?: 0
        val pad = " ".repeat(ind)
        val t = template.lines().joinToString("\n") { l ->
            val k = l.indexOf('#')
            if (k < 0) pad + l else body.lines().joinToString("\n") { x -> if (x.isBlank()) "" else l.substring(0, k) + x }
        }
        val c = t.indexOf('|')
        return Edit(e.text.substring(0, a) + t.replaceFirst("|", "") + e.text.substring(b), a + maxOf(c, 0))
    }
    val SURROUND = listOf(
        "if" to "if (|) {\n    #\n}", "if / else" to "if (|) {\n    #\n} else {\n}", "for" to "for (item in |) {\n    #\n}", "try / catch" to "try {\n    #\n} catch (e: Exception) {\n    |\n}",
        "Column" to "Column(|) {\n    #\n}", "Row" to "Row(|) {\n    #\n}", "Box" to "Box(|) {\n    #\n}", "Card" to "Card(|) {\n    #\n}", "remember" to "val | = remember {\n    #\n}"
    )

    /** Passa a expressão selecionada para uma variável na linha de cima. */
    fun extractVariable(e: Edit): Edit {
        val a = minOf(e.start, e.end); val b = maxOf(e.start, e.end)
        val x = e.text.substring(a, b).trim()
        if (x.isEmpty()) return e
        var ls = lineStart(e.text, a)
        // sobe até ao início da instrução quando a linha começa a meio de uma chamada
        while (ls > 0) {
            val open = Lexer.lex(e.text.substring(lineStart(e.text, ls - 1), ls)).dropLast(1).lastOrNull()?.text
            if (open == "(" || open == "," || open == "=") ls = lineStart(e.text, ls - 1) else break
        }
        val ind = e.text.substring(ls).takeWhile { it == ' ' }
        val n = Regex("(\\w+)\\s*(?:\\(.*\\))?$", RegexOption.DOT_MATCHES_ALL).find(x)?.groupValues?.get(1)?.takeIf { it[0].isLetter() && it !in Lexer.KEYWORDS }?.replaceFirstChar { it.lowercase() } ?: "valor"
        val name = if (n == x || n.length < 2) "valor" else n
        val line = "${ind}val $name = $x\n"
        return Edit(e.text.substring(0, ls) + line + e.text.substring(ls, a) + name + e.text.substring(b), ls + ind.length + 4, ls + ind.length + 4 + name.length)
    }

    /** Alarga a seleção: palavra, conteúdo dos parênteses, parênteses, linha. */
    fun expand(e: Edit): Edit {
        val s = e.text; val a = minOf(e.start, e.end); val b = maxOf(e.start, e.end)
        var i = a; var j = b
        while (i > 0 && (s[i - 1].isLetterOrDigit() || s[i - 1] == '_')) i--
        while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
        if (i < a || j > b) return Edit(s, i, j)
        val st = ArrayList<Token>()
        for (t in Lexer.lex(s)) {
            if (t.type == T.STRING && t.start < a && t.end > b) return if (t.start + 1 < a || t.end - 1 > b) Edit(s, t.start + 1, t.end - 1) else Edit(s, t.start, t.end)
            if (t.type != T.OP) continue
            if (t.text in OPEN) st.add(t) else if (t.text in CLOSE && st.isNotEmpty()) {
                val o = st.removeAt(st.size - 1)
                if (o.end <= a && t.start >= b) return if (o.end == a && t.start == b) Edit(s, o.start, t.end) else if (blank(s, o.end, a) && blank(s, b, t.start)) Edit(s, o.start, t.end) else Edit(s, o.end, t.start)
                if (o.start == a && t.end == b) { val l = lineStart(s, a); return if (l < a || lineEnd(s, b) > b) Edit(s, l, lineEnd(s, b)) else continue }
            }
        }
        return Edit(s, 0, s.length)
    }

    /** Ordena os imports e retira os que não são usados. */
    fun optimizeImports(s: String): String {
        val ls = s.split('\n')
        val idx = ls.indices.filter { ls[it].startsWith("import ") }
        if (idx.isEmpty()) return s
        val rest = ls.filterIndexed { i, _ -> i !in idx.first()..idx.last() }.joinToString("\n")
        val used = HashSet<String>()
        fun scan(x: String) { for (t in Lexer.lex(x)) when (t.type) {
            T.IDENT -> used.add(t.text); T.ANNOTATION -> used.add(t.text.drop(1).substringAfter(':').substringBefore('.'))
            T.STRING -> { Regex("\\$(\\w+)").findAll(t.text).forEach { used.add(it.groupValues[1]) }; var i = 0; while (i < t.text.length) if (t.text.startsWith("\${", i)) { val e = Lexer.templateEnd(t.text, i); if (e < 0) break; scan(t.text.substring(i + 2, e - 1)); i = e } else i++ }
            else -> {}
        } }
        scan(rest)
        val keep = idx.map { ls[it].trim() }.distinct().filter { l -> val n = l.substringAfterLast(" as ").substringAfterLast('.'); n == "*" || n in used || "by" in used && (n == "getValue" || n == "setValue") }.sorted()
        return (ls.subList(0, idx.first()) + keep + ls.subList(idx.last() + 1, ls.size)).joinToString("\n")
    }

    /** Novo deslocamento para que [from]..[to] fique dentro da janela, mexendo o mínimo possível. */
    fun reveal(scroll: Int, window: Int, from: Int, to: Int, margin: Int): Int {
        val m = margin.coerceAtMost(((window - (to - from)) / 2).coerceAtLeast(0))
        return when {
            from - m < scroll -> from - m
            to + m > scroll + window -> to + m - window
            else -> scroll
        }.coerceAtLeast(0)
    }

    /**
     * O que fazer quando um teclado apaga a seleção e só depois escreve o caráter, em dois passos: [selected] é o que havia antes de apagar.
     * Null se não foi isso que aconteceu.
     */
    fun wrapLate(selected: Edit, old: Edit, new: Edit): Edit? {
        val a = minOf(selected.start, selected.end)
        if (old.start != a || old.end != a || old.text != selected.text.removeRange(a, maxOf(selected.start, selected.end))) return null
        return Pairs.wrapped(selected, new)
    }

    /**
     * O teclado do ecrã não envia a tecla Enter: escreve a mudança de linha, às vezes junta com as últimas letras ou com a palavra toda outra vez.
     * Devolve o texto antes dela, ou null se não foi isso que aconteceu.
     */
    fun beforeEnter(old: Edit, new: Edit): Edit? {
        val at = new.start - 1
        if (old.start != old.end || new.start != new.end || new.text.getOrNull(at) != '\n' || new.text.substring(at + 1) != old.text.substring(old.start)) return null
        val was = old.text.substring(0, old.start); val now = new.text.substring(0, at)
        val same = was.commonPrefixWith(now).length
        fun word(s: String) = s.substring(same).all { it.isLetterOrDigit() || it == '_' }
        return if (word(was) && word(now)) Edit(new.text.removeRange(at, at + 1), at) else null
    }

    /**
     * Uma tecla que chegou antes de o campo de texto saber o que a Forja mudou: [next] foi escrito sobre [raw], o que o teclado tinha,
     * e não sobre [real], o que está no editor. Devolve o mesmo passo feito sobre [real], ou null se não foi só escrever.
     */
    fun rebase(raw: Edit, real: Edit, next: Edit): Edit? {
        val at = raw.start
        if (raw.end != at || next.start != next.end || next.text.length < raw.text.length || !next.text.startsWith(raw.text.substring(0, at)) || !next.text.endsWith(raw.text.substring(at))) return null
        val typed = next.text.substring(at, next.text.length - (raw.text.length - at))
        if (next.start != at + typed.length) return null
        if (typed.isEmpty()) return real
        val a = minOf(real.start, real.end)
        return Edit(real.text.replaceRange(a, maxOf(real.start, real.end), typed), a + typed.length)
    }

    /** O nome ou número em [i], ou o sinal que lá estiver. Num espaço ou numa linha vazia não há nada: começa e acaba em [i]. */
    fun wordAt(s: String, i: Int): Pair<Int, Int> {
        val at = i.coerceIn(0, s.length)
        fun part(k: Int) = s.getOrNull(k)?.let { it.isLetterOrDigit() || it == '_' } == true
        var a = at; var b = at
        while (part(a - 1)) a--
        while (part(b)) b++
        if (a < b) return a to b
        fun sign(k: Int) = s.getOrNull(k)?.isWhitespace() == false
        // um emoji ocupa dois caracteres e não pode ficar a meio
        if (sign(at)) return at to at + if (s[at].isHighSurrogate() && at + 1 < s.length) 2 else 1
        if (sign(at - 1)) return at - (if (s[at - 1].isLowSurrogate() && at > 1) 2 else 1) to at
        return at to at
    }

    /** Com que força desliza o texto quando o dedo passa de [low] ou de [high]: de -1 a 1, e 0 entre os dois. */
    fun pull(at: Float, low: Float, high: Float, zone: Float): Float = when {
        at < low -> -((low - at) / zone).coerceAtMost(1f)
        at > high -> ((at - high) / zone).coerceAtMost(1f)
        else -> 0f
    }

    fun lineStart(s: String, i: Int) = s.lastIndexOf('\n', i - 1) + 1
    fun lineEnd(s: String, i: Int) = s.indexOf('\n', i).let { if (it < 0) s.length else it }
    /** Partes de [a] a [b] a sublinhar, uma por linha e sem os espaços das pontas. Se não houver nada visível, o próprio ponto [a]. */
    fun underlines(s: String, a: Int, b: Int): List<Pair<Int, Int>> {
        val from = a.coerceIn(0, s.length); val to = b.coerceIn(from, s.length)
        val out = ArrayList<Pair<Int, Int>>()
        var i = from
        while (i < to) {
            val end = minOf(lineEnd(s, i), to)
            var x = i; var y = end
            while (x < y && s[x].isWhitespace()) x++
            while (y > x && s[y - 1].isWhitespace()) y--
            if (x < y) out.add(x to y)
            i = end + 1
        }
        return out.ifEmpty { listOf(from to from) }
    }
    fun lineOf(s: String, i: Int): Int { var n = 1; for (k in 0 until minOf(i, s.length)) if (s[k] == '\n') n++; return n }
    fun offsetOfLine(s: String, line: Int): Int { var i = 0; repeat(line - 1) { val n = s.indexOf('\n', i); if (n < 0) return i; i = n + 1 }; return i }

    private val CODE = setOf("kt", "kts", "java", "gradle", "json", "aidl")
    /** O ficheiro [path] tem textos, comentários e parênteses como o Kotlin? */
    fun isCode(path: String) = path.substringAfterLast('.', "").lowercase() in CODE

    /** Aplica fecho automático de pares ([Pairs]) e indentação quando foi escrito um único caráter. */
    fun onType(old: Edit, new: Edit, code: Boolean = true): Edit {
        if (old.start != old.end) return Pairs.wrapped(old, new) ?: new
        if (new.start != new.end) return new
        val at = new.start - 1
        val typed = new.text.length == old.text.length + 1 && at == old.start && at >= 0 && new.text.startsWith(old.text.substring(0, old.start)) && new.text.endsWith(old.text.substring(old.start))
        if (typed) {
            val c = new.text[at]
            if (c == '\n') return newline(new, at)
            Pairs.typed(old.text, at, c, code)?.let { return it }
            if (c == '}' && new.text.substring(lineStart(new.text, at), at).isBlank()) {
                val ls = lineStart(new.text, at)
                val ind = new.text.substring(ls, at)
                if (ind.length >= 4) return Edit(new.text.removeRange(ls, ls + 4), at - 3)
            }
            return new
        }
        return Pairs.erased(old, new) ?: new
    }

    private fun newline(n: Edit, at: Int): Edit {
        val s = n.text
        val ls = lineStart(s, at)
        val line = s.substring(ls, at)
        val ind = line.takeWhile { it == ' ' || it == '\t' }
        val last = line.trimEnd().lastOrNull()
        val opens = last == '{' || last == '(' || last == '[' || line.trimEnd().endsWith("->")
        val inner = if (opens) ind + UNIT else ind
        val next = s.getOrNull(at + 1)
        val closes = opens && next != null && next in ")]}"
        return Edit(s.substring(0, at + 1) + inner + (if (closes) "\n" + ind else "") + s.substring(at + 1), at + 1 + inner.length)
    }

    private fun lines(e: Edit, f: (List<String>) -> List<String>): Edit {
        val a = lineStart(e.text, minOf(e.start, e.end))
        val b = lineEnd(e.text, maxOf(e.start, e.end))
        val before = e.text.substring(a, b).split('\n')
        val r = f(before)
        val t = r.joinToString("\n")
        val res = e.text.substring(0, a) + t + e.text.substring(b)
        return if (e.start == e.end) Edit(res, (e.start + (r[0].length - before[0].length)).coerceIn(a, a + t.length)) else Edit(res, a, a + t.length)
    }

    fun toggleComment(e: Edit): Edit = lines(e) { l ->
        val real = l.filter { it.isNotBlank() }
        if (real.isNotEmpty() && real.all { it.trimStart().startsWith("//") }) l.map { x ->
            val i = x.indexOf("//"); if (i < 0) x else x.removeRange(i, if (x.startsWith("// ", i)) i + 3 else i + 2)
        } else {
            val m = real.minOfOrNull { x -> x.length - x.trimStart().length } ?: 0
            l.map { if (it.isBlank()) it else it.substring(0, m) + "// " + it.substring(m) }
        }
    }
    fun indent(e: Edit): Edit = if (e.start == e.end) Edit(e.text.substring(0, e.start) + UNIT + e.text.substring(e.start), e.start + 4) else lines(e) { l -> l.map { if (it.isEmpty()) it else UNIT + it } }
    fun outdent(e: Edit): Edit = lines(e) { l -> l.map { x -> x.drop(minOf(4, x.length - x.trimStart(' ').length)) } }
    fun duplicateLine(e: Edit): Edit {
        val a = lineStart(e.text, minOf(e.start, e.end)); val b = lineEnd(e.text, maxOf(e.start, e.end))
        val l = e.text.substring(a, b)
        return Edit(e.text.substring(0, b) + "\n" + l + e.text.substring(b), e.start + l.length + 1, e.end + l.length + 1)
    }
    fun deleteLine(e: Edit): Edit {
        val a = lineStart(e.text, minOf(e.start, e.end)); val b = lineEnd(e.text, maxOf(e.start, e.end))
        val t = if (b < e.text.length) e.text.removeRange(a, b + 1) else e.text.removeRange(maxOf(0, a - 1), b)
        return Edit(t, minOf(a, t.length))
    }
    fun moveLine(e: Edit, up: Boolean): Edit {
        val s = e.text
        val a = lineStart(s, minOf(e.start, e.end)); val b = lineEnd(s, maxOf(e.start, e.end))
        if (up) {
            if (a == 0) return e
            val p = lineStart(s, a - 1)
            return Edit(s.substring(0, p) + s.substring(a, b) + "\n" + s.substring(p, a - 1) + s.substring(b), e.start - (a - p), e.end - (a - p))
        }
        if (b == s.length) return e
        val n = lineEnd(s, b + 1)
        return Edit(s.substring(0, a) + s.substring(b + 1, n) + "\n" + s.substring(a, b) + s.substring(n), e.start + (n - b), e.end + (n - b))
    }

    /** Reindenta código Kotlin pela profundidade dos parênteses, sem tocar em strings nem comentários de várias linhas. */
    fun format(src: String): String {
        val toks = Lexer.lex(src, true)
        val lines = src.split('\n')
        val starts = IntArray(lines.size).also { var o = 0; lines.forEachIndexed { i, l -> it[i] = o; o += l.length + 1 } }
        fun lineAt(o: Int) = starts.binarySearch(o).let { if (it >= 0) it else -it - 2 }
        val frozen = BooleanArray(lines.size)
        val byLine = arrayOfNulls<ArrayList<Token>>(lines.size)
        for (t in toks) {
            if (t.type == T.EOF) break
            val a = lineAt(t.start); val b = lineAt(maxOf(t.start, t.end - 1))
            (byLine[a] ?: ArrayList<Token>().also { byLine[a] = it }).add(t)
            for (k in a + 1..b) frozen[k] = true
        }
        // cada parêntese só indenta uma vez por linha em que foi aberto
        val stack = ArrayList<Int>()
        val out = ArrayList<String>()
        var blank = 0
        for (i in lines.indices) {
            val l = lines[i]
            val ts: List<Token> = byLine[i] ?: emptyList()
            fun level(): Int = stack.toSet().size
            if (frozen[i]) out.add(l) else if (l.isBlank()) { if (++blank <= 2) out.add(""); continue } else {
                var lead = 0
                for (t in ts) if (t.type == T.OP && t.text in CLOSE) lead++ else break
                val saved = ArrayList(stack)
                repeat(lead) { if (stack.isNotEmpty()) stack.removeAt(stack.size - 1) }
                val first = ts.firstOrNull()?.text
                val extra = if (lead == 0 && (first == "." || first == "?." || first == "?:" || first == "&&" || first == "||")) 1 else 0
                out.add(UNIT.repeat(level() + extra) + l.trim())
                stack.clear(); stack.addAll(saved)
            }
            blank = 0
            for (t in ts) if (t.type == T.OP) {
                if (t.text in OPEN) stack.add(i) else if (t.text in CLOSE && stack.isNotEmpty()) stack.removeAt(stack.size - 1)
            }
        }
        return out.joinToString("\n").trimEnd() + "\n"
    }
    private val OPEN = setOf("(", "[", "{")
    private val CLOSE = setOf(")", "]", "}")

    fun addImport(src: String, fq: String): String {
        val line = "import $fq"
        val ls = src.split('\n').toMutableList()
        if (ls.any { it.trim() == line || it.trim() == "import " + fq.substringBeforeLast('.') + ".*" }) return src
        val imps = ls.indices.filter { ls[it].startsWith("import ") }
        when {
            imps.isNotEmpty() -> ls.add(imps.firstOrNull { ls[it] > line } ?: (imps.last() + 1), line)
            else -> {
                val p = ls.indexOfFirst { it.startsWith("package ") }
                if (p >= 0) { ls.add(p + 1, ""); ls.add(p + 2, line) } else { ls.add(0, line); ls.add(1, "") }
            }
        }
        return ls.joinToString("\n")
    }
}
