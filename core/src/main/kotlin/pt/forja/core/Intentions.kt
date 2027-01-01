package pt.forja.core

import java.text.Normalizer

/**
 * Uma ação da 💡: muda o ficheiro atual e, se for preciso, outros ([others]).
 * Com [children], abre um submenu. [caret] põe o cursor a [Pair.second] caracteres do início de uma das alterações.
 */
class Intention(val title: String, val changes: List<Change>, val others: Map<String, List<Change>> = emptyMap(), val caret: Pair<Change, Int>? = null, val children: List<Intention> = emptyList()) {
    fun apply(s: String): String = Companion.edit(s, changes)
    fun applyOthers(files: Map<String, String>): Map<String, String> = others.mapNotNull { (p, c) -> files[p]?.let { p to Companion.edit(it, c) } }.toMap()
    /** Onde fica o cursor depois de aplicar, a partir da posição [at] de antes. */
    fun caretAfter(at: Int): Int {
        fun before(p: Int) = changes.filter { it.end <= p && it !== caret?.first }.sumOf { it.text.length - (it.end - it.start) }
        if (caret != null) return caret.first.start + caret.second + before(caret.first.start)
        // dentro de um bloco que mudou, fica o mais perto possível de onde estava
        val c = changes.firstOrNull { at > it.start && at < it.end } ?: return at + before(at)
        return c.start + minOf(at - c.start, c.text.length) + before(c.start)
    }
    private companion object {
        fun edit(s: String, l: List<Change>): String { val b = StringBuilder(s); l.sortedByDescending { it.start }.forEach { b.replace(it.start, it.end, it.text) }; return b.toString() }
    }
}

/** Procura o que se pode fazer ao código onde está o cursor, mesmo sem erros. Trabalha só com o texto: não precisa do compilador. */
class Intentions(private val path: String, private val s: String, private val from: Int, private val to: Int, private val files: Map<String, String>, private val symbols: List<Symbol>) {
    private val toks = Lexer.lex(s)
    /** Par de cada parêntese e parêntese que envolve cada token, por índice; -1 quando não há. */
    private val pair = IntArray(toks.size) { -1 }
    private val parent = IntArray(toks.size) { -1 }
    private val lineA = Editing.lineStart(s, from)
    private val lineB = Editing.lineEnd(s, from)
    private val pkg = Regex("(?m)^package\\s+([\\w.]+)").find(s)?.groupValues?.get(1) ?: ""
    private val out = ArrayList<Intention>()

    init {
        val st = ArrayList<Int>()
        toks.forEachIndexed { i, t ->
            val op = t.type == T.OP
            if (op && t.text in CLOSE && st.isNotEmpty()) { val o = st.removeAt(st.size - 1); pair[o] = i; pair[i] = o }
            parent[i] = st.lastOrNull() ?: -1
            if (op && t.text in OPEN) st.add(i)
        }
    }

    fun find(): List<Intention> {
        if (!path.endsWith(".kt")) return emptyList()
        if (from != to) { selection(); return out }
        // dentro de um comentário não há nada a transformar
        if (Lexer.lex(s, true).any { it.type == T.COMMENT && from > it.start && from <= it.end }) return emptyList()
        if (s.startsWith("import ", lineA)) { val n = Editing.optimizeImports(s); if (n != s) add("Organizar os imports", diff(s, n)); return out }
        state(); string(); composable(); function(); property(); branches(); arguments()
        return out.distinctBy { it.title }
    }

    // ---- utilitários ----

    private fun add(title: String, vararg c: Change?, caret: Pair<Change, Int>? = null, others: Map<String, List<Change>> = emptyMap()) { out.add(Intention(title, c.filterNotNull(), others, caret)) }
    private fun tx(i: Int) = toks.getOrNull(i)?.text ?: ""
    private fun isOp(i: Int, x: String) = toks.getOrNull(i)?.let { it.type == T.OP && it.text == x } == true
    private fun src(a: Int, b: Int) = s.substring(toks[a].start, toks[b].end)
    private fun indent(at: Int) = s.substring(Editing.lineStart(s, at)).takeWhile { it == ' ' || it == '\t' }
    private fun onLine(i: Int) = toks[i].type != T.EOF && toks[i].start in lineA..lineB
    private fun touches(i: Int) = from in toks[i].start..toks[i].end
    private fun line() = toks.indices.filter { onLine(it) }
    private fun imports(vararg fq: String?): Change? {
        val need = fq.filterNotNull().filter { it.substringBeforeLast('.') != pkg }
        val n = need.fold(s) { x, f -> Editing.addImport(x, f) }
        return if (n == s) null else diff(s, n)
    }
    private fun lib(n: String) = Library.importOf(n)

    /** Acrescenta ou retira espaços no início das linhas a seguir à primeira, sem tocar em strings de várias linhas. */
    private fun shift(a: Int, b: Int, by: Int): String {
        val sb = StringBuilder(); var p = a
        while (p < b) {
            val nl = s.indexOf('\n', p)
            if (nl < 0 || nl >= b) { sb.append(s, p, b); break }
            sb.append(s, p, nl + 1); p = nl + 1
            if (toks.any { it.type == T.STRING && it.start < p && it.end > p }) continue
            if (by > 0) { if (p < b && s[p] != '\n') sb.append(" ".repeat(by)) } else { var k = 0; while (k < -by && p < b && s[p] == ' ') { p++; k++ } }
        }
        return sb.toString()
    }

    /** Último token da expressão ou instrução que começa em [i]. */
    private fun last(i: Int): Int {
        var k = i
        while (k < toks.size) {
            if (pair[k] > k) k = pair[k]
            val n = toks.getOrNull(k + 1) ?: return k
            if (n.type == T.EOF || n.type == T.OP && (n.text in CLOSE || n.text == "," || n.text == ";")) return k
            if (n.nl && n.text !in GLUE && !(toks[k].type == T.OP && toks[k].text !in CLOSE && toks[k].text != "++" && toks[k].text != "--")) return k
            k++
        }
        return toks.size - 2
    }

    /** O nome a quem pertence um `{` ou `(`: `onClick = {`, `remember {`, `Column(...) {`. */
    private fun owner(o: Int): String {
        var k = o - 1
        if (isOp(k, "=")) return tx(k - 1)
        if (isOp(k, ")")) k = pair[k] - 1
        return if (k >= 0 && toks[k].type == T.IDENT) toks[k].text else ""
    }
    private fun around(i: Int): Sequence<Int> = generateSequence(parent[i].takeIf { it >= 0 }) { parent[it].takeIf { p -> p >= 0 } }

    private class Fn(val first: Int, val kw: Int, val name: Int, val open: Int, val close: Int, val body: Int, val end: Int, val composable: Boolean, val preview: Boolean)
    private fun fn(kw: Int): Fn? {
        var o = kw + 1
        if (isOp(o, "<")) { while (o < toks.size && !isOp(o, ">")) o++; o++ }
        while (o < toks.size && !isOp(o, "(")) { if (toks[o].type == T.EOF || toks[o].text in CLOSE || isOp(o, "{") || isOp(o, "=")) return null; o++ }
        val c = pair.getOrElse(o) { -1 }; if (c < 0 || toks[o - 1].type != T.IDENT) return null
        var b = c + 1
        while (b < toks.size && !isOp(b, "{") && !isOp(b, "=")) { if (toks[b].type == T.EOF || toks[b].nl && !isOp(b, ":") && !isOp(b - 1, ":")) return null; b = if (pair[b] > b) pair[b] + 1 else b + 1 }
        if (b >= toks.size) return null
        val end = if (isOp(b, "{")) pair[b] else last(b + 1)
        if (end < 0) return null
        var f = kw
        while (f > 0) {
            val p = toks[f - 1]
            if (p.type == T.ANNOTATION || p.type == T.IDENT && p.text in Lexer.SOFT && p.text != "get" && p.text != "set") f--
            else if (isOp(f - 1, ")") && pair[f - 1] > 0 && toks[pair[f - 1] - 1].type == T.ANNOTATION) f = pair[f - 1] - 1
            else break
        }
        val notes = (f until kw).filter { toks[it].type == T.ANNOTATION }.map { toks[it].text.drop(1).substringAfterLast('.') }
        return Fn(f, kw, o - 1, o, c, b, end, "Composable" in notes, "Preview" in notes)
    }
    private val fns by lazy { toks.indices.filter { toks[it].type == T.KEYWORD && toks[it].text == "fun" }.mapNotNull { fn(it) } }
    private fun enclosing(i: Int) = fns.filter { i in it.body..it.end }.maxByOrNull { it.kw }

    /** Diz se em [i] se pode chamar uma função @Composable. */
    private fun composing(i: Int): Boolean {
        val f = enclosing(i)
        for (o in around(i)) {
            if (f != null && o <= f.body) break
            if (!isOp(o, "{")) continue
            val n = owner(o)
            if (n in CONTENT) return true
            if (n in PLAIN || n.length > 2 && n.startsWith("on") && n[2].isUpperCase()) return false
        }
        return f?.composable == true
    }

    private fun known(n: String) = n in Library.COMPOSABLES || symbols.any { (it.kind == "composable" || it.kind == "preview") && it.name == n }

    /** Chamada a partir do nome: parênteses e lambda final, quando existem. */
    private class CallAt(val name: Int, val open: Int, val close: Int, val brace: Int, val end: Int)
    private fun call(i: Int): CallAt? {
        if (toks[i].type != T.IDENT || i > 0 && (tx(i - 1) in setOf("fun", "class", "object", "interface", "::", ":", "."))) return null
        var k = i + 1; var o = -1; var c = -1; var b = -1
        if (isOp(k, "(")) { o = k; c = pair[k]; if (c < 0) return null; k = c + 1 }
        if (isOp(k, "{") && !toks[k].nl) { b = k; if (pair[k] < 0) return null; k = pair[k] + 1 }
        return if (o < 0 && b < 0) null else CallAt(i, o, c, b, k - 1)
    }
    /** Está sozinha, como instrução: dá para envolver ou apagar sem partir o que está à volta. */
    private fun alone(c: CallAt): Boolean {
        val p = c.name - 1; val n = c.end + 1
        val before = p < 0 || isOp(p, "{") || isOp(p, "->") || isOp(p, ";") || toks[c.name].nl && !(toks[p].type == T.OP && toks[p].text !in CLOSE) && tx(p) != "else" && !(isOp(p, ")") && tx(pair[p] - 1) in setOf("if", "for", "while"))
        val after = toks[n].type == T.EOF || isOp(n, "}") || isOp(n, ";") || toks[n].nl && toks[n].text !in GLUE
        return before && after && parent[c.name] >= 0 && isOp(parent[c.name], "{")
    }

    /** Argumentos diretos de `( … )`, como intervalos de tokens. */
    private fun args(open: Int): List<IntRange> {
        val r = ArrayList<IntRange>(); var a = open + 1; val z = pair[open]
        var k = a
        while (k < z) { if (isOp(k, ",")) { if (k > a) r.add(a until k); a = k + 1 }; k = if (pair[k] > k) pair[k] + 1 else k + 1 }
        if (z > a) r.add(a until z)
        return r
    }
    private fun named(a: IntRange) = if (toks[a.first].type == T.IDENT && isOp(a.first + 1, "=")) toks[a.first].text else null

    /** Junta `nome = valor` no fim dos argumentos. Devolve a alteração e onde acaba o valor dentro dela. */
    private fun addArg(c: CallAt, x: String): Change {
        if (c.open < 0) return Change(toks[c.name].end, toks[c.name].end, "($x)")
        val l = args(c.open)
        if (l.isEmpty()) return Change(toks[c.open].end, toks[c.close].start, x)
        val at = toks[l.last().last].end
        val sep = if (toks[l[0].first].nl) "\n" + indent(toks[l[0].first].start) else " "
        return Change(at, at, ",$sep$x")
    }

    // ---- seleção ----

    private fun selection() {
        fun by(t: String, e: Edit) { val d = diff(s, e.text) ?: return; out.add(Intention(t, listOf(d), caret = d to e.start - d.start)) }
        val whole = s.substring(from, to)
        if (whole.isBlank()) return
        val kids = Editing.SURROUND.map { (n, t) -> val e = Editing.surround(Edit(s, from, to), t); val d = diff(s, e.text)!!; Intention(n, listOfNotNull(imports(lib(n)), d), caret = d to e.start - d.start) }
        out.add(Intention("Envolver com", emptyList(), children = kids))
        if ('\n' !in whole.trim() && Lexer.lex(whole).none { it.bad || it.text in DECL }) by("Extrair para variável", Editing.extractVariable(Edit(s, from, to)))
        by(if (whole.lines().filter { it.isNotBlank() }.all { it.trimStart().startsWith("//") }) "Descomentar" else "Comentar", Editing.toggleComment(Edit(s, from, to)))
    }

    // ---- Compose ----

    private fun composable() {
        val all = toks.indices.filter { toks[it].type == T.IDENT && known(toks[it].text) && composing(it) }.mapNotNull { call(it) }
        val c = all.firstOrNull { touches(it.name) }
            ?: all.filter { onLine(it.name) && from in toks[it.name].start..toks[it.end].end }.maxByOrNull { it.name }
            ?: all.firstOrNull { onLine(it.name) } ?: return
        val n = toks[c.name].text
        val free = alone(c)
        if (free) {
            val a = toks[c.name].start; val b = toks[c.end].end; val ind = indent(a)
            out.add(Intention("Envolver com", emptyList(), children = listOf("Box", "Column", "Row", "Card", "Surface").map { w ->
                val ch = Change(a, b, "$w {\n$ind    ${shift(a, b, 4)}\n$ind}")
                Intention(w, listOfNotNull(imports(lib(w)), ch), caret = ch to w.length)
            }))
            val z = if (c.brace >= 0) pair[c.brace] else -1
            val body = if (z > c.brace + 1) c.brace + 1 else -1
            if (body > 0 && (body until z).none { parent[it] == c.brace && isOp(it, "->") }) {
                val x = toks[body].start
                val by = if (toks[body].nl) indent(x).length - ind.length else 0
                add("Retirar $n e manter o conteúdo", Change(a, b, shift(x, toks[z - 1].end, -by)))
            }
            val ls = Editing.lineStart(s, a); val le = Editing.lineEnd(s, b)
            add("Apagar $n", if (s.substring(ls, a).isBlank() && s.substring(b, le).isBlank()) Change(ls, minOf(s.length, le + 1), "") else Change(a, b, ""))
        }
        val accepts = Library.COMPOSABLES[n]?.contains("modifier") ?: symbols.any { it.name == n && Regex("\\bmodifier: Modifier\\b").containsMatchIn(it.detail) }
        if (accepts && !hasModifier(c)) { val ch = addArg(c, "modifier = Modifier"); add("Juntar modifier a $n", imports(lib("Modifier")), ch, caret = ch to ch.text.indexOf("= Modifier") + 10) }
    }
    private fun hasModifier(c: CallAt) = c.open >= 0 && args(c.open).any { named(it) == "modifier" || named(it) == null && toks[it.first].text in setOf("Modifier", "modifier") }

    private fun state() {
        for (i in line()) {
            val t = toks[i]
            if (t.type != T.IDENT) continue
            if (t.text in STATE && isOp(i + 1, "(") && pair[i + 1] > 0) {
                val held = around(i).any { owner(it).startsWith("remember") }
                if (!held && composing(i)) add("Guardar com remember", imports(lib("remember")), Change(t.start, toks[pair[i + 1]].end, "remember { ${src(i, pair[i + 1])} }"))
                val one = pair[i + 1] == i + 3
                val num = toks[i + 2]
                if (t.text == "mutableStateOf" && one && num.type == T.NUMBER) {
                    val k = when (literal(num)) { "Int" -> "Int"; "Long" -> "Long"; "Float" -> "Float"; "Double" -> "Double"; else -> null }
                    if (k != null) add("Usar mutable${k}StateOf", imports(lib("mutable${k}StateOf")), Change(t.start, t.end, "mutable${k}StateOf"))
                }
            }
            if (t.text == "remember" && isOp(i + 1, "{") && pair[i + 1] > 0 && toks[i + 2].text in STATE - "derivedStateOf" && "List" !in toks[i + 2].text && "Map" !in toks[i + 2].text) add("Usar rememberSaveable", imports(lib("rememberSaveable")), Change(t.start, t.end, "rememberSaveable"))
        }
    }

    // ---- strings ----

    private fun string() {
        val i = toks.indices.firstOrNull { toks[it].type == T.STRING && !toks[it].bad && from in toks[it].start..toks[it].end } ?: line().filter { toks[it].type == T.STRING && !toks[it].bad }.singleOrNull() ?: return
        val t = toks[i]
        val raw = t.text.startsWith("\"\"\"")
        if (!raw && t.text.length > 2 && !Regex("(?<!\\\\)\\$[\\w{]").containsMatchIn(t.text) && composing(i) && around(i).none { toks.getOrNull(it - 1)?.type == T.ANNOTATION }) resource(t)
        concat(i)
    }

    private fun resource(t: Token) {
        val file = files.keys.filter { it.endsWith("res/values/strings.xml") }.minByOrNull { it.length } ?: return
        val xml = files[file]!!
        val at = xml.lastIndexOf("</resources>").takeIf { it >= 0 } ?: return
        val ns = files.entries.firstNotNullOfOrNull { (p, x) -> if (p.endsWith("build.gradle.kts")) Regex("namespace\\s*=\\s*\"([^\"]+)\"").find(x)?.groupValues?.get(1) else null } ?: return
        val v = xmlValue(t.text.substring(1, t.text.length - 1))
        val have = Regex("<string\\s+name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(xml).associate { it.groupValues[1] to it.groupValues[2] }
        val old = have.entries.firstOrNull { it.value == v }?.key
        val base = slug(t.text.substring(1, t.text.length - 1))
        val name = old ?: generateSequence(1) { it + 1 }.map { if (it == 1) base else "${base}_$it" }.first { it !in have }
        val f = if (v.count { it == '%' } > 1) " formatted=\"false\"" else ""
        val a = Editing.lineStart(xml, at).takeIf { xml.substring(it, at).isBlank() } ?: at
        val others = if (old != null) emptyMap() else mapOf(file to listOf(Change(a, a, (if (a > 0 && xml[a - 1] != '\n') "\n" else "") + "    <string name=\"$name\"$f>$v</string>\n")))
        add(if (old != null) "Usar o recurso R.string.$name" else "Extrair para strings.xml ($name)", imports(lib("stringResource"), "$ns.R"), Change(t.start, t.end, "stringResource(R.string.$name)"), others = others)
    }

    /** `"a" + b + "c"` passa a `"a${b}c"`. */
    private fun concat(i: Int) {
        fun simple(k: Int) = toks[k].type in setOf(T.STRING, T.IDENT, T.NUMBER) || isOp(k, ")") || isOp(k, ".")
        var a = i
        while (a > 1 && (isOp(a - 1, "+") || isOp(a - 1, ".") || isOp(a, "+") || isOp(a, "."))) {
            a--
            if (isOp(a, ")")) { a = pair[a]; if (a > 0 && toks[a - 1].type == T.IDENT) a-- } else if (!simple(a) && !isOp(a, "+")) return
        }
        var b = i
        while (b + 1 < toks.size && (isOp(b + 1, "+") || isOp(b + 1, ".") || isOp(b, "+") || isOp(b, ".") || isOp(b + 1, "(") && !toks[b + 1].nl)) { b++; if (pair[b] > b) b = pair[b] }
        // outro operador colado à soma mudaria o significado
        if (b == a || tx(a - 1) in BINARY || tx(b + 1) in BINARY) return
        val parts = ArrayList<IntRange>(); var p = a; var k = a
        while (k <= b) { if (isOp(k, "+")) { parts.add(p until k); p = k + 1 }; k = if (pair[k] > k) pair[k] + 1 else k + 1 }
        parts.add(p..b)
        if (parts.size < 2 || parts.any { it.isEmpty() } || toks[parts[0].first].type != T.STRING || parts[0].count() > 1) return
        val sb = StringBuilder("\"")
        for ((n, r) in parts.withIndex()) {
            val one = r.first == r.last; val t = toks[r.first]
            if (one && t.type == T.STRING) { if (t.bad || t.text.startsWith("\"\"\"")) return; sb.append(t.text, 1, t.text.length - 1); continue }
            val x = src(r.first, r.last)
            if ('\n' in x) return
            val next = parts.getOrNull(n + 1)?.let { toks[it.first] }
            val glue = next?.type == T.STRING && next.text.getOrNull(1)?.let { it.isLetterOrDigit() || it == '_' } == true
            sb.append(if (one && t.type == T.IDENT && !glue) "$$x" else "\${$x}")
        }
        add("Converter para string com \$variáveis", Change(toks[a].start, toks[b].end, sb.append('"').toString()))
    }

    // ---- funções e propriedades ----

    private fun function() {
        val f = fns.firstOrNull { onLine(it.kw) || onLine(it.name) || (it.first until it.kw).any { k -> onLine(k) } } ?: return
        val n = toks[f.name].text
        val params = args(f.open)
        val open = isOp(f.body, "{")
        if (f.composable && !f.preview) {
            preview(f, n, params)
            val body = s.substring(toks[f.close].end, toks[f.body].start)
            if (n[0].isUpperCase() && params.none { tx(it.first) == "modifier" } && body.isBlank()) {
                val ch = "modifier: Modifier = Modifier".let { x ->
                    val l = params.lastOrNull()
                    // um conteúdo no fim tem de continuar no fim, para se poder escrever entre chavetas
                    if (l != null && (l.any { isOp(it, "->") })) { val at = toks[l.first].start; Change(at, at, x + if (toks[l.first].nl) ",\n" + indent(at) else ", ") }
                    else if (l == null) Change(toks[f.open].end, toks[f.close].start, x)
                    else { val at = toks[l.last].end; Change(at, at, if (toks[l.first].nl) ",\n" + indent(toks[l.first].start) + x else ", $x") }
                }
                val root = if (open && f.body + 1 < f.end) call(f.body + 1)?.takeIf { toks[it.name].text in Library.COMPOSABLES && "modifier" in Library.COMPOSABLES[toks[it.name].text]!! && !hasModifier(it) } else null
                add("Juntar parâmetro modifier a $n", imports(lib("Modifier")), ch, root?.let { addArg(it, "modifier = modifier") })
            }
        }
        if (open && tx(f.body + 1) == "return" && last(f.body + 2) == f.end - 1 && f.body + 2 < f.end)
            add("Converter para função de expressão", Change(toks[f.body].start, toks[f.end].end, "= " + shift(toks[f.body + 2].start, toks[f.end - 1].end, -4)))
        if (!open && isOp(f.close + 1, ":")) {
            val ind = indent(toks[f.first].start)
            val ret = s.substring(toks[f.close + 1].end, toks[f.body].start).trim()
            val x = shift(toks[f.body + 1].start, toks[f.end].end, if (toks[f.body + 1].nl) 0 else 4)
            add("Converter para função com bloco", Change(toks[f.body].start, toks[f.end].end, "{\n$ind    ${if (ret == "Unit") "" else "return "}$x\n$ind}"))
        }
        visibility(f.first, f.kw, n)
    }

    private fun visibility(first: Int, kw: Int, n: String) {
        val p = (first until kw).firstOrNull { tx(it) == "private" }
        val top = parent[kw] < 0 || isOp(parent[kw], "{") && enclosing(kw) == null
        if (p != null) add("Tornar $n público", Change(toks[p].start, toks[p + 1].start, ""))
        else if (top && (first until kw).none { tx(it) in setOf("override", "public", "protected", "internal", "open", "abstract") }) {
            val at = (first until kw).firstOrNull { toks[it].type == T.IDENT && parent[it] == parent[kw] } ?: kw
            add("Tornar $n privado", Change(toks[at].start, toks[at].start, "private "))
        }
    }

    private fun preview(f: Fn, n: String, params: List<IntRange>) {
        if (parent[f.kw] >= 0 || symbols.any { it.name == n + "Preview" } || Regex("\\bfun ${n}Preview\\b").containsMatchIn(s) || isOp(f.name - 1, ".")) return
        val need = params.filter { r -> r.none { parent[it] == f.open && isOp(it, "=") } }.map { r ->
            val name = toks[r.first].text
            val ty = src(minOf(r.first + 2, r.last), r.last)
            val v = when {
                ty.endsWith("?") -> "null"
                "->" in ty -> { val k = ty.substringBeforeLast("->").substringAfter("(").count { it == ',' } + 1; val none = Regex("\\(\\s*\\)\\s*->").containsMatchIn(ty) || Regex("^(?:@Composable\\s+)?\\w+\\.\\(").containsMatchIn(ty); if (none || k == 1) "{}" else "{ ${List(k) { "_" }.joinToString(", ")} -> }" }
                ty == "String" -> "\"${name.replaceFirstChar { it.uppercase() }}\""
                ty == "Int" -> "0"; ty == "Long" -> "0L"; ty == "Float" -> "0f"; ty == "Double" -> "0.0"; ty == "Boolean" -> "false"
                ty.startsWith("List<") -> "emptyList()"; ty == "Modifier" -> "Modifier"
                // um tipo do projeto precisa de dados que não se podem inventar
                else -> return
            }
            "$name = $v"
        }
        val theme = symbols.firstOrNull { it.kind == "composable" && it.depth == 0 && it.name.endsWith("Theme") && it.name != n }
        val use = "$n(${need.joinToString(", ")})"
        val body = if (theme != null) "    ${theme.name} {\n        $use\n    }" else "    $use"
        val at = toks[f.end].end
        add("Criar @Preview de $n", imports(lib("Preview"), lib("Composable"), theme?.let { it.pkg + "." + it.name }), Change(at, at, "\n\n@Preview(showBackground = true)\n@Composable\nprivate fun ${n}Preview() {\n$body\n}"))
    }

    private fun property() {
        val k = line().firstOrNull { toks[it].type == T.KEYWORD && toks[it].text in setOf("val", "var") && (parent[it] < 0 || isOp(parent[it], "{")) } ?: return
        val n = k + 1
        if (toks[n].type != T.IDENT) return
        val name = toks[n].text
        val eq = if (isOp(n + 1, "=")) n + 1 else if (isOp(n + 1, ":")) ((n + 2)..minOf(toks.size - 1, n + 40)).firstOrNull { toks[it].nl || isOp(it, "=") }?.takeIf { isOp(it, "=") && !toks[it].nl } else null
        if (eq != null) {
            val e = last(eq + 1)
            val ty = infer(eq + 1, e)
            if (ty != null && eq == n + 1) add("Indicar o tipo: $ty", Change(toks[n].end, toks[n].end, ": $ty"))
            if (eq > n + 1 && ty != null && src(n + 2, eq - 1) == ty) add("Retirar o tipo", Change(toks[n].end, toks[eq - 1].end, ""))
        }
        val local = enclosing(k) != null && around(k).first() >= enclosing(k)!!.body
        val private = (k - 1 downTo maxOf(0, k - 4)).takeWhile { toks[it].type == T.IDENT && tx(it) in Lexer.SOFT }.any { tx(it) == "private" }
        val writes = toks.indices.any { toks[it].type == T.IDENT && it != n && toks[it].text == name && (tx(it + 1) in ASSIGN || tx(it - 1) in setOf("++", "--")) && !named(it) }
        if (toks[k].text == "var" && (local || private) && !writes && (isOp(n + 1, "=") || eq != null || tx(n + 1) == "by") && tx(k - 1) != "lateinit") add("Mudar para val", Change(toks[k].start, toks[k].end, "val"))
        if (!local) { var f = k; while (f > 0 && (toks[f - 1].type == T.ANNOTATION || toks[f - 1].type == T.IDENT && tx(f - 1) in Lexer.SOFT)) f--; visibility(f, k, name) }
    }
    /** `f(nome = x)` passa um argumento, não altera a variável. */
    private fun named(i: Int) = isOp(i + 1, "=") && parent[i] >= 0 && isOp(parent[i], "(")

    private fun literal(t: Token): String? = when (t.type) {
        T.STRING -> "String"; T.CHAR -> "Char"
        T.NUMBER -> { val x = t.text; val hex = x.startsWith("0x") || x.startsWith("0X"); when { x.last() in "uU" || x.endsWith("UL") || x.endsWith("uL") -> null; x.endsWith("L") -> "Long"; !hex && x.last() in "fF" -> "Float"; '.' in x || !hex && x.any { it in "eE" } -> "Double"; hex && x.length > 9 || !hex && x.length > 9 -> null; else -> "Int" } }
        T.KEYWORD -> if (t.text == "true" || t.text == "false") "Boolean" else null
        else -> null
    }
    private fun infer(a: Int, b: Int): String? {
        if (a == b) return literal(toks[a])
        if (isOp(a, "-") && a + 1 == b && toks[b].type == T.NUMBER) return literal(toks[b])
        if (toks[a].type == T.IDENT && isOp(a + 1, "(") && pair[a + 1] == b) {
            if (symbols.any { it.name == toks[a].text && it.kind == "class" }) return toks[a].text
            val kind = when (toks[a].text) { "listOf" -> "List"; "mutableListOf" -> "MutableList"; "setOf" -> "Set"; else -> return null }
            val l = args(a + 1).map { if (it.first == it.last) literal(toks[it.first]) else null }.distinct()
            return l.singleOrNull()?.let { "$kind<$it>" }
        }
        return null
    }

    // ---- if, argumentos ----

    private fun branches() {
        val i = line().firstOrNull { toks[it].type == T.KEYWORD && toks[it].text == "if" && touches(it) } ?: line().firstOrNull { toks[it].type == T.KEYWORD && toks[it].text == "if" } ?: return
        if (tx(i - 1) == "else") return
        class Arm(val cond: Int, val open: Int)
        val arms = ArrayList<Arm>(); var els = -1; var k = i; var end: Int
        while (true) {
            if (!isOp(k + 1, "(") || pair[k + 1] < 0) return
            val b = pair[k + 1] + 1
            if (!isOp(b, "{") || pair[b] < 0) return
            arms.add(Arm(k + 1, b)); end = pair[b]
            if (tx(end + 1) != "else") break
            if (tx(end + 2) == "if") { k = end + 2; continue }
            if (!isOp(end + 2, "{") || pair[end + 2] < 0) return
            els = end + 2; end = pair[els]; break
        }
        fun block(o: Int, by: Int) = shift(toks[o].start, toks[pair[o]].end, by)
        fun cond(a: Arm) = s.substring(toks[a.cond].end, toks[pair[a.cond]].start).trim()
        val comment = Lexer.lex(s.substring(toks[i].start, toks[end].end), true).any { it.type == T.COMMENT }
        if (arms.size == 1 && els >= 0) add("Inverter o if", Change(toks[i].start, toks[end].end, "if (${negate(arms[0].cond)}) ${block(els, 0)} else ${block(arms[0].open, 0)}"))
        if (els >= 0 && !comment) {
            val ind = indent(toks[i].start)
            add("Converter if em when", Change(toks[i].start, toks[end].end, "when {\n" + arms.joinToString("") { "$ind    ${cond(it)} -> ${block(it.open, 4)}\n" } + "$ind    else -> ${block(els, 4)}\n$ind}"))
        }
    }

    private fun negate(o: Int): String {
        val r = (o + 1) until pair[o]
        val x = s.substring(toks[o].end, toks[pair[o]].start).trim()
        val top = r.filter { parent[it] == o && toks[it].type == T.OP && (toks[it].text in FLIP || toks[it].text in setOf("&&", "||", "?:")) }
        if (top.size == 1 && toks[top[0]].text in FLIP) { val t = toks[top[0]]; return (s.substring(toks[o].end, t.start) + FLIP[t.text] + s.substring(t.end, toks[pair[o]].start)).trim() }
        if (top.isEmpty() && isOp(r.first, "!") && r.none { parent[it] == o && tx(it) in setOf("is", "in", "as") }) return s.substring(toks[r.first].end, toks[pair[o]].start).trim()
        val atom = top.isEmpty() && r.none { it != r.first && parent[it] == o && (toks[it].type == T.KEYWORD || toks[it].type == T.OP && toks[it].text in setOf("+", "-", "*", "/", "%")) || toks[it].type == T.IDENT && it > r.first && toks[it - 1].type == T.IDENT }
        return if (atom) "!$x" else "!($x)"
    }

    private fun arguments() {
        val hit = toks.indices.filter { touches(it) }
        val o = hit.firstNotNullOfOrNull { i -> if (toks[i].type == T.IDENT && isOp(i + 1, "(")) i + 1 else null }
            ?: hit.lastOrNull()?.let { h -> (if (isOp(h, "(")) h else around(h).firstOrNull { isOp(it, "(") || isOp(it, "{") })?.takeIf { isOp(it, "(") } }
            ?: line().firstOrNull { toks[it].type == T.IDENT && isOp(it + 1, "(") }?.plus(1) ?: return
        if (pair[o] < 0 || toks.getOrNull(o - 1)?.type != T.IDENT) return
        val l = args(o); if (l.isEmpty()) return
        val decl = fns.any { it.open == o } || tx(o - 2) == "class"
        val a = toks[o].end; val b = toks[pair[o]].start
        val what = if (decl) "parâmetro" else "argumento"
        val comment = Lexer.lex(s.substring(a, b), true).any { it.type == T.COMMENT }
        if (!comment && l.size > 1) {
            val ind = indent(toks[o].start)
            if (l.none { toks[it.first].nl }) add("Pôr cada $what numa linha", Change(a, b, l.joinToString(",", postfix = "\n$ind") { r -> "\n$ind    " + shift(toks[r.first].start, toks[r.last].end, 4) }))
            else if (l.all { '\n' !in src(it.first, it.last) }) {
                val x = l.joinToString(", ") { src(it.first, it.last) }
                if (toks[o].end - Editing.lineStart(s, a) + x.length < 120) add("Juntar os ${what}s numa linha", Change(a, b, x))
            }
        }
        if (decl || l.all { named(it) != null }) return
        val n = toks[o - 1].text
        val own = symbols.filter { it.name == n && it.kind in setOf("fun", "composable", "class") }
        if (own.size > 1 || own.isEmpty() && isOp(o - 2, ".")) return
        val names = own.firstOrNull()?.detail?.let { d -> paramNames(d) } ?: Library.COMPOSABLES[n] ?: return
        val pos = l.withIndex().filter { named(it.value) == null }
        if (pos.any { it.index >= names.size || isOp(it.value.first, "*") }) return
        val ch = pos.map { (i, r) -> Change(toks[r.first].start, toks[r.first].start, names[i] + " = ") }
        add("Juntar o nome aos argumentos", *ch.toTypedArray())
    }
    private fun paramNames(d: String): List<String> {
        val r = ArrayList<String>(); var k = 0; var a = 1
        for (i in 1 until d.length) { val c = d[i]; if (c in "(<[") k++ else if (c in ")>]" && d.getOrNull(i - 1) != '-') { if (k == 0) { r.add(d.substring(a, i)); break }; k-- } else if (c == ',' && k == 0) { r.add(d.substring(a, i)); a = i + 1 } }
        return r.map { it.substringBefore(':').trim() }.filter { it.isNotEmpty() }
    }

    companion object {
        private val OPEN = setOf("(", "[", "{")
        private val CLOSE = setOf(")", "]", "}")
        private val GLUE = setOf(".", "?.", "?:", "&&", "||", "else", "as")
        private val DECL = setOf("val", "var", "fun", "class", "return", "import", "if", "for", "while")
        private val BINARY = setOf("*", "/", "%", "-", "+", "..", "in", "!in", "as", "is", "?.", "!!", "[", "!")
        private val ASSIGN = setOf("=", "+=", "-=", "*=", "/=", "%=", "++", "--")
        private val FLIP = mapOf("==" to "!=", "!=" to "==", "===" to "!==", "!==" to "===", "<" to ">=", ">" to "<=", "<=" to ">", ">=" to "<")
        private val STATE = setOf("mutableStateOf", "mutableIntStateOf", "mutableFloatStateOf", "mutableLongStateOf", "mutableDoubleStateOf", "mutableStateListOf", "mutableStateMapOf", "derivedStateOf")
        /** Lambdas que são sempre @Composable, mesmo dentro de outras que não o são. */
        private val CONTENT = setOf("setContent", "item", "items", "itemsIndexed", "stickyHeader", "composable")
        /** Lambdas onde não se pode chamar uma função @Composable. */
        private val PLAIN = setOf("remember", "rememberSaveable", "derivedStateOf", "LaunchedEffect", "DisposableEffect", "SideEffect", "launch", "async", "clickable", "combinedClickable", "drawBehind", "Canvas", "semantics", "graphicsLayer", "LazyColumn", "LazyRow", "LazyVerticalGrid", "LazyHorizontalGrid", "NavHost", "map", "filter", "buildString", "buildAnnotatedString", "snapshotFlow")

        /** A alteração mais pequena que leva de [a] a [b]; `null` se forem iguais. */
        fun diff(a: String, b: String): Change? {
            if (a == b) return null
            val m = minOf(a.length, b.length)
            var i = 0; while (i < m && a[i] == b[i]) i++
            var z = 0; while (z < m - i && a[a.length - 1 - z] == b[b.length - 1 - z]) z++
            return Change(i, a.length - z, b.substring(i, b.length - z))
        }

        fun slug(x: String): String {
            val p = Normalizer.normalize(x.replace(Regex("\\\\."), " "), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
            val w = Regex("[a-z0-9]+").findAll(p).map { it.value }.toList()
            var r = ""
            for (k in w.take(5)) { if (r.isNotEmpty() && r.length + k.length > 30) break; r += (if (r.isEmpty()) "" else "_") + k }
            return if (r.isEmpty()) "texto" else if (r[0].isDigit() || r in JAVA) "texto_$r" else r
        }
        /** Palavras que não servem de nome de campo na classe R. */
        private val JAVA = "abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for goto if implements import in interface int is long native new null object package private protected public return short static super switch synchronized this throw throws transient true try typealias val var void volatile when while fun as false".split(' ').toSet()

        /** Do conteúdo de uma string Kotlin para o valor em strings.xml. */
        fun xmlValue(k: String): String {
            val sb = StringBuilder(); var i = 0
            while (i < k.length) {
                val c = k[i]
                if (c == '\\' && i + 1 < k.length) { val n = k[i + 1]; sb.append(when (n) { '$' -> "$"; else -> "\\$n" }); i += 2; continue }
                sb.append(when (c) { '\'' -> "\\'"; '&' -> "&amp;"; '<' -> "&lt;"; '>' -> "&gt;"; else -> c.toString() }); i++
            }
            val r = sb.toString()
            return if (r.isNotEmpty() && (r[0] == '@' || r[0] == '?')) "\\$r" else if (r != r.trim() || "  " in r) "\"$r\"" else r
        }
    }
}
