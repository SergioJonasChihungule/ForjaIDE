package pt.forja.core

enum class Severity { ERROR, WARNING }
/** Origem do problema: diz ao [Fixer] o que pode propor. */
enum class Kind { IMPORT, UNUSED, LITERAL, OPEN, EXTRA, MISMATCH, SYNTAX, XML, ATTRIBUTE, BUILD, COMPILER }
/** [name] e [ref] dependem de [kind]: o nome em falta e a posição do parêntese que ficou aberto. [col] só existe nos erros do compilador. */
class Problem(
    val file: String, val start: Int, val end: Int, val line: Int, val message: String, val severity: Severity, val importFix: String? = null,
    val kind: Kind = Kind.BUILD, val name: String = "", val ref: Int = 0, val col: Int = 0, val fixes: List<Fix> = emptyList()
) {
    fun with(f: List<Fix>) = Problem(file, start, end, line, message, severity, importFix, kind, name, ref, col, f)
    fun at(line: Int, col: Int) = Problem(file, start, end, line, message, severity, importFix, kind, name, ref, col)
}
class Symbol(val name: String, val kind: String, val file: String, val pos: Int, val detail: String, val pkg: String, val depth: Int = 0)
/** Em XML, [start] é onde começa o que se substitui, [tail] o que se apaga depois do cursor e [also] o que muda antes dele, como um `xmlns`. */
class Completion(val label: String, val detail: String, val insert: String, val import: String? = null, val kind: String = "", val type: String = "", val start: Int = -1, val tail: Int = 0, val also: List<Change> = emptyList())
class Hit(val file: String, val start: Int, val end: Int, val line: Int, val preview: String)

/** Índice do projeto: símbolos, diagnósticos, pesquisa e autocompletar. */
class ProjectIndex {
    private class Entry(val text: String, val file: KtFile)
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Entry>()
    val signatures = Signatures()

    fun update(files: Map<String, String>) {
        val kt = files.filterKeys { it.endsWith(".kt") }
        cache.keys.retainAll(kt.keys)
        kt.forEach { (p, t) -> if (cache[p]?.text != t) cache[p] = Entry(t, Parser(t, p).parseFile()) }
    }
    fun files(): List<KtFile> = cache.values.map { it.file }
    fun symbols(): List<Symbol> = cache.values.flatMap { outline(it.file) }

    fun outline(f: KtFile): List<Symbol> {
        val out = ArrayList<Symbol>()
        fun add(d: Decl, depth: Int) {
            when (d) {
                is FunDecl -> out.add(Symbol(d.name, if (d.has("Preview")) "preview" else if (d.has("Composable")) "composable" else "fun", f.path, d.pos, d.params.joinToString(", ", "(", ")") { it.name + ": " + it.type }, f.pkg, depth))
                is PropDecl -> out.add(Symbol(d.name, "val", f.path, d.pos, d.type ?: "", f.pkg, depth))
                is ClassDecl -> { out.add(Symbol(d.name, d.kind, f.path, d.pos, d.ctor.joinToString(", ", "(", ")") { it.name + ": " + it.type }, f.pkg, depth)); d.members.forEach { add(it, depth + 1) } }
            }
        }
        f.decls.forEach { add(it, 0) }
        return out
    }
    fun outline(path: String): List<Symbol> = cache[path]?.let { outline(it.file) } ?: emptyList()

    fun problems(path: String, text: String): List<Problem> {
        val out = syntax(path, text)
        if (!path.endsWith(".kt")) return out
        imports(Parser(text, path).parseFile(), Lexer.lex(text), text) { a, b, m, s, fix, kind, n -> out.add(Problem(path, a, b, Editing.lineOf(text, a), m, s, fix, kind, n)) }
        return out.sortedBy { it.start }
    }

    /** Só os erros de sintaxe, que não dependem do resto do projeto. */
    fun syntax(path: String, text: String): ArrayList<Problem> {
        if (path.endsWith(".xml")) return xmlProblems(path, text)
        val out = ArrayList<Problem>()
        if (!path.endsWith(".kt") && !path.endsWith(".kts")) return out
        fun add(a: Int, b: Int, m: String, kind: Kind, ref: Int = 0) = out.add(Problem(path, a, maxOf(b, minOf(a + 1, text.length)), Editing.lineOf(text, a), m, Severity.ERROR, null, kind, "", ref))
        val stack = ArrayList<Token>()
        for (t in Lexer.lex(text)) {
            if (t.bad) add(t.start, t.end, if (t.type == T.STRING) "String por fechar" else "Literal ou comentário por fechar", Kind.LITERAL)
            if (t.type != T.OP) continue
            when (t.text) {
                "(", "[", "{" -> stack.add(t)
                ")", "]", "}" -> {
                    val o = stack.lastOrNull()
                    if (o == null) add(t.start, t.end, "'${t.text}' a mais", Kind.EXTRA)
                    else if (MATCH[o.text] != t.text) { add(t.start, t.end, "Esperava '${MATCH[o.text]}' para fechar a linha ${Editing.lineOf(text, o.start)}", Kind.MISMATCH, o.start); stack.removeAt(stack.size - 1) }
                    else stack.removeAt(stack.size - 1)
                }
            }
        }
        stack.forEach { add(it.start, it.end, "'${it.text}' por fechar", Kind.OPEN) }
        if (out.isEmpty() && path.endsWith(".kt")) Parser(text, path).parseFile().errors.forEach { add(it.pos.coerceIn(0, text.length), it.pos + 1, it.message ?: "Erro de sintaxe", Kind.SYNTAX) }
        out.sortBy { it.start }
        return out
    }

    private fun imports(f: KtFile, toks: List<Token>, text: String, add: (Int, Int, String, Severity, String?, Kind, String) -> Unit) {
        val names = f.imports.map { it.substringAfterLast(" as ").substringAfterLast('.') }.toSet()
        val stars = f.imports.filter { it.endsWith(".*") }.map { it.removeSuffix(".*") }
        val all = symbols()
        val here = all.filter { it.pkg == f.pkg || it.file == f.path }.map { it.name }.toSet()
        val locals = HashSet<String>()
        toks.forEachIndexed { i, t -> if (t.type == T.IDENT && toks.getOrNull(i + 1)?.text == ":" || toks.getOrNull(i - 1)?.text in setOf("val", "var", "fun")) locals.add(t.text) }
        val seen = HashSet<String>()
        val used = HashSet<String>()
        toks.forEachIndexed { i, t ->
            if (t.type == T.STRING) templateNames(t.text, used)
            val n = if (t.type == T.ANNOTATION) t.text.drop(1).substringAfter(':') else if (t.type == T.IDENT) t.text else return@forEachIndexed
            val prev = toks.getOrNull(i - 1)?.text
            val lineHead = text.substring(Editing.lineStart(text, t.start), t.start)
            if (lineHead.startsWith("import ") || lineHead.startsWith("package ")) return@forEachIndexed
            used.add(n)
            if (n in names || n in here || n in locals || !seen.add(n + (prev == "."))) return@forEachIndexed
            val next = toks.getOrNull(i + 1)?.text
            if (next == "=" || prev == "::") return@forEachIndexed
            val dotted = prev == "." || prev == "?."
            val own = all.firstOrNull { it.name == n && it.depth == 0 && it.pkg != f.pkg }
            val fq = own?.takeIf { !dotted && (n[0].isUpperCase() || next == "(") }?.let { it.pkg + "." + n } ?: Library.importOf(n) ?: return@forEachIndexed
            if (stars.any { it == fq.substringBeforeLast('.') }) return@forEachIndexed
            // só aponta nomes claramente usados como API: tipos, chamadas e unidades
            val ok = when {
                n in UNITS -> dotted && toks.getOrNull(i - 2)?.let { it.type == T.NUMBER || it.text == ")" } == true
                n == "items" && countArg(toks, i + 2) -> false
                dotted && all.any { it.name == n } -> false
                // `launcher.launch(x)` ou `digest.update(b)` são membros de outras classes
                (n == "launch" || n == "update") && next != "{" -> false
                dotted -> next == "(" && n in EXT || next == "{" && n in EXT
                n[0].isUpperCase() -> true
                else -> next == "(" || next == "{"
            }
            if (ok) add(t.start, t.end, "Falta importar $n", Severity.ERROR, fq, Kind.IMPORT, n)
        }
        if (used.contains("by") && Regex("\\bby\\s+(remember|mutable|animate|\\w+\\.collectAs)").containsMatchIn(text) && stars.none { it == "androidx.compose.runtime" }) {
            val at = Regex("\\bby\\b").find(text)!!.range.first
            for (n in if (Regex("\\bvar\\s+\\w+[^\\n]*\\bby\\b").containsMatchIn(text)) listOf("getValue", "setValue") else listOf("getValue"))
                if (n !in names) add(at, at + 2, "Falta importar $n", Severity.ERROR, "androidx.compose.runtime.$n", Kind.IMPORT, n)
        }
        for (im in f.imports) {
            val n = im.substringAfterLast(" as ").substringAfterLast('.')
            if (n != "*" && n !in used && n !in OPERATORS) {
                // a linha inteira: `import a.item` não pode apanhar `import a.items`
                val a = importLine(text, im)
                if (a >= 0) add(a, Editing.lineEnd(text, a), "Import não utilizado", Severity.WARNING, null, Kind.UNUSED, n)
            }
        }
    }

    private fun importLine(text: String, im: String): Int {
        var a = 0
        while (true) {
            val b = Editing.lineEnd(text, a)
            if (text.startsWith("import ", a) && text.substring(a + 7, b).trim() == im) return a
            if (b >= text.length) return -1
            a = b + 1
        }
    }

    /** Nomes usados dentro de `$nome` e `${...}`, incluindo strings aninhadas. */
    private fun templateNames(s: String, out: MutableSet<String>) {
        var i = 0
        while (i < s.length) {
            if (s.startsWith("\${", i)) {
                val e = Lexer.templateEnd(s, i).let { if (it < 0) s.length else it }
                for (t in Lexer.lex(s.substring(i + 2, maxOf(i + 2, e - 1)))) if (t.type == T.IDENT) out.add(t.text) else if (t.type == T.STRING) templateNames(t.text, out)
                i = e
            } else {
                if (s[i] == '$') out.add(s.substring(i + 1).takeWhile { it.isLetterOrDigit() || it == '_' })
                i++
            }
        }
    }

    /** `items(10)` e `items(lista.size)` são membros do scope e não precisam de import. */
    private fun countArg(toks: List<Token>, from: Int): Boolean {
        var i = from
        while (i < toks.size && toks[i].text !in setOf(",", ")", "(")) i++
        val l = toks.getOrNull(i - 1) ?: return false
        return l.type == T.NUMBER || l.text == "size" || l.text == "count"
    }

    private fun xmlProblems(path: String, s: String): ArrayList<Problem> {
        val out = ArrayList<Problem>()
        val st = ArrayList<Pair<String, Int>>()
        val clean = Regex("<!--.*?-->|<!\\[CDATA\\[.*?\\]\\]>", RegexOption.DOT_MATCHES_ALL).replace(s) { " ".repeat(it.value.length) }
        fun add(a: Int, m: String, n: String) { out.add(Problem(path, a, minOf(a + 1, s.length), Editing.lineOf(s, a), m, Severity.ERROR, null, Kind.XML, n)) }
        for (m in Regex("<(/?)([\\w:.\\-]+)((?:[^<>\"]|\"[^\"]*\")*?)(/?)>").findAll(clean)) {
            val n = m.groupValues[2]
            if (m.groupValues[1] == "/") { if (st.lastOrNull()?.first == n) st.removeAt(st.size - 1) else { add(m.range.first, "</$n> não corresponde a ${st.lastOrNull()?.let { "<${it.first}>" } ?: "nenhum elemento aberto"}", st.lastOrNull()?.first ?: ""); return out } }
            else if (m.groupValues[4] != "/") st.add(n to m.range.first)
        }
        st.forEach { add(it.second, "<${it.first}> por fechar", it.first) }
        return out
    }

    /** As ações da 💡 para a posição ou seleção dada, além das correções de erros. */
    fun intentions(path: String, text: String, from: Int, to: Int, files: Map<String, String>): List<Intention> = Intentions(path, text, from, to, files, symbols()).find()

    /** Funções de extensão conhecidas: só estas fazem sentido importar depois de um ponto. */
    fun extension(n: String) = n in EXT || n in UNITS || symbols().any { it.name == n && it.depth == 0 && it.kind == "fun" }

    // ---- navegação e pesquisa ----

    fun wordAt(s: String, i: Int): Pair<Int, Int>? {
        var a = i.coerceIn(0, s.length); var b = a
        while (a > 0 && (s[a - 1].isLetterOrDigit() || s[a - 1] == '_')) a--
        while (b < s.length && (s[b].isLetterOrDigit() || s[b] == '_')) b++
        return if (a < b) a to b else null
    }
    fun definitions(name: String): List<Symbol> = symbols().filter { it.name == name }

    fun usages(files: Map<String, String>, name: String): List<Hit> = files.filterKeys { it.endsWith(".kt") || it.endsWith(".kts") }.flatMap { (p, s) ->
        occurrences(s, name).map { Hit(p, it, it + name.length, Editing.lineOf(s, it), s.substring(Editing.lineStart(s, it), Editing.lineEnd(s, it)).trim()) }
    }
    /** Ocorrências como identificador, incluindo as que estão em templates de strings, mas não em texto ou comentários. */
    private fun occurrences(s: String, name: String): List<Int> {
        val out = ArrayList<Int>()
        for (t in Lexer.lex(s)) when (t.type) {
            T.IDENT -> if (t.text == name) out.add(t.start)
            T.ANNOTATION -> if (t.text.drop(1) == name) out.add(t.start + 1)
            T.STRING -> {
                var i = t.start
                while (i < t.end - 1) {
                    if (s[i] == '\\') { i += 2; continue }
                    if (s.startsWith("\${", i)) {
                        val e = Lexer.templateEnd(s, i); if (e < 0) break
                        occurrences(s.substring(i + 2, e - 1), name).forEach { out.add(i + 2 + it) }; i = e
                    } else { if (s.startsWith("$$name", i) && s.getOrNull(i + 1 + name.length)?.let { it.isLetterOrDigit() || it == '_' } != true) out.add(i + 1); i++ }
                }
            }
            else -> {}
        }
        return out
    }
    fun rename(files: Map<String, String>, old: String, new: String): Map<String, String> {
        require(Regex("[A-Za-z_]\\w*").matches(new) && new !in Lexer.KEYWORDS) { "Nome inválido" }
        val r = HashMap<String, String>()
        usages(files, old).groupBy { it.file }.forEach { (f, hs) ->
            val sb = StringBuilder(files[f]!!)
            hs.sortedByDescending { it.start }.forEach { sb.replace(it.start, it.end, new) }
            r[f] = sb.toString()
        }
        return r
    }
    fun search(files: Map<String, String>, q: String, regex: Boolean, case: Boolean, limit: Int = 500): List<Hit> {
        if (q.isEmpty()) return emptyList()
        val r = try { Regex(if (regex) q else Regex.escape(q), if (case) emptySet() else setOf(RegexOption.IGNORE_CASE)) } catch (_: Exception) { return emptyList() }
        return files.asSequence().flatMap { (p, s) ->
            r.findAll(s).filter { it.value.isNotEmpty() }.map { m -> Hit(p, m.range.first, m.range.last + 1, Editing.lineOf(s, m.range.first), s.substring(Editing.lineStart(s, m.range.first), Editing.lineEnd(s, m.range.first)).trim()) }
        }.take(limit).toList()
    }

    // ---- autocompletar ----

    fun complete(path: String, s: String, at: Int): List<Completion> {
        if (!path.endsWith(".kt") && !path.endsWith(".kts")) return emptyList()
        templateAt(s, at)?.let { return variables(s, at, it) }
        val tok = Lexer.lex(s.substring(0, at), true).dropLast(1).lastOrNull()
        if (tok != null && tok.end == at && (tok.type == T.COMMENT || tok.type == T.STRING || tok.type == T.NUMBER)) return emptyList()
        var a = at
        while (a > 0 && (s[a - 1].isLetterOrDigit() || s[a - 1] == '_')) a--
        val pre = s.substring(a, at)
        val dot = a > 0 && s[a - 1] == '.'
        if (!dot && pre.isEmpty()) return emptyList()
        val out = ArrayList<Completion>()
        fun lib(label: String): Completion {
            val n = label.substringBefore('(').substringBefore(' ').replace("|", "")
            return Completion(n, "", if ('|' in label) label else "$label|", Library.importOf(n))
        }
        val syms = symbols()
        if (dot) {
            val recv = receiver(s, a - 1)
            val last = recv.substringAfterLast('.')
            when {
                recv == "Modifier" || Regex("Modifier\\b").containsMatchIn(chain(s, a - 1)) || last == "modifier" -> Library.MODIFIERS.forEach { out.add(lib(it)) }
                last.toIntOrNull() != null || last.endsWith("f") && last.dropLast(1).toFloatOrNull() != null -> listOf("dp", "sp", "em").forEach { out.add(Completion(it, "unidade", "$it|", Library.importOf(it))) }
                recv.startsWith("Icons.AutoMirrored.") -> Library.AUTO_MIRRORED.forEach { out.add(Completion(it, "ícone", "$it|", "androidx.compose.material.icons.${recv.removePrefix("Icons.").lowercase()}.$it")) }
                recv == "Icons.AutoMirrored" -> listOf("Filled", "Outlined").forEach { out.add(Completion(it, "", "$it.|")) }
                recv.startsWith("Icons.") -> Library.ICONS.forEach { out.add(Completion(it, "ícone", "$it|", "androidx.compose.material.icons.${recv.removePrefix("Icons.").replace("Default", "Filled").lowercase()}.$it")) }
                Library.MEMBERS.containsKey(last) -> Library.MEMBERS[last]!!.forEach { val c = lib(it); out.add(Completion(c.label, last, c.insert)) }
                else -> {
                    val cls = classOf(last, s, syms)
                    if (cls != null) members(cls).forEach { out.add(it) } else COMMON.forEach { out.add(Completion(it.substringBefore('(').substringBefore(' '), "", it)) }
                }
            }
        } else {
            CallSite.at(s, a, at)?.let { call -> call.missing(versions(call, syms)).forEach { out.add(Completion(it.name + " =", "", it.name + " = |", null, "arg", it.type)) } }
            Library.LIVE.forEach { (k, v) -> if (k.startsWith(pre)) out.add(Completion(k, v.first, v.second)) }
            Lexer.lex(s).filter { it.type == T.IDENT && it.text.length > 2 && at !in it.start..it.end }.map { it.text }.distinct().filter { n -> n !in Library.importable && syms.none { it.name == n } }.forEach { out.add(Completion(it, "", "$it|")) }
            val pkg = cache[path]?.file?.pkg
            syms.filter { it.depth == 0 }.forEach {
                val callable = it.kind in setOf("fun", "composable", "class") && it.detail.isNotEmpty()
                out.add(Completion(it.name, it.kind + " " + it.detail, it.name + if (!callable) "|" else if (it.detail == "()") "()|" else "(|)", if (it.pkg != pkg && it.pkg.isNotEmpty()) it.pkg + "." + it.name else null))
            }
            Library.importable.forEach { n ->
                if (n in EXT || n in UNITS) return@forEach
                val fq = Library.importOf(n)!!
                val sn = Library.SNIPPETS[n]
                out.add(Completion(n, fq.substringBeforeLast('.'), sn ?: if (n in Library.COMPOSABLES || n[0].isLowerCase() || n in Library.VALUES) "$n(|)" else "$n|", fq))
            }
            (Lexer.KEYWORDS + setOf("private", "data", "override", "suspend", "import", "by", "enum", "sealed")).forEach { out.add(Completion(it, "palavra-chave", "$it |")) }
        }
        val ind = s.substring(Editing.lineStart(s, a), a).takeWhile { it == ' ' }
        return out.mapNotNull { c -> score(c.label, pre)?.let { it to c } }.sortedWith(compareBy({ it.first }, { it.second.kind != "arg" }, { it.second.label.length }, { it.second.label })).map { it.second }
            .distinctBy { it.label to it.import }.filter { it.label != pre || it.insert.trimEnd('|') != pre || it.import != null }.take(30)
            .map { Completion(it.label, it.detail, it.insert.replace("\n", "\n$ind"), it.import, it.kind, it.type) }
    }

    /** As versões da função chamada: primeiro as do projeto, que o texto já tem em dia, e depois as das bibliotecas. */
    private fun versions(c: CallSite, syms: List<Symbol>): List<List<Parameter>> = syms.filter { it.name == c.name && it.detail.startsWith("(") }.map { Signatures.split(it.detail) }.ifEmpty { signatures.versions(c) }

    /**
     * Os nomes dos parâmetros que faltam, logo a seguir a uma vírgula: primeiro os obrigatórios. [known] são as versões da função
     * segundo o compilador; sem elas, o que o texto e o índice dizem. Vazia se o cursor não estiver a seguir a uma vírgula de uma chamada.
     */
    fun missing(s: String, at: Int, known: List<List<Parameter>>? = null): List<Completion> {
        if (!Editing.afterComma(s, at)) return emptyList()
        val c = CallSite.at(s, at, at) ?: return emptyList()
        // um argumento com nome antes de outro sem nome não compila: os nomes ficam só na barra dos parâmetros
        if (c.follows == CallSite.Next.PLAIN) return emptyList()
        val lead = if (s[at - 1] == ',') " " else ""
        val tail = if (c.follows == null) "" else if (s.getOrNull(at)?.isWhitespace() == true) "," else ", "
        return c.missing(known ?: versions(c, symbols())).sortedBy { it.optional }.map { p ->
            val value = if (lambda(p.type)) "{ | }" else "|"
            Completion(p.name + " =", if (p.optional) "" else "*", lead + p.name + " = " + value + tail, null, "arg", p.type)
        }
    }

    /** A lista da letra anterior, só com o que ainda serve à palavra [word] e pela ordem que tinha. */
    fun narrow(list: List<Completion>, word: String): List<Completion> = list.mapNotNull { c -> score(c.label, word)?.let { it to c } }.sortedBy { it.first }.map { it.second }

    /** Início do nome em `"…$nome"`, se o cursor estiver a escrevê-lo dentro de uma string. */
    private fun templateAt(s: String, at: Int): Int? {
        var a = at
        while (a > 0 && (s[a - 1].isLetterOrDigit() || s[a - 1] == '_')) a--
        if (a == 0 || s[a - 1] != '$' || a > 1 && s[a - 2] == '\\') return null
        val t = Lexer.lex(s.substring(0, at), true).dropLast(1).lastOrNull() ?: return null
        return if (t.type == T.STRING && t.end >= at) a else null
    }
    /** Variáveis e parâmetros declarados antes do cursor, do mais próximo para o mais distante. */
    private fun variables(s: String, at: Int, from: Int): List<Completion> {
        val pre = s.substring(from, at)
        val glue = s.getOrNull(at)?.let { it.isLetterOrDigit() || it == '_' } == true
        val names = LinkedHashMap<String, String>()
        Regex("\\b(?:val|var)\\s+(\\w+)(?:\\s*:\\s*([\\w<>?.]+))?|[(,]\\s*(?:val |var )?(\\w+)\\s*:\\s*([\\w<>?.]+)|[{,]\\s*(\\w+)\\s*(?:,\\s*\\w+\\s*)*->").findAll(s.substring(0, from)).toList().asReversed().forEach { m ->
            val n = m.groupValues[1].ifEmpty { m.groupValues[3] }.ifEmpty { m.groupValues[5] }
            if (n !in Lexer.KEYWORDS) names.putIfAbsent(n, m.groupValues[2].ifEmpty { m.groupValues[4] })
        }
        symbols().filter { it.kind == "val" && it.depth == 0 }.forEach { names.putIfAbsent(it.name, it.detail) }
        return names.mapNotNull { (n, t) -> score(n, pre)?.let { it to Completion(n, t, if (glue) "{$n}|" else "$n|", null, "var", t) } }.sortedBy { it.first }.map { it.second }.take(30)
    }

    fun apply(s: String, at: Int, c: Completion): Edit {
        if (c.start >= 0) return XmlAssist.apply(s, at, c)
        var a = at
        while (a > 0 && (s[a - 1].isLetterOrDigit() || s[a - 1] == '_')) a--
        val cur = c.insert.indexOf('|').let { if (it < 0) c.insert.length else it }
        var ins = c.insert.replaceFirst("|", "")
        var end = at
        if (ins.contains('(') && s.getOrNull(at) == '(') { ins = ins.substringBefore('('); }
        val t = s.substring(0, a) + ins + s.substring(end)
        val pos = a + minOf(cur, ins.length)
        if (c.import == null) return Edit(t, pos)
        val r = Editing.addImport(t, c.import)
        return Edit(r, pos + (r.length - t.length))
    }

    /**
     * A linha da lista que fica realçada, que é a que Enter aceita, ou -1 se Enter deve só mudar de linha: com a palavra já completa
     * ou ao dar um nome novo, aceitar a primeira sugestão estragava o que se escreveu.
     */
    fun pick(s: String, at: Int, list: List<Completion>): Int {
        val first = list.firstOrNull() ?: return -1
        fun changes(c: Completion) = apply(s, at, c).text != s
        if (first.start >= 0) {
            if (first.start > at) return -1
            val typed = s.substring(first.start, at)
            // depois de um espaço a lista aparece sozinha: Enter continua a servir para pôr o atributo na linha seguinte
            if (typed.isEmpty() && s.getOrNull(at - 1)?.isWhitespace() != false) return -1
            val i = list.indexOfFirst { it.label == typed }.let { if (it >= 0) it else list.indexOfFirst { c -> fits(c.label, typed) } }.coerceAtLeast(0)
            return if (changes(list[i])) i else -1
        }
        var a = at
        while (a > 0 && (s[a - 1].isLetterOrDigit() || s[a - 1] == '_')) a--
        val word = s.substring(a, at)
        // a lista dos parâmetros em falta aparece sozinha: Enter continua a servir para pôr o argumento na linha seguinte
        if (word.isEmpty()) return if (first.kind == "arg") -1 else 0
        val before = s.substring(Editing.lineStart(s, a), a).trimEnd()
        if (NAMING.containsMatchIn(before)) return -1
        val exact = list.filter { it.label == word }
        if (exact.isNotEmpty()) {
            if (word in Lexer.KEYWORDS || exact.any { it.detail == "palavra-chave" || !changes(it) }) return -1
            return if (exact.first().import != null || !before.endsWith(":")) list.indexOf(exact.first()) else -1
        }
        // um nome que já existe está completo, mesmo que haja outros mais compridos
        if (word in Lexer.KEYWORDS || known(s, a, word)) return -1
        // a lista pode ser ainda a da letra anterior
        return list.indexOfFirst { fits(it.label, word) }.let { if (it >= 0 && changes(list[it])) it else -1 }
    }

    /**
     * [word], escrita em [a], já é o nome de alguma coisa que se pode usar ali? Não basta aparecer no ficheiro: `text` está em
     * `import androidx.compose.ui.text.TextStyle` e em `Text(text = …)`, e quem o escreve quer quase sempre a sugestão.
     */
    private fun known(s: String, a: Int, word: String): Boolean {
        val ts = Lexer.lex(s).filter { it.type != T.COMMENT && it.type != T.EOF }
        fun header(t: Token) = s.substring(Editing.lineStart(s, t.start), t.start).trimStart().let { it.startsWith("import ") || it.startsWith("package ") }
        if (s.getOrNull(a - 1) == '.') return symbols().any { it.depth > 0 && it.name == word } || ts.indices.any { i -> ts[i].text == word && ts[i].start != a && ts.getOrNull(i - 1)?.text.let { it == "." || it == "?." } && !header(ts[i]) }
        if (word == "it" || word == "field" || symbols().any { it.depth == 0 && it.name == word }) return true
        val open = ArrayList<String>() // o que está aberto em cada nome, para distinguir um parâmetro de uma variável
        val here = ts.indexOfFirst { it.start >= a }.let { if (it < 0) ts.size else it }
        for (i in 0 until here) {
            val t = ts[i]
            if (t.type == T.OP) { if (t.text in OPENS) open.add(t.text) else if (t.text in CLOSES) open.removeLastOrNull() }
            if (t.text != word || t.type != T.IDENT) continue
            val prev = ts.getOrNull(i - 1)?.text; val next = ts.getOrNull(i + 1)?.text
            if (header(t)) { if (next != "." && prev == ".") return true else continue }
            val inside = open.lastOrNull() == "("
            val declared = prev == "val" || prev == "var" || prev == "fun" || next == ":" || next == "in" && prev == "(" || next == "->" && (prev == "{" || prev == ",") || next == "," && prev == "{" ||
                inside && (next == "," || next == ")") && spread(ts, i)
            if (!declared) continue
            // um parâmetro acaba com o corpo da função; o resto acaba com o bloco onde está
            val param = inside && !spread(ts, i)
            var d = 0; var out = false
            for (j in i + 1 until here) {
                when (ts[j].text) { "{" -> d++; "}" -> { d--; if (d < 0 || param && d == 0) out = true }; "fun", "class", "interface", "object" -> if (param && d == 0) out = true }
                if (out) break
            }
            if (!out) return true
        }
        // o que a classe declara mais abaixo também se pode usar
        var d = 0; var low = 0
        for (i in here until ts.size) {
            if (ts[i].text == "{") d++ else if (ts[i].text == "}") { d--; low = minOf(low, d) }
            if (d < 0 && d == low && ts[i].text == word && ts[i].type == T.IDENT && ts.getOrNull(i - 1)?.text.let { it == "val" || it == "var" || it == "fun" }) return true
        }
        return false
    }
    /** O nome em [i] faz parte de `val (a, b) = …`? */
    private fun spread(ts: List<Token>, i: Int): Boolean { var j = i; while (j > 0 && (ts[j].type == T.IDENT || ts[j].text == ",")) j--; return ts[j].text == "(" && ts.getOrNull(j - 1)?.text.let { it == "val" || it == "var" } }
    private fun fits(l: String, p: String): Boolean { var i = 0; for (c in l) if (i < p.length && c.equals(p[i], true)) i++; return i == p.length }

    private fun score(l: String, p: String): Int? {
        if (l.startsWith(p)) return 0
        if (l.startsWith(p, true)) return 1
        val caps = l.filterIndexed { i, c -> i == 0 || c.isUpperCase() }
        if (p.length > 1 && caps.startsWith(p, true)) return 2
        return if (p.length > 2 && l.contains(p, true)) 3 else null
    }
    private fun receiver(s: String, dot: Int): String {
        var i = dot
        while (i > 0 && (s[i - 1].isLetterOrDigit() || s[i - 1] == '_' || s[i - 1] == '.' && i < dot)) i--
        return s.substring(i, dot).removeSuffix("?")
    }
    /** Texto da cadeia de chamadas antes do ponto, ignorando parênteses equilibrados. */
    private fun chain(s: String, dot: Int): String {
        var i = dot; var d = 0
        while (i > 0) {
            val c = s[i - 1]
            if (c in ")}]") d++ else if (c in "({[") { if (d == 0) break; d-- }
            else if (d == 0 && !(c.isLetterOrDigit() || c in "_." || c.isWhitespace())) break
            i--
        }
        return s.substring(i, dot)
    }
    private fun classOf(v: String, s: String, syms: List<Symbol>): ClassDecl? {
        val t = Regex("\\b${Regex.escape(v)}\\s*(?::\\s*(\\w+)|=\\s*([A-Z]\\w*)\\()").find(s)?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } } ?: v
        if (syms.none { it.name == t }) return null
        return cache.values.flatMap { it.file.decls }.filterIsInstance<ClassDecl>().firstOrNull { it.name == t }
    }
    private fun members(c: ClassDecl): List<Completion> = c.ctor.filter { it.prop }.map { Completion(it.name, it.type, it.name + "|") } +
        c.entries.map { Completion(it.first, c.name, it.first + "|") } +
        c.members.map { m -> when (m) { is FunDecl -> Completion(m.name, "fun", m.name + if (m.params.isEmpty()) "()|" else "(|)"); else -> Completion(m.name, "", m.name + "|") } }

    companion object {
        private val MATCH = mapOf("(" to ")", "[" to "]", "{" to "}")
        /** Usados por operadores e convenções, sem o nome aparecer no código. */
        private val OPERATORS = setOf(
            "getValue", "setValue", "provideDelegate", "invoke", "iterator", "next", "hasNext", "contains", "get", "set", "plus", "minus", "times", "div", "rem", "rangeTo", "rangeUntil",
            "not", "inc", "dec", "unaryPlus", "unaryMinus", "compareTo", "plusAssign", "minusAssign", "timesAssign", "divAssign", "component1", "component2", "component3", "component4", "component5"
        )
        private val UNITS = setOf("dp", "sp", "em")
        private val EXT = setOf(
            "padding", "fillMaxSize", "fillMaxWidth", "fillMaxHeight", "size", "width", "height", "widthIn", "heightIn", "sizeIn", "wrapContentSize", "wrapContentHeight",
            "wrapContentWidth", "aspectRatio", "offset", "systemBarsPadding", "statusBarsPadding", "navigationBarsPadding", "imePadding", "safeDrawingPadding", "defaultMinSize",
            "background", "border", "clickable", "combinedClickable", "horizontalScroll", "verticalScroll", "clip", "alpha", "shadow", "rotate", "scale", "drawBehind", "blur",
            "graphicsLayer", "testTag", "semantics", "animateContentSize", "collectAsState", "collectAsStateWithLifecycle", "launch", "asStateFlow", "update", "currentBackStackEntryAsState"
        )
        private val OPENS = setOf("(", "[", "{")
        private val CLOSES = setOf(")", "]", "}")
        /** `() -> Unit`, `ColumnScope.() -> Unit`, `((Int) -> Unit)?`, mas não `List<() -> Unit>`. */
        private fun lambda(type: String): Boolean {
            val t = if (type.startsWith("(") && type.endsWith(")?")) type.drop(1).dropLast(2) else type
            var d = 0
            for (i in t.indices) when (t[i]) { '(', '<' -> d++; ')' -> d--; '>' -> if (t.getOrNull(i - 1) != '-') d-- else if (d == 0) return true }
            return false
        }
        private val NAMING = Regex("\\b(?:val|var|fun|class|object|interface|typealias|package)$")
        private val COMMON = listOf(
            "let { | }", "also { | }", "apply { | }", "run { | }", "map { | }", "filter { | }", "forEach { | }", "size|", "isEmpty()|", "isNotEmpty()|", "first()|", "last()|",
            "firstOrNull()|", "find { | }", "any { | }", "sortedBy { | }", "joinToString()|", "toString()|", "value|", "copy(|)", "length|", "uppercase()|", "lowercase()|", "trim()|", "add(|)", "remove(|)", "collectAsState()|"
        )
    }
}
