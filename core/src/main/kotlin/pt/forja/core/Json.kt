package pt.forja.core

/** JSON mínimo: objetos são Map, listas são List. */
object Json {
    fun write(v: Any?): String = StringBuilder().also { w(v, it) }.toString()
    private fun w(v: Any?, b: StringBuilder) {
        when (v) {
            null, is Boolean, is Number -> b.append(v.toString())
            is Map<*, *> -> { b.append('{'); var f = true; v.forEach { (k, x) -> if (!f) b.append(','); f = false; w(k.toString(), b); b.append(':'); w(x, b) }; b.append('}') }
            is Iterable<*> -> { b.append('['); var f = true; v.forEach { if (!f) b.append(','); f = false; w(it, b) }; b.append(']') }
            else -> {
                b.append('"')
                for (c in v.toString()) when (c) {
                    '"' -> b.append("\\\""); '\\' -> b.append("\\\\"); '\n' -> b.append("\\n"); '\r' -> b.append("\\r"); '\t' -> b.append("\\t")
                    else -> if (c < ' ' || c in '\u2028'..'\u2029') b.append("\\u%04x".format(c.code)) else b.append(c)
                }
                b.append('"')
            }
        }
    }

    fun parse(s: String): Any? = P(s).run { val v = value(); ws(); if (i != s.length) bad(); v }
    private class P(val s: String) {
        var i = 0
        fun bad(): Nothing = throw IllegalArgumentException("JSON inválido na posição $i")
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            if (i >= s.length) bad()
            return when (s[i]) {
                '{' -> {
                    i++; val m = LinkedHashMap<String, Any?>(); ws()
                    if (s.getOrNull(i) == '}') { i++; return m }
                    while (true) { ws(); val k = str(); ws(); if (s.getOrNull(i) != ':') bad(); i++; m[k] = value(); ws(); when (s.getOrNull(i++)) { ',' -> {}; '}' -> return m; else -> bad() } }
                    @Suppress("UNREACHABLE_CODE") m
                }
                '[' -> {
                    i++; val l = ArrayList<Any?>(); ws()
                    if (s.getOrNull(i) == ']') { i++; return l }
                    while (true) { l.add(value()); ws(); when (s.getOrNull(i++)) { ',' -> {}; ']' -> return l; else -> bad() } }
                    @Suppress("UNREACHABLE_CODE") l
                }
                '"' -> str()
                't' -> lit("true", true); 'f' -> lit("false", false); 'n' -> lit("null", null)
                else -> {
                    val a = i
                    while (i < s.length && s[i] in "+-.eE0123456789") i++
                    val t = s.substring(a, i)
                    t.toLongOrNull() ?: t.toDoubleOrNull() ?: bad()
                }
            }
        }
        fun lit(t: String, v: Any?): Any? { if (!s.startsWith(t, i)) bad(); i += t.length; return v }
        fun str(): String {
            if (s.getOrNull(i) != '"') bad()
            i++
            val b = StringBuilder()
            while (true) {
                val c = s.getOrNull(i++) ?: bad()
                if (c == '"') return b.toString()
                if (c != '\\') { b.append(c); continue }
                when (val e = s.getOrNull(i++) ?: bad()) {
                    'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r'); 'b' -> b.append('\b'); 'f' -> b.append('\u000C')
                    'u' -> { if (i + 4 > s.length) bad(); b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                    else -> b.append(e)
                }
            }
        }
    }
}
