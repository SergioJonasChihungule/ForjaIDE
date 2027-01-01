package pt.forja.core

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
        val k = Lexer.lex(text)
        var depth = 0; var found = false
        k.forEachIndexed { i, t ->
            if (t.type == T.OP) { if (t.text == "{" || t.text == "(") depth++ else if (t.text == "}" || t.text == ")") depth-- }
            if (depth == 0 && t.text == "fun" && k.getOrNull(i + 1)?.text == "main" && k.getOrNull(i + 2)?.text == "(" && k.getOrNull(i - 1)?.text != "private") found = true
        }
        if (!found) return null
        val pkg = Regex("(?m)^\\s*package\\s+([\\w.]+)").find(text)?.groupValues?.get(1)
        val name = Regex("@file:JvmName\\s*\\(\\s*\"(\\w+)\"").find(text)?.groupValues?.get(1)
            ?: (path.substringAfterLast('/').removeSuffix(".kt").replace(Regex("\\W"), "_").replaceFirstChar { it.uppercase() } + "Kt")
        return if (pkg == null) name else "$pkg.$name"
    }

    /** O que correr: o `main` do ficheiro aberto, se o tiver; senão o do Gradle; senão o primeiro que houver. */
    fun choose(files: Map<String, String>, open: String?): String? =
        open?.let { mainOf(it, files[it] ?: "") } ?: files[AppConfig.GRADLE]?.let { configured(it) } ?: files.entries.sortedBy { it.key }.firstNotNullOfOrNull { mainOf(it.key, it.value) }

    /** As bibliotecas da Forja que um programa de consola pode usar; as restantes só existem no Android. Cada ficheiro chama-se `grupo.nome.jar` (ver `make.py`). */
    fun allows(jar: String, gradle: String) = jar.startsWith("org.jetbrains.kotlin.kotlin-stdlib") || jar.startsWith("org.jetbrains.kotlinx.kotlinx-coroutines-core") && "kotlinx-coroutines" in Gradle.clean(gradle)
}
