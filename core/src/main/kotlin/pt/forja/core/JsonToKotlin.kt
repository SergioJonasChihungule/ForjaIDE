package pt.forja.core

/**
 * Transforma um exemplo de JSON em data classes. Com [reader], junta a leitura com `org.json`, que já vem no Android:
 * assim o código compila offline, sem plugins nem bibliotecas.
 */
class JsonToKotlin private constructor(private val reader: Boolean) {
    private sealed class Ty {
        /** Valor de que só se viu `null`, ou uma lista vazia. */
        object Unknown : Ty()
        object Mixed : Ty()
        class Basic(val name: String) : Ty()
        class Obj(val fields: LinkedHashMap<String, Field>) : Ty()
        class Arr(val of: Ty, val nullable: Boolean) : Ty()
    }
    private class Field(val type: Ty, val nullable: Boolean)
    private class Cls(val name: String, val fields: List<Prop>)
    private class Prop(val key: String, val name: String, val type: String, val read: String)

    private val classes = ArrayList<Cls>()
    private val taken = HashSet<String>()

    private fun infer(v: Any?): Ty = when (v) {
        null -> Ty.Unknown
        is Boolean -> Ty.Basic("Boolean")
        is String -> Ty.Basic("String")
        is Number -> Ty.Basic(if (v is Double) "Double" else if (v.toLong() in Int.MIN_VALUE..Int.MAX_VALUE) "Int" else "Long")
        is Map<*, *> -> Ty.Obj(LinkedHashMap<String, Field>().also { m -> v.forEach { (k, x) -> m[k.toString()] = Field(infer(x), x == null) } })
        is List<*> -> Ty.Arr(v.filterNotNull().map { infer(it) }.fold(Ty.Unknown as Ty) { a, b -> merge(a, b) }, v.any { it == null })
        else -> Ty.Mixed
    }

    private fun merge(a: Ty, b: Ty): Ty = when {
        a === Ty.Unknown -> b
        b === Ty.Unknown -> a
        a is Ty.Basic && b is Ty.Basic -> if (a.name == b.name) a else { val n = NUMBERS.indexOf(a.name); val m = NUMBERS.indexOf(b.name); if (n < 0 || m < 0) Ty.Mixed else Ty.Basic(NUMBERS[maxOf(n, m)]) }
        a is Ty.Arr && b is Ty.Arr -> Ty.Arr(merge(a.of, b.of), a.nullable || b.nullable)
        a is Ty.Obj && b is Ty.Obj -> Ty.Obj(LinkedHashMap<String, Field>().also { m ->
            // um campo que falta num dos elementos da lista tem de poder ser nulo
            for (k in a.fields.keys + b.fields.keys) { val x = a.fields[k]; val y = b.fields[k]; m[k] = Field(merge(x?.type ?: Ty.Unknown, y?.type ?: Ty.Unknown), x == null || y == null || x.nullable || y.nullable) }
        })
        else -> Ty.Mixed
    }

    private fun unique(n: String): String { var x = n; var i = 2; while (!taken.add(x)) x = n + i++; return x }

    /** Devolve o tipo em Kotlin e a expressão que o lê; em [read], `@` é o sítio de onde se lê: `o` e uma chave, ou `a` e um índice. */
    private fun type(t: Ty, hint: String, depth: Int): Pair<String, (String, String) -> String> = when (t) {
        Ty.Unknown, Ty.Mixed -> "Any?" to { o, k -> "$o.opt($k).takeUnless { it == JSONObject.NULL }" }
        is Ty.Basic -> t.name to { o, k -> "$o.get${t.name}($k)" }
        is Ty.Obj -> { val n = cls(t, hint); n to { o, k -> "$n.fromJson($o.getJSONObject($k))" } }
        is Ty.Arr -> {
            val (e, r) = type(t.of, singular(hint), depth + 1)
            val a = "a$depth"; val i = "i$depth"; val none = t.nullable && !e.endsWith("?")
            "List<$e${if (none) "?" else ""}>" to { o, k -> "$o.getJSONArray($k).let { $a -> List($a.length()) { $i -> " + (if (none) "if ($a.isNull($i)) null else " else "") + r(a, i) + " } }" }
        }
    }

    private fun cls(t: Ty.Obj, hint: String): String {
        val name = unique(hint)
        // reserva o lugar, para a classe de fora ficar antes das de dentro
        val at = classes.size; classes.add(Cls(name, emptyList()))
        val used = HashSet<String>()
        classes[at] = Cls(name, t.fields.map { (k, f) ->
            val base = property(k); var n = base; var i = 2; while (!used.add(n)) n = base + i++
            val (ty, r) = type(f.type, className(k), 0)
            val key = literal(k); val none = f.nullable && !ty.endsWith("?")
            Prop(k, n, ty + if (none) "?" else "", (if (none) "if (o.isNull($key)) null else " else "") + r("o", key))
        })
        return name
    }

    private fun build(json: String, root: String, pkg: String): String {
        val v = Json.parse(json)
        require(v is Map<*, *> || v is List<*>) { "O JSON tem de começar por { ou [" }
        listOf("JSONObject", "JSONArray", "List", "String", "Int", "Long", "Double", "Boolean", "Any").forEach { taken.add(it) }
        val t = infer(v)
        val (ty, read) = type(t, root, 0)
        require(classes.isNotEmpty()) { "O JSON não tem nenhum objeto com campos" }
        val b = StringBuilder()
        if (pkg.isNotEmpty()) b.append("package $pkg\n\n")
        if (reader) { if (t is Ty.Arr) b.append("import org.json.JSONArray\n"); b.append("import org.json.JSONObject\n\n") }
        classes.forEachIndexed { i, c ->
            if (i > 0) b.append('\n')
            val one = c.fields.isEmpty()
            b.append(if (one) "class ${c.name}" else "data class ${c.name}(\n" + c.fields.joinToString(",\n") { "    val ${it.name}: ${it.type}" } + "\n)")
            if (reader) {
                b.append(" {\n    companion object {\n")
                if (i == 0 && t is Ty.Obj) b.append("        fun fromJson(json: String): ${c.name} = fromJson(JSONObject(json))\n\n")
                b.append("        fun fromJson(o: JSONObject): ${c.name} = ${c.name}(" + (if (one) "" else "\n" + c.fields.joinToString(",\n") { "            ${it.name} = ${it.read}" } + "\n        ") + ")\n    }\n}")
            }
            b.append('\n')
        }
        if (reader && t is Ty.Arr) b.append("\n/** Lê a lista completa. */\nfun read${root}List(json: String): $ty = JSONObject().put(\"l\", JSONArray(json)).let { o -> ${read("o", "\"l\"")} }\n")
        return b.toString()
    }

    companion object {
        private val NUMBERS = listOf("Int", "Long", "Double")
        fun convert(json: String, root: String, pkg: String, reader: Boolean): String {
            require(Regex("[A-Z]\\w*").matches(root)) { "O nome da classe começa por maiúscula e só tem letras e números" }
            return JsonToKotlin(reader).build(json, root, pkg)
        }
        private fun literal(s: String) = Json.write(s).replace("$", "\\$")
        private fun words(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").split(Regex("[^A-Za-z0-9]+")).filter { it.isNotEmpty() }
        internal fun className(s: String): String = words(s).joinToString("") { w -> (if (w.length > 1 && w.all { !it.isLetter() || it.isUpperCase() }) w.lowercase() else w).replaceFirstChar { it.uppercase() } }.let { if (it.isEmpty()) "Item" else if (it[0].isDigit()) "N$it" else it }
        private fun property(s: String): String = className(s).replaceFirstChar { it.lowercase() }.let { if (it in Lexer.KEYWORDS) "`$it`" else it }
        /** `users` dá `User` e `categorias` dá `Categoria`. */
        private fun singular(s: String) = when { s.endsWith("Item") -> s; s.length > 4 && s.endsWith("ens") -> s.dropLast(2) + "m"; s.length < 4 || s.endsWith("ss") || s.endsWith("us") || s.endsWith("is") -> s + "Item"; s.endsWith("ies") -> s.dropLast(3) + "y"; s.endsWith("oes") -> s.dropLast(3) + "ao"; s.endsWith("s") -> s.dropLast(1); else -> s + "Item" }
    }
}
