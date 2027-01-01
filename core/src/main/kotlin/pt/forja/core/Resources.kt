package pt.forja.core

/** Leitura e edição dos XML de `values`, sem perder comentários nem formatação. */
object Resources {
    class Item(val type: String, val name: String, val value: String, val file: String, val pos: Int)
    class Extracted(val code: String, val cursor: Int, val value: String)

    const val STRINGS = "app/src/main/res/values/strings.xml"
    const val COLORS = "app/src/main/res/values/colors.xml"
    private val NAME = Regex("[a-z][a-z0-9_]*")
    fun validName(n: String) = NAME.matches(n) && n !in Lexer.KEYWORDS

    /** Textos ou cores da pasta `values` principal. */
    fun list(files: Map<String, String>, type: String): List<Item> = files.filterKeys { "src/main/res/values/" in it && it.endsWith(".xml") }.toSortedMap().flatMap { (p, s) ->
        entry(type).findAll(s).map { Item(type, it.groupValues[1], it.groupValues[2].trim(), p, it.range.first) }.toList()
    }
    private fun entry(type: String, name: String = "([^\"]+)") = Regex("<$type\\s+name=\"$name\"[^>]*>(.*?)</$type>", RegexOption.DOT_MATCHES_ALL)

    /** Cria ou altera uma entrada. [value] já vem escapado. */
    fun put(xml: String?, type: String, name: String, value: String): String {
        require(validName(name)) { "Nome inválido. Usa minúsculas, números e _" }
        val line = "    <$type name=\"$name\">$value</$type>\n"
        if (xml.isNullOrBlank() || "<resources" !in xml) return "<resources>\n$line</resources>\n"
        val old = entry(type, "(" + Regex.escape(name) + ")").find(xml)
        if (old != null) { val g = old.groups[2]!!.range; return xml.replaceRange(g.first, g.last + 1, value) }
        val empty = Regex("<resources([^>]*)/>").find(xml)
        if (empty != null) return xml.replaceRange(empty.range, "<resources${empty.groupValues[1].trimEnd()}>\n$line</resources>")
        val end = xml.lastIndexOf("</resources>")
        require(end >= 0) { "O ficheiro de recursos está incompleto" }
        return xml.substring(0, end).trimEnd() + "\n" + line + xml.substring(end)
    }
    fun remove(xml: String, type: String, name: String): String = Regex("[ \\t]*<$type\\s+name=\"${Regex.escape(name)}\"[^>]*>.*?</$type>[ \\t]*\\n?", RegexOption.DOT_MATCHES_ALL).replaceFirst(xml, "")

    fun escape(s: String): String {
        val b = StringBuilder()
        s.forEachIndexed { i, c ->
            when (c) { '&' -> b.append("&amp;"); '<' -> b.append("&lt;"); '>' -> b.append("&gt;"); '\\' -> b.append("\\\\"); '\'' -> b.append("\\'"); '"' -> b.append("\\\""); '\n' -> b.append("\\n"); '\t' -> b.append("\\t")
                '@', '?' -> { if (i == 0) b.append('\\'); b.append(c) }
                else -> b.append(c) }
        }
        // sem aspas o Android junta os espaços seguidos e corta os das pontas
        return if (s != s.trim() || "  " in s) "\"$b\"" else b.toString()
    }
    fun unescape(s: String): String {
        val t = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&").let { if (it.length > 1 && it.startsWith("\"") && it.endsWith("\"") && !it.endsWith("\\\"")) it.substring(1, it.length - 1) else it }
        val b = StringBuilder(); var i = 0
        while (i < t.length) { if (t[i] == '\\' && i + 1 < t.length) { b.append(when (t[i + 1]) { 'n' -> '\n'; 't' -> '\t'; else -> t[i + 1] }); i += 2 } else b.append(t[i++]) }
        return b.toString()
    }

    fun suggestName(text: String, taken: Set<String>): String {
        val w = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace(Regex("%\\d+\\\$s"), " ").lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.take(4).joinToString("_")
        val base = if (w.isEmpty()) "texto" else if (w[0].isDigit() || w in Lexer.KEYWORDS) "texto_$w" else w
        if (base !in taken) return base
        return generateSequence(2) { it + 1 }.map { "${base}_$it" }.first { it !in taken }
    }

    private fun literal(src: String, at: Int): Token? = Lexer.lex(src).firstOrNull { it.type == T.STRING && !it.bad && at >= it.start && at <= it.end }

    /** O texto da string onde está o cursor, com `$x` já convertido em `%1$s`. */
    fun textAt(src: String, at: Int): String? = literal(src, at)?.let { parse(it.text).first }

    private fun parse(tok: String): Pair<String, List<String>> {
        val raw = tok.startsWith("\"\"\"")
        val s = if (raw) tok.substring(3, tok.length - 3) else tok.substring(1, tok.length - 1)
        val parts = ArrayList<Any>(); val args = ArrayList<String>(); var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                !raw && c == '\\' && i + 1 < s.length -> if (s[i + 1] == 'u' && i + 6 <= s.length) { parts.add(s.substring(i + 2, i + 6).toInt(16).toChar()); i += 6 } else { parts.add(when (s[i + 1]) { 'n' -> '\n'; 't' -> '\t'; 'r' -> '\r'; 'b' -> '\b'; else -> s[i + 1] }); i += 2 }
                s.startsWith("\${", i) -> { val e = Lexer.templateEnd(s, i); args.add(s.substring(i + 2, e - 1).trim()); parts.add(args.size); i = e }
                c == '$' && s.getOrNull(i + 1)?.let { it.isLetter() || it == '_' } == true -> { val n = s.substring(i + 1).takeWhile { it.isLetterOrDigit() || it == '_' }; args.add(n); parts.add(args.size); i += n.length + 1 }
                else -> { parts.add(c); i++ }
            }
        }
        return parts.joinToString("") { if (it is Int) "%$it\$s" else if (it == '%' && args.isNotEmpty()) "%%" else it.toString() } to args
    }

    /** Troca a string onde está o cursor por `stringResource(R.string.nome)`, com os imports. */
    fun extract(src: String, at: Int, name: String, namespace: String?): Extracted {
        require(validName(name)) { "Nome inválido. Usa minúsculas, números e _" }
        val t = requireNotNull(literal(src, at)) { "Põe o cursor dentro de um texto entre aspas" }
        require(Scopes.composingAt(src, t.start)) { "Só dá para usar stringResource no corpo de um @Composable. Dentro de onClick, lê o texto antes, para uma variável." }
        val (text, args) = parse(t.text)
        val call = "stringResource(R.string.$name" + args.joinToString("") { ", $it" } + ")"
        var out = src.replaceRange(t.start, t.end, call)
        val n = out.length
        out = Editing.addImport(out, "androidx.compose.ui.res.stringResource")
        val pkg = Regex("(?m)^package\\s+([\\w.]+)").find(src)?.groupValues?.get(1)
        if (namespace != null && pkg != namespace) out = Editing.addImport(out, "$namespace.R")
        return Extracted(out, t.start + call.length + out.length - n, escape(text))
    }
}

/** Cores escritas no código: `0xFF2F5D50` em Kotlin e `#2F5D50` em XML. */
object ColorCode {
    class Ref(val start: Int, val end: Int, val argb: Long)
    private val KT = Regex("0x([0-9A-Fa-f]{8})\\b")
    private val XML = Regex("#([0-9A-Fa-f]{8}|[0-9A-Fa-f]{6})\\b")

    fun parse(hex: String): Long? = hex.trim().removePrefix("#").removePrefix("0x").let { h -> if (!h.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) null else when (h.length) { 6 -> h.toLong(16) or 0xFF000000; 8 -> h.toLong(16); else -> null } }
    fun hex(c: Long) = if (c ushr 24 == 0xFFL) "#%06X".format(c and 0xFFFFFF) else "#%08X".format(c)

    /** A cor onde está o cursor ou, à falta dela, a primeira da mesma linha. */
    fun at(s: String, pos: Int): Ref? {
        val a = Editing.lineStart(s, pos.coerceIn(0, s.length))
        val l = (KT.findAll(s.substring(a, Editing.lineEnd(s, a))) + XML.findAll(s.substring(a, Editing.lineEnd(s, a)))).map { Ref(a + it.range.first, a + it.range.last + 1, parse(it.groupValues[1])!!) }.toList()
        return l.firstOrNull { pos in it.start..it.end } ?: l.minByOrNull { it.start }
    }
    fun set(e: Edit, c: Long, kotlin: Boolean): Edit {
        val code = if (kotlin) "0x%08X".format(c) else hex(c)
        val r = at(e.text, e.start)
        if (r != null) return Edit(e.text.replaceRange(r.start, r.end, code), r.start + code.length)
        val a = minOf(e.start, e.end); val x = if (kotlin) "Color($code)" else code
        val t = e.text.replaceRange(a, maxOf(e.start, e.end), x)
        val u = if (kotlin) Editing.addImport(t, "androidx.compose.ui.graphics.Color") else t
        return Edit(u, a + x.length + u.length - t.length)
    }
    private fun light(c: Long): Double { fun f(v: Long): Double { val x = v / 255.0; return if (x <= 0.04045) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }; return 0.2126 * f(c shr 16 and 255) + 0.7152 * f(c shr 8 and 255) + 0.0722 * f(c and 255) }
    /** Contraste WCAG entre duas cores opacas, de 1 a 21. */
    fun contrast(a: Long, b: Long): Double { val x = light(a); val y = light(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }
}
