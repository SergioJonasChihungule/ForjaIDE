package pt.forja.core

/** Um elemento aberto antes do cursor. [start] é a posição do `<`. */
class XmlNode(val name: String, val start: Int, val attrs: LinkedHashMap<String, String> = LinkedHashMap())

enum class XmlSpot { TEXT, TAG, CLOSING, ATTR, VALUE, NONE }
/**
 * O que está debaixo do cursor. [start] e [end] delimitam o nome, o valor ou o texto; [stack] são os elementos que o contêm
 * e [node] é o próprio elemento, com todos os atributos, mesmo os que estão depois do cursor. [last] é o `<` do último elemento que fechou.
 */
class XmlPlace(val spot: XmlSpot, val start: Int, val end: Int, val stack: List<XmlNode>, val node: XmlNode? = null, val attr: String = "", val last: Int = -1)

/** Lê XML a meio de ser escrito: uma tag por fechar não impede de perceber o que está à volta. */
object XmlText {
    fun nameChar(c: Char) = c.isLetterOrDigit() || c in "_:.-"
    private fun nameEnd(s: String, from: Int): Int { var j = from; while (j < s.length && nameChar(s[j])) j++; return j }
    private fun blankEnd(s: String, from: Int): Int { var j = from; while (j < s.length && s[j].isWhitespace()) j++; return j }

    fun at(s: String, at: Int): XmlPlace {
        val stack = ArrayList<XmlNode>()
        var i = 0; var last = -1
        fun none() = XmlPlace(XmlSpot.NONE, at, at, stack, last = last)
        while (true) {
            val lt = s.indexOf('<', i)
            if (lt < 0 || lt >= at) return XmlPlace(XmlSpot.TEXT, i, if (lt < 0) s.length else lt, stack, last = last)
            val skip = when { s.startsWith("<!--", lt) -> "-->"; s.startsWith("<![CDATA[", lt) -> "]]>"; s.startsWith("<?", lt) -> "?>"; s.startsWith("<!", lt) -> ">"; else -> null }
            if (skip != null) {
                val e = s.indexOf(skip, lt + 2)
                if (e < 0 || e + skip.length > at) return none()
                i = e + skip.length; continue
            }
            if (s.getOrNull(lt + 1) == '/') {
                val e = nameEnd(s, lt + 2)
                if (at == lt + 1) return none()
                if (at <= e) return XmlPlace(XmlSpot.CLOSING, lt + 2, e, stack, last = last)
                val k = stack.indexOfLast { it.name == s.substring(lt + 2, e) }
                if (k >= 0) { last = stack[k].start; while (stack.size > k) stack.removeAt(stack.size - 1) }
                val b = blankEnd(s, e)
                if (s.getOrNull(b) == '>') { if (at <= b) return none(); i = b + 1 } else i = e
                continue
            }
            var j = nameEnd(s, lt + 1)
            val node = XmlNode(s.substring(lt + 1, j), lt)
            val around = ArrayList(stack)
            var here: XmlPlace? = if (at <= j) XmlPlace(XmlSpot.TAG, lt + 1, j, around, node, last = last) else null
            fun spot(k: XmlSpot, a: Int, b: Int, n: String = "") { if (here == null) here = XmlPlace(k, a, b, around, node, n, last) }
            while (true) {
                val before = j
                j = blankEnd(s, j)
                if (at in before..j) spot(if (at > before) XmlSpot.ATTR else XmlSpot.NONE, at, if (at == j && at > before) nameEnd(s, j) else at)
                // uma tag por acabar, seguida de outra: não conta como aberta, senão a seguinte parecia estar dentro dela
                if (j >= s.length || s[j] == '<') { i = j; break }
                if (s[j] == '>') { i = j + 1; if (node.name.isNotEmpty()) stack.add(node); break }
                if (s[j] == '/') { j++; if (at <= j) spot(XmlSpot.NONE, at, at); if (s.getOrNull(j) == '>') { i = j + 1; last = lt; break }; continue }
                val e = nameEnd(s, j)
                if (e == j) { j++; continue }
                val n = s.substring(j, e)
                if (at in j..e) spot(XmlSpot.ATTR, j, e)
                val q = blankEnd(s, e)
                if (s.getOrNull(q) != '=') { node.attrs.putIfAbsent(n, ""); j = e; continue }
                val v = blankEnd(s, q + 1)
                if (at in e..v) spot(XmlSpot.NONE, at, at)
                val c = s.getOrNull(v)
                if (c != '"' && c != '\'') { node.attrs.putIfAbsent(n, ""); j = v; continue }
                var z = v + 1
                while (z < s.length && s[z] != c && s[z] != '<') z++
                if (at in v + 1..z) spot(XmlSpot.VALUE, v + 1, z, n)
                node.attrs[n] = s.substring(v + 1, z)
                j = if (s.getOrNull(z) == c) z + 1 else z
            }
            here?.let { return it }
        }
    }

    class AttrAt(val name: String, val start: Int, val end: Int, val value: String, val from: Int, val to: Int)
    class ElementAt(val node: XmlNode, val stack: List<XmlNode>, val attrs: List<AttrAt>)
    /** Todos os elementos, com o sítio de cada atributo. Só para XML bem formado. */
    fun elements(s: String): List<ElementAt> {
        val out = ArrayList<ElementAt>(); val stack = ArrayList<XmlNode>(); var i = 0
        while (true) {
            val lt = s.indexOf('<', i); if (lt < 0) return out
            val skip = when { s.startsWith("<!--", lt) -> "-->"; s.startsWith("<![CDATA[", lt) -> "]]>"; s.startsWith("<?", lt) -> "?>"; s.startsWith("<!", lt) -> ">"; else -> null }
            if (skip != null) { val e = s.indexOf(skip, lt + 2); if (e < 0) return out; i = e + skip.length; continue }
            if (s.getOrNull(lt + 1) == '/') { if (stack.isNotEmpty()) stack.removeAt(stack.size - 1); i = s.indexOf('>', lt).let { if (it < 0) return out else it + 1 }; continue }
            var j = nameEnd(s, lt + 1)
            val node = XmlNode(s.substring(lt + 1, j), lt); val attrs = ArrayList<AttrAt>()
            while (true) {
                j = blankEnd(s, j)
                if (j >= s.length || s[j] == '<') return out
                if (s[j] == '>' || s.startsWith("/>", j)) { out.add(ElementAt(node, ArrayList(stack), attrs)); if (s[j] == '>') { stack.add(node); i = j + 1 } else i = j + 2; break }
                val e = nameEnd(s, j); if (e == j) { j++; continue }
                val q = blankEnd(s, e); val v = if (s.getOrNull(q) == '=') blankEnd(s, q + 1) else return out
                val c = s.getOrNull(v); if (c != '"' && c != '\'') return out
                val z = s.indexOf(c, v + 1); if (z < 0) return out
                val n = s.substring(j, e); val x = s.substring(v + 1, z)
                attrs.add(AttrAt(n, j, e, x, v + 1, z)); node.attrs.putIfAbsent(n, x); j = z + 1
            }
        }
    }

    private val TAGS = Regex("<!--.*?-->|<!\\[CDATA\\[.*?\\]\\]>|<(/?)([\\w:.\\-]*)((?:[^<>\"]|\"[^\"<]*\")*)>", RegexOption.DOT_MATCHES_ALL)
    /** As tags de fecho depois de [from] que não têm par depois de [from]: fecham o que já vinha aberto. */
    private fun closings(s: String, from: Int): Sequence<MatchResult> = sequence {
        var d = 0
        for (m in TAGS.findAll(s, from.coerceAtMost(s.length))) {
            if (m.value.startsWith("<!") || m.value.startsWith("<?")) continue
            if (m.groupValues[1] == "/") { if (d == 0) yield(m) else d-- } else if (!m.groupValues[3].endsWith("/")) d++
        }
    }

    // ---- escrita ----

    /** O mesmo que [Editing.onType], com as regras do XML. */
    fun onType(old: Edit, new: Edit): Edit {
        if (old.start != old.end) return Pairs.wrapped(old, new, code = false) ?: new
        if (new.start != new.end) return new
        val at = new.start - 1
        val typed = new.text.length == old.text.length + 1 && at == old.start && at >= 0 && new.text.startsWith(old.text.substring(0, at)) && new.text.endsWith(old.text.substring(at))
        if (typed) typed(old, new, at)?.let { return it }
        // parênteses e chavetas dentro de um valor ou do texto: `@{ }`, `(...)`
        if (typed && new.text[at] in "([{)]}") at(old.text, at).let { p -> if (p.spot == XmlSpot.VALUE || p.spot == XmlSpot.TEXT) Pairs.typed(old.text, at, new.text[at], code = false)?.let { return it } }
        if (old.text.getOrNull(new.start) in setOf('(', '[', '{')) Pairs.erased(old, new)?.let { return it }
        // apagar a primeira aspa de um valor vazio leva a outra
        if (new.text.length == old.text.length - 1 && new.start == old.start - 1 && old.text.startsWith("=\"\"", new.start - 1)) return Edit(new.text.removeRange(new.start, new.start + 1), new.start)
        return paired(old, new)
    }

    private fun typed(old: Edit, new: Edit, at: Int): Edit? {
        val s = old.text; val c = new.text[at]
        if (c !in "\n\"=>/") return null
        val p = at(s, at)
        val next = s.getOrNull(at); val prev = s.getOrNull(at - 1)
        // entre o nome da tag e o `>`, fora de um valor
        val inside = p.node != null && p.spot != XmlSpot.VALUE
        fun put(x: String, caret: Int) = Edit(s.substring(0, at) + x + s.substring(at), at + caret)
        when (c) {
            '\n' -> return newline(s, at, p)
            // o `=` já pôs as aspas: escrevê-las outra vez não pode estragar o valor
            '"' -> if (p.spot == XmlSpot.VALUE && next == '"') return Edit(s, if (p.start == p.end) at else at + 1) else if (inside && prev == '=') return put("\"\"", 1)
            '=' -> if (p.spot == XmlSpot.ATTR && p.end > p.start && at == p.end && next != '"') return put("=\"\"", 2)
            '/' -> {
                if (prev == '<' && (next == null || !nameChar(next)) && p.spot == XmlSpot.TAG) { val n = p.stack.lastOrNull()?.name ?: return null; return put("/$n" + if (next == '>') "" else ">", n.length + 2) }
                if (!inside || p.node!!.name.isEmpty() || prev == '=' || prev == '/') return null
                if (next == '>') { val end = "></${p.node.name}>"; return if (s.startsWith(end, at)) Edit(s.substring(0, at) + "/>" + s.substring(at + end.length), at + 2) else null }
                return if (next == '/') null else put("/>", 2)
            }
            '>' -> {
                // o `/` já fechou a tag
                if (p.spot == XmlSpot.TEXT && s.startsWith("/>", at - 2)) return Edit(s, at)
                if (next == '>' && (inside || p.spot == XmlSpot.CLOSING || prev == '/')) return Edit(s, at + 1)
                if (!inside || p.node!!.name.isEmpty() || prev == '/' || prev == '=') return null
                val n = p.node.name
                val after = closings(s, at).take(p.stack.size + 1).map { it.groupValues[2] }.toList()
                if (after.size > p.stack.size && after[0] == n) return null
                return put("></$n>", 1)
            }
        }
        return null
    }

    private fun indentAt(s: String, i: Int) = s.substring(Editing.lineStart(s, i)).takeWhile { it == ' ' || it == '\t' }
    private const val UNIT = "    "

    private fun newline(s: String, at: Int, p: XmlPlace): Edit {
        fun put(x: String, rest: String = "") = Edit(s.substring(0, at) + "\n" + x + rest + s.substring(at), at + 1 + x.length)
        if (p.node != null && p.spot != XmlSpot.VALUE && p.node.name.isNotEmpty()) return put(indentAt(s, p.node.start) + UNIT)
        val done = s.substring(Editing.lineStart(s, at), at).trimEnd()
        if (p.spot == XmlSpot.TEXT && done.endsWith(">") && s.substring(p.start, at).isBlank()) {
            val open = p.stack.lastOrNull()
            // acabou de abrir, ou fechou outro elemento lá dentro?
            if (open != null && open.start > p.last) { val base = indentAt(s, open.start); return put(base + UNIT, if (s.startsWith("</", at)) "\n$base" else "") }
            if (p.last >= 0) return put(indentAt(s, p.last))
        }
        return put(indentAt(s, at).take(at - Editing.lineStart(s, at)))
    }

    /** Mudar o nome de uma tag muda também o da outra ponta. */
    fun paired(old: Edit, new: Edit): Edit {
        val s = old.text
        val p = at(s, old.start)
        if (p.spot != XmlSpot.TAG && p.spot != XmlSpot.CLOSING) return new
        val d = new.text.length - s.length
        if (p.end + d < p.start || !new.text.startsWith(s.substring(0, p.start)) || !new.text.endsWith(s.substring(p.end))) return new
        val was = s.substring(p.start, p.end); val now = new.text.substring(p.start, p.end + d)
        if (was == now || !now.all { nameChar(it) }) return new
        if (p.spot == XmlSpot.CLOSING) {
            val o = p.stack.lastOrNull()?.takeIf { it.name == was && was.isNotEmpty() } ?: return new
            return Edit(new.text.replaceRange(o.start + 1, o.start + 1 + was.length, now), new.start + d)
        }
        // o elemento tem de ter conteúdo, não pode acabar em `/>`
        var z = p.end; var q = false
        while (z < s.length && (q || s[z] != '>')) { if (s[z] == '"') q = !q else if (s[z] == '<') return new; z++ }
        if (z >= s.length || s[z - 1] == '/') return new
        val m = closings(s, z + 1).firstOrNull()?.takeIf { it.groupValues[2] == was } ?: return new
        val a = m.range.first + 2 + d
        return Edit(new.text.replaceRange(a, a + was.length, now), new.start)
    }
}
