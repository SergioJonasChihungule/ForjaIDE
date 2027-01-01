package pt.forja.core

/** Formatar e comentar XML, com o estilo do Android Studio. */
object XmlFormat {
    private enum class K { OPEN, SELF, CLOSE, COMMENT, CDATA, OTHER }
    /** [whole] é falso quando a tag ou o comentário não chegou a acabar. */
    private class Tok(val kind: K, val start: Int, val end: Int, val name: String, val attrs: List<String>, val whole: Boolean)
    private const val UNIT = "    "

    fun handles(path: String) = path.endsWith(".xml") || path.endsWith(".svg")

    private fun tokens(s: String): List<Tok> {
        val out = ArrayList<Tok>()
        var i = s.indexOf('<')
        while (i >= 0) {
            fun until(x: String, k: K) { val e = s.indexOf(x, i + 2); out.add(Tok(k, i, if (e < 0) s.length else e + x.length, "", emptyList(), e >= 0)) }
            when {
                s.startsWith("<!--", i) -> { val e = s.indexOf("-->", i + 4); out.add(Tok(K.COMMENT, i, if (e < 0) s.length else e + 3, "", emptyList(), e >= 0)) }
                s.startsWith("<![CDATA[", i) -> until("]]>", K.CDATA)
                s.startsWith("<?", i) -> until("?>", K.OTHER)
                s.startsWith("<!", i) -> until(">", K.OTHER)
                else -> out.add(tag(s, i))
            }
            i = s.indexOf('<', out.last().end)
        }
        return out
    }
    private fun tag(s: String, at: Int): Tok {
        val close = s.getOrNull(at + 1) == '/'
        val a = if (close) at + 2 else at + 1
        var j = a; while (j < s.length && XmlText.nameChar(s[j])) j++
        val name = s.substring(a, j); val attrs = ArrayList<String>(); var ok = name.isNotEmpty()
        while (true) {
            while (j < s.length && s[j].isWhitespace()) j++
            if (j >= s.length || s[j] == '<') return Tok(if (close) K.CLOSE else K.OPEN, at, j, name, attrs, false)
            if (s[j] == '>') return Tok(if (close) K.CLOSE else K.OPEN, at, j + 1, name, attrs, ok && !(close && attrs.isNotEmpty()))
            if (s.startsWith("/>", j)) return Tok(K.SELF, at, j + 2, name, attrs, ok && !close)
            val n = j; while (j < s.length && XmlText.nameChar(s[j])) j++
            if (j == n) { ok = false; j++; continue }
            val label = s.substring(n, j)
            while (j < s.length && s[j].isWhitespace()) j++
            if (s.getOrNull(j) != '=') { ok = false; continue }
            j++; while (j < s.length && s[j].isWhitespace()) j++
            val q = s.getOrNull(j)
            if (q != '"' && q != '\'') { ok = false; continue }
            var z = j + 1; while (z < s.length && s[z] != q && s[z] != '<') z++
            if (s.getOrNull(z) != q) return Tok(K.OPEN, at, z, name, attrs, false)
            attrs.add(label + "=" + s.substring(j, z + 1)); j = z + 1
        }
    }

    /**
     * Um atributo por linha, exceto em `values`, e cada elemento na sua. O texto, os comentários e os valores ficam como estão:
     * num `<string>` até os espaços contam. Devolve null se o ficheiro tiver erros, porque aí não se sabe o que está dentro de quê.
     */
    fun format(path: String, s: String): String? {
        val t = tokens(s)
        if (t.any { !it.whole }) return null
        val inline = XmlKind.of(path) == XmlKind.VALUES
        // par de cada tag que abre
        val end = IntArray(t.size); val st = ArrayList<Int>()
        t.forEachIndexed { i, x -> if (x.kind == K.OPEN) st.add(i) else if (x.kind == K.CLOSE) { val o = (if (st.isEmpty()) return null else st.removeAt(st.size - 1)); if (t[o].name != x.name) return null; end[o] = i } }
        if (st.isNotEmpty() || t.none { it.kind == K.OPEN || it.kind == K.SELF }) return null

        val b = StringBuilder()
        /** Com texto lá dentro, ou com espaços que alguém pode ter posto de propósito, não se toca. */
        fun frozen(o: Int): Boolean {
            if (t[o].attrs.any { it.startsWith("xml:space=") && "preserve" in it }) return true
            var p = t[o].end; var i = o + 1
            while (i <= end[o]) {
                if (s.substring(p, t[i].start).isNotBlank() || t[i].kind == K.CDATA) return true
                if (i == end[o]) break
                if (t[i].kind == K.OPEN) i = end[i]
                p = t[i].end; i++
            }
            return end[o] == o + 1 && (inline || '\n' !in s.substring(t[o].end, t[end[o]].start))
        }
        fun head(x: Tok, ind: String) {
            b.append('<').append(x.name)
            x.attrs.forEachIndexed { k, a -> if (inline || x.attrs.size == 1 || k == 0 && a.startsWith("xmlns:")) b.append(' ') else b.append('\n').append(ind).append(UNIT); b.append(a) }
            b.append(if (x.kind == K.SELF) " />" else ">")
        }
        fun gap(from: Int, to: Int, ind: String) { if (b.isNotEmpty()) { repeat(s.substring(from, to).count { it == '\n' }.coerceIn(1, 3)) { b.append('\n') }; b.append(ind) } }
        fun walk(first: Int, last: Int, from: Int, depth: Int): Int {
            val ind = UNIT.repeat(depth)
            var p = from; var i = first
            while (i < last) {
                val x = t[i]
                // um comentário à direita de um elemento continua à direita dele
                if (x.kind == K.COMMENT && i > first && '\n' !in s.substring(p, x.start)) b.append(' ') else gap(p, x.start, ind)
                when (x.kind) {
                    K.OPEN -> {
                        head(x, ind)
                        val z = t[end[i]]
                        if (frozen(i)) b.append(s, x.end, z.start) else { val q = walk(i + 1, end[i], x.end, depth + 1); gap(q, z.start, ind) }
                        b.append("</").append(z.name).append('>'); i = end[i]
                    }
                    K.SELF -> head(x, ind)
                    else -> b.append(s, x.start, x.end)
                }
                p = t[i].end; i++
            }
            return p
        }
        val z = walk(0, t.size, 0, 0)
        b.append(s.substring(z).trim()).append('\n')
        val r = b.toString()
        // só os espaços podem mudar
        return r.takeIf { solid(it) == solid(s) }
    }
    private fun solid(s: String) = s.filterNot { it.isWhitespace() }

    /** Formata e deixa o cursor encostado à mesma letra. */
    fun format(path: String, e: Edit): Edit? {
        val r = format(path, e.text) ?: return null
        var n = 0; for (i in 0 until e.start) if (!e.text[i].isWhitespace()) n++
        var at = 0; while (n > 0) if (!r[at++].isWhitespace()) n--
        return Edit(r, at)
    }

    /**
     * Comenta a linha ou a seleção, ou tira o comentário onde está o cursor. Nunca corta um elemento ao meio: comentar uma linha
     * de um `<Button` com vários atributos comenta o botão todo. Devolve null quando não há o que comentar.
     */
    fun toggleComment(e: Edit): Edit? {
        val s = e.text
        var a = Editing.lineStart(s, minOf(e.start, e.end)); var z = maxOf(e.start, e.end)
        if (e.start != e.end && s[z - 1] == '\n') z--
        z = Editing.lineEnd(s, z)
        while (a < z && s[a].isWhitespace()) a++
        while (z > a && s[z - 1].isWhitespace()) z--
        if (a == z) return null
        val t = tokens(s)
        t.firstOrNull { it.kind == K.COMMENT && it.whole && a >= it.start && z <= it.end }?.let { c ->
            val inner = s.substring(c.start + 4, c.end - 3)
            val x = restore(inner.removePrefix(" ").let { if (it.endsWith(" ")) it.dropLast(1) else it })
            val skip = if (inner.startsWith(" ")) 5 else 4
            return Edit(s.substring(0, c.start) + x + s.substring(c.end), if (e.start <= c.start) e.start else (e.start - skip).coerceIn(c.start, c.start + x.length))
        }
        // os pares, para alargar até o que se comenta estar completo
        val pair = HashMap<Int, Int>(); val st = ArrayList<Int>()
        t.forEachIndexed { i, x -> if (x.kind == K.OPEN) st.add(i) else if (x.kind == K.CLOSE) { val o = st.indexOfLast { t[it].name == x.name }; if (o >= 0) { pair[st[o]] = i; pair[i] = st[o]; while (st.size > o) st.removeAt(st.size - 1) } } }
        do {
            val before = a to z
            t.forEachIndexed { i, x -> if (x.start < z && x.end > a) { a = minOf(a, x.start); z = maxOf(z, x.end); pair[i]?.let { a = minOf(a, t[it].start); z = maxOf(z, t[it].end) } } }
        } while (before != a to z)
        // a raiz ou o cabeçalho: o ficheiro deixava de ser XML
        if (t.any { it.start in a until z && it.kind == K.OTHER }) return null
        val root = t.firstOrNull { it.kind == K.OPEN || it.kind == K.SELF }
        if (root != null && root.start in a until z) return null
        val x = "<!-- " + hide(s.substring(a, z)) + " -->"
        val r = s.substring(0, a) + x + s.substring(z)
        return if (e.start != e.end) Edit(r, a, a + x.length) else Edit(r, if (e.start < a) e.start else (e.start + 5).coerceAtMost(a + x.length))
    }
    // um comentário não pode ter outro dentro: fica escrito como o Android Studio escreve
    private fun hide(s: String) = s.replace("<!--", "&lt;!&ndash;").replace("-->", "&ndash;&gt;").replace("--", "&#45;&#45;")
    private fun restore(s: String) = s.replace("&lt;!&ndash;", "<!--").replace("&ndash;&gt;", "-->").replace("&#45;&#45;", "--")
}
