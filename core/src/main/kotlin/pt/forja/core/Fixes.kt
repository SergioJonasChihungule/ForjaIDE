package pt.forja.core

class Change(val start: Int, val end: Int, val text: String)

/**
 * Correção pronta a aplicar ao texto [on], para o qual foi calculada.
 * [auto] indica que é segura o suficiente para entrar em "Corrigir tudo", sem escolha de quem programa.
 */
class Fix(val label: String, val on: String, val changes: List<Change>, val import: String? = null, val auto: Boolean = false) {
    /** Aplica a correção e mantém o cursor no mesmo sítio do código. */
    fun apply(e: Edit): Edit {
        val s = StringBuilder(e.text)
        var a = e.start; var b = e.end
        for (c in changes.sortedByDescending { it.start }) {
            s.replace(c.start, c.end, c.text)
            fun move(i: Int) = if (i <= c.start) i else if (i >= c.end) i + c.text.length - (c.end - c.start) else minOf(i, c.start + c.text.length)
            a = move(a); b = move(b)
        }
        val t = s.toString()
        val r = if (import == null) t else Editing.addImport(t, import)
        val at = t.commonPrefixWith(r).length
        fun move(i: Int) = if (i >= at) i + r.length - t.length else i
        return if (r == t) Edit(t, a, b) else Edit(r, move(a), move(b))
    }
}

/** Calcula correções. As de sintaxe só são propostas depois de provadas: o texto corrigido tem de ter menos erros. */
class Fixer(private val index: ProjectIndex) {
    /** Cópia de [l] com as correções de cada problema preenchidas. */
    fun fill(l: List<Problem>, text: String): List<Problem> {
        var heavy = 0
        return l.map { p -> if (p.kind in PROVEN && ++heavy > 8) p else p.with(fixes(p, text)) }
    }

    fun fixes(p: Problem, text: String): List<Fix> = try { find(p, text) } catch (_: IndexOutOfBoundsException) { emptyList() }

    private fun find(p: Problem, text: String): List<Fix> = when (p.kind) {
        Kind.IMPORT -> imports(p.name, text, p.importFix).let { l -> l.map { Fix("Importar ${if (l.size > 1) it else p.name}", text, emptyList(), it, l.size == 1) } }
        Kind.UNUSED -> listOf(Fix("Remover import", text, listOf(removeLine(text, p.start)), null, true))
        Kind.LITERAL -> proven(p, text, literal(p, text))
        Kind.OPEN -> if (index.syntax(p.file, text).any { it.kind == Kind.MISMATCH }) emptyList() else proven(p, text, closers(p.start, null, text))
        Kind.EXTRA -> proven(p, text, listOf("Apagar '${text[p.start]}'" to removeToken(text, p.start, p.end)))
        Kind.MISMATCH -> {
            val m = MATCH[text[p.ref]]!!
            proven(p, text, closers(p.ref, p.start, text) + ("Trocar '${text[p.start]}' por '$m'" to Change(p.start, p.end, "$m")) + ("Apagar '${text[p.start]}'" to removeToken(text, p.start, p.end)), 2)
        }
        Kind.SYNTAX -> proven(p, text, syntax(p, text))
        Kind.XML -> proven(p, text, xml(p, text), 2)
        Kind.BUILD -> build(p, text)
        Kind.COMPILER, Kind.ATTRIBUTE -> p.fixes.filter { it.on == text }
    }

    /** Resolve tudo o que tem correção segura num ficheiro aberto. */
    fun fixAll(path: String, e: Edit): Edit {
        var r = e
        // primeiro a sintaxe, um erro de cada vez, porque cada correção muda os seguintes
        for (i in 1..40) {
            val l = index.syntax(path, r.text)
            val f = l.asSequence().take(8).flatMap { fixes(it, r.text) }.firstOrNull { it.auto } ?: break
            r = f.apply(r)
        }
        val l = index.problems(path, r.text).filter { it.kind == Kind.UNUSED || it.kind == Kind.IMPORT }.flatMap { fixes(it, r.text) }.filter { it.auto }
        r = Fix("", r.text, l.flatMap { it.changes }.distinctBy { it.start }).apply(r)
        return l.mapNotNull { it.import }.distinct().fold(r) { x, i -> Fix("", x.text, emptyList(), i).apply(x) }
    }

    /** O mesmo para os erros do compilador de um ficheiro; devolve também os que ficaram por resolver. */
    fun fixAll(problems: List<Problem>, e: Edit): Pair<Edit, List<Problem>> {
        var r = e
        var left = problems
        while (true) {
            val p = left.firstOrNull { x -> fixes(x, r.text).any { it.auto } } ?: return r to left
            val n = fixes(p, r.text).first { it.auto }.apply(r)
            left = rebase(left.filter { it !== p }, r.text, n.text)
            r = n
        }
    }

    // ---- sintaxe ----

    private fun score(path: String, s: String) = index.syntax(path, s).let { it.size to -(it.firstOrNull()?.start ?: s.length) }

    /** Experimenta cada hipótese e fica com as que deixam menos erros. */
    private fun proven(p: Problem, text: String, options: List<Pair<String, Change>>, max: Int = 1): List<Fix> {
        val order = compareBy<Pair<Int, Int>>({ it.first }, { if (p.kind == Kind.XML) it.second else 0 })
        val base = score(p.file, text)
        val ok = options.map { (l, c) -> Triple(l, c, score(p.file, text.replaceRange(c.start, c.end, c.text))) }.filter { order.compare(it.third, base) < 0 }
        val best = ok.map { it.third }.minWithOrNull(order) ?: return emptyList()
        return ok.filter { order.compare(it.third, best) == 0 }.distinctBy { it.first }.take(max).mapIndexed { i, o -> Fix(o.first, text, listOf(o.second), null, i == 0) }
    }

    private fun literal(p: Problem, s: String): List<Pair<String, Change>> {
        val q = when { s.startsWith("\"\"\"", p.start) -> "\"\"\""; s.startsWith("/*", p.start) -> " */"; else -> s[p.start].toString() }
        var at = p.start + s.substring(p.start, p.end).trimEnd().length
        val out = ArrayList<Pair<String, Change>>()
        out.add("Fechar com ${q.trim()}" to Change(at, at, q))
        while (at > p.start + 1 && s[at - 1] in ")]},;{ ") { at--; if (s[at - 1] != ' ') out.add("Fechar com $q" to Change(at, at, q)) }
        if (q.length == 1) out.add("Apagar $q" to Change(p.start, p.start + 1, ""))
        return out
    }

    /** Sítios possíveis para fechar o parêntese em [open], do mais provável para o menos. [bad] é o que apareceu em vez dele. */
    private fun closers(open: Int, bad: Int?, s: String): List<Pair<String, Change>> {
        val m = MATCH[s[open]]!!
        val out = ArrayList<Pair<String, Change>>()
        fun add(at: Int, t: String) { out.add((if (Editing.lineOf(s, at) == Editing.lineOf(s, open)) "Fechar com '$m'" else "Fechar com '$m' na linha ${Editing.lineOf(s, at) + if ('\n' in t) 1 else 0}") to Change(at, at, t)) }
        val toks = Lexer.lex(s)
        fun block(o: Int) { val at = blockEnd(s, o) ?: return; add(at, "\n" + indent(s, o) + m) }
        if (m == '}') {
            // a chaveta que falta é a do bloco cuja indentação não bate com a de quem o fechou
            val st = ArrayList<Token>(); val odd = ArrayList<Int>()
            for (t in toks) if (t.type == T.OP) {
                if (t.text == "{") st.add(t) else if (t.text == "}" && st.isNotEmpty()) {
                    val o = st.removeAt(st.size - 1)
                    if (t.nl && indent(s, t.start).length < indent(s, o.start).length) odd.add(o.start)
                }
            }
            odd.sortedDescending().take(4).forEach { block(it) }
        } else {
            val row = toks.filter { it.type != T.EOF && it.start > open && it.start < Editing.lineEnd(s, open) }
            if (row.isNotEmpty()) {
                if (row.last().text == "{" && row.size > 1) add(row[row.size - 2].end, "$m")
                add(row.last().end, "$m")
            }
        }
        if (bad != null && Editing.lineOf(s, bad) == Editing.lineOf(s, open)) add(bad, "$m")
        block(open)
        if (bad != null) add(bad, "$m")
        val end = s.trimEnd().length
        add(end, if (m == '}' || Editing.lineOf(s, end) != Editing.lineOf(s, open)) "\n" + indent(s, open) + m else "$m")
        return out
    }
    /** Fim da última linha mais indentada do que a linha de [open]. */
    private fun blockEnd(s: String, open: Int): Int? {
        val n = indent(s, open).length
        var i = Editing.lineEnd(s, open); var last = i
        while (i < s.length) {
            val a = i + 1; val b = Editing.lineEnd(s, a)
            val l = s.substring(a, b)
            if (l.isNotBlank()) { if (l.length - l.trimStart().length <= n) return last; last = a + l.trimEnd().length }
            i = b
        }
        return null
    }
    private fun indent(s: String, i: Int) = s.substring(Editing.lineStart(s, i)).takeWhile { it == ' ' || it == '\t' }

    private fun syntax(p: Problem, s: String): List<Pair<String, Change>> {
        val toks = Lexer.lex(s)
        val i = toks.indexOfFirst { it.start >= p.start }
        if (i < 0) return emptyList()
        Regex("^Esperava '(.+)' mas").find(p.message)?.let { r ->
            val x = r.groupValues[1]
            val before = toks.getOrNull(i - 1)?.end ?: 0
            return listOf("Inserir '$x'" to Change(before, before, if (x == "=" || x == "->") " $x" else x), "Inserir '$x'" to Change(toks[i].start, toks[i].start, x))
        }
        if (p.message.startsWith("Declaração inesperada")) return near(toks[i].text, WORDS).map { "Mudar para '$it'" to Change(toks[i].start, toks[i].end, it) }
        return emptyList()
    }

    private fun xml(p: Problem, s: String): List<Pair<String, Change>> {
        if (!s.startsWith("</", p.start)) {
            if (index.syntax(p.file, s).lastOrNull()?.start != p.start) return emptyList()
            val at = s.trimEnd().length
            return listOf("Fechar com </${p.name}>" to Change(at, at, "\n" + indent(s, p.start) + "</${p.name}>"))
        }
        val end = s.indexOf('>', p.start) + 1
        val out = ArrayList<Pair<String, Change>>()
        if (p.name.isNotEmpty()) { out.add("Inserir </${p.name}>" to Change(p.start, p.start, "</${p.name}>")); out.add("Mudar para </${p.name}>" to Change(p.start, end, "</${p.name}>")) }
        out.add("Apagar ${s.substring(p.start, end)}" to removeToken(s, p.start, end))
        return out
    }

    // ---- compilador ----

    private fun build(p: Problem, s: String): List<Fix> {
        if (p.line <= 0 || p.col <= 0 || !p.file.endsWith(".kt")) return emptyList()
        val at = Editing.offsetOfLine(s, p.line) + p.col - 1
        if (Editing.lineOf(s, at) != p.line) return emptyList()
        val toks = Lexer.lex(s)
        val i = toks.indexOfFirst { it.start == at }
        val t = toks.getOrNull(i)?.takeIf { it.type != T.EOF } ?: return emptyList()
        val m = p.message
        fun has(x: String) = m.contains(x, true)
        fun quoted(r: String) = Regex(r, RegexOption.IGNORE_CASE).find(m)?.groupValues?.drop(1)
        fun one(l: String, a: Int, b: Int, x: String, imp: String? = null, auto: Boolean = false) = Fix(l, s, listOf(Change(a, b, x)), imp, auto)

        quoted("unresolved reference:? '?(\\w+)")?.let { (n) -> return if (t.text == n) unresolved(toks, i, s) else emptyList() }
        quoted("no method '([gs]etValue)\\(")?.let { (n) -> return if (!has("State")) emptyList() else missing("androidx.compose.runtime.$n", n, s) }
        if (has("only safe (?.)")) return if (t.text == ".") listOf(one("Usar ?.", at, at + 1, "?."), one("Usar !!", at, at + 1, "!!.")) else emptyList()
        if (has("only expressions are allowed")) return toks.drop(i).takeWhile { !it.nl || it === t }.firstOrNull { it.text == "=" }?.let { listOf(one("Mudar para ==", it.start, it.end, "==")) } ?: emptyList()
        if (has("'val' cannot be reassigned") || has("val cannot be reassigned")) {
            val d = (i - 1 downTo 1).firstOrNull { toks[it].text == t.text && toks[it - 1].text == "val" } ?: return emptyList()
            return listOf(one("Mudar '${t.text}' para var", toks[d - 1].start, toks[d - 1].end, "var"))
        }
        if (has("too many characters in a character literal")) return if (t.type == T.CHAR) listOf(one("Usar aspas", t.start, t.end, "\"" + t.text.trim('\'').replace("\"", "\\\"") + "\"", null, true)) else emptyList()
        if (has("needs an 'override' modifier")) return keyword(toks, i)?.let { listOf(one("Juntar override", it.start, it.start, "override ", null, true)) } ?: emptyList()
        if (has("overrides nothing")) return (i downTo maxOf(0, i - 6)).map { toks[it] }.firstOrNull { it.text == "override" }?.let { o -> listOf(one("Remover override", o.start, s.indexOfFirstFrom(o.end) { !it.isWhitespace() }, "")) } ?: emptyList()
        if (has("'when' expression must be exhaustive")) return exhaustive(toks, i, s, m)
        quoted("null cannot be a value of a non-null type|null can not be a value of a non-null type")?.let {
            val ls = Editing.lineStart(s, at)
            val r = Regex("\\b(?:val|var)\\s+\\w+\\s*:\\s*[\\w.<>, ]*[\\w>](?=\\s*=\\s*$)").find(s.substring(ls, at)) ?: return emptyList()
            return listOf(one("Aceitar null (?)", ls + r.range.last + 1, ls + r.range.last + 1, "?"))
        }
        if (has("@Composable invocations can only happen")) {
            val f = function(p.file, s, at) ?: return emptyList()
            if (f.has("Composable") || "override" in head(s, f)) return emptyList()
            return listOf(one("Juntar @Composable a ${f.name}", f.pos, f.pos, "@Composable\n" + indent(s, f.pos), wanted("androidx.compose.runtime.Composable", s)))
        }
        if (has("should be called only from a coroutine")) {
            val f = function(p.file, s, at) ?: return emptyList()
            val k = toks.firstOrNull { it.start >= f.pos && it.text == "fun" } ?: return emptyList()
            return if (f.has("Composable") || Regex("\\b(override|suspend)\\b").containsMatchIn(head(s, f))) emptyList() else listOf(one("Tornar ${f.name} suspend", k.start, k.start, "suspend "))
        }
        val exp = when { has("material API is experimental") -> "ExperimentalMaterial3Api"; has("foundation API is experimental") -> "ExperimentalFoundationApi"; has("API of this layout is experimental") -> "ExperimentalLayoutApi"; else -> null }
        if (exp != null) {
            val f = function(p.file, s, at) ?: return emptyList()
            val h = head(s, f)
            if (exp in h) return emptyList()
            val o = h.indexOf("@OptIn(")
            val imp = wanted(Library.importOf(exp)!!, s)
            return listOf(if (o >= 0) one("Aceitar API experimental", f.pos + o + 7, f.pos + o + 7, "$exp::class, ", imp, true) else one("Aceitar API experimental", f.pos, f.pos, "@OptIn($exp::class)\n" + indent(s, f.pos), imp, true))
        }
        val (from, to) = quoted("actual type is '([^']+)', but '([^']+)' was expected") ?: quoted("expected '([^']+)', actual '([^']+)'")?.reversed() ?: quoted("inferred type is '([^']+)', but '([^']+)' was expected") ?: return emptyList()
        return convert(toks, i, s, short(from), short(to))
    }

    private fun short(t: String) = t.substringBefore('<').substringAfterLast('.') + if (t.endsWith("?") && '<' in t) "?" else ""
    private inline fun String.indexOfFirstFrom(a: Int, f: (Char) -> Boolean): Int { var i = a; while (i < length && !f(this[i])) i++; return i }
    private fun keyword(toks: List<Token>, i: Int) = (i downTo maxOf(0, i - 3)).map { toks[it] }.firstOrNull { it.text == "fun" || it.text == "val" || it.text == "var" }
    private fun head(s: String, f: FunDecl) = s.substring(f.pos, s.indexOf("fun ", f.pos).let { if (it < 0) f.pos else it })
    private fun function(path: String, s: String, at: Int): FunDecl? {
        fun all(d: Decl): List<FunDecl> = when (d) { is FunDecl -> listOf(d); is ClassDecl -> d.members.flatMap { all(it) }; else -> emptyList() }
        return Parser(s, path).parseFile().decls.flatMap { all(it) }.filter { at >= it.pos && at < it.end }.minByOrNull { it.end - it.pos }
    }

    /** [fq], se ainda fizer falta importá-lo. */
    private fun wanted(fq: String, s: String): String? {
        val f = Parser(s).parseFile()
        return fq.takeIf { it !in f.imports && it.substringBeforeLast('.') + ".*" !in f.imports && it.substringBeforeLast('.') != f.pkg }
    }
    private fun missing(fq: String, n: String, s: String) = if (wanted(fq, s) == null) emptyList() else listOf(Fix("Importar $n", s, emptyList(), fq, true))
    private fun imports(n: String, s: String, known: String?): List<String> {
        val own = index.symbols().filter { it.name == n && it.depth == 0 && it.pkg.isNotEmpty() }.map { it.pkg + "." + n }
        return (listOfNotNull(known) + own + listOfNotNull(Library.importOf(n))).distinct().filter { wanted(it, s) != null }
    }

    private fun unresolved(toks: List<Token>, i: Int, s: String): List<Fix> {
        val t = toks[i]
        val n = t.text
        val dotted = toks.getOrNull(i - 1)?.text in setOf(".", "?.")
        val path = if (dotted) s.substring(0, toks[i - 1].start).takeLastWhile { it.isLetterOrDigit() || it == '.' } else ""
        Regex("^Icons\\.(AutoMirrored\\.)?(Default|Filled|Outlined|Rounded|Sharp|TwoTone)$").find(path)?.let { r ->
            val auto = r.groupValues[1].isNotEmpty()
            val names = if (auto) Library.AUTO_MIRRORED else Library.ICONS
            fun fq(x: String) = "androidx.compose.material.icons." + (if (auto) "automirrored." else "") + r.groupValues[2].replace("Default", "Filled").lowercase() + "." + x
            return if (n in names) missing(fq(n), n, s) else near(n, names).map { Fix("Mudar para $it", s, listOf(Change(t.start, t.end, it)), wanted(fq(it), s)) }
        }
        val imp = imports(n, s, null)
        if (imp.isNotEmpty() && (!dotted || index.extension(n))) return imp.map { Fix("Importar ${if (imp.size > 1) it else n}", s, emptyList(), it, imp.size == 1) }
        val last = path.substringAfterLast('.')
        val syms = index.symbols()
        val names: Collection<String> = when {
            Library.MEMBERS.containsKey(last) -> Library.MEMBERS[last]!!.map { it.substringBefore('(') }
            dotted -> syms.filter { it.depth > 0 }.map { it.name } + Library.MODIFIERS.map { it.substringBefore('(').substringBefore(' ') } + STD_MEMBERS + ctorNames()
            else -> syms.map { it.name } + toks.filterIndexed { k, x -> x.type == T.IDENT && x.text != n && (toks.getOrNull(k - 1)?.text in setOf("val", "var", "fun") || toks.getOrNull(k + 1)?.text == ":") }.map { it.text } + Library.importable.filter { !index.extension(it) } + STD
        }
        return near(n, names).map { x -> Fix("Mudar para $x", s, listOf(Change(t.start, t.end, x)), if (syms.any { it.name == x } && !dotted) imports(x, s, null).firstOrNull() else if (Library.MEMBERS.containsKey(last)) null else Library.importOf(x)?.let { wanted(it, s) }) }
    }
    private fun ctorNames() = index.files().flatMap { it.decls }.filterIsInstance<ClassDecl>().flatMap { c -> c.ctor.map { it.name } }

    private fun exhaustive(toks: List<Token>, i: Int, s: String, m: String): List<Fix> {
        if (toks[i].text != "when") return emptyList()
        var d = 0
        val o = (i + 1 until toks.size).firstOrNull { k -> val x = toks[k].text; if (toks[k].type == T.OP) { if (x == "(") d++ else if (x == ")") d-- }; d == 0 && x == "{" } ?: return emptyList()
        d = 0
        val c = (o until toks.size).firstOrNull { k -> if (toks[k].type == T.OP) { if (toks[k].text == "{") d++ else if (toks[k].text == "}") d-- }; d == 0 } ?: return emptyList()
        val ind = indent(s, toks[i].start)
        val flat = Editing.lineOf(s, toks[o].start) == Editing.lineOf(s, toks[c].start)
        fun put(l: String, rows: List<String>): Fix {
            val at = toks[c - 1].end
            return Fix(l, s, listOf(Change(at, if (flat) toks[c].start else at, rows.joinToString("") { "\n$ind    $it" } + if (flat) "\n$ind" else "")))
        }
        val out = ArrayList<Fix>()
        val names = Regex("'([^']+)'").findAll(m.substringAfter("Add the", "").substringBefore(" branch")).map { it.groupValues[1] }.toList()
        // os ramos que já existem dizem como se escreve o nome completo
        val pre = Regex("([\\w.]+\\.)\\w+\\s*(?:,|->)").find(s.substring(toks[o].end, toks[c].start))?.groupValues?.get(1)
        if (names.isNotEmpty() && (pre != null || names.all { it in PLAIN }) && names.all { Regex("(is )?\\w+").matches(it) })
            out.add(put("Juntar os ramos em falta", names.map { n -> (if (n in PLAIN) n else if (n.startsWith("is ")) "is $pre" + n.drop(3) else pre + n) + " -> TODO()" }))
        out.add(put("Juntar else", listOf("else -> TODO()")))
        return out
    }

    private fun convert(toks: List<Token>, i: Int, s: String, from: String, to: String): List<Fix> {
        var d = 0; var k = i; var simple = true
        while (k < toks.size) {
            val t = toks[k]
            if (t.type == T.EOF || d == 0 && (t.text in setOf(",", ")", "]", "}", ";") && t.type == T.OP || k > i && t.nl && t.text !in setOf(".", "?.", "?:", "&&", "||") && toks[k - 1].text !in JOIN)) break
            if (t.type == T.OP && t.text in OPEN) d++ else if (t.type == T.OP && t.text in CLOSE) d--
            else if (d == 0 && (if (k == i) t.type !in LITERALS && t.text != "this" else t.type != T.IDENT && t.text !in setOf(".", "?.", "!!"))) simple = false
            k++
        }
        if (k == i) return emptyList()
        val a = toks[i].start; val b = toks[k - 1].end
        val lit = k == i + 1 && toks[i].type == T.NUMBER
        fun tail(x: String, imp: String? = null) = Fix("Juntar ${x.trim()}", s, if (simple) listOf(Change(b, b, x)) else listOf(Change(a, a, "("), Change(b, b, ")$x")), imp)
        fun number(x: String) = Fix("Mudar para $x", s, listOf(Change(a, b, x)))
        val base = from.removeSuffix("?")
        val zero = mapOf("String" to "\"\"", "Int" to "0", "Long" to "0L", "Float" to "0f", "Double" to "0.0", "Boolean" to "false")
        if (from.endsWith("?") && base == to) return listOfNotNull(zero[to]?.let { tail(" ?: $it") }, tail("!!"))
        if (from.endsWith("?")) return emptyList()
        return when {
            to == "String" && from != "Unit" -> listOf(tail(".toString()"))
            to in NUMBERS && from in NUMBERS -> listOf(
                if (!lit) tail(".to$to()") else if (to == "Float" && from in setOf("Int", "Double")) number(toks[i].text + "f") else if (to == "Double" && from == "Int") number(toks[i].text + ".0") else if (to == "Long" && from == "Int") number(toks[i].text + "L") else tail(".to$to()")
            )
            to in NUMBERS && from == "String" -> listOf(tail(".to${to}OrNull() ?: ${zero[to] ?: "0"}"))
            to == "Dp" && from in NUMBERS -> listOf(tail(".dp", wanted("androidx.compose.ui.unit.dp", s)))
            to == "TextUnit" && from in NUMBERS -> listOf(tail(".sp", wanted("androidx.compose.ui.unit.sp", s)))
            else -> emptyList()
        }
    }

    companion object {
        private val PROVEN = setOf(Kind.LITERAL, Kind.OPEN, Kind.EXTRA, Kind.MISMATCH, Kind.SYNTAX, Kind.XML)
        private val MATCH = mapOf('(' to ')', '[' to ']', '{' to '}')
        private val OPEN = setOf("(", "[", "{")
        private val CLOSE = setOf(")", "]", "}")
        private val JOIN = setOf("+", "-", "*", "/", "%", "?:", "&&", "||", ".", "?.", "==", "!=", "<", ">", "<=", ">=")
        private val LITERALS = setOf(T.IDENT, T.NUMBER, T.STRING, T.CHAR)
        private val NUMBERS = setOf("Int", "Long", "Float", "Double", "Short", "Byte")
        private val PLAIN = setOf("true", "false", "null")
        private val WORDS = listOf("fun", "val", "var", "class", "object", "interface", "private", "public", "internal", "data", "enum", "sealed", "suspend", "override", "abstract", "open", "import", "package", "typealias")
        private val STD = listOf("println", "print", "listOf", "mutableListOf", "mapOf", "mutableMapOf", "setOf", "emptyList", "arrayOf", "repeat", "require", "check", "error", "String", "Int", "Boolean", "Float", "Double", "Long", "List", "Map", "Set", "maxOf", "minOf")
        private val STD_MEMBERS = listOf("toString", "toInt", "toFloat", "toDouble", "toLong", "length", "size", "isEmpty", "isNotEmpty", "isBlank", "isNotBlank", "forEach", "map", "filter", "first", "last", "firstOrNull", "lastOrNull", "contains", "add", "remove", "uppercase", "lowercase", "trim", "split", "replace", "joinToString", "sortedBy", "sumOf", "value", "copy", "name", "indices", "forEachIndexed", "substring", "startsWith", "endsWith", "format", "apply", "also", "let", "run", "any", "all", "none", "count", "take", "drop", "reversed")

        /** Os nomes mais parecidos com [n], para erros de escrita. */
        fun near(n: String, names: Collection<String>): List<String> {
            val max = if (n.length < 3) 0 else if (n.length < 6) 1 else 2
            return names.asSequence().distinct().filter { it != n && kotlin.math.abs(it.length - n.length) <= max }
                .map { it to if (it.equals(n, true)) 0 else distance(n, it) }.filter { it.second <= max }.sortedWith(compareBy({ it.second }, { it.first[0] != n[0] })).map { it.first }.take(3).toList()
        }
        /** Letras trocadas, a mais, a menos ou fora de ordem. */
        private fun distance(a: String, b: String): Int {
            val m = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
            for (i in 1..a.length) for (j in 1..b.length) {
                m[i][j] = minOf(m[i - 1][j] + 1, m[i][j - 1] + 1, m[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) m[i][j] = minOf(m[i][j], m[i - 2][j - 2] + 1)
            }
            return m[a.length][b.length]
        }

        private fun removeLine(s: String, at: Int): Change { val a = Editing.lineStart(s, at); return Change(a, minOf(s.length, Editing.lineEnd(s, at) + 1), "") }
        /** Apaga só o token, ou a linha toda se não houver mais nada nela. */
        private fun removeToken(s: String, a: Int, b: Int) = if (s.substring(Editing.lineStart(s, a), a).isBlank() && s.substring(b, Editing.lineEnd(s, b)).isBlank()) removeLine(s, a) else Change(a, b, "")

        /** Acompanha os erros do compilador enquanto se edita. Os de linhas alteradas ficam na lista, mas já sem correção. */
        fun rebase(l: List<Problem>, old: String, new: String): List<Problem> {
            if (old == new || l.isEmpty()) return l
            val a = old.split('\n'); val b = new.split('\n')
            var pre = 0
            while (pre < a.size && pre < b.size && a[pre] == b[pre]) pre++
            var suf = 0
            while (suf < a.size - pre && suf < b.size - pre && a[a.size - 1 - suf] == b[b.size - 1 - suf]) suf++
            return l.map { p ->
                val i = p.line - 1
                when {
                    i < pre -> p
                    i >= a.size - suf -> p.at(p.line + b.size - a.size, p.col)
                    else -> {
                        val text = a.getOrNull(i)
                        val k = b.indices.filter { b[it] == text }.minByOrNull { kotlin.math.abs(it - i) }
                        // na mesma linha, um erro à direita do que mudou continua válido
                        val tail = if (k == null && a.size == b.size && p.col > 0) text!!.drop(p.col - 1) else null
                        if (k != null) p.at(k + 1, p.col) else if (!tail.isNullOrEmpty() && b[i].endsWith(tail)) p.at(p.line, b[i].length - tail.length + 1) else p.at(p.line.coerceAtMost(b.size), 0)
                    }
                }
            }
        }
    }
}
