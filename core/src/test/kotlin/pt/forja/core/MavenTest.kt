package pt.forja.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MavenTest {
    private fun tmp() = File.createTempFile("maven", "").apply { delete(); mkdirs(); deleteOnExit() }
    private fun zip(vararg e: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> e.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray()
    private class Server : Fetch {
        val files = HashMap<String, ByteArray>(); val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        override fun get(url: String): ByteArray? { asked += url; return files[url] }
        fun put(c: String, body: String = "", packaging: String = "jar", file: ByteArray? = ByteArray(3), parent: String = "", repo: String = Maven.CENTRAL) {
            val (g, n, v) = c.split(':'); val u = "$repo/${g.replace('.', '/')}/$n/$v/$n-$v"
            files["$u.pom"] = "<project>$parent<groupId>$g</groupId><artifactId>$n</artifactId><version>$v</version><packaging>$packaging</packaging>$body</project>".toByteArray()
            if (file != null && packaging != "pom") files["$u.$packaging"] = file
        }
    }
    private fun dep(c: String, more: String = "") = c.split(':').let { "<dependency><groupId>${it[0]}</groupId><artifactId>${it[1]}</artifactId>${it.getOrNull(2)?.let { v -> "<version>$v</version>" } ?: ""}$more</dependency>" }
    private fun deps(vararg d: String) = "<dependencies>${d.joinToString("")}</dependencies>"
    private fun c(s: String) = s.split(':').let { Coordinate(it[0], it[1], it[2]) }

    @Test fun versoes() {
        val l = listOf("1.0.0-alpha01", "1.0.0-alpha10", "1.0.0-beta01", "1.0.0-rc1", "1.0", "1.0.1", "1.2", "1.10", "2.0.21", "2.0.21-1.0.28")
        for (i in l.indices) for (j in l.indices) assertEquals("${l[i]} ${l[j]}", i.compareTo(j), Integer.signum(Maven.compare(l[i], l[j])))
        assertEquals(0, Maven.compare("1.0", "1.0.0")); assertEquals("1.2", Maven.lower("[1.2,2.0)"))
    }

    /** O código-fonte só se pede uma vez, mesmo quando a biblioteca não o publica. */
    @Test fun codigoFonteParaADocumentacao() {
        val p = tmp(); val m2 = File(p, "m2").apply { mkdirs() }; val s = Server()
        Libraries.listFile(p).apply { parentFile!!.mkdirs() }.writeText("carimbo\nlib\tx.y:a:1.0\t$m2/a-1.0.jar\t\nlib\tandroidx.b:b:2\t$m2/b-2-aar/classes.jar\t$m2/b-2-aar")
        s.files["${Maven.CENTRAL}/x/y/a/1.0/a-1.0-sources.jar"] = ByteArray(5)
        assertTrue(Libraries.fetchSources(p, "x.y:a:1.0", s)); assertEquals(5L, File(m2, "a-1.0-sources.jar").length())
        assertFalse(Libraries.fetchSources(p, "androidx.b:b:2", s)); assertEquals("${Maven.GOOGLE}/androidx/b/b/2/b-2-sources.jar", s.asked.first { "androidx" in it })
        val n = s.asked.size; assertFalse(Libraries.fetchSources(p, "androidx.b:b:2", s)); assertTrue(Libraries.fetchSources(p, "x.y:a:1.0", s)); assertEquals(n, s.asked.size)
        assertFalse(Libraries.fetchSources(p, "nao:existe:1", s)); assertTrue(Libraries.read(p).all { Libraries.sources(it).parentFile == m2 })
        p.deleteRecursively()
    }

    @Test fun ficaAVersaoMaisAltaEIgnoraOQueNaoCorre() {
        val s = Server()
        s.put("x:a:1", deps(dep("x:b:1"), dep("x:c:1"), dep("x:t:1", "<scope>test</scope>"), dep("x:o:1", "<optional>true</optional>"), dep("x:d:1", "<exclusions><exclusion><groupId>x</groupId><artifactId>e</artifactId></exclusion></exclusions>")))
        // a versão antiga de b pede z; a nova já não
        s.put("x:b:1", deps(dep("x:z:1"))); s.put("x:b:2"); s.put("x:c:1", deps(dep("x:b:2"), dep("k:pronta:9"))); s.put("x:z:1")
        s.put("x:d:1", deps(dep("x:e:1")))
        val m = Maven(tmp(), http = s)
        assertEquals(listOf("x:a:1", "x:b:2", "x:c:1", "x:d:1"), m.resolve(listOf(c("x:a:1")), provided = { it == "k:pronta" }).map { it.at.toString() }.sorted())
        assertTrue(s.asked.none { "pronta" in it })
    }

    @Test fun paisPropriedadesEBom() {
        val s = Server()
        s.put("p:pai:5", "<properties><v.b>3</v.b></properties><dependencyManagement>" + deps(dep("x:b:\${v.b}"), dep("p:bom:1", "<type>pom</type><scope>import</scope>")) + "</dependencyManagement>", "pom")
        s.put("p:bom:1", "<dependencyManagement>" + deps(dep("x:g:7")) + "</dependencyManagement>", "pom")
        s.put("x:a:1", deps(dep("x:b"), dep("x:g")), parent = "<parent><groupId>p</groupId><artifactId>pai</artifactId><version>5</version></parent>")
        s.put("x:b:3"); s.put("x:g:7")
        assertEquals(listOf("x:a:1", "x:b:3", "x:g:7"), Maven(tmp(), http = s).resolve(listOf(c("x:a:1"))).map { it.at.toString() }.sorted())
        assertEquals("7", Maven(tmp(), http = s).platform(c("p:bom:1"))["x:g"])
    }

    @Test fun multiplataformaEscolheOAndroid() {
        val s = Server()
        s.put("x:m:1", "<!-- do_not_remove: published-with-gradle-metadata -->", file = null)
        fun v(n: String, t: String) = """{"name":"$n","attributes":{"org.gradle.category":"library","org.gradle.usage":"java-runtime","org.jetbrains.kotlin.platform.type":"$t"},"available-at":{"url":"u","group":"x","module":"m-$n","version":"1"}}"""
        s.files["${Maven.CENTRAL}/x/m/1/m-1.module"] = """{"variants":[${v("jvm", "jvm")},${v("ios", "native")},${v("android", "androidJvm")}]}""".toByteArray()
        s.put("x:m-android:1", packaging = "aar"); s.put("x:m-jvm:1")
        assertEquals(listOf("x:m-android:1"), Maven(tmp(), http = s).resolve(listOf(c("x:m:1"))).map { it.at.toString() })
    }

    @Test fun recusaFicheiroDanificado() {
        val s = Server(); s.put("x:a:1"); s.files["${Maven.CENTRAL}/x/a/1/a-1.jar.sha1"] = "0000000000000000000000000000000000000000".toByteArray()
        val e = assertThrows(java.io.IOException::class.java) { Maven(tmp(), http = s).resolve(listOf(c("x:a:1"))) }
        assertTrue(e.message!!, "danificado" in e.message!!)
    }

    @Test fun insisteQuandoARedeFalha() {
        val s = Server(); s.put("com.android.tools.build:apksig:8.7.0", repo = Maven.GOOGLE)
        val seen = java.util.concurrent.ConcurrentHashMap<String, Int>()
        // cada endereço falha duas vezes e responde à terceira
        val weak = Fetch { u -> if (seen.merge(u, 1, Int::plus)!! < 3) throw java.net.SocketTimeoutException("timeout"); s.get(u) }
        assertEquals(listOf("com.android.tools.build:apksig:8.7.0"), Maven(tmp(), http = weak, pause = 1).resolve(listOf(c("com.android.tools.build:apksig:8.7.0"))).map { it.at.toString() })
        fun error(e: java.io.IOException) = assertThrows(java.io.IOException::class.java) { Maven(tmp(), http = { throw e }, pause = 1).resolve(listOf(c("x:a:1"))) }.message!!
        assertTrue("Sem Internet" in error(java.net.UnknownHostException("h"))); assertTrue("ligação" in error(java.net.ConnectException("h")))
    }

    @Test fun leOGradle() {
        val cat = Gradle.catalog("[versions]\nroom = \"2.6.1\"\n[libraries]\nandroidx-room-runtime = { module = \"androidx.room:room-runtime\", version.ref = \"room\" }\nroom-ktx = { group = \"androidx.room\", name = \"room-ktx\", version.ref = \"room\" }\ngson = \"com.google.code.gson:gson:2.11.0\"\n[bundles]\ndados = [\n  \"room-ktx\",\n  \"gson\"\n]\n[plugins]\nksp = { id = \"com.google.devtools.ksp\", version = \"1\" }\n")
        val g = """
            plugins { id("com.android.application"); alias(libs.plugins.ksp); kotlin("android") }
            val v = "1.5" // não "é": comentário
            dependencies {
                // implementation("nao:existe:1")
                implementation(platform("g:bom:2024.10"))
                implementation("g:sem-versao")
                implementation("g:var:${'$'}v")
                api(libs.androidx.room.runtime)
                implementation(libs.bundles.dados)
                testImplementation(kotlin("test"))
                implementation(project(":dados"))
                implementation(projects.core.redeLocal)
                ksp("x:y:1") { isTransitive = true }
            }
        """.trimIndent()
        val d = Gradle.dependencies(g, cat)
        assertEquals(listOf("g:bom:2024.10", "g:sem-versao", "g:var:1.5", "androidx.room:room-runtime:2.6.1", "androidx.room:room-ktx:2.6.1", "com.google.code.gson:gson:2.11.0", "org.jetbrains.kotlin:kotlin-test:2.0.21", "x:y:1"), d.map { "$it" })
        assertTrue(d[0].platform); assertEquals("ksp", d.last().config)
        assertEquals(listOf(":dados", ":core:rede-local"), Gradle.projects(g))
        assertEquals(setOf("com.android.application", "com.google.devtools.ksp", "org.jetbrains.kotlin.android"), Gradle.plugins(g, cat))
        assertEquals(listOf(":app", ":dados", ":core:rede"), Gradle.modules("rootProject.name = \"x\"\ninclude(\":app\", \":dados\")\ninclude(\":core:rede\")"))
        assertEquals(listOf("https://jitpack.io"), Gradle.repositories("maven { url = uri(\"https://jitpack.io\") }"))
    }

    @Test fun receitasEmTodosOsModelos() {
        for (t in Templates.ALL) for (r in Recipe.ALL) {
            val p = Templates.create(tmp(), t.id, "com.exemplo.a", t.id); val before = p.texts()
            assertFalse(r.applied(before))
            val after = before + r.apply(before)
            assertTrue(r.title, r.applied(after)); assertTrue(r.title, r.apply(after).isEmpty())
            val d = Gradle.dependencies(after[AppConfig.GRADLE]!!)
            assertEquals(r.title, Gradle.dependencies(before[AppConfig.GRADLE]!!).size + r.lines.size, d.size)
            if (r.plugins.isNotEmpty()) { assertTrue(r.plugins.keys.all { it in Gradle.plugins(after[AppConfig.GRADLE]!!) }); assertTrue(r.plugins.all { (k, v) -> "id(\"$k\") version \"$v\" apply false" in after["build.gradle.kts"]!! }) }
            val first = d.first { it.key == r.lines[0].second.split(':').take(2).joinToString(":") }
            assertFalse(r.applied(after + (AppConfig.GRADLE to Gradle.remove(after[AppConfig.GRADLE]!!, first))))
        }
    }

    @Test fun preparaModulosEReaproveita() {
        val p = Templates.create(tmp(), "x", "com.exemplo.x", "vazio")
        val g = p.file("app/build.gradle.kts"); g.writeText(Gradle.add(Gradle.add(Gradle.add(g.readText(), "implementation", "x:aar:1"), "ksp", "x:proc:1"), "testImplementation", "x:teste:1").replace("dependencies {\n", "dependencies {\n    implementation(project(\":dados\"))\n"))
        p.file("dados").mkdirs(); p.file("dados/build.gradle.kts").writeText("plugins { id(\"com.android.library\") }\nandroid { namespace = \"com.exemplo.dados\" }\ndependencies { api(\"x:jar:1\") }\n")
        val kit = tmp(); File(kit, "coordinates.txt").writeText(Gradle.dependencies(g.readText()).filter { it.group.startsWith("androidx") }.joinToString("\n") { it.key })
        val s = Server()
        s.put("x:aar:1", deps(dep("x:jar:2")), "aar", zip("classes.jar" to "a", "AndroidManifest.xml" to "<manifest/>", "res/values/v.xml" to "<resources/>"))
        s.put("x:jar:1"); s.put("x:jar:2"); s.put("x:proc:1"); s.put("x:teste:1", deps(dep("x:jar:1")))
        listOf("symbol-processing", "symbol-processing-api", "symbol-processing-common-deps").forEach { s.put("com.google.devtools.ksp:$it:${Gradle.KSP}") }
        assertEquals(listOf(":dados", ":app"), Module.all(p.root).map { it.path }); assertEquals("com.exemplo.dados", Module.all(p.root)[0].namespace)
        val cache = tmp()
        assertEquals(emptyList<String>(), Libraries.prepare(p.root, kit, cache, s))
        val l = Libraries.read(p.root)
        assertEquals(listOf("lib x:jar:2", "lib x:aar:1", "ksp x:proc:1", "teste x:teste:1").sorted(), l.filter { it.role != Libraries.KSP_TOOL }.map { it.role + " " + it.at }.sorted())
        assertTrue(File(l.first { it.at == "x:aar:1" }.dir!!, "res/values/v.xml").isFile)
        s.asked.clear(); Libraries.prepare(p.root, kit, cache, s); assertEquals("Sem mudanças não há rede", emptyList<String>(), s.asked)
    }
}
