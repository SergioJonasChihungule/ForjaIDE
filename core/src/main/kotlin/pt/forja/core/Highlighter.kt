package pt.forja.core

enum class Style { KEYWORD, STRING, NUMBER, COMMENT, ANNOTATION, FUNCTION, TYPE, COMPOSABLE, PROPERTY, TAG, ATTR, PUNCT }
class Span(val start: Int, val end: Int, val style: Style)

object Highlighter {
    fun highlight(path: String, s: String): List<Span> = when (path.substringAfterLast('.')) {
        "kt", "kts", "java", "gradle" -> kotlin(s)
        "xml", "html", "svg" -> xml(s)
        "json" -> json(s)
        "yml", "yaml", "toml", "properties", "pro" -> config(s)
        else -> emptyList()
    }

    private fun kotlin(s: String): List<Span> {
        val t = Lexer.lex(s, true)
        val out = ArrayList<Span>(t.size)
        for (i in t.indices) {
            val k = t[i]
            fun add(st: Style) = out.add(Span(k.start, k.end, st))
            when (k.type) {
                T.KEYWORD -> add(Style.KEYWORD)
                T.NUMBER -> add(Style.NUMBER)
                T.COMMENT -> add(Style.COMMENT)
                T.ANNOTATION -> add(Style.ANNOTATION)
                T.CHAR -> add(Style.STRING)
                T.STRING -> { add(Style.STRING); templates(s, k, out) }
                T.IDENT -> {
                    val n = t.getOrNull(i + 1)
                    val p = t.getOrNull(i - 1)
                    val call = n != null && (n.text == "(" || n.text == "{" && !n.nl) && !n.nl
                    when {
                        k.text in Lexer.SOFT && (p == null || p.text != ".") && n != null && (n.type == T.IDENT || n.type == T.KEYWORD) -> add(Style.KEYWORD)
                        p?.text == "fun" -> add(Style.FUNCTION)
                        call && k.text[0].isUpperCase() && k.text in Library.COMPOSABLES -> add(Style.COMPOSABLE)
                        k.text[0].isUpperCase() -> add(Style.TYPE)
                        call -> add(Style.FUNCTION)
                        p?.text == "." || n?.text == "=" -> add(Style.PROPERTY)
                    }
                }
                else -> {}
            }
        }
        return out
    }

    private fun templates(s: String, k: Token, out: MutableList<Span>) {
        var i = k.start
        while (i < k.end - 1) {
            if (s[i] == '\\') { i += 2; continue }
            if (s[i] == '$' && s[i + 1] == '{') {
                val e = Lexer.templateEnd(s, i).let { if (it < 0 || it > k.end) k.end else it }
                out.add(Span(i, e, Style.PROPERTY)); i = e
            } else if (s[i] == '$' && (s[i + 1].isLetter() || s[i + 1] == '_')) {
                var j = i + 1
                while (j < k.end && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                out.add(Span(i, j, Style.PROPERTY)); i = j
            } else i++
        }
    }

    private fun xml(s: String): List<Span> {
        val out = ArrayList<Span>()
        var i = 0
        while (i < s.length) {
            if (s.startsWith("<!--", i)) { val e = s.indexOf("-->", i).let { if (it < 0) s.length else it + 3 }; out.add(Span(i, e, Style.COMMENT)); i = e; continue }
            if (s[i] != '<') { i++; continue }
            var j = i + 1
            while (j < s.length && !s[j].isWhitespace() && s[j] != '>') j++
            out.add(Span(i, j, Style.TAG))
            while (j < s.length && s[j] != '>') {
                if (s[j] == '"') { val e = s.indexOf('"', j + 1).let { if (it < 0) s.length else it + 1 }; out.add(Span(j, e, Style.STRING)); j = e }
                else if (s[j].isLetter()) { val a = j; while (j < s.length && (s[j].isLetterOrDigit() || s[j] in ":_-.")) j++; out.add(Span(a, j, Style.ATTR)) }
                else j++
            }
            if (j < s.length) out.add(Span(if (j > 0 && s[j - 1] in "/?") j - 1 else j, j + 1, Style.TAG))
            i = j + 1
        }
        return out
    }

    private val JSON = Regex("\"(?:\\\\.|[^\"\\\\\n])*\"(\\s*:)?|-?\\b\\d+(?:\\.\\d+)?\\b|\\b(?:true|false|null)\\b")
    private fun json(s: String) = JSON.findAll(s).map { m ->
        when {
            m.groupValues[1].isNotEmpty() -> Span(m.range.first, m.range.last + 1 - m.groupValues[1].length, Style.PROPERTY)
            m.value[0] == '"' -> Span(m.range.first, m.range.last + 1, Style.STRING)
            m.value[0].isLetter() -> Span(m.range.first, m.range.last + 1, Style.KEYWORD)
            else -> Span(m.range.first, m.range.last + 1, Style.NUMBER)
        }
    }.toList()

    private val CONFIG = Regex("(?m)(#.*$)|(\"[^\"\n]*\"|'[^'\n]*')|^\\s*(?:- )?([\\w.\\-]+)(?=\\s*[:=])|^\\s*(\\[[^\\]\n]*\\])")
    private fun config(s: String) = CONFIG.findAll(s).mapNotNull { m ->
        val i = (1..4).firstOrNull { m.groups[it] != null } ?: return@mapNotNull null
        val r = m.groups[i]!!.range
        Span(r.first, r.last + 1, listOf(Style.COMMENT, Style.STRING, Style.PROPERTY, Style.TAG)[i - 1])
    }.toList()
}
