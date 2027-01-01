package pt.forja.core

/**
 * Fecho automático de `()`, `[]`, `{}`, `""`, `''`, `"""` e `<>`.
 * Olha para o código todo e não só para o caráter ao lado: o que se faz depende de o cursor estar em código, num texto ou num comentário.
 */
internal object Pairs {
    private enum class In { CODE, TEXT, RAW, CHAR, COMMENT }
    private val BRACKETS = mapOf('(' to ')', '[' to ']', '{' to '}')
    private val ALL = BRACKETS + mapOf('"' to '"', '\'' to '\'', '<' to '>')
    private const val CLOSERS = ")]}"
    /** Antes destes fecha-se; antes de um nome, de um número ou de um sinal não, porque o par ficaria à frente do que se quer envolver. */
    private const val BEFORE = ")]},;:.=>?*/%&|<"
    /** Onde `<` abre um tipo e não é uma comparação: `List<`, `listOf<`, `emptyMap<`, `fun <`. */
    private val GENERIC = Regex("(?:\\bfun |\\b(?:[A-Z]\\w*[a-z]\\w*|\\w+Of|empty[A-Z]\\w*))$")

    private fun name(c: Char?) = c != null && (c.isLetterOrDigit() || c == '_')
    private fun free(next: Char?, more: String = "") = next == null || next.isWhitespace() || next in BEFORE || next in more
    private fun escaped(s: String, at: Int): Boolean { var i = at; while (i > 0 && s[i - 1] == '\\') i--; return (at - i) % 2 == 1 }

    /** O que fazer quando se escreve [c] em [at]. Null se for para escrever só o caráter. Sem [code] (Markdown, propriedades...) não há contexto nem plicas. */
    fun typed(s: String, at: Int, c: Char, code: Boolean): Edit? {
        if (c !in CLOSERS && c !in ALL && c != '>') return null
        val next = s.getOrNull(at); val prev = s.getOrNull(at - 1)
        val skip = Edit(s, at + 1)
        fun pair(close: String) = Edit(s.substring(0, at) + c + close + s.substring(at), at + 1)
        if (c == '>') return if (code && next == '>' && prev != '-' && inType(s, at)) skip else null
        val scan = if (code) Scan(s, at) else null
        val where = scan?.where
        // dentro de um texto, `\(` e `\"` são para ficar sozinhos
        if ((where == In.TEXT || where == In.CHAR) && escaped(s, at)) return null
        when (c) {
            in CLOSERS -> return if (next == c && !(where == In.CODE && scan.lonely(CLOSERS.indexOf(c), open = true))) skip else null
            '"' -> return when {
                where == In.TEXT || where == In.RAW -> if (next == '"') skip else null
                where == In.CHAR -> null
                where == null && next == '"' -> skip
                where == In.CODE && s.startsWith("\"\"", at - 2) && s.getOrNull(at - 3) != '"' && next != '"' -> pair("\"\"\"")
                name(prev) || prev == '"' -> null
                else -> if (free(next)) pair("\"") else null
            }
            '\'' -> return when {
                where == In.CHAR -> if (next == '\'') skip else null
                where != In.CODE || name(prev) || prev == '\'' -> null
                else -> if (free(next)) pair("'") else null
            }
            '<' -> return if (where == In.CODE && free(next, "(") && GENERIC.containsMatchIn(s.substring(maxOf(0, at - 60), at))) pair(">") else null
            else -> {
                if (where == In.CHAR || !free(next, if (where == In.CODE) "" else "\"")) return null
                // já há um fecho à espera deste
                if (where == In.CODE && scan.lonely("([{".indexOf(c), open = false)) return null
                return pair(BRACKETS.getValue(c).toString())
            }
        }
    }

    /** Apagar a abertura de um par vazio leva também o fecho. */
    fun erased(old: Edit, new: Edit): Edit? {
        val s = old.text; val at = old.start
        if (at < 1 || new.start != at - 1 || ALL[s[at - 1]] == null || ALL[s[at - 1]] != s.getOrNull(at) || new.text != s.removeRange(at - 1, at)) return null
        return Edit(s.removeRange(at - 1, at + 1), at - 1)
    }

    /** Escrever uma abertura com texto selecionado envolve-o em vez de o substituir, e deixa-o selecionado. */
    fun wrapped(old: Edit, new: Edit, code: Boolean): Edit? {
        val a = minOf(old.start, old.end); val b = maxOf(old.start, old.end)
        if (a == b || new.start != new.end || new.start != a + 1) return null
        val c = new.text.getOrNull(a) ?: return null
        val body = old.text.substring(a, b)
        val close = when (c) {
            in BRACKETS -> BRACKETS.getValue(c)
            '"' -> if ('\n' in body) return null else c
            '\'' -> if (!code || body.length != 1) return null else c
            else -> return null
        }
        if (new.text != old.text.replaceRange(a, b, c.toString())) return null
        return Edit(old.text.substring(0, a) + c + body + close + old.text.substring(b), a + 1, b + 1)
    }

    /** Há na linha um `<` de tipo por fechar antes de [at]? */
    private fun inType(s: String, at: Int): Boolean {
        var d = 0
        for (i in at - 1 downTo Editing.lineStart(s, at)) when {
            s[i] == '>' && s.getOrNull(i - 1) != '-' -> d++
            s[i] == '<' -> if (d == 0) return GENERIC.containsMatchIn(s.substring(maxOf(0, i - 60), i)) else d--
            s[i] == '"' || s[i] == ';' -> return false
        }
        return false
    }

    /** Percorre o texto uma vez: diz onde está [at] e que parênteses da linha ficaram sem par. */
    private class Scan(private val s: String, private val at: Int) {
        var where = In.CODE; private set
        private val alone = ArrayList<Int>()

        /** Existe na linha de [at] um parêntese do tipo [kind] sem par: aberto antes ([open]) ou fechado depois? */
        fun lonely(kind: Int, open: Boolean): Boolean {
            val a = if (open) Editing.lineStart(s, at) else at
            val b = if (open) at else Editing.lineEnd(s, at)
            return alone.any { it in a until b && s[it] == (if (open) "([{" else CLOSERS)[kind] }
        }

        init {
            val modes = ArrayList<In>().apply { add(In.CODE) }
            val stack = ArrayList<Int>()
            // `{` que abrem `${ }` dentro de um texto
            val templates = HashSet<Int>()
            var i = 0; var depth = 0
            fun step(n: Int, mid: In = modes.last()) { if (at > i && at < i + n) where = mid; i += n }
            while (i < s.length) {
                val c = s[i]; val m = modes.last()
                if (i == at) where = m
                when (m) {
                    In.COMMENT -> when {
                        s.startsWith("/*", i) -> { depth++; step(2) }
                        s.startsWith("*/", i) -> { step(2); if (--depth == 0) modes.removeAt(modes.lastIndex) }
                        else -> step(1)
                    }
                    In.CHAR -> when {
                        c == '\\' && s.getOrNull(i + 1).let { it != null && it != '\n' } -> step(2)
                        else -> { if (c == '\'' || c == '\n') modes.removeAt(modes.lastIndex); step(1) }
                    }
                    In.TEXT, In.RAW -> when {
                        m == In.TEXT && c == '\\' && s.getOrNull(i + 1).let { it != null && it != '\n' } -> step(2)
                        c == '$' && s.getOrNull(i + 1) == '{' -> { step(2); stack.add(i - 1); templates.add(i - 1); modes.add(In.CODE) }
                        m == In.TEXT && (c == '"' || c == '\n') -> { modes.removeAt(modes.lastIndex); step(1) }
                        m == In.RAW && s.startsWith("\"\"\"", i) && s.getOrNull(i + 3) != '"' -> { step(3, In.RAW); modes.removeAt(modes.lastIndex) }
                        else -> step(1)
                    }
                    In.CODE -> when {
                        s.startsWith("//", i) -> { val e = Editing.lineEnd(s, i); if (at in i + 2..e) where = In.COMMENT; i = e + 1 }
                        s.startsWith("/*", i) -> { step(2, In.CODE); depth = 1; modes.add(In.COMMENT) }
                        s.startsWith("\"\"\"", i) -> { step(3, In.RAW); modes.add(In.RAW) }
                        c == '"' -> { modes.add(In.TEXT); step(1) }
                        c == '\'' -> { modes.add(In.CHAR); step(1) }
                        c == '`' -> { val e = s.indexOf('`', i + 1); step(if (e in 0 until Editing.lineEnd(s, i)) e + 1 - i else 1, In.CHAR) }
                        c in "([{" -> { stack.add(i); step(1) }
                        c in CLOSERS -> {
                            val o = "([{"[CLOSERS.indexOf(c)]
                            var k = stack.lastIndex
                            while (k >= 0 && s[stack[k]] != o) k = if (stack[k] in templates) -1 else k - 1
                            if (k < 0) alone.add(i) else {
                                while (stack.lastIndex > k) alone.add(stack.removeAt(stack.lastIndex))
                                if (stack.removeAt(k) in templates) modes.removeAt(modes.lastIndex)
                            }
                            step(1)
                        }
                        else -> step(1)
                    }
                }
            }
            // num comentário `//` no fim do ficheiro já se sabe onde está
            if (at == s.length && where != In.COMMENT) where = modes.last()
            alone.addAll(stack)
        }
    }
}
