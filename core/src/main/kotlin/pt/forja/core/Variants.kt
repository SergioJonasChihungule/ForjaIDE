package pt.forja.core

import java.io.File

/**
 * Uma versão da app: os sabores escolhidos e um tipo de compilação. Os valores já vêm resolvidos como no Gradle:
 * o tipo vale mais do que os sabores, e estes mais do que `defaultConfig`.
 */
class Variant(val flavors: List<String>, val type: String, val debuggable: Boolean, private val dimensions: List<String>, private val base: String, private val flavorBodies: List<String>, private val typeBodies: List<String>) {
    val flavor get() = Variants.camel(flavors)
    val name get() = Variants.camel(flavors + type)
    private val bodies get() = typeBodies + flavorBodies + base

    private fun str(s: String, n: String) = Regex("\\b$n\\s*=?\\s*\\(?\\s*[\"']([^\"']*)[\"']").find(s)?.groupValues?.get(1)
    private fun int(n: String) = (flavorBodies + base).firstNotNullOfOrNull { s -> Regex("\\b$n(?:Version)?\\s*=?\\s*\\(?\\s*(\\d+)").find(s)?.groupValues?.get(1)?.toInt() }
    private fun suffix(n: String) = (str(base, n) ?: "") + flavorBodies.joinToString("") { str(it, n) ?: "" } + (typeBodies.firstNotNullOfOrNull { str(it, n) } ?: "")
    val namespace = str(base, "namespace")
    val applicationId: String? = ((flavorBodies + base).firstNotNullOfOrNull { str(it, "applicationId") } ?: namespace)?.plus(suffix("applicationIdSuffix"))
    val versionName = ((flavorBodies + base).firstNotNullOfOrNull { str(it, "versionName") } ?: "1.0") + suffix("versionNameSuffix")
    val versionCode = int("versionCode") ?: 1
    val minSdk = int("minSdk")
    val targetSdk = int("targetSdk")
    val minify = typeBodies.firstNotNullOfOrNull { s -> Regex("(?:\\bisMinifyEnabled\\s*=|\\bminifyEnabled\\b\\s*=?)\\s*(true|false)").find(s)?.groupValues?.get(1) } == "true"
    /** Ficheiros de regras do R8 escritos no projeto. */
    val rules = bodies.flatMap { s -> Regex("[\"']([\\w./-]+\\.(?:pro|txt))[\"']").findAll(s).map { it.groupValues[1] } }.filter { !it.startsWith("proguard-android") }.distinct()
    val placeholders: Map<String, String> = bodies.asReversed().fold(emptyMap()) { m, s -> m + Regex("manifestPlaceholders\\s*\\[\\s*\"([^\"]+)\"\\s*\\]\\s*=\\s*\"([^\"]*)\"").findAll(s).associate { it.groupValues[1] to it.groupValues[2] } }
    /** Os `buildConfigField`: tipo, nome e valor. */
    val fields = (bodies.flatMap { s -> FIELD.findAll(s).map { Triple(it.groupValues[1], it.groupValues[2], it.groupValues[3].replace("\\\"", "\"").replace("\\\\", "\\")) } } +
        (if (flavors.isEmpty()) emptyList() else listOf(Triple("String", "FLAVOR", "\"$flavor\""))) +
        (if (flavors.size < 2) emptyList() else flavors.mapIndexed { i, f -> Triple("String", "FLAVOR_" + dimensions[i], "\"$f\"") })).distinctBy { it.second }

    /** As pastas de `src` que entram, da que vale menos para a que vale mais. */
    val sets: List<String> = (listOf("main") + flavors.asReversed() + (if (flavors.size > 1) listOf(flavor) else emptyList()) + type + (if (flavors.isEmpty()) emptyList() else listOf(name))).distinct()

    private val file get() = "app-" + (flavors + type).joinToString("-")
    /** Onde o Gradle e o Android Studio deixam o APK, a partir da raiz do projeto. */
    val apk get() = "${Variants.APKS}/" + (if (flavors.isEmpty()) "" else "$flavor/") + "$type/$file.apk"
    /** O que se compila para experimentar. Uma variante de publicação leva a chave de testes: o nome di-lo, para não ser distribuída por engano. */
    val trial get() = if (debuggable) apk else apk.removeSuffix(".apk") + "-chave-de-testes.apk"
    val bundle get() = "app/build/outputs/bundle/$name/$file.aab"

    private companion object { val FIELD = Regex("buildConfigField\\s*\\(?\\s*\"([^\"]+)\"\\s*,\\s*\"([^\"]+)\"\\s*,\\s*\"((?:\\\\.|[^\"\\\\])*)\"") }
}

/** As variantes de `app/build.gradle.kts`: cada combinação de `productFlavors` com cada um dos `buildTypes`. O ficheiro é lido, não executado. */
object Variants {
    private class Part(val name: String, val body: String)
    private const val MAX = 200
    const val APKS = "app/build/outputs/apk"
    /** O APK de um projeto cujas variantes não se conseguem ler. */
    const val APK = "$APKS/debug/app-debug.apk"

    fun camel(l: List<String>) = l.filter { it.isNotEmpty() }.mapIndexed { i, s -> if (i == 0) s else s.replaceFirstChar { it.uppercase() } }.joinToString("")

    /** O fim do bloco aberto antes de [from], sem contar com as chavetas que estão dentro de textos. */
    private fun end(s: String, from: Int): Int {
        var depth = 1; var i = from
        while (i < s.length) {
            when (s[i]) {
                '"', '\'' -> { val q = s[i]; i++; while (i < s.length && s[i] != q && s[i] != '\n') { if (s[i] == '\\') i++; i++ } }
                '{' -> depth++
                '}' -> if (--depth == 0) return i
            }
            i++
        }
        return s.length
    }

    private val HEAD = Regex("(?:(?:create|getByName|maybeCreate|named|register)\\s*\\(\\s*[\"'](\\w+)[\"']\\s*\\)|val\\s+(\\w+)\\s+by\\s+(?:creating|getting|registering)|\\b([A-Za-z_]\\w*))(?:\\s*\\{|(?=\\s*(?:[;\\n}]|$)))")
    /** Os blocos de primeiro nível. `create("x")` sem chavetas também conta; um nome solto não. */
    private fun parts(body: String): List<Part> {
        val out = LinkedHashMap<String, String>(); var i = 0
        while (true) {
            val m = HEAD.find(body, i) ?: break
            val open = m.value.endsWith("{")
            val name = m.groupValues.drop(1).first { it.isNotEmpty() }
            if (!open) { if (m.groupValues[3].isEmpty()) out.merge(name, "") { a, b -> a + b }; i = m.range.last + 1; continue }
            val e = end(body, m.range.last + 1)
            // `all { }` e `configureEach { }` valem para todos, não são mais um
            if (name !in setOf("all", "configureEach", "forEach", "onEach")) out.merge(name, body.substring(m.range.last + 1, e)) { a, b -> "$a\n$b" }
            i = minOf(e + 1, body.length)
        }
        return out.map { Part(it.key, it.value) }
    }

    fun of(gradle: String): List<Variant> {
        val t = Gradle.clean(gradle)
        var base = t
        fun take(n: String): List<Part> { val (at, b) = Gradle.block(t, n) ?: return emptyList(); base = base.replaceRange(at, at + b.length, b.map { if (it == '\n') '\n' else ' ' }.joinToString("")); return parts(b) }
        val written = take("buildTypes"); val flavors = take("productFlavors")
        take("signingConfigs")
        val types = (listOf("debug", "release").map { n -> written.firstOrNull { it.name == n } ?: Part(n, "") } + written.filter { it.name != "debug" && it.name != "release" })
        /** O corpo do tipo e, a seguir, os daqueles de que copia os valores. */
        fun chain(p: Part, seen: Set<String> = emptySet()): List<Part> {
            val from = Regex("\\binitWith\\s*\\(?\\s*(?:(?:buildTypes\\.)?(?:getByName\\s*\\(\\s*)?[\"']?)(\\w+)").find(p.body)?.groupValues?.get(1)
            val q = types.firstOrNull { it.name == from && it.name !in seen && it.name != p.name } ?: return listOf(p)
            return listOf(p) + chain(q, seen + p.name)
        }
        fun dimension(p: Part) = Regex("\\bdimension\\s*=?\\s*\\(?\\s*[\"']([^\"']+)[\"']").find(p.body)?.groupValues?.get(1)
        val declared = Regex("\\bflavorDimensions\\b([^\\n]*)").findAll(base).flatMap { m -> Regex("[\"']([^\"']+)[\"']").findAll(m.groupValues[1]).map { it.groupValues[1] } }.toList()
        val dims = (declared + flavors.mapNotNull { dimension(it) }).distinct().ifEmpty { listOf("") }
        // um sabor sem dimensão fica na primeira
        val groups = dims.map { d -> d to flavors.filter { (dimension(it) ?: dims[0]) == d } }.filter { it.second.isNotEmpty() }
        val combos = groups.fold(listOf(emptyList<Part>())) { l, (_, g) -> l.flatMap { c -> g.map { c + it } } }
        return combos.asSequence().flatMap { c -> types.asSequence().map { p ->
            val l = chain(p)
            val debug = l.firstNotNullOfOrNull { x -> Regex("(?:\\bisDebuggable\\s*=|\\bdebuggable\\b\\s*=?)\\s*(true|false)").find(x.body)?.groupValues?.get(1)?.let { it == "true" } ?: if (x.name == "debug") true else null } ?: false
            Variant(c.map { it.name }, p.name, debug, groups.map { it.first }, base, c.map { it.body }, l.map { it.body })
        } }.take(MAX).toList()
    }

    /** A variante chamada [name]. Sem ela, a primeira de testes ou, para publicar, a `release`. */
    fun pick(l: List<Variant>, name: String, release: Boolean = false): Variant = l.firstOrNull { it.name == name } ?: if (release) l.firstOrNull { it.type == "release" } ?: l.last() else l.firstOrNull { it.type == "debug" } ?: l.first()
    /** A mesma app com outro fim: para testar tem de ser depurável e para publicar não pode sê-lo. Os sabores ficam. */
    fun testing(l: List<Variant>, v: Variant): Variant = if (v.debuggable) v else l.firstOrNull { it.flavors == v.flavors && it.type == "debug" && it.debuggable } ?: l.firstOrNull { it.flavors == v.flavors && it.debuggable } ?: v
    fun publishing(l: List<Variant>, v: Variant): Variant = if (!v.debuggable) v else l.firstOrNull { it.flavors == v.flavors && it.type == "release" } ?: l.firstOrNull { it.flavors == v.flavors && !it.debuggable } ?: v
    /** Num módulo de biblioteca, a variante que corresponde à da app. */
    fun matching(l: List<Variant>, app: Variant): Variant {
        val same = l.filter { it.type == app.type }.ifEmpty { l.filter { it.debuggable == app.debuggable } }.ifEmpty { l }
        return same.maxByOrNull { v -> v.flavors.count { it in app.flavors } }!!
    }

    /** Falso para um ficheiro de `src/x` quando `x` pertence só a outras variantes: se entrasse, cada classe aparecia repetida. */
    fun includes(path: String, v: Variant?): Boolean {
        val set = Regex("^app/src/(\\w+)/").find(path)?.groupValues?.get(1) ?: return true
        return v == null || set in v.sets || set.startsWith("test") || set.startsWith("androidTest")
    }

    // ---- a escolha, guardada com o projeto ----

    private fun file(root: File) = File(root, ".forja/variante.txt")
    fun chosen(root: File): String = try { file(root).readText().trim() } catch (_: java.io.IOException) { "" }
    fun choose(root: File, name: String) { file(root).let { it.parentFile!!.mkdirs(); it.writeText(name) } }
    fun read(root: File): List<Variant> = Gradle.file(File(root, "app"))?.let { of(it.readText()) }.orEmpty()

    // ---- criar ----

    private val NAME = Regex("[a-z][A-Za-z0-9]*")
    private fun check(gradle: String, name: String) {
        require(NAME.matches(name)) { "Usa só letras sem acentos e números, a começar por minúscula" }
        val l = of(gradle)
        require(name !in setOf("main", "test", "androidTest") && !name.startsWith("test") && !name.startsWith("androidTest")) { "O Gradle reserva o nome $name" }
        require(l.none { v -> v.type == name || name in v.flavors || v.name == name }) { "Já existe $name" }
    }
    private fun android(s: String): Int = requireNotNull(Gradle.block(Gradle.clean(s), "android")) { "Não encontrei android { } em ${AppConfig.GRADLE}" }.let { (at, b) -> at + b.trimEnd().length }
    /** Junta [lines] ao fim de `nome { }`, que é criado se ainda não existir. */
    private fun put(s: String, block: String, lines: List<String>): String {
        val b = Gradle.block(Gradle.clean(s), block)
        if (b == null) { val at = android(s); return s.substring(0, at) + "\n    $block {\n" + lines.joinToString("") { "        $it\n" } + "    }" + s.substring(at) }
        val at = b.first + b.second.trimEnd().length
        return s.substring(0, at) + "\n" + lines.joinToString("\n") { "        $it" } + "\n    " + s.substring(b.first + b.second.length)
    }
    /** Um tipo de testes que parte do `debug`. Com outro identificador, instala-se ao lado das outras versões. */
    fun addType(gradle: String, name: String): String {
        check(gradle, name)
        return put(gradle, "buildTypes", listOf("create(\"$name\") {", "    initWith(getByName(\"debug\"))", "    applicationIdSuffix = \".${name.lowercase()}\"", "    versionNameSuffix = \"-$name\"", "    matchingFallbacks += listOf(\"debug\")", "}"))
    }
    fun addFlavor(gradle: String, name: String): String {
        check(gradle, name)
        val t = Gradle.clean(gradle)
        val dim = Regex("\\bflavorDimensions\\b[^\\n]*?[\"']([^\"']+)[\"']").find(t)?.groupValues?.get(1)
        val s = if (dim != null) gradle else { val at = android(gradle); gradle.substring(0, at) + "\n    flavorDimensions += \"versao\"" + gradle.substring(at) }
        return put(s, "productFlavors", listOf("create(\"$name\") {", "    dimension = \"${dim ?: "versao"}\"", "    applicationIdSuffix = \".${name.lowercase()}\"", "}"))
    }
}
