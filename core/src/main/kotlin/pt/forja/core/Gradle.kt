package pt.forja.core

import java.io.File

/** Uma linha de `dependencies { }`. [version] é nula quando vem de uma plataforma (BOM). */
data class Dependency(val config: String, val group: String, val name: String, val version: String?, val platform: Boolean = false) {
    val key get() = "$group:$name"
    override fun toString() = key + (version?.let { ":$it" } ?: "")
}

/** Lê os ficheiros do Gradle sem os executar: só percebe as formas habituais. */
object Gradle {
    class Catalog(val libraries: Map<String, Triple<String, String, String?>>, val bundles: Map<String, List<String>>, val plugins: Map<String, String>) {
        companion object { val EMPTY = Catalog(emptyMap(), emptyMap(), emptyMap()) }
    }

    /** Troca os comentários por espaços, para as posições continuarem a valer. Um `//` dentro de aspas não é comentário. */
    fun clean(s: String): String {
        val b = StringBuilder(s); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '"' || c == '\'') { i++; while (i < s.length && s[i] != c && s[i] != '\n') { if (s[i] == '\\') i++; i++ }; i++; continue }
            if (c == '/' && i + 1 < s.length && (s[i + 1] == '/' || s[i + 1] == '*')) {
                val end = if (s[i + 1] == '/') s.indexOf('\n', i) else s.indexOf("*/", i + 2).let { if (it < 0) -1 else it + 2 }
                val to = if (end < 0) s.length else end
                for (k in i until to) if (s[k] != '\n') b[k] = ' '
                i = to; continue
            }
            i++
        }
        return b.toString()
    }

    /** O interior de `nome { }` mais exterior, com a posição onde começa. */
    fun block(s: String, name: String): Pair<Int, String>? {
        val m = Regex("(?m)^[ \\t]*$name\\s*\\{").find(s) ?: return null
        var depth = 1; var i = m.range.last + 1
        while (i < s.length) {
            when (s[i]) {
                '"' -> { i++; while (i < s.length && s[i] != '"') { if (s[i] == '\\') i++; i++ } }
                '{' -> depth++
                '}' -> if (--depth == 0) return m.range.last + 1 to s.substring(m.range.last + 1, i)
            }
            i++
        }
        return null
    }

    private fun alias(s: String) = s.replace('-', '.').replace('_', '.')

    fun catalog(toml: String): Catalog {
        val versions = HashMap<String, String>(); val libs = HashMap<String, Triple<String, String, String?>>(); val bundles = HashMap<String, List<String>>(); val plugins = HashMap<String, String>()
        var section = ""
        // um pacote pode ocupar várias linhas
        val lines = Regex("\\[\\s*\\n[^\\]]*\\]").replace(toml) { it.value.replace('\n', ' ') }.lines()
        fun field(v: String, k: String) = Regex("(?<![\\w.])" + Regex.escape(k) + "\\s*=\\s*\"([^\"]*)\"").find(v)?.groupValues?.get(1)
        for (raw in lines) {
            val l = raw.trim()
            if (l.isEmpty() || l.startsWith("#")) continue
            Regex("^\\[(\\w+)\\]").find(l)?.let { section = it.groupValues[1] } ?: run {
                val k = l.substringBefore('=').trim().trim('"'); val v = l.substringAfter('=').trim()
                fun version(): String? = field(v, "version.ref")?.let { versions[it] } ?: field(v, "version") ?: field(v, "strictly") ?: field(v, "require")
                when (section) {
                    "versions" -> (Regex("^\"([^\"]*)\"").find(v)?.groupValues?.get(1) ?: field(v, "strictly") ?: field(v, "require") ?: field(v, "prefer"))?.let { versions[k] = it }
                    "libraries" -> {
                        val p = (Regex("^\"([^\"]*)\"").find(v)?.groupValues?.get(1) ?: field(v, "module") ?: field(v, "group")?.let { g -> field(v, "name")?.let { "$g:$it" } })?.split(':')
                        if (p != null && p.size >= 2) libs[alias(k)] = Triple(p[0], p[1], p.getOrNull(2) ?: version())
                    }
                    "bundles" -> bundles[alias(k)] = Regex("\"([^\"]+)\"").findAll(v).map { alias(it.groupValues[1]) }.toList()
                    "plugins" -> (field(v, "id") ?: Regex("^\"([^\":]+)").find(v)?.groupValues?.get(1))?.let { plugins[alias(k)] = it }
                }
            }
        }
        return Catalog(libs, bundles, plugins)
    }

    /** Troca `$versao` e `${versao}` pelos valores de `val versao = "1.0"`. */
    private fun variables(s: String): Map<String, String> = Regex("\\b(?:val|def|const val)\\s+(\\w+)\\s*(?::\\s*String\\s*)?(?:=|by\\s+extra\\()\\s*[\"']([^\"'$]*)[\"']").findAll(s).associate { it.groupValues[1] to it.groupValues[2] }

    fun dependencies(text: String, catalog: Catalog = Catalog.EMPTY): List<Dependency> {
        val t = clean(text); val vars = variables(t)
        val body = block(t, "dependencies")?.second ?: return emptyList()
        val out = ArrayList<Dependency>()
        Regex("(?m)(?:^|[{;])[ \\t]*\"?(\\w+)\"?[ \\t]*[( ][ \\t]*(.+)$").findAll(body).forEach { m ->
            val config = m.groupValues[1]; val rest = m.groupValues[2]
            if (!CONFIG.matches(config)) return@forEach
            val platform = Regex("^(?:enforced)?[pP]latform\\s*\\(").containsMatchIn(rest)
            val arg = rest.replaceFirst(Regex("^(?:enforced)?[pP]latform\\s*\\("), "").trim()
            val lit = Regex("^[\"']([^\"']+)[\"']").find(arg)?.groupValues?.get(1)
            if (lit != null) {
                val p = Regex("\\$\\{?(\\w+)\\}?").replace(lit) { vars[it.groupValues[1]] ?: it.value }.split(':')
                if (p.size >= 2) out += Dependency(config, p[0], p[1], p.getOrNull(2)?.substringBefore('@')?.takeIf { it.isNotEmpty() }, platform)
                return@forEach
            }
            Regex("^kotlin\\s*\\(\\s*\"([\\w-]+)\"(?:\\s*,\\s*\"([^\"]+)\")?").find(arg)?.let { out += Dependency(config, "org.jetbrains.kotlin", "kotlin-" + it.groupValues[1], it.groupValues[2].ifEmpty { KOTLIN }, false); return@forEach }
            Regex("^libs\\.([\\w.]+)").find(arg)?.groupValues?.get(1)?.removeSuffix(".get")?.let { a ->
                val names = if (a.startsWith("bundles.")) catalog.bundles[a.removePrefix("bundles.")].orEmpty() else listOf(a)
                names.forEach { n -> catalog.libraries[n]?.let { (g, x, v) -> out += Dependency(config, g, x, v, platform) } }
            }
        }
        return out
    }

    /** Módulos de que um ficheiro depende, como `:dados` ou `:core:rede`. */
    fun projects(text: String): List<String> {
        val body = block(clean(text), "dependencies")?.second ?: return emptyList()
        return Regex("(?m)^[ \\t]*(\\w+)[ \\t]*\\(?[ \\t]*(?:project\\s*\\(\\s*(?:path\\s*=\\s*)?[\"']([^\"']+)[\"']|projects\\.([\\w.]+))").findAll(body).filter { !it.groupValues[1].startsWith("test") && !it.groupValues[1].startsWith("androidTest") }
            .map { m -> m.groupValues[2].ifEmpty { ":" + m.groupValues[3].replace('.', ':').replace(Regex("(?<=[a-z0-9])[A-Z]")) { "-" + it.value.lowercase() } } }.toList()
    }
    fun modules(settings: String): List<String> = Regex("\\binclude\\s*\\(?([^)\\n]*(?:\\n\\s*[\"'][^)\\n]*)*)").findAll(clean(settings)).flatMap { Regex("[\"']([^\"']+)[\"']").findAll(it.groupValues[1]) }.map { ":" + it.groupValues[1].trim(':') }.toList()

    fun plugins(text: String, catalog: Catalog = Catalog.EMPTY): Set<String> {
        val body = block(clean(text), "plugins")?.second ?: return emptySet()
        return (Regex("\\bid\\s*\\(?\\s*[\"']([^\"']+)[\"']").findAll(body).map { it.groupValues[1] } + Regex("\\bkotlin\\s*\\(\\s*\"([^\"]+)\"").findAll(body).map { "org.jetbrains.kotlin." + it.groupValues[1] } +
            Regex("\\balias\\s*\\(\\s*libs\\.plugins\\.([\\w.]+)").findAll(body).mapNotNull { catalog.plugins[it.groupValues[1]] }).toSet()
    }
    /** Repositórios além do Google e do Maven Central, como o JitPack. */
    fun repositories(settings: String): List<String> = Regex("\\bmaven\\b[^\"'}]*[\"'](https://[^\"']+)[\"']").findAll(clean(settings)).map { it.groupValues[1].trimEnd('/') }.distinct().toList()

    fun file(dir: File) = listOf("build.gradle.kts", "build.gradle").map { File(dir, it) }.firstOrNull { it.isFile }

    // ---- alterar ----

    fun add(text: String, config: String, notation: String): String {
        val d = Regex("^(?:platform\\()?\"?([^:\"]+):([^:\"]+)").find(notation)!!
        if (dependencies(text).any { it.config == config && it.group == d.groupValues[1] && it.name == d.groupValues[2] }) return text
        val line = "    $config(${if (notation.startsWith("platform(")) notation else "\"$notation\""})\n"
        val (at, body) = block(clean(text), "dependencies") ?: return text.trimEnd() + "\n\ndependencies {\n$line}\n"
        val end = at + body.length
        return text.substring(0, at) + text.substring(at, end).trimEnd().let { it + "\n" } + line + text.substring(end)
    }
    fun remove(text: String, d: Dependency): String {
        val (at, body) = block(clean(text), "dependencies") ?: return text
        val m = Regex("(?m)^[ \\t]*${d.config}\\b[^\\n]*[\"']${Regex.escape(d.key)}(?::[^\"']*)?[\"'][^\\n]*\\n?").find(body) ?: return text
        return text.removeRange(at + m.range.first, at + m.range.last + 1)
    }
    fun addPlugin(text: String, id: String, version: String? = null): String {
        if (id in plugins(text)) return text
        val line = "    id(\"$id\")" + (version?.let { " version \"$it\" apply false" } ?: "") + "\n"
        val (at, body) = block(clean(text), "plugins") ?: return "plugins {\n$line}\n\n$text"
        val end = at + body.length
        return text.substring(0, at) + text.substring(at, end).trimEnd() + "\n" + line + text.substring(end)
    }

    const val KOTLIN = "2.0.21"
    const val KSP = "2.0.21-1.0.28"
    private val CONFIG = Regex("(?:api|implementation|compileOnly|runtimeOnly|ksp|kapt|debugImplementation|releaseImplementation|testImplementation|testRuntimeOnly|androidTestImplementation|debugApi|releaseApi)")
}

/** Um módulo do projeto: a app ou uma biblioteca de que ela depende. */
class Module(val path: String, val dir: File, val gradle: String, val catalog: Gradle.Catalog) {
    val name get() = path.substringAfterLast(':')
    val dependencies by lazy { Gradle.dependencies(gradle, catalog) }
    val plugins by lazy { Gradle.plugins(gradle, catalog) }
    val namespace: String? get() = Regex("\\bnamespace\\s*=?\\s*[\"']([^\"']+)[\"']").find(Gradle.clean(gradle))?.groupValues?.get(1)

    companion object {
        /** A app e tudo aquilo de que depende, com cada módulo depois dos que usa. */
        fun all(root: File): List<Module> {
            val catalog = File(root, "gradle/libs.versions.toml").takeIf { it.isFile }?.let { Gradle.catalog(it.readText()) } ?: Gradle.Catalog.EMPTY
            val out = LinkedHashMap<String, Module>(); val open = HashSet<String>()
            fun visit(p: String) {
                if (p in out || !open.add(p)) return
                val dir = File(root, p.trim(':').replace(':', '/'))
                val f = Gradle.file(dir) ?: throw IllegalArgumentException("O módulo $p não tem build.gradle.kts")
                require(dir.canonicalPath.startsWith(root.canonicalPath + File.separator)) { "Módulo fora do projeto: $p" }
                val m = Module(p, dir, f.readText(), catalog)
                Gradle.projects(m.gradle).forEach { visit(it) }
                out[p] = m
            }
            visit(":app")
            return out.values.toList()
        }
    }
}
