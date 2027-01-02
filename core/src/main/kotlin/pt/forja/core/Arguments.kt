package pt.forja.core

/** Parâmetro de uma função, para sugerir `nome = `. */
class Parameter(val name: String, val type: String, val optional: Boolean = false)

/**
 * Os parâmetros das funções conhecidas, para sugerir `nome = ` no mesmo instante, sem esperar pelo compilador.
 * Vêm do índice das bibliotecas, que o motor de análise escreve, e do que o compilador já respondeu ([learn]).
 */
class Signatures {
    private class Row(val ext: Boolean, val params: String)
    @Volatile private var rows: Map<String, List<Row>> = emptyMap()
    private val learned = java.util.concurrent.ConcurrentHashMap<String, List<Parameter>>()

    /** Linhas `nome, pacote, recetor, parâmetros, tipo, f|p, código` separadas por tabulações, como as escreve o `Engine`. */
    fun load(lines: Sequence<String>) {
        val m = HashMap<String, MutableList<Row>>()
        for (l in lines) {
            val c = l.split('\t', limit = 7)
            if (c.size == 7 && c[5] == "f" && c[3].length > 2) m.getOrPut(c[0]) { ArrayList(2) }.add(Row(c[2].isNotEmpty(), c[3]))
        }
        rows = m; learned.clear()
    }
    /** Uma chamada que o compilador já resolveu: serve para construtores e membros, que não estão no índice. */
    fun learn(call: CallSite, params: List<String>) { learned[key(call)] = params.mapNotNull(::param) }

    /** Os parâmetros de cada versão de uma função. */
    fun versions(call: CallSite): List<List<Parameter>> = listOfNotNull(learned[key(call)]) + rows[call.name].orEmpty().filter { !call.dotted || it.ext }.map { split(it.params) }
    /** Os de todas as versões, sem repetir nomes. */
    fun of(call: CallSite): List<Parameter> = versions(call).flatten().distinctBy { it.name }

    private fun key(c: CallSite) = if (c.dotted) "." + c.name else c.name

    companion object {
        /** `(a: Int = …, b: (X, Y) -> Z)` -> a, b */
        fun split(s: String): List<Parameter> {
            val t = s.trim().removePrefix("(").removeSuffix(")")
            val out = ArrayList<Parameter>(); var d = 0; var from = 0
            for (i in 0..t.length) {
                val c = t.getOrNull(i)
                when {
                    c == '(' || c == '<' || c == '[' || c == '{' -> d++
                    c == ')' || c == ']' || c == '}' || c == '>' && t[i - 1] != '-' -> d--
                    c == null || c == ',' && d == 0 -> { param(t.substring(from, i))?.let { out.add(it) }; from = i + 1 }
                }
            }
            return out
        }
        fun param(s: String): Parameter? {
            val i = s.indexOf(": "); if (i < 0) return null
            return Parameter(s.substring(0, i).trim(), s.substring(i + 2).removeSuffix(" = …").trim(), s.endsWith(" = …")).takeIf { it.name.isNotEmpty() }
        }
    }
}

/**
 * A chamada onde se está a começar um argumento. [done] são os nomes já usados, antes e depois do cursor, e [used] as posições
 * dos argumentos sem nome. [trailing]: já há um `{ }` a seguir aos parênteses. [follows]: o argumento a seguir ao cursor, ou null se não houver.
 */
class CallSite(val name: String, val dotted: Boolean, val done: Set<String>, val used: Set<Int> = emptySet(), val trailing: Boolean = false, val follows: Next? = null) {
    enum class Next { NAMED, PLAIN }

    /** O que ainda falta preencher. Só contam as versões da função que têm os nomes já usados. */
    fun missing(versions: List<List<Parameter>>): List<Parameter> =
        versions.filter { v -> done.all { n -> v.any { it.name == n } } }.ifEmpty { versions }.flatMap { v ->
            v.filterIndexed { i, p -> i !in used && p.name !in done && !(trailing && i == v.size - 1 && "->" in p.type) }
        }.distinctBy { it.name }

    companion object {
        /** [a] é onde começa a palavra e [at] onde está o cursor. Devolve null se ali não puder começar um argumento. */
        fun at(s: String, a: Int, at: Int): CallSite? {
            val l = Lexer.lex(s.substring(0, a))
            if (l.any { it.bad && it.end >= a }) return null
            val toks = l.filter { it.type != T.EOF }
            if (toks.lastOrNull()?.text.let { it != "(" && it != "," }) return null
            val done = HashSet<String>()
            var i = toks.size - 1; var d = 0
            while (i >= 0) {
                val t = toks[i]
                if (t.type == T.OP) when (t.text) {
                    ")", "]", "}" -> d++
                    "(" -> { if (d == 0) break; d-- }
                    "[", "{" -> { if (d == 0) return null; d-- }
                    "=" -> if (d == 0 && toks.getOrNull(i - 1)?.type == T.IDENT && toks.getOrNull(i - 2)?.text.let { it == "(" || it == "," }) done.add(toks[i - 1].text)
                }
                i--
            }
            if (i <= 0) return null
            // `remember<String>(`: salta os tipos
            var c = i - 1
            if (toks[c].text == ">") {
                var g = 0
                while (c >= 0) { if (toks[c].text == ">") g++ else if (toks[c].text == "<" && --g == 0) break; c-- }
                c--
            }
            val t = toks.getOrNull(c) ?: return null
            if (t.type != T.IDENT && t.type != T.ANNOTATION) return null
            val prev = toks.getOrNull(c - 1)?.text
            if (prev == "fun" || prev == "class" || prev == "constructor") return null
            // `fun String.nome(`: é uma declaração, apesar do ponto
            if (prev == "." && Regex("\\bfun\\s+(?:<[^>]*>\\s*)?[\\w.<>?]+$").containsMatchIn(s.substring(Editing.lineStart(s, t.start), t.end))) return null
            // as posições já ocupadas antes do cursor
            val used = HashSet<Int>()
            var slot = 0; var from = i + 1; d = 0
            for (k in i + 1 until toks.size) {
                val x = toks[k]; if (x.type != T.OP) continue
                when (x.text) { "(", "[", "{" -> d++; ")", "]", "}" -> d--; "," -> if (d == 0) { if (k > from && !named(toks, from)) used.add(slot); slot++; from = k + 1 } }
            }
            val after = Lexer.lex(s.substring(at, minOf(s.length, at + 4000))).filter { it.type != T.EOF }
            if (after.firstOrNull()?.let { it.text == "=" || it.text == "." } == true) return null
            d = 0
            var trailing = false; from = 0
            val follows = if (a != at || after.isEmpty() || after[0].text == ")" || after[0].text == ",") null else if (named(after, 0)) Next.NAMED else Next.PLAIN
            fun close(k: Int) { if (k > from && (from > 0 || follows != null)) { if (named(after, from)) done.add(after[from].text) else used.add(slot) }; slot++; from = k + 1 }
            for ((k, x) in after.withIndex()) if (x.type == T.OP) when (x.text) {
                "(", "[", "{" -> d++
                ")", "]", "}" -> { if (d == 0) { close(k); trailing = x.text == ")" && after.getOrNull(k + 1)?.text == "{"; break }; d-- }
                "," -> if (d == 0) close(k)
            }
            return CallSite(t.text.removePrefix("@"), prev == "." || prev == "?.", done, used, trailing, follows)
        }
        private fun named(l: List<Token>, i: Int) = l.getOrNull(i)?.type == T.IDENT && l.getOrNull(i + 1)?.text == "="
    }
}
