package pt.forja.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProjectTreeTest {
    private fun flat(l: List<ProjectTree.Node>): List<ProjectTree.Node> = l.flatMap { listOf(it) + flat(it.children) }
    private fun android(files: List<String>, folders: List<String> = emptyList()) = ProjectTree.nodes(ProjectTree.View.ANDROID, "Loja", files, folders)
    private fun draw(l: List<ProjectTree.Node>) = ProjectTree.rows(l, flat(l).map { it.key }.toSet()).joinToString("\n") { "  ".repeat(it.depth) + it.node.name + (it.node.note?.let { n -> " ($n)" } ?: "") }

    private val S = "app/src/main"
    private val FILES = listOf(
        "$S/AndroidManifest.xml", "app/src/debug/AndroidManifest.xml", "$S/java/com/a/loja/MainActivity.kt", "$S/java/com/a/loja/ui/theme/Theme.kt",
        "app/src/test/java/com/a/loja/SomaTest.kt", "app/src/androidTest/java/com/a/loja/EcraTest.kt", "$S/assets/dados/a.json",
        "$S/res/values/strings.xml", "$S/res/values-en/strings.xml", "$S/res/values/colors.xml", "app/src/debug/res/values/strings.xml",
        "$S/res/mipmap-anydpi-v26/ic_launcher.xml", "$S/res/mipmap-hdpi/ic_launcher.webp", "$S/res/drawable/ic_a.xml",
        "app/build.gradle.kts", "app/proguard-rules.pro", "app/debug.keystore", "build.gradle.kts", "settings.gradle.kts", "gradle.properties", "local.properties",
        "gradle/libs.versions.toml", "gradle/wrapper/gradle-wrapper.properties", "gradle/wrapper/gradle-wrapper.jar", "gradlew", "README.md"
    )

    @Test fun vistaAndroid() = assertEquals("""
        app
          manifests
            AndroidManifest.xml
            AndroidManifest.xml (debug)
          kotlin+java
            com.a.loja
              ui.theme
                Theme.kt
              MainActivity.kt
            com.a.loja (androidTest)
              EcraTest.kt
            com.a.loja (test)
              SomaTest.kt
          assets
            dados
              a.json
          res
            drawable
              ic_a.xml
            mipmap
              ic_launcher (2)
                ic_launcher.xml (anydpi-v26)
                ic_launcher.webp (hdpi)
            values
              colors.xml
              strings.xml (3)
                strings.xml
                strings.xml (en)
                strings.xml (debug)
        Gradle Scripts
          build.gradle.kts (Projeto: Loja)
          build.gradle.kts (Módulo :app)
          proguard-rules.pro (Regras do R8 para :app)
          gradle.properties (Propriedades do projeto)
          gradle-wrapper.properties (Versão do Gradle)
          libs.versions.toml (Catálogo de versões)
          local.properties (Localização do SDK)
          settings.gradle.kts (Definições do projeto)
        Outros ficheiros
          app
            debug.keystore
          gradle/wrapper
            gradle-wrapper.jar
          gradlew
          README.md
    """.trimIndent(), draw(android(FILES)))

    /** Nenhum ficheiro se perde nem aparece duas vezes, e as chaves repetidas fechavam a app. */
    private fun whole(name: String, files: List<String>, folders: List<String>) {
        for (v in ProjectTree.View.entries) {
            val all = flat(ProjectTree.nodes(v, name, files, folders))
            assertEquals("$name $v", files.sorted(), all.filter { !it.dir }.map { it.path!! }.sorted())
            assertEquals("$name $v", emptyList<String>(), all.groupBy { it.key }.filterValues { it.size > 1 }.keys.toList())
            val nodes = ProjectTree.nodes(v, name, files, folders)
            for (f in files) assertTrue("$name $v $f", ProjectTree.rows(nodes, ProjectTree.reveal(nodes, f)!!.toSet()).any { it.node.path == f })
        }
    }
    @Test fun nadaSePerde() {
        whole("Loja", FILES, emptyList())
        whole("Estranho", FILES + listOf("$S/res/solto.xml", "$S/res/raw/a/b.txt", "$S/java/Solto.kt", "$S/kotlin/com/a/loja/K.kt", "core/data/build.gradle.kts", "core/data/src/main/kotlin/d/D.kt", "core/build.gradle", "docs/a.md", "src/main/java/R.kt"), listOf("vazia", "docs", "$S/res/values-fr", "$S/java/com/a/loja/data", "$S/java", "app"))
        val d = File.createTempFile("arvore", "").apply { delete(); mkdirs() }
        try { for (t in Templates.ALL) { val p = Templates.create(d, t.id, "a.b", t.id); whole(t.id, p.all().map { p.rel(it) }, p.folders()) } } finally { d.deleteRecursively() }
    }

    @Test fun apagarNaoLevaOModulo() {
        val all = flat(android(FILES, listOf("docs")))
        for (k in listOf("app//", "//app", "//gradle/wrapper", "app//res", "app//code", "app//res/values")) assertEquals(k, null, all.first { it.key == k }.path)
        assertEquals("docs", all.first { it.key == "//docs" }.path)
        assertEquals("$S/res/drawable", all.first { it.key == "app//res/drawable" }.path)
    }

    @Test fun ondeSeCria() {
        val n = android(FILES, listOf("$S/res/values-fr", "$S/java/com/a/loja/data")); val all = flat(n)
        assertEquals("$S/java", all.first { it.name == "kotlin+java" }.folder)
        assertEquals("$S/res", all.first { it.name == "res" }.folder)
        all.first { it.name == "values" }.let { assertEquals("$S/res/values", it.folder); assertTrue("$S/res/values-en" in it.also) }
        assertEquals(listOf("$S/java/com/a/loja/ui"), all.first { it.name == "ui.theme" }.also)
        assertEquals(emptyList<String>(), all.first { it.name == "com.a.loja" }.also)
        // uma pasta acabada de criar fica à vista, mesmo vazia
        for (f in listOf("$S/res/values-fr", "$S/java/com/a/loja/data")) assertTrue(f, ProjectTree.rows(n, ProjectTree.reveal(n, f)!!.toSet()).any { it.node.path == f })
        assertEquals(null, ProjectTree.reveal(n, "nao/existe"))
    }

    @Test fun variosModulosESemGradle() {
        val n = android(listOf("app/build.gradle.kts", "$S/AndroidManifest.xml", "core/data/build.gradle.kts", "core/data/src/main/kotlin/d/D.kt", "build.gradle.kts"))
        assertEquals(listOf("app", "core:data", "Gradle Scripts"), n.map { it.name })
        // sem código nem recursos ainda há onde carregar no "+"
        assertEquals(listOf("manifests", "kotlin+java", "res"), n[0].children.map { it.name })
        assertEquals(listOf("kotlin+java"), n[1].children.map { it.name })
        assertFalse(ProjectTree.groups(listOf("a.kt", "b/c.kt")))
        assertEquals("b\n  c.kt\na.kt", draw(android(listOf("a.kt", "b/c.kt"))))
    }
}
