package pt.forja.core

/** Um `(`, `[` ou `{` aberto. [kind]: BODY corpo de função normal, COMPOSABLE corpo de um @Composable, CONTROL if/for/when, CALL lambda de uma chamada, ARG lambda passada por nome. */
class Level(val open: String, val kind: Kind, val label: String) { enum class Kind { BODY, COMPOSABLE, CONTROL, CALL, ARG, OTHER } }

/** Percorre os tokens sabendo sempre o que está aberto à volta. */
object Scopes {
    private val CONTROL = setOf("else", "try", "finally", "do", "->", "if", "for", "while", "when", "catch")
    /** Funções cuja lambda corre durante a composição, apesar de começarem por minúscula. */
    private val INLINE = setOf("item", "items", "itemsIndexed", "stickyHeader", "composable", "setContent", "key", "let", "also", "run", "apply", "with", "forEach", "forEachIndexed", "repeat")

    fun walk(toks: List<Token>, visit: (Int, List<Level>) -> Unit) {
        val stack = ArrayList<Level>()
        var closed = ""
        var pending = false
        var funDepth = -1
        var funComposable = false
        toks.forEachIndexed { i, t ->
            visit(i, stack)
            val prev = toks.getOrNull(i - 1)
            when {
                // num tipo, como `content: @Composable () -> Unit`, a anotação não diz respeito à função
                t.type == T.ANNOTATION -> if (t.text == "@Composable" && stack.lastOrNull()?.open != "(" && prev?.text !in setOf(":", "->", "<", ",", "=")) pending = true
                t.type == T.KEYWORD && t.text == "fun" -> { funDepth = stack.size; funComposable = pending; pending = false }
                t.type == T.KEYWORD && (t.text == "class" || t.text == "val" || t.text == "object") -> pending = false
                t.type != T.OP -> {}
                t.text == "=" && stack.size == funDepth -> funDepth = -1
                t.text == "(" || t.text == "[" -> stack.add(Level(t.text, Level.Kind.OTHER, if (prev != null && (prev.type == T.IDENT || prev.type == T.KEYWORD)) prev.text else ""))
                t.text == "{" -> {
                    val p = prev?.text ?: ""
                    stack.add(when {
                        stack.size == funDepth -> { funDepth = -1; Level("{", if (funComposable) Level.Kind.COMPOSABLE else Level.Kind.BODY, "") }
                        p in CONTROL || p == ")" && closed in CONTROL -> Level("{", Level.Kind.CONTROL, p)
                        p == "=" -> Level("{", if (stack.lastOrNull()?.open == "(") Level.Kind.ARG else Level.Kind.OTHER, toks.getOrNull(i - 2)?.text ?: "")
                        p == ")" -> Level("{", Level.Kind.CALL, closed)
                        prev?.type == T.IDENT -> Level("{", Level.Kind.CALL, p)
                        else -> Level("{", Level.Kind.OTHER, "")
                    })
                }
                t.text == ")" || t.text == "]" || t.text == "}" -> if (stack.isNotEmpty()) closed = stack.removeAt(stack.size - 1).label
            }
        }
    }

    /** Diz se o código neste ponto corre durante a composição, ou seja, se pode chamar outros @Composable. */
    fun composing(stack: List<Level>): Boolean {
        for (l in stack.asReversed()) {
            if (l.open != "{") continue
            when (l.kind) {
                Level.Kind.COMPOSABLE -> return true
                Level.Kind.BODY, Level.Kind.OTHER -> return false
                Level.Kind.CONTROL -> {}
                Level.Kind.ARG -> if (l.label.startsWith("on")) return false
                Level.Kind.CALL -> if (l.label == "setContent") return true else if (l.label !in INLINE && (l.label.firstOrNull()?.isUpperCase() != true || l.label.endsWith("Effect") || l.label == "Canvas")) return false
            }
        }
        return false
    }
    fun composingAt(src: String, pos: Int): Boolean {
        var r = false; var found = false
        val toks = Lexer.lex(src)
        walk(toks) { i, st -> if (!found && toks[i].end > pos) { found = true; r = composing(st) } }
        return r
    }
}

/** Recursos do projeto: o que existe em `res` e onde é usado. */
class ResRef(val type: String, val name: String, val file: String, val start: Int, val end: Int)

/** Inspeções ao projeto inteiro, no espírito do Lint do Android Studio. Correm sem compilar. */
object Inspections {
    private val MARK = Regex("\\b(TODO|FIXME|HACK)\\b")
    private val CHECKED = setOf("string", "color", "drawable", "mipmap", "raw", "font")
    private val NETWORK = setOf("HttpURLConnection", "HttpsURLConnection", "OkHttpClient", "Retrofit", "HttpClient", "WebView", "AsyncImage", "Socket")

    /** Comentários TODO, FIXME e HACK, e chamadas a `TODO()`. */
    fun todos(files: Map<String, String>): List<Hit> = files.entries.sortedBy { it.key }.flatMap { (p, s) ->
        val at = ArrayList<Int>()
        when {
            p.endsWith(".kt") || p.endsWith(".kts") || p.endsWith(".java") -> {
                val toks = Lexer.lex(s, true)
                toks.forEachIndexed { i, t ->
                    if (t.type == T.COMMENT) MARK.findAll(t.text).forEach { at.add(t.start + it.range.first) }
                    else if (t.type == T.IDENT && t.text == "TODO" && toks.getOrNull(i + 1)?.text == "(") at.add(t.start)
                }
            }
            p.endsWith(".xml") -> Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL).findAll(s).forEach { c -> MARK.findAll(c.value).forEach { at.add(c.range.first + it.range.first) } }
        }
        at.distinctBy { Editing.lineOf(s, it) }.map { Hit(p, it, it + 4, Editing.lineOf(s, it), s.substring(it, Editing.lineEnd(s, it)).removeSuffix("-->").removeSuffix("*/").trim()) }
    }

    private fun main(p: String) = "src/main/" in p
    private fun resType(p: String) = p.substringAfter("/res/", "").substringBefore('/').substringBefore('-')

    /** Nomes definidos, por `tipo/nome`, com o ficheiro e a posição. */
    fun defined(files: Map<String, String>, paths: List<String>): Map<String, ResRef> {
        val out = LinkedHashMap<String, ResRef>()
        for (p in paths) {
            val t = resType(p)
            if (t.isEmpty() || !main(p)) continue
            if (t != "values") { val n = p.substringAfterLast('/').substringBefore('.'); out.putIfAbsent("$t/$n", ResRef(t, n, p, 0, 0)) }
            else Regex("<(string|color|dimen|style|bool|integer)\\s[^>]*?name=\"([^\"]+)\"").findAll(files[p] ?: "").forEach { m -> out.putIfAbsent(m.groupValues[1] + "/" + m.groupValues[2], ResRef(m.groupValues[1], m.groupValues[2], p, m.range.first, m.range.last + 1)) }
        }
        return out
    }

    fun used(files: Map<String, String>): List<ResRef> = files.flatMap { (p, s) ->
        when {
            !main(p) -> emptyList()
            p.endsWith(".xml") -> Regex("@(\\w+)/([\\w.]+)").findAll(s).map { ResRef(it.groupValues[1], it.groupValues[2], p, it.range.first, it.range.last + 1) }.toList()
            p.endsWith(".kt") || p.endsWith(".java") -> {
                // `Lexer` guarda `${...}` dentro da string; o que lá está também conta
                val out = ArrayList<ResRef>()
                fun scan(x: String, base: Int) {
                    val k = Lexer.lex(x)
                    for (i in k.indices) {
                        if (k[i].type == T.STRING) { var j = 0; val v = k[i].text; while (j < v.length) if (v.startsWith("\${", j)) { val e = Lexer.templateEnd(v, j); if (e < 0) break; scan(v.substring(j + 2, e - 1), base + k[i].start + j + 2); j = e } else j++ }
                        else if (k[i].text == "R" && k.getOrNull(i - 1)?.text != "." && k.getOrNull(i + 1)?.text == "." && k.getOrNull(i + 3)?.text == "." && k.getOrNull(i + 4)?.type == T.IDENT)
                            out.add(ResRef(k[i + 2].text, k[i + 4].text, p, base + k[i].start, base + k[i + 4].end))
                    }
                }
                scan(s, 0); out
            }
            else -> emptyList()
        }
    }

    fun run(files: Map<String, String>, paths: List<String>): List<Problem> {
        val out = ArrayList<Problem>()
        fun add(p: String, a: Int, b: Int, m: String, s: Severity = Severity.WARNING) { out.add(Problem(p, a, b, Editing.lineOf(files[p] ?: "", a), m, s)) }
        val kt = files.filterKeys { it.endsWith(".kt") && main(it) }
        val manifestPath = files.keys.firstOrNull { it.endsWith("src/main/AndroidManifest.xml") }
        val granted = manifestPath?.let { AppConfig.permissions(files[it]!!) } ?: emptySet()

        for ((p, s) in kt) code(p, s) { a, b, m -> add(p, a, b, m) }

        for ((p, s) in kt) {
            val k = Lexer.lex(s)
            if (manifestPath != null && "INTERNET" !in granted) k.firstOrNull { it.type == T.IDENT && it.text in NETWORK }?.let { add(p, it.start, it.end, "${it.text} precisa da permissão INTERNET no manifesto") }
            k.forEachIndexed { i, t -> if (t.text == "permission" && k.getOrNull(i - 2)?.text == "Manifest") k.getOrNull(i + 2)?.let { n -> if (manifestPath != null && n.text !in granted) add(p, n.start, n.end, "A permissão ${n.text} não está declarada no manifesto") } }
        }

        val def = defined(files, paths)
        val foreign = kt.filterValues { s -> Regex("(?m)^import\\s+[\\w.]+\\.R$").findAll(s).any { it.value.removePrefix("import").trim().removeSuffix(".R") != AppConfig.namespace(files) } }.keys
        val uses = used(files)
        val styles = def.keys.filter { it.startsWith("style/") }.map { it.replace('.', '_') }
        for (u in uses) if (u.type in CHECKED && u.file !in foreign && "${u.type}/${u.name}" !in def) add(u.file, u.start, u.end, "O recurso ${u.type}/${u.name} não existe", Severity.ERROR)
        val seen = uses.map { "${it.type}/${it.name}" }.toSet() + styles
        for ((k, d) in def) if (d.type in CHECKED && k !in seen) add(d.file, d.start, d.end, "${d.type}/${d.name} não é usado")

        if (manifestPath != null) {
            val m = files[manifestPath]!!; val ns = AppConfig.namespace(files)
            for (a in Regex("<(activity|service|receiver|provider|application)\\b[^>]*?android:name=\"([^\"]+)\"").findAll(m)) {
                val n = a.groupValues[2]
                if (!n.startsWith(".") && (ns == null || !n.startsWith("$ns."))) continue
                val simple = n.substringAfterLast('.')
                if (files.none { (p, s) -> (p.endsWith(".kt") || p.endsWith(".java")) && Regex("\\b(class|object)\\s+${Regex.escape(simple)}\\b").containsMatchIn(s) }) { val g = a.groups[2]!!.range; add(manifestPath, g.first, g.last + 1, "A classe $n não existe no projeto", Severity.ERROR) }
            }
        }
        return out.sortedWith(compareBy({ it.severity }, { it.file }, { it.start }))
    }

    /** Erros típicos de Compose que compilam mas falham ao correr. */
    private fun code(p: String, s: String, add: (Int, Int, String) -> Unit) {
        val k = Lexer.lex(s)
        Scopes.walk(k) { i, st ->
            val t = k[i]
            val next = k.getOrNull(i + 1)?.text
            if (t.type != T.IDENT) return@walk
            val called = next == "(" || next == "{"
            when {
                t.text == "GlobalScope" && next == "." -> add(t.start, t.end, "GlobalScope não para com o ecrã. Usa viewModelScope ou rememberCoroutineScope")
                !called && next != "<" -> {}
                (Regex("mutable\\w*StateOf|derivedStateOf|mutableState(List|Map)Of").matches(t.text)) && Scopes.composing(st) -> add(t.start, t.end, "${t.text} sem remember: o valor perde-se em cada recomposição")
                (t.text == "runBlocking" || t.text == "sleep" && k.getOrNull(i - 2)?.text == "Thread") && Scopes.composing(st) -> add(t.start, t.end, "${t.text} bloqueia o ecrã. Usa LaunchedEffect com delay")
                t.text == "items" && next == "(" && st.any { it.label.startsWith("Lazy") } -> {
                    var d = 0; var j = i + 1; var key = false
                    while (j < k.size) { val x = k[j].text; if (x in "([{" && x.isNotEmpty()) d++ else if (x in ")]}" && x.isNotEmpty()) { if (--d == 0) break } else if (d == 1 && x == "key") key = true; j++ }
                    val last = k.getOrNull(j - 1)
                    val first = k.getOrNull(i + 2)
                    if (!key && first?.type != T.NUMBER && first?.text != "count" && last?.text != "size" && last?.text != "count") add(t.start, t.end, "items sem key: ao mudar a lista, o estado de cada linha pode trocar-se")
                }
            }
            // `@Composable fun nome() {` sem tipo de retorno desenha ecrã, e por convenção começa por maiúscula
            if (k.getOrNull(i - 1)?.text == "fun" && next == "(" && t.text[0].isLowerCase()) {
                var b = i - 2
                while (b >= 0 && k[b].text in setOf("private", "internal", "public", "override", "inline")) b--
                if (k.getOrNull(b)?.text == "@Composable") {
                    var d = 0; var j = i + 1
                    while (j < k.size) { if (k[j].text == "(") d++ else if (k[j].text == ")" && --d == 0) break; j++ }
                    if (k.getOrNull(j + 1)?.text == "{") add(t.start, t.end, "Um @Composable que desenha deve começar por maiúscula: ${t.text.replaceFirstChar { it.uppercase() }}")
                }
            }
        }
    }
}
