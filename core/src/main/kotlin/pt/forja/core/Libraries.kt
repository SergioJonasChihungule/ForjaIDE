package pt.forja.core

import java.io.File
import java.util.zip.ZipFile

/** Uma biblioteca pronta a usar pelo compilador. Num .aar, [dir] tem o conteúdo já extraído. */
class Prepared(val role: String, val at: String, val jars: List<File>, val dir: File?)

/**
 * Prepara as bibliotecas que um projeto pede e que não vêm com a Forja. Corre na app, porque o Java das ferramentas
 * não traz as cifras de que os servidores precisam, e deixa a lista num ficheiro que o compilador e a análise leem.
 */
object Libraries {
    const val LIB = "lib"; const val KSP = "ksp"; const val KSP_TOOL = "ferramenta-ksp"; const val PLUGIN = "plugin"; const val TEST = "teste"
    private const val FORMAT = "5"

    /** Extensões do compilador que alguns plugins do Gradle ligam. */
    private val PLUGINS = mapOf(
        "org.jetbrains.kotlin.plugin.serialization" to listOf(PLUGIN to "kotlin-serialization-compiler-plugin-embeddable"),
        "org.jetbrains.kotlin.plugin.parcelize" to listOf(PLUGIN to "kotlin-parcelize-compiler", LIB to "kotlin-parcelize-runtime"),
        "kotlin-parcelize" to listOf(PLUGIN to "kotlin-parcelize-compiler", LIB to "kotlin-parcelize-runtime")
    )
    private val STDLIB = Regex("org\\.jetbrains\\.kotlin:kotlin-stdlib(-common|-jdk7|-jdk8)?")
    /** O Room verifica as consultas com esta biblioteca, e só as versões novas trazem a parte nativa para Android. */
    private val NEWER = mapOf("org.xerial:sqlite-jdbc" to "3.46.1.3")
    /** Ferramentas só para desenhar no Android Studio: nunca entram na app. */
    private val IGNORED = setOf("androidx.compose.ui:ui-tooling")

    fun listFile(project: File) = File(project, ".forja/bibliotecas.txt")

    private fun settings(project: File) = listOf("settings.gradle.kts", "settings.gradle").map { File(project, it) }.firstOrNull { it.isFile }?.readText() ?: ""
    private fun stamp(project: File, kit: File, modules: List<Module>) = hash(FORMAT + File(kit, "coordinates.txt").readText().hashCode() + Gradle.repositories(settings(project)) + modules.joinToString { it.path + it.dependencies + it.plugins })
    private fun ready(project: File, kit: File, stamp: String) = listFile(project).let { f -> f.isFile && f.useLines { it.firstOrNull() } == stamp && read(project).all { x -> x.jars.all { it.exists() } && x.dir?.exists() != false } }
    /** Falso se as dependências mudaram desde [prepare] ou falta algum ficheiro. */
    fun ready(project: File, kit: File) = ready(project, kit, stamp(project, kit, Module.all(project)))
    /** Falso se bastarem as bibliotecas que vêm com a Forja. */
    fun needed(project: File, kit: File): Boolean {
        val c = File(kit, "coordinates.txt").readLines().toSet()
        return Module.all(project).any { m -> m.plugins.any { it in PLUGINS } || m.dependencies.any { !it.platform && it.key !in c && !STDLIB.matches(it.key) && it.key !in IGNORED && !it.config.startsWith("androidTest") } }
    }

    /** Devolve os avisos a mostrar. Só usa a rede quando as dependências mudaram ou falta algum ficheiro. */
    fun prepare(project: File, kit: File, cache: File, http: Fetch = Http, say: (String) -> Unit = {}): List<String> {
        val modules = Module.all(project)
        val settings = settings(project)
        val coordinates = File(kit, "coordinates.txt").readLines().toSet()
        val stamp = stamp(project, kit, modules)
        val out = listFile(project)
        if (ready(project, kit, stamp)) return out.readLines().filter { it.startsWith("aviso\t") }.map { it.substringAfter('\t') }

        val warnings = ArrayList<String>()
        val maven = Maven(File(cache, "m2"), Gradle.repositories(settings), http, say)
        val deps = modules.flatMap { it.dependencies }.distinct().filter { it.key !in IGNORED && !it.config.startsWith("androidTest") && !it.config.startsWith("release") }
        val bundled = { k: String -> k in coordinates || STDLIB.matches(k) || k in IGNORED }
        val platforms = deps.filter { it.platform && it.version != null && it.key !in coordinates }
        val managed = HashMap<String, String>()
        platforms.forEach { p -> maven.platform(Coordinate(p.group, p.name, p.version!!)).forEach { (k, v) -> managed.merge(k, v) { a, b -> if (Maven.compare(a, b) >= 0) a else b } } }
        fun roots(l: List<Dependency>) = l.filter { !it.platform }.map { Coordinate(it.group, it.name, it.version?.let { v -> Maven.lower(v) } ?: managed[it.key] ?: throw IllegalArgumentException("Falta a versão de ${it.key} no build.gradle.kts")) }

        // o que vem com a Forja fica sempre na versão dela: o DEX já está preparado
        deps.filter { it.key in coordinates && it.version != null && !it.platform }.forEach { d ->
            val have = bundledVersion(kit, d.group, d.name)
            if (have != null && Maven.compare(d.version!!, have) > 0) warnings += "${d.key}: pediste ${d.version}, mas é usada a $have, que vem com a Forja"
        }
        val lines = ArrayList<String>()
        fun put(role: String, l: List<Artifact>) = l.forEach { a ->
            val x = if (a.aar) explode(a) else null
            val jars = if (x == null) listOf(a.file) else listOf(File(x, "classes.jar")).filter { it.isFile } + File(x, "libs").listFiles().orEmpty().filter { it.extension == "jar" }.sorted()
            lines += listOf(role, a.at.toString(), jars.joinToString("|") { it.path }, x?.path ?: "").joinToString("\t")
        }
        val plugins = modules.flatMap { it.plugins }.toSet()
        fun kotlin(n: String) = Coordinate("org.jetbrains.kotlin", n, Gradle.KOTLIN)
        val extras = plugins.flatMap { PLUGINS[it].orEmpty() }.distinct()
        val main = deps.filter { it.config in RUNTIME }.filter { !bundled(it.key) }
        val libs = maven.resolve(roots(main) + extras.filter { it.first == LIB }.map { kotlin(it.second) }, managed, bundled)
        put(LIB, libs)
        extras.filter { it.first == PLUGIN }.forEach { (_, n) -> put(PLUGIN, maven.resolve(listOf(kotlin(n)), provided = { it != "org.jetbrains.kotlin:$n" })) }

        val processors = deps.filter { it.config == "ksp" || it.config == "kapt" }
        if (processors.isNotEmpty()) {
            if (processors.any { it.config == "kapt" }) warnings += "kapt é tratado como KSP: " + processors.filter { it.config == "kapt" }.joinToString { it.name }
            val host = { k: String -> STDLIB.matches(k) || k == "com.google.devtools.ksp:symbol-processing-api" }
            put(KSP, maven.resolve(roots(processors), managed + NEWER, host))
            val tool = listOf("symbol-processing", "symbol-processing-api", "symbol-processing-common-deps")
            put(KSP_TOOL, maven.resolve(tool.map { Coordinate("com.google.devtools.ksp", it, Gradle.KSP) }, provided = { k -> k.startsWith("org.jetbrains.kotlin:") || "kotlinx-coroutines" in k }))
        }
        val tests = deps.filter { it.config.startsWith("test") && !it.platform && !bundled(it.key) }
        if (tests.isNotEmpty()) {
            val have = libs.map { it.at.key }.toSet()
            put(TEST, maven.resolve(roots(tests), managed + libs.associate { it.at.key to it.at.version }, { k -> bundled(k) || k in have }))
        }
        out.parentFile!!.mkdirs()
        out.writeText((listOf(stamp) + warnings.map { "aviso\t$it" } + lines).joinToString("\n"))
        return warnings
    }

    fun read(project: File): List<Prepared> = listFile(project).takeIf { it.isFile }?.readLines().orEmpty().drop(1).mapNotNull { l ->
        val p = l.split('\t'); if (p.size < 4) null else Prepared(p[0], p[1], p[2].split('|').filter { it.isNotEmpty() }.map { File(it) }, p[3].takeIf { it.isNotEmpty() }?.let { File(it) })
    }

    /** Onde fica o código-fonte de uma biblioteca, para mostrar a documentação. Vazio se ela não o publicar. */
    fun sources(l: Prepared): File {
        val (_, n, v) = l.at.split(':')
        return File((l.dir ?: l.jars.first()).parentFile, "$n-$v-sources.jar")
    }
    /** Descarrega o código-fonte de [at], que [read] tem de conhecer. Devolve false se a biblioteca não o publicar. */
    fun fetchSources(project: File, at: String, http: Fetch = Http): Boolean {
        val l = read(project).firstOrNull { it.at == at } ?: return false
        val f = sources(l); if (f.exists()) return f.length() > 0
        val (g, n, v) = at.split(':')
        val b = (Gradle.repositories(settings(project)) + Maven.GOOGLE + Maven.CENTRAL).distinct().sortedBy { (it == Maven.GOOGLE) != (g.startsWith("androidx.") || g.startsWith("com.google.")) }.firstNotNullOfOrNull { http.get("$it/${g.replace('.', '/')}/$n/$v/$n-$v-sources.jar") }
        val tmp = File.createTempFile("fontes", null, f.parentFile)
        tmp.writeBytes(b ?: ByteArray(0))
        if (!tmp.renameTo(f)) { tmp.delete(); throw java.io.IOException("Não foi possível guardar $f") }
        return b != null
    }

    /** As bibliotecas do AndroidX trazem a própria versão dentro do .jar. */
    fun bundledVersion(kit: File, group: String, name: String): String? = listOf("", "-android", "-jvm").firstNotNullOfOrNull { s ->
        File(kit, "libs/$group.$name$s.jar").takeIf { it.isFile }?.let { f -> ZipFile(f).use { z -> z.getEntry("META-INF/${group}_$name.version")?.let { e -> z.getInputStream(e).use { it.readBytes() }.toString(Charsets.UTF_8).trim() } } }
    }

    private fun explode(a: Artifact): File {
        val dir = File(a.file.parentFile, a.file.nameWithoutExtension + "-aar")
        val ok = File(dir, ".pronto")
        if (ok.exists()) return dir
        dir.deleteRecursively(); dir.mkdirs()
        ZipFile(a.file).use { z ->
            for (e in z.entries()) {
                val f = File(dir, e.name)
                require(f.canonicalPath.startsWith(dir.canonicalPath)) { "Pacote inseguro: ${a.at}" }
                if (e.isDirectory) f.mkdirs() else { f.parentFile!!.mkdirs(); z.getInputStream(e).use { i -> f.outputStream().use { i.copyTo(it) } } }
            }
        }
        ok.writeText("")
        return dir
    }
    private fun hash(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    private val RUNTIME = setOf("api", "implementation", "compileOnly", "runtimeOnly", "debugImplementation", "debugApi")
}

/** Bibliotecas conhecidas em versões que funcionam com o Kotlin da Forja, com tudo o que é preciso para as usar. */
class Recipe(val title: String, val about: String, val group: String, val lines: List<Pair<String, String>>, val plugins: Map<String, String> = emptyMap(), val permissions: List<String> = emptyList()) {
    /** Devolve os ficheiros mudados: dependências, plugins para o Gradle e permissões. */
    fun apply(files: Map<String, String>): Map<String, String> {
        val out = HashMap<String, String>()
        val app = requireNotNull(files[AppConfig.GRADLE]) { "Falta ${AppConfig.GRADLE}" }
        out[AppConfig.GRADLE] = plugins.keys.fold(lines.fold(app) { t, (c, n) -> Gradle.add(t, c, n) }) { t, p -> Gradle.addPlugin(t, p) }
        files["build.gradle.kts"]?.let { r -> if (plugins.isNotEmpty()) out["build.gradle.kts"] = plugins.entries.fold(r) { t, (p, v) -> Gradle.addPlugin(t, p, v) } }
        files[AppConfig.MANIFEST]?.let { m -> if (permissions.isNotEmpty()) out[AppConfig.MANIFEST] = permissions.fold(m) { t, p -> AppConfig.setPermission(t, p, true) } }
        return out.filter { (k, v) -> files[k] != v }
    }
    fun applied(files: Map<String, String>): Boolean = files[AppConfig.GRADLE]?.let { t -> val have = Gradle.dependencies(t).map { it.config to it.key }.toSet(); lines.all { (c, n) -> c to n.removePrefix("platform(\"").split(':').take(2).joinToString(":") in have } } ?: false

    companion object {
        private val KSP = mapOf("com.google.devtools.ksp" to Gradle.KSP)
        private fun i(vararg n: String) = n.map { "implementation" to it }
        val ALL = listOf(
            Recipe("Room", "Base de dados local com SQL verificado", "Dados", i("androidx.room:room-runtime:2.6.1", "androidx.room:room-ktx:2.6.1") + ("ksp" to "androidx.room:room-compiler:2.6.1"), KSP),
            Recipe("DataStore", "Guardar preferências", "Dados", i("androidx.datastore:datastore-preferences:1.1.1")),
            Recipe("Paging", "Listas grandes, página a página", "Dados", i("androidx.paging:paging-runtime:3.3.2", "androidx.paging:paging-compose:3.3.2")),
            Recipe("Retrofit", "Pedidos a uma API com JSON", "Rede", i("com.squareup.retrofit2:retrofit:2.11.0", "com.squareup.retrofit2:converter-gson:2.11.0"), permissions = listOf("INTERNET")),
            Recipe("OkHttp", "Cliente HTTP", "Rede", i("com.squareup.okhttp3:okhttp:4.12.0"), permissions = listOf("INTERNET")),
            Recipe("Ktor", "Cliente HTTP em Kotlin", "Rede", i("io.ktor:ktor-client-android:2.3.12", "io.ktor:ktor-client-content-negotiation:2.3.12", "io.ktor:ktor-serialization-kotlinx-json:2.3.12"), mapOf("org.jetbrains.kotlin.plugin.serialization" to Gradle.KOTLIN), listOf("INTERNET")),
            Recipe("Serialização de Kotlin", "JSON com @Serializable", "Rede", i("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3"), mapOf("org.jetbrains.kotlin.plugin.serialization" to Gradle.KOTLIN)),
            Recipe("Gson", "JSON para objetos", "Rede", i("com.google.code.gson:gson:2.11.0")),
            Recipe("Hilt", "Injeção de dependências da Google", "Arquitetura", i("com.google.dagger:hilt-android:2.52", "androidx.hilt:hilt-navigation-compose:1.2.0") + ("ksp" to "com.google.dagger:hilt-android-compiler:2.52"), KSP + ("com.google.dagger.hilt.android" to "2.52")),
            Recipe("Koin", "Injeção de dependências sem geração de código", "Arquitetura", i("io.insert-koin:koin-android:3.5.6", "io.insert-koin:koin-androidx-compose:3.5.6")),
            Recipe("WorkManager", "Tarefas em segundo plano", "Arquitetura", i("androidx.work:work-runtime-ktx:2.9.1")),
            Recipe("Coil", "Imagens da Internet em Compose", "Interface", i("io.coil-kt:coil-compose:2.7.0"), permissions = listOf("INTERNET")),
            Recipe("Lottie", "Animações em JSON", "Interface", i("com.airbnb.android:lottie-compose:6.5.2")),
            Recipe("Splash Screen", "Ecrã de arranque", "Interface", i("androidx.core:core-splashscreen:1.0.1")),
            Recipe("JUnit", "Testes unitários", "Testes", listOf("testImplementation" to "junit:junit:4.13.2")),
            Recipe("Testes de corrotinas", "runTest e tempo virtual", "Testes", listOf("testImplementation" to "junit:junit:4.13.2", "testImplementation" to "org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1"))
        )
    }
}

/** Procura no Maven Central e, para os grupos da Google, no índice dela. */
object MavenSearch {
    class Found(val group: String, val name: String, val version: String)
    @Suppress("UNCHECKED_CAST")
    fun search(q: String, http: Fetch = Http): List<Found> {
        val t = q.trim(); if (t.length < 3) return emptyList()
        val google = if (Regex("(androidx|com\\.google|com\\.android)\\.[\\w.]+").matches(t.substringBefore(':'))) index(t.substringBefore(':'), http).filter { t.substringAfter(':', "") in it.name } else emptyList()
        val u = "https://search.maven.org/solrsearch/select?rows=30&wt=json&q=" + java.net.URLEncoder.encode(if (':' in t) "g:${t.substringBefore(':')} AND a:${t.substringAfter(':')}*" else t, "UTF-8")
        val b = http.get(u) ?: return google
        val docs = ((Json.parse(b.toString(Charsets.UTF_8)) as Map<String, Any?>)["response"] as? Map<String, Any?>)?.get("docs") as? List<Map<String, Any?>> ?: return google
        return google + docs.mapNotNull { d -> Found(d["g"] as? String ?: return@mapNotNull null, d["a"] as String, d["latestVersion"] as? String ?: return@mapNotNull null) }
    }
    private fun index(group: String, http: Fetch): List<Found> {
        val x = http.get("${Maven.GOOGLE}/${group.replace('.', '/')}/group-index.xml")?.toString(Charsets.UTF_8) ?: return emptyList()
        return Regex("<([\\w.-]+) versions=\"([^\"]+)\"").findAll(x).map { m ->
            val l = m.groupValues[2].split(','); Found(group, m.groupValues[1], l.lastOrNull { !Regex("alpha|beta|rc|dev", RegexOption.IGNORE_CASE).containsMatchIn(it) } ?: l.last())
        }.toList()
    }
}
