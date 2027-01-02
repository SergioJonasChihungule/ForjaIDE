package pt.forja.core

/** Um pedaço de documentação tal como se mostra. */
class DocBlock(val kind: Kind, val text: String) { enum class Kind { TEXT, HEAD, ITEM, CODE } }
/** Parte de uma linha. [link] é um endereço da Internet. */
class DocRun(val text: String, val code: Boolean = false, val bold: Boolean = false, val italic: Boolean = false, val link: String? = null)

/** A documentação de uma função, separada por secções. */
class Doc(val about: List<DocBlock>, val params: List<Pair<String, String>>, val returns: String?, val throws: List<Pair<String, String>>, val deprecated: String?, val see: List<String>) {
    val empty get() = about.isEmpty() && params.isEmpty() && returns == null && throws.isEmpty() && deprecated == null
}

/** Lê KDoc e Javadoc. O Javadoc passa primeiro a Markdown ([fromJava]); daí em diante é tudo igual. */
object Docs {
    private val TAG = Regex("^\\s*@(\\w+)\\s*(.*)$")

    /** O texto de um comentário, sem as barras nem os asteriscos. */
    fun clean(comment: String): String {
        val s = comment.replace("\r\n", "\n").trim().removePrefix("/**").removeSuffix("*/")
        return s.lines().mapIndexed { i, l -> if (i == 0) l.trim() else l.trimStart().let { if (it.startsWith("*")) it.drop(1).removePrefix(" ") else it }.trimEnd() }.joinToString("\n").trim('\n', ' ')
    }

    /** As linhas de [text] juntas à secção a que pertencem: a primeira não tem nome. Um `@` dentro de código não abre secção. */
    private fun sections(text: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, StringBuilder>>(); out.add("" to StringBuilder())
        var code = false
        for (l in text.lines()) {
            if (l.trimStart().startsWith("```")) code = !code
            val m = if (code) null else TAG.find(l)
            if (m != null) out.add(m.groupValues[1] to StringBuilder(m.groupValues[2])) else out.last().second.append('\n').append(l)
        }
        return out.map { it.first to it.second.toString().trim() }
    }
    private fun named(s: String): Pair<String, String> { val m = Regex("^\\[?([\\w.<>]+)]?\\s*([\\s\\S]*)$").find(s) ?: return "" to s; return m.groupValues[1] to flat(m.groupValues[2].trim().removePrefix("- ").removePrefix(": ")) }
    private fun flat(s: String) = s.replace(Regex("\\s*\\n\\s*"), " ").trim()

    fun parse(text: String): Doc {
        val all = sections(text)
        fun of(vararg n: String) = all.filter { it.first in n && it.second.isNotEmpty() }.map { it.second }
        return Doc(
            blocks((of("") + of("constructor")).joinToString("\n\n")), of("param", "property").map(::named).filter { it.second.isNotEmpty() }.distinctBy { it.first },
            of("return", "returns").firstOrNull()?.let(::flat), of("throws", "exception").map(::named), of("deprecated").firstOrNull()?.let(::flat), of("see").map { flat(it).removeSurrounding("[", "]") }
        )
    }
    /** O que a documentação de uma classe diz de uma das suas propriedades. */
    fun property(text: String, name: String): String? = sections(text).filter { it.first == "property" || it.first == "param" }.sortedBy { it.first != "property" }.map { named(it.second) }.firstOrNull { it.first == name }?.second?.ifEmpty { null }

    fun blocks(text: String): List<DocBlock> {
        val out = ArrayList<DocBlock>(); val now = StringBuilder(); var kind = DocBlock.Kind.TEXT
        fun end() { val t = now.toString().trim(); if (t.isNotEmpty()) out.add(DocBlock(kind, t)); now.clear(); kind = DocBlock.Kind.TEXT }
        var code: StringBuilder? = null
        for (l in text.lines()) {
            val t = l.trim()
            val c = code
            if (c != null) { if (t.startsWith("```")) { out.add(DocBlock(DocBlock.Kind.CODE, c.toString().trimEnd().trim('\n').trimIndent())); code = null } else c.append(l).append('\n'); continue }
            val item = Regex("^(?:[-*+•]|\\d+[.)])\\s+(.*)$").find(t)
            when {
                t.startsWith("```") -> { end(); code = StringBuilder() }
                t.isEmpty() -> end()
                t.startsWith("#") -> { end(); out.add(DocBlock(DocBlock.Kind.HEAD, t.trimStart('#').trim())) }
                // as imagens não se mostram
                t.startsWith("![") -> end()
                item != null -> { end(); kind = DocBlock.Kind.ITEM; now.append(item.groupValues[1]) }
                else -> { if (now.isNotEmpty()) now.append(' '); now.append(t) }
            }
        }
        code?.let { if (it.isNotBlank()) out.add(DocBlock(DocBlock.Kind.CODE, it.toString().trimEnd())) }
        end()
        return out
    }

    private val INLINE = Regex("(`+)(.+?)\\1|\\*\\*(.+?)\\*\\*|(?<![\\w*])\\*([^*\\s][^*]*?)\\*(?![\\w*])|(?<!\\w)_([^_\\s][^_]*?)_(?!\\w)|\\[([^\\]]+)]\\(([^)\\s]+)\\)|\\[([^\\]]+)]\\[([^\\]]*)]|\\[([\\w.#()@,<>? ]+)]|(https?://[^\\s)>]+[^\\s)>.,;])")
    fun inline(text: String): List<DocRun> {
        val out = ArrayList<DocRun>(); var at = 0
        fun plain(s: String) { if (s.isNotEmpty()) out.add(DocRun(s.replace(Regex("\\\\([*_`\\[\\]])"), "$1"))) }
        fun ref(s: String) = s.substringAfterLast('#').substringAfterLast('.').ifEmpty { s }
        for (m in INLINE.findAll(text)) {
            plain(text.substring(at, m.range.first)); at = m.range.last + 1
            val g = m.groupValues
            out.add(when {
                g[2].isNotEmpty() -> DocRun(g[2], code = true)
                g[3].isNotEmpty() -> DocRun(g[3].replace("`", ""), bold = true)
                g[4].isNotEmpty() || g[5].isNotEmpty() -> DocRun(g[4] + g[5], italic = true)
                g[6].isNotEmpty() -> if (g[7].startsWith("http")) DocRun(g[6].replace("`", ""), link = g[7]) else DocRun(g[6].replace("`", ""))
                g[8].isNotEmpty() -> DocRun(g[8].replace("`", ""), code = Regex("[\\w.]+").matches(g[8]))
                g[10].isNotEmpty() -> DocRun(ref(g[10]), code = true)
                else -> DocRun(g[11], link = g[11])
            })
        }
        plain(text.substring(at))
        return out
    }

    private val ENTITIES = mapOf("lt" to "<", "gt" to ">", "amp" to "&", "quot" to "\"", "apos" to "'", "nbsp" to " ", "mdash" to "—", "ndash" to "–", "hellip" to "…", "rarr" to "→", "larr" to "←", "times" to "×", "le" to "≤", "ge" to "≥", "copy" to "©", "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’", "deg" to "°", "minus" to "−", "ne" to "≠", "infin" to "∞", "pi" to "π", "middot" to "·", "bull" to "•")
    private fun entities(s: String) = if ('&' !in s) s else Regex("&(#x?)?(\\w+);").replace(s) { m ->
        val (n, v) = m.destructured
        (if (n.isEmpty()) ENTITIES[v] else v.toIntOrNull(if (n == "#x") 16 else 10)?.takeIf { it in 1..0xFFFF }?.toChar()?.toString()) ?: m.value
    }
    /** Javadoc limpo (sem asteriscos) para Markdown. */
    fun fromJava(text: String): String {
        // o código fica de lado, para o resto não lhe mexer
        val kept = ArrayList<String>()
        fun keep(s: String): String { kept.add(s); return "\u0001${kept.size - 1}\u0001" }
        var s = braces(text) { tag, v ->
            when (tag) {
                "code", "literal" -> if ('\n' in v) v else if (tag == "code") keep("`" + v.trim().replace("`", "'") + "`") else keep(v)
                "link", "linkplain" -> {
                    // {@link View#setTag(int, Object) o nome}: o espaço dentro dos parênteses não separa nada
                    val t = flat(v); var d = 0; val sp = t.indices.firstOrNull { i -> if (t[i] == '(') d++ else if (t[i] == ')') d--; t[i] == ' ' && d == 0 }
                    val label = if (sp == null) t.removePrefix("#").replace('#', '.').replace(Regex("\\(.*\\)"), "()").let { x -> if (x.startsWith("android.") || x.startsWith("java.")) x.split('.').dropWhile { it.firstOrNull()?.isLowerCase() == true }.joinToString(".").ifEmpty { x } else x } else t.substring(sp + 1).trim()
                    if (tag == "link") keep("`" + label.replace("`", "'") + "`") else label
                }
                "value" -> keep("`" + v.trim().ifEmpty { "valor" } + "`")
                "docRoot", "inheritDoc", "more", "sample", "systemProperty" -> ""
                else -> v
            }
        }
        s = Regex("(?is)<!--.*?-->").replace(s, "")
        s = Regex("(?is)<pre[^>]*>(.*?)</pre>").replace(s) { m -> "\n\n" + keep("```\n" + entities(Regex("(?s)<[a-zA-Z/][^>]*>").replace(unkeep(m.groupValues[1], kept).replace("`", ""), "")).trim('\n').trimEnd() + "\n```") + "\n\n" }
        s = Regex("(?is)<(code|tt)>(.*?)</\\1>").replace(s) { m -> keep("`" + entities(flat(Regex("<[^>]*>").replace(unkeep(m.groupValues[2], kept).replace("`", ""), ""))) + "`") }
        s = Regex("(?is)<a\\s[^>]*href\\s*=\\s*[\"']?([^\"'>\\s]*)[^>]*>(.*?)</a>").replace(s) { m -> if (m.groupValues[1].startsWith("http")) "[" + flat(m.groupValues[2]) + "](" + m.groupValues[1] + ")" else m.groupValues[2] }
        s = Regex("(?is)<(b|strong)>\\s*(.*?)\\s*</\\1>").replace(s) { m -> "**" + flat(m.groupValues[2]) + "**" }
        s = Regex("(?is)<(i|em|var)>\\s*(.*?)\\s*</\\1>").replace(s) { m -> "*" + flat(m.groupValues[2]) + "*" }
        s = Regex("(?is)<h\\d[^>]*>(.*?)</h\\d>").replace(s) { m -> "\n\n# " + flat(Regex("<[^>]*>").replace(m.groupValues[1], "")) + "\n\n" }
        s = Regex("(?i)\\s*<li[^>]*>\\s*").replace(s, "\n\n- ")
        s = Regex("(?i)</?(p|div|ul|ol|dl|dt|dd|table|tr|thead|tbody|blockquote|br|hr|section|aside)\\b[^>]*>").replace(s, "\n\n")
        s = Regex("(?i)</t[dh]>\\s*<t[dh][^>]*>").replace(s, " · ")
        s = Regex("</?[a-zA-Z][^>\\n]*>").replace(s, "")
        return unkeep(entities(s), kept).replace(Regex("[ \\t]+\\n"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()
    }
    private fun unkeep(s: String, kept: List<String>): String { var r = s; repeat(3) { r = Regex("\u0001(\\d+)\u0001").replace(r) { kept[it.groupValues[1].toInt()] } }; return r }
    /** Substitui cada `{@nome valor}`, contando as chavetas que o valor tenha. */
    private fun braces(s: String, f: (String, String) -> String): String {
        val b = StringBuilder(); var i = 0
        while (i < s.length) {
            if (!s.startsWith("{@", i)) { b.append(s[i++]); continue }
            var d = 0; var j = i
            while (j < s.length) { if (s[j] == '{') d++ else if (s[j] == '}' && --d == 0) break; j++ }
            if (j >= s.length) { b.append(s, i, s.length); break }
            val body = s.substring(i + 2, j); val n = body.takeWhile { it.isLetter() }
            b.append(f(n, body.drop(n.length).removePrefix(" ").let { if (n == "code") it else braces(it, f) })); i = j + 1
        }
        return b.toString()
    }

    /** Corta um texto comprido no fim de um parágrafo, sem perder os parâmetros e o resto que vem depois. */
    fun shorten(text: String, max: Int): String {
        val first = Regex("(?m)^\\s*@\\w+").find(text)?.range?.first ?: text.length
        if (first <= max) return text
        var cut = text.lastIndexOf("\n\n", max).let { if (it < max / 3) max else it }
        // nunca no meio de código
        if (Regex("(?m)^```").findAll(text.substring(0, cut)).count() % 2 == 1) cut = text.lastIndexOf("\n```", cut).coerceAtLeast(0)
        return text.substring(0, cut).trimEnd() + "\n\n…\n\n" + text.substring(first)
    }

    /**
     * O nome de função em que se tocou: uma chamada, `Column { }`, `::nome` ou a própria declaração. Devolve onde começa e acaba,
     * ou null se não for uma função. Serve só para não incomodar quem toca numa variável; quem decide é o compilador.
     */
    fun functionAt(s: String, at: Int): IntRange? {
        fun part(c: Char?) = c != null && (c.isLetterOrDigit() || c == '_')
        var a = at.coerceIn(0, s.length); while (part(s.getOrNull(a - 1))) a--
        var b = at.coerceIn(0, s.length); while (part(s.getOrNull(b))) b++
        if (a == b || s[a].isDigit() || s.substring(a, b) in Lexer.KEYWORDS) return null
        val t = Lexer.lex(s.substring(0, minOf(s.length, b + 1)), true).lastOrNull { it.type != T.EOF && it.start <= a }
        if (t?.type == T.COMMENT && t.end > a) return null
        // num texto, só dentro de ${ }
        if (t?.type == T.STRING && t.end > a) { val o = s.lastIndexOf("\${", a); if (o < t.start || s.indexOf('}', o) in 0 until a) return null }
        val line = s.substring(Editing.lineStart(s, a), a)
        if (Regex("^\\s*(?:import|package)\\b").containsMatchIn(line)) return null
        val found = a until b
        if (Regex("\\bfun\\s+(?:<[^>]*>\\s*)?(?:[\\w.<>?, ]+\\.)?$").containsMatchIn(line) || line.endsWith("::")) return found
        if (Regex("\\b(?:class|interface|object|val|var|typealias)\\s+$").containsMatchIn(line)) return null
        var i = b
        if (s.getOrNull(i) == '<') { var d = 0; while (i < s.length && s[i] != '\n') { if (s[i] == '<') d++ else if (s[i] == '>' && s[i - 1] != '-' && --d == 0) break; i++ }; i++ }
        if (s.getOrNull(i) == '(') return found
        while (s.getOrNull(i) == ' ') i++
        // `class A : B {` e `fun f(): Int {` têm um tipo antes da chaveta
        return if (s.getOrNull(i) == '{' && !Regex("[:,]\\s*$").containsMatchIn(line)) found else null
    }
}
