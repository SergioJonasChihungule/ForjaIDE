package pt.forja.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files

class VariantsTest {
    private val full = """
        plugins { id("com.android.application") }
        android {
            namespace = "com.a.loja"
            defaultConfig {
                applicationId = "com.a.loja"
                minSdk = 24
                versionCode = 3
                versionName = "1.2"
                buildConfigField("String", "API", "\"https://a.b/{x}\"")
            }
            signingConfigs { getByName("debug") { storeFile = file("debug.keystore") } }
            buildTypes {
                debug { applicationIdSuffix = ".debug"; versionNameSuffix = "-dev" }
                getByName("release") {
                    isMinifyEnabled = true
                    proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
                }
                // create("velho") { }
                create("ensaio") {
                    initWith(getByName("debug"))
                    applicationIdSuffix = ".ensaio"
                    buildConfigField("String", "API", "\"https://ensaio\"")
                }
            }
            flavorDimensions += listOf("preco", "loja")
            productFlavors {
                create("gratis") { dimension = "preco"; applicationIdSuffix = ".gratis"; versionCode = 9 }
                create("pago") { dimension = "preco"; applicationId = "com.a.pago" }
                create("play") { dimension = "loja" }
            }
        }
    """.trimIndent()

    @Test fun semNadaEscrito() {
        for (t in Templates.ALL.filter { !it.console }) {
            val g = Templates.create(Files.createTempDirectory("v").toFile(), "x", "com.a.x", t.id).texts()[AppConfig.GRADLE]!!
            val l = Variants.of(g)
            assertEquals(t.id, listOf("debug", "release"), l.map { it.name }); assertEquals(listOf(true, false), l.map { it.debuggable })
            assertEquals(listOf("com.a.x", "com.a.x"), l.map { it.applicationId }); assertTrue(l[1].minify && !l[0].minify); assertEquals(listOf("proguard-rules.pro"), l[1].rules); assertEquals(listOf("main", "debug"), l[0].sets)
        }
    }

    @Test fun combinaSaboresETipos() {
        val l = Variants.of(full)
        assertEquals(listOf("gratisPlayDebug", "gratisPlayRelease", "gratisPlayEnsaio", "pagoPlayDebug", "pagoPlayRelease", "pagoPlayEnsaio"), l.map { it.name })
        assertEquals(listOf("com.a.loja.gratis.debug", "com.a.loja.gratis", "com.a.loja.gratis.ensaio", "com.a.pago.debug", "com.a.pago", "com.a.pago.ensaio"), l.map { it.applicationId })
        assertEquals(listOf("1.2-dev", "1.2", "1.2-dev"), l.take(3).map { it.versionName }); assertEquals(listOf(9, 3), listOf(l[0], l[3]).map { it.versionCode })
        assertEquals(listOf(true, false, true), l.take(3).map { it.debuggable }); assertEquals(24, l[0].minSdk)
        assertEquals(listOf("main", "play", "gratis", "gratisPlay", "ensaio", "gratisPlayEnsaio"), l[2].sets)
        fun field(v: Variant, n: String) = v.fields.first { it.second == n }.third
        assertEquals("\"https://ensaio\"", field(l[2], "API")); assertEquals("\"https://a.b/{x}\"", field(l[0], "API")); assertEquals("\"gratisPlay\"", field(l[0], "FLAVOR")); assertEquals("\"gratis\"", field(l[0], "FLAVOR_preco"))
        assertEquals("gratisPlayRelease", Variants.publishing(l, l[2]).name); assertEquals("pagoPlayDebug", Variants.testing(l, l[4]).name); assertEquals("gratisPlayEnsaio", Variants.testing(l, l[2]).name)
        assertEquals("gratisPlayDebug", Variants.pick(l, "apagada").name); assertEquals("gratisPlayRelease", Variants.pick(l, "", true).name)
    }

    /** Os mesmos caminhos do Gradle. */
    @Test fun ondeFicaOApk() {
        val l = Variants.of(full); val o = "app/build/outputs"
        assertEquals("$o/apk/gratisPlay/debug/app-gratis-play-debug.apk", l[0].apk); assertEquals(l[0].apk, l[0].trial)
        assertEquals("$o/apk/gratisPlay/release/app-gratis-play-release.apk", l[1].apk); assertEquals("$o/apk/gratisPlay/release/app-gratis-play-release-chave-de-testes.apk", l[1].trial)
        assertEquals("$o/bundle/gratisPlayRelease/app-gratis-play-release.aab", l[1].bundle)
        val p = Templates.create(Files.createTempDirectory("v").toFile(), "x", "com.a.x", Templates.ALL.first { !it.console }.id)
        val v = Variants.read(p.root); assertEquals(Variants.APK, v[0].trial); assertEquals("$o/apk/release/app-release.apk", v[1].apk)
        val before = p.all(); p.output(v[0].trial).writeText("x")
        assertEquals("O APK não pode aparecer nos ficheiros do projeto", before, p.all()); assertEquals("*\n", p.read("app/build/.gitignore"))
    }

    @Test fun formasDoGroovy() {
        val l = Variants.of("android {\n    namespace 'a.b'\n    defaultConfig {\n        applicationId 'a.b.c'\n        minSdkVersion 21\n        versionName '2'\n    }\n    buildTypes {\n        release { minifyEnabled true }\n        beta {\n            initWith debug\n            debuggable false\n        }\n    }\n    flavorDimensions 'x'\n    productFlavors {\n        um { dimension 'x' }\n        dois { applicationId 'z.y' }\n    }\n}\n")
        assertEquals(listOf("umDebug", "umRelease", "umBeta", "doisDebug", "doisRelease", "doisBeta"), l.map { it.name })
        assertEquals("a.b.c", l[0].applicationId); assertEquals("z.y", l[3].applicationId); assertTrue(l[1].minify); assertFalse(l[2].debuggable); assertEquals(21, l[0].minSdk)
    }

    @Test fun sóEntramOsFicheirosDaVariante() {
        val v = Variants.of(full)[0]
        fun on(s: String) = Variants.includes("app/src/$s/java/A.kt", v)
        assertEquals(listOf("main", "gratis", "play", "debug", "gratisPlayDebug", "testDebug"), listOf("main", "gratis", "pago", "play", "debug", "release", "gratisPlayDebug", "pagoPlayDebug", "testDebug").filter { on(it) })
        assertTrue(Variants.includes("dados/src/release/java/A.kt", v)); assertTrue(Variants.includes("build.gradle.kts", v))
    }

    @Test fun criaTiposESabores() {
        val g = Templates.create(Files.createTempDirectory("v").toFile(), "x", "com.a.x", "vazio").texts()[AppConfig.GRADLE]!!
        val a = Variants.addType(g, "ensaio")
        assertEquals(listOf("debug", "release", "ensaio"), Variants.of(a).map { it.name }); Variants.of(a)[2].let { assertTrue(it.debuggable); assertEquals("com.a.x.ensaio", it.applicationId); assertEquals("1.0-ensaio", it.versionName) }
        val b = Variants.addFlavor(Variants.addFlavor(a, "gratis"), "pago")
        assertEquals(6, Variants.of(b).size); assertEquals(listOf("com.a.x.gratis", "com.a.x.pago"), Variants.of(b).filter { it.type == "debug" }.map { it.applicationId }); assertEquals(1, Regex("flavorDimensions").findAll(b).count())
        // o resto do ficheiro não muda e as chavetas continuam certas
        assertEquals(emptyList<String>(), g.lines().filter { it.isNotBlank() } - b.lines().toSet()); assertEquals(b.count { it == '{' }, b.count { it == '}' }); assertEquals(AppConfig.read(g), AppConfig.read(b)); assertEquals(Gradle.dependencies(g), Gradle.dependencies(b))
        println(b.substringAfter("android {").substringBefore("dependencies {"))
        val none = Variants.addType("android {\n    namespace = \"a.b\"\n}\n", "qa"); assertEquals(listOf("debug", "release", "qa"), Variants.of(none).map { it.name })
        for (n in listOf("debug", "gratis", "Maiuscula", "com espaço", "main", "testes", "")) try { Variants.addType(b, n); fail(n) } catch (_: IllegalArgumentException) { }
    }

    @Test fun guardaAEscolha() {
        val p = Templates.create(Files.createTempDirectory("v").toFile(), "x", "com.a.x", "vazio")
        assertEquals("debug", p.variant()!!.name); assertEquals("com.a.x", p.applicationId())
        p.write(AppConfig.GRADLE, Variants.addType(p.read(AppConfig.GRADLE), "ensaio")); Variants.choose(p.root, "ensaio")
        assertEquals("com.a.x.ensaio", p.applicationId()); assertTrue(p.all().none { it.name == "variante.txt" })
        assertEquals("ensaio", Project(p.root).variant()!!.name)
    }
}
