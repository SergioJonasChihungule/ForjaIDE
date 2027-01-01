package pt.forja.core

enum class T { IDENT, KEYWORD, NUMBER, STRING, CHAR, OP, COMMENT, ANNOTATION, EOF }

/** [nl] indica que existe uma mudança de linha antes do token; [bad] que o literal ficou por fechar. */
class Token(val type: T, val start: Int, val end: Int, val text: String, val nl: Boolean, val bad: Boolean = false) {
    override fun toString() = "$type($text)"
}

object Lexer {
    val KEYWORDS = setOf(
        "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface",
        "is", "null", "object", "package", "return", "super", "this", "throw", "true", "try", "typealias",
        "val", "var", "when", "while"
    )
    val SOFT = setOf(
        "import", "private", "public", "internal", "protected", "override", "open", "abstract", "sealed", "data",
        "enum", "companion", "inline", "suspend", "lateinit", "const", "operator", "infix", "by", "constructor",
        "init", "get", "set", "where", "catch", "finally", "annotation", "tailrec", "vararg", "noinline",
        "crossinline", "reified", "out", "inner", "final", "external", "expect", "actual"
    )
    private val OPS = listOf(
        "===", "!==", "..<", "?.", "?:", "!!", "::", "->", "..", "&&", "||", "==", "!=", "<=", ">=",
        "+=", "-=", "*=", "/=", "%=", "++", "--"
    )

    fun lex(s: String, keepComments: Boolean = false): List<Token> {
        val out = ArrayList<Token>(s.length / 4 + 8)
        var i = 0
        var nl = false
        fun add(t: T, a: Int, b: Int, bad: Boolean = false) {
            out.add(Token(t, a, b, s.substring(a, b), nl, bad)); nl = false
        }
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\n' -> { nl = true; i++ }
                c.isWhitespace() -> i++
                s.startsWith("//", i) -> {
                    val e = s.indexOf('\n', i).let { if (it < 0) s.length else it }
                    if (keepComments) add(T.COMMENT, i, e)
                    i = e
                }
                s.startsWith("/*", i) -> {
                    var d = 1
                    var j = i + 2
                    while (j < s.length && d > 0) {
                        if (s.startsWith("/*", j)) { d++; j += 2 } else if (s.startsWith("*/", j)) { d--; j += 2 } else j++
                    }
                    if (keepComments || d > 0) add(T.COMMENT, i, j, d > 0)
                    i = j
                }
                c == '"' -> {
                    val (e, ok) = stringEnd(s, i)
                    add(T.STRING, i, e, !ok); i = e
                }
                c == '\'' -> {
                    var j = i + 1
                    while (j < s.length && s[j] != '\'' && s[j] != '\n') j += if (s[j] == '\\') 2 else 1
                    j = minOf(j, s.length)
                    val ok = j < s.length && s[j] == '\''
                    if (ok) j++
                    add(T.CHAR, i, j, !ok); i = j
                }
                c == '`' -> {
                    var j = i + 1
                    while (j < s.length && s[j] != '`' && s[j] != '\n') j++
                    val ok = j < s.length && s[j] == '`'
                    if (ok) j++
                    add(T.IDENT, i, j, !ok); i = j
                }
                c.isDigit() -> { val e = numberEnd(s, i); add(T.NUMBER, i, e); i = e }
                c.isLetter() || c == '_' -> {
                    var j = i
                    while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                    add(if (s.substring(i, j) in KEYWORDS) T.KEYWORD else T.IDENT, i, j); i = j
                }
                c == '@' && i + 1 < s.length && (s[i + 1].isLetter() || s[i + 1] == '_') -> {
                    var j = i + 1
                    while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_' || s[j] == '.' || s[j] == ':')) j++
                    add(T.ANNOTATION, i, j); i = j
                }
                else -> {
                    val op = OPS.firstOrNull { s.startsWith(it, i) }
                    val e = i + (op?.length ?: 1)
                    add(T.OP, i, e); i = e
                }
            }
        }
        out.add(Token(T.EOF, s.length, s.length, "", true))
        return out
    }

    private fun numberEnd(s: String, a: Int): Int {
        var j = a
        if (s[j] == '0' && j + 1 < s.length && s[j + 1] in "xXbB") {
            j += 2
            while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
            return j
        }
        while (j < s.length && (s[j].isDigit() || s[j] == '_')) j++
        if (j + 1 < s.length && s[j] == '.' && s[j + 1].isDigit()) {
            j++
            while (j < s.length && (s[j].isDigit() || s[j] == '_')) j++
        }
        if (j < s.length && s[j] in "eE") {
            var k = j + 1
            if (k < s.length && s[k] in "+-") k++
            if (k < s.length && s[k].isDigit()) {
                while (k < s.length && s[k].isDigit()) k++
                j = k
            }
        }
        while (j < s.length && s[j] in "fFLuU") j++
        return j
    }

    /** Devolve o fim da string e se foi fechada. Trata templates `${}` com strings aninhadas. */
    fun stringEnd(s: String, a: Int): Pair<Int, Boolean> {
        val raw = s.startsWith("\"\"\"", a)
        var j = a + if (raw) 3 else 1
        while (j < s.length) {
            when {
                raw && s.startsWith("\"\"\"", j) -> {
                    var e = j + 3
                    while (e < s.length && s[e] == '"') e++
                    return e to true
                }
                !raw && s[j] == '"' -> return (j + 1) to true
                !raw && s[j] == '\n' -> return j to false
                !raw && s[j] == '\\' -> j += 2
                s.startsWith("\${", j) -> {
                    val e = templateEnd(s, j)
                    if (e < 0) return s.length to false
                    j = e
                }
                else -> j++
            }
        }
        return s.length to false
    }

    /** [a] aponta para `${`; devolve a posição a seguir ao `}` correspondente, ou -1. */
    fun templateEnd(s: String, a: Int): Int {
        var d = 0
        var j = a + 1
        while (j < s.length) {
            when (s[j]) {
                '{' -> { d++; j++ }
                '}' -> { d--; j++; if (d == 0) return j }
                '"' -> { val (e, ok) = stringEnd(s, j); if (!ok) return -1; j = e }
                else -> j++
            }
        }
        return -1
    }
}
