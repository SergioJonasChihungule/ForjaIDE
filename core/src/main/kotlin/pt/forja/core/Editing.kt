package pt.forja.core

/** Texto com seleção, independente do Android para poder ser testado. */
data class Edit(val text: String, val start: Int, val end: Int = start)

object Editing {
    private const val UNIT = "    "
    private val PAIRS = mapOf('(' to ')', '[' to ']', '{' to '}', '"' to '"')

    /** Novo deslocamento para que [from]..[to] fique dentro da janela, mexendo o mínimo possível. */
    fun reveal(scroll: Int, window: Int, from: Int, to: Int, margin: Int): Int {
        val m = margin.coerceAtMost(((window - (to - from)) / 2).coerceAtLeast(0))
        return when {
            from - m < scroll -> from - m
            to + m > scroll + window -> to + m - window
            else -> scroll
        }.coerceAtLeast(0)
    }

    fun lineStart(s: String, i: Int) = s.lastIndexOf('\n', i - 1) + 1
    fun lineEnd(s: String, i: Int) = s.indexOf('\n', i).let { if (it < 0) s.length else it }
    fun lineOf(s: String, i: Int): Int { var n = 1; for (k in 0 until minOf(i, s.length)) if (s[k] == '\n') n++; return n }
    fun offsetOfLine(s: String, line: Int): Int { var i = 0; repeat(line - 1) { val n = s.indexOf('\n', i); if (n < 0) return i; i = n + 1 }; return i }

    /** Aplica fecho automático de pares e indentação quando foi escrito um único caráter. */
    fun onType(old: Edit, new: Edit): Edit {
        if (new.start != new.end || old.start != old.end) return new
        val at = new.start - 1
        val typed = new.text.length == old.text.length + 1 && at == old.start && at >= 0 && new.text.startsWith(old.text.substring(0, old.start)) && new.text.endsWith(old.text.substring(old.start))
        if (typed) {
            val c = new.text[at]
            val next = new.text.getOrNull(at + 1)
            if (c == '\n') return newline(new, at)
            if (next == c && c in ")]}\"" && (c != '"' || at == 0 || new.text[at - 1] != '\\')) return Edit(old.text, at + 1)
            if (c == '}' && new.text.substring(lineStart(new.text, at), at).isBlank()) {
                val ls = lineStart(new.text, at)
                val ind = new.text.substring(ls, at)
                if (ind.length >= 4) return Edit(new.text.removeRange(ls, ls + 4), at - 3)
            }
            val close = PAIRS[c]
            if (close != null && (next == null || next.isWhitespace() || next in ")]},;") && !(c == '"' && at > 0 && (new.text[at - 1].isLetterOrDigit() || new.text[at - 1] == '"')))
                return Edit(new.text.substring(0, at + 1) + close + new.text.substring(at + 1), at + 1)
            return new
        }
        // apagar o primeiro elemento de um par vazio
        if (new.text.length == old.text.length - 1 && new.start == old.start - 1 && new.start >= 0) {
            val c = old.text.getOrNull(new.start)
            if (c != null && PAIRS[c] != null && PAIRS[c] == old.text.getOrNull(old.start) && new.text.getOrNull(new.start) == PAIRS[c])
                return Edit(new.text.removeRange(new.start, new.start + 1), new.start)
        }
        return new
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
