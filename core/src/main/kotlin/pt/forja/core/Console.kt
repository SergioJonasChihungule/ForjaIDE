package pt.forja.core

import java.io.File

/** Programas de Kotlin sem Android: compilam para classes do Java e correm no terminal. */
object Console {
    /** Verdadeiro se o módulo é Kotlin para a JVM. Sem ficheiro do Gradle não se sabe, e conta como app. */
    fun isConsole(gradle: String?): Boolean {
        val p = Gradle.plugins(gradle ?: return false)
        return "org.jetbrains.kotlin.jvm" in p && p.none { it.startsWith("com.android.") }
    }
    fun isConsole(files: Map<String, String>) = isConsole(files[AppConfig.GRADLE])

    /** A classe que o Gradle arranca: `application { mainClass = "a.b.MainKt" }`. */
    fun configured(gradle: String): String? = Regex("\\bmainClass(?:Name)?\\s*(?:=|\\.set\\s*\\()\\s*[\"']([\\w.]+)[\"']").find(Gradle.clean(gradle))?.groupValues?.get(1)

    /** A classe gerada para um ficheiro com `fun main`, ou nulo se não tiver nenhum fora de classes. */
    fun mainOf(path: String, text: String): String? {
        if (!path.endsWith(".kt") || "src/main/" !in path) return null
        if (parameters(text) == null) return null
        val pkg = Regex("(?m)^\\s*package\\s+([\\w.]+)").find(text)?.groupValues?.get(1)
        val name = Regex("@file:JvmName\\s*\\(\\s*\"(\\w+)\"").find(text)?.groupValues?.get(1)
            ?: (path.substringAfterLast('/').removeSuffix(".kt").replace(Regex("\\W"), "_").replaceFirstChar { it.uppercase() } + "Kt")
        return if (pkg == null) name else "$pkg.$name"
    }

    /** Onde estão os parâmetros do `fun main`, sem os parênteses; nulo se não houver nenhum fora de classes. */
    private fun parameters(text: String): IntRange? {
        val k = Lexer.lex(text)
        var depth = 0
        k.forEachIndexed { i, t ->
            if (depth == 0 && t.text == "fun" && k.getOrNull(i + 1)?.text == "main" && k.getOrNull(i + 2)?.text == "(" && k.getOrNull(i - 1)?.text != "private") {
                var open = 0
                for (x in k.drop(i + 2)) { if (x.text == "(") open++ else if (x.text == ")" && --open == 0) return k[i + 2].end until x.start }
                return null
            }
            if (t.type == T.OP) { if (t.text == "{" || t.text == "(") depth++ else if (t.text == "}" || t.text == ")") depth-- }
        }
        return null
    }
    /** Um `fun main()` sem parâmetros corre na mesma, mas não vê os argumentos. */
    fun takesArgs(text: String) = parameters(text)?.let { text.substring(it).isNotBlank() } ?: false
    fun addArgs(text: String): String { val p = parameters(text) ?: return text; return if (takesArgs(text)) text else text.replaceRange(p, "args: Array<String>") }

    /** O ficheiro do projeto onde está a classe que [choose] manda correr. */
    fun fileOf(files: Map<String, String>, open: String?): String? { val c = choose(files, open) ?: return null; return open?.takeIf { mainOf(it, files[it] ?: "") == c } ?: files.keys.sorted().firstOrNull { mainOf(it, files[it]!!) == c } }

    /** Separa por espaços, como um terminal. Com aspas, um argumento pode ter espaços ou ficar vazio. */
    fun split(s: String): List<String> {
        val out = ArrayList<String>(); val b = StringBuilder(); var inside = false; var quote: Char? = null; var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && quote != '\'' && s.getOrNull(i + 1).let { it == '"' || it == '\\' || quote == null && (it == '\'' || it == ' ') }) { b.append(s[i + 1]); inside = true; i += 2; continue }
            when {
                quote != null -> if (c == quote) quote = null else b.append(c)
                c == '"' || c == '\'' -> { quote = c; inside = true }
                c.isWhitespace() -> if (inside) { out.add(b.toString()); b.clear(); inside = false }
                else -> { b.append(c); inside = true }
            }
            i++
        }
        require(quote == null) { "Falta fechar as aspas" }
        if (inside) out.add(b.toString())
        return out
    }
    private fun file(root: File) = File(root, ".forja/argumentos.txt")
    /** Os argumentos guardados neste projeto, tal como foram escritos. */
    fun args(root: File): String = file(root).takeIf { it.isFile }?.readText() ?: ""
    fun saveArgs(root: File, s: String) { file(root).apply { parentFile!!.mkdirs() }.writeText(s) }

    /** O que correr: o `main` do ficheiro aberto, se o tiver; senão o do Gradle; senão o primeiro que houver. */
    fun choose(files: Map<String, String>, open: String?): String? =
        open?.let { mainOf(it, files[it] ?: "") } ?: files[AppConfig.GRADLE]?.let { configured(it) } ?: files.entries.sortedBy { it.key }.firstNotNullOfOrNull { mainOf(it.key, it.value) }

    /** As bibliotecas da Forja que um programa de consola pode usar; as restantes só existem no Android. Cada ficheiro chama-se `grupo.nome.jar` (ver `make.py`). */
    fun allows(jar: String, gradle: String) = jar.startsWith("org.jetbrains.kotlin.kotlin-stdlib") || jar.startsWith("org.jetbrains.kotlinx.kotlinx-coroutines-core") && "kotlinx-coroutines" in Gradle.clean(gradle)
}
