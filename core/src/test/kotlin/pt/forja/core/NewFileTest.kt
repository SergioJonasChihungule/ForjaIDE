package pt.forja.core

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class NewFileTest {
    private val src = "app/src/main/java/a/b"
    private val res = "app/src/main/res"
    private fun <T> project(f: (Project) -> T): T { val d = Files.createTempDirectory("n").toFile(); try { return f(Templates.create(d, "X", "a.b", "vazio")) } finally { d.deleteRecursively() } }
    private fun tree(p: Project) = p.all().map { p.rel(it) }
    private fun best(p: Project, folder: String) = NewFile.place(p.texts(), tree(p), folder).best
    private fun free(p: Project, folder: String, name: String) = NewFile.plan(p.texts(), tree(p), folder, NewFile.FREE, name).let { it.files[it.open]!! }
    private fun fails(f: () -> Unit) { try { f() } catch (_: IllegalArgumentException) { return }; fail("Devia ter recusado") }

    @Test fun aPastaDecide() = project { p ->
        fun first(f: String) = best(p, f).first().let { it.kind?.name ?: it.id }
        assertEquals("SCREEN", first(src)); assertEquals("SCREEN", first("$src/ui")); assertEquals("COMPONENT", first("$src/ui/components")); assertEquals("COLORS", first("$src/ui/theme"))
        assertEquals("DATA", first("$src/data/model")); assertEquals("REPOSITORY", first("$src/data/repository")); assertEquals("VIEWMODEL", first("$src/viewmodel")); assertEquals("SERVICE", first("$src/service"))
        assertEquals("teste", first("app/src/test/java/a/b")); assertEquals("vetor", first("$res/drawable")); assertEquals("fluxo", first(".github/workflows")); assertEquals("catalogo", first("gradle"))
        // o que já existe e só pode haver um não volta a ser proposto
        assertEquals(listOf("colors.xml", "dimens.xml", "valores"), best(p, "$res/values").map { it.id }); assertEquals("strings.xml", first("$res/values-en"))
        assertTrue(best(p, res).none { it.fixed == "strings.xml" }); assertTrue(best(p, "").any { it.fixed == "README.md" } && best(p, "").none { it.fixed == ".gitignore" })
    }

    /** Em todas as pastas, cada opção tem de dar um nome que se possa criar logo e um ficheiro com estrutura. */
    @Test fun todasAsOpcoes() = project { p ->
        val extra = listOf("ui", "ui/perfil", "ui/components", "data", "data/repository", "viewmodel", "util", "navigation", "service", "receiver").map { "$src/$it" } + listOf("app/src/test/java/a/b", "app/src/androidTest/java", "app/src/main/assets", "docs", "app/libs") +
            listOf("values-en", "values-night", "layout", "menu", "anim", "animator", "color", "xml", "raw", "font", "drawable").map { "$res/$it" }
        for (folder in p.folders() + extra + "") {
            val pl = NewFile.place(p.texts(), tree(p), folder)
            assertEquals(folder, pl.all.size, pl.all.map { it.id }.toSet().size)
            for (o in pl.all) if (o != NewFile.FREE) {
                val n = NewFile.suggest(p.texts(), tree(p), folder, o); val m = NewFile.plan(p.texts(), tree(p), folder, o, n)
                assertTrue("$folder ${o.id}", m.files[m.open]!!.isNotBlank()); assertTrue(m.open, if (folder.isEmpty()) '/' !in m.open else m.open.startsWith("$folder/"))
                for ((path, s) in m.files) {
                    assertTrue("$path: $s", Regex("@[A-Z]+@").find(s) == null)
                    if (path.endsWith(".xml")) javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(s.trimStart().byteInputStream())
                    if (path.endsWith(".kt")) { assertEquals(path, Editing.format(s), s); ProjectIndex().also { it.update(mapOf(path to s)); assertEquals(path + s, emptyList<String>(), it.problems(path, s).map { x -> x.message }) } }
                }
            }
        }
    }

    @Test fun nomesInteligentes() = project { p ->
        fun sug(folder: String, k: Scaffold.Kind) = NewFile.suggest(p.texts(), tree(p), folder, NewFile.place(p.texts(), tree(p), folder).all.first { it.kind == k })
        assertEquals("Perfil", sug("$src/ui/perfil", Scaffold.Kind.SCREEN)); assertEquals("Carrinho", sug("$src/ui/carrinho", Scaffold.Kind.SCREEN))
        val m = NewFile.plan(p.texts(), tree(p), "$src/ui/carrinho", best(p, "$src/ui/carrinho")[0], "carrinho de compras screen.kt")
        assertEquals("$src/ui/carrinho/CarrinhoDeComprasScreen.kt", m.open); m.files.forEach { (a, b) -> p.write(a, b) }
        // o ecrã existe: falta o ViewModel dele
        assertEquals(Scaffold.Kind.VIEWMODEL, best(p, "$src/ui/carrinho")[0].kind); assertEquals("CarrinhoDeCompras", sug("$src/ui/carrinho", Scaffold.Kind.VIEWMODEL))
        p.write("$src/model/Livro.kt", free(p, "$src/model", "Livro.kt"))
        val o = best(p, "$src/data/repository")[0]; assertEquals("Livro", sug("$src/data/repository", o.kind!!))
        val r = NewFile.plan(p.texts(), tree(p), "$src/data/repository", o, "Livro"); assertTrue(r.files[r.open]!!.let { "import a.b.model.Livro\n" in it && "Flow<List<Livro>>" in it })
        // `java` não é pacote
        assertEquals("$src/PerfilScreen.kt", NewFile.plan(p.texts(), tree(p), "app/src/main/java", best(p, "app/src/main/java")[0], "Perfil").open)
        val i = best(p, "$res/drawable")[0]; assertEquals("$res/drawable/icone_novo.xml", NewFile.plan(p.texts(), tree(p), "$res/drawable", i, "Ícone Novo.xml").open)
        fails { NewFile.plan(p.texts(), tree(p), src, best(p, src)[0], "") }; fails { NewFile.plan(p.texts(), tree(p), src, best(p, src)[0], "9") }; fails { free(p, src, "mainactivity.kt") }; fails { free(p, src, "../x.kt") }
    }

    @Test fun nomeLivre() = project { p ->
        assertTrue("@Composable" in free(p, src, "PerfilScreen")); assertTrue(": ViewModel()" in free(p, src, "PerfilViewModel.kt")); assertTrue("data class Livro(" in free(p, "$src/model", "Livro.kt"))
        assertEquals("package a.b\n\nclass Conta {\n}\n", free(p, src, "Conta.kt")); assertEquals("package a.b\n\ninterface ApiService {\n}\n", free(p, src, "ApiService.kt")); assertEquals("package a.b\n\n", free(p, src, "utils.kt"))
        assertEquals("package a.b;\n\npublic class Velho {\n}\n", free(p, src, "Velho.java")); assertEquals("{\n}\n", free(p, "app/src/main/assets", "dados.json")); assertEquals("# Notas\n", free(p, "", "notas.md"))
        assertTrue("<vector" in free(p, "$res/drawable", "seta")); assertTrue("<resources>" in free(p, "$res/values", "textos.xml")); assertEquals("", free(p, "docs", "a.txt"))
        fails { free(p, "$res/font", "letra.ttf") }; fails { free(p, "", "LICENCA") }
    }

    @Test fun valoresSemRepetir() = project { p ->
        p.write("$res/values/marca.xml", "<resources>\n    <color name=\"marca\">#FF0000</color>\n</resources>\n")
        assertFalse("marca" in free(p, "$res/values", "colors.xml")); assertFalse("exemplo" in free(p, "$res/values-en", "strings.xml"))
        assertTrue(free(p, "$res/values-night", "themes.xml").let { "android:Theme.Material.NoActionBar" in it && "Theme.App" in it })
    }

    @Test fun testesComBiblioteca() = project { p ->
        val f = "app/src/test/java/a/b"; val m = NewFile.plan(p.texts(), tree(p), f, best(p, f)[0], "Conta")
        assertEquals("$f/ContaTest.kt", m.open); assertTrue("dependencies {\n    testImplementation(\"junit:junit:4.13.2\")\n" in m.files[AppConfig.GRADLE]!!)
        m.files.forEach { (a, b) -> p.write(a, b) }; assertEquals(1, NewFile.plan(p.texts(), tree(p), f, best(p, f)[0], "Outro").files.size)
        val g = NewFile.plan(p.texts(), tree(p), "app/src/androidTest/java", best(p, "app/src/androidTest/java")[0], "Ecra").files[AppConfig.GRADLE]!!
        assertTrue(g, "testInstrumentationRunner" in g && "androidx.test.ext:junit" in g)
    }

    @Test fun pastas() = project { p ->
        fun names(f: String) = NewFile.folders(p.texts(), p.folders(), f).map { it.name }
        fun path(f: String, n: String) = NewFile.folderPath(p.texts(), p.folders(), f, n)
        assertEquals(listOf("data", "model", "viewmodel", "navigation", "util"), names(src)); assertEquals(listOf("screens", "components"), names("$src/ui")); assertTrue("drawable" !in names(res) && "values-night" in names(res))
        for (f in p.folders() + "") for (n in names(f)) assertTrue(path(f, n).startsWith(f))
        assertEquals("$src/ui/perfil", path(src, "UI.Perfil")); assertEquals("$src/dados", path("app/src/main/java", "dados")); assertEquals("app/src/test/java/a/b", path("app/src", "test/java/a/b"))
        fails { path(src, "ui") }; fails { path(src, "class") }; fails { path(src, "9a") }; fails { path(res, "imagens") }; fails { path("$res/drawable", "x") }; fails { path("", "build") }; fails { path("", "../x") }
        // uma pasta vazia tem de aparecer na árvore
        p.createFolder("$src/vazia"); assertTrue("$src/vazia" in p.folders()); assertTrue(p.folders().none { ".forja" in it })
    }

    /** Sem Compose não se propõe nada que precise dele, e o que se propõe fica sem dependências. */
    @Test fun projetoDeKotlinPuro() {
        val d = Files.createTempDirectory("k").toFile()
        for (t in Templates.ALL.filter { it.group == Templates.Group.KOTLIN }) {
            val p = Templates.create(d, t.id, "a.b", t.id); val f = p.texts(); val tree = p.all().map { p.rel(it) }
            assertFalse(t.id, Scaffold.usesCompose(f)); assertTrue(f.none { (k, x) -> "androidx" in x && k != "gradle.properties" || "compose" in x })
            assertEquals(t.console, Console.isConsole(f)); assertTrue(f["app/build.gradle.kts"]!!.trimEnd().endsWith("}") && "dependencies" !in f["app/build.gradle.kts"]!!)
            val l = NewFile.place(f, tree, "app/src/main/java/a/b").let { it.best + it.more }
            assertTrue(l.any { it.kind == Scaffold.Kind.ACTIVITY } != t.console && l.none { it.kind == Scaffold.Kind.SCREEN || it.kind == Scaffold.Kind.VIEWMODEL })
            for (k in Scaffold.able(f)) Scaffold.make(f, k, "Novo", "").files.forEach { (n, x) -> assertTrue("$n\n$x", "androidx" !in x && "kotlinx" !in x) }
        }
        d.deleteRecursively()
    }

    @Test fun argumentosDaConsola() {
        assertEquals(listOf("Ana", "Rio Ave", "", "it's", "a b", "\"", "C:\\x"), Console.split("  Ana \"Rio Ave\" '' \"it's\" a\\ b \\\" C:\\x "))
        assertEquals(emptyList<String>(), Console.split("  ")); assertThrows(IllegalArgumentException::class.java) { Console.split("a \"b") }
        val s = "// fun main(x)\nobject A { fun main() { } }\nsuspend fun main() {\n}\n"
        assertFalse(Console.takesArgs(s)); val t = Console.addArgs(s); assertEquals(s.replace("suspend fun main()", "suspend fun main(args: Array<String>)"), t)
        assertTrue(Console.takesArgs(t)); assertEquals(t, Console.addArgs(t)); assertTrue(Console.takesArgs("fun main(vararg a: String) = Unit")); assertFalse(Console.takesArgs("class B"))
        val d = Files.createTempDirectory("a").toFile(); assertEquals("", Console.args(d)); Console.saveArgs(d, "a b"); assertEquals("a b", Console.args(d))
        val x = "app/src/main/kotlin/a/X.kt"; val y = "app/src/main/kotlin/a/Y.kt"; val f = mapOf(AppConfig.GRADLE to "application { mainClass = \"a.YKt\" }", x to "package a\nfun main() { }", y to "package a\nfun main() { }")
        assertEquals(x, Console.fileOf(f, x)); assertEquals(y, Console.fileOf(f, AppConfig.GRADLE)); d.deleteRecursively()
    }

    @Test fun programaDeConsola() {
        val d = Files.createTempDirectory("c").toFile(); val p = Templates.create(d, "Minha app", "com.exemplo.jogo", "consola"); val f = p.texts(); val main = "app/src/main/kotlin/com/exemplo/jogo/Main.kt"
        assertTrue(f.none { (k, x) -> "android" in k || "android" in x.lowercase() && !k.endsWith(".kt") && k.startsWith("app/") }); assertNull(p.applicationId())
        assertEquals("com.exemplo.jogo.MainKt", Console.configured(f[AppConfig.GRADLE]!!)); assertEquals("com.exemplo.jogo.MainKt", Console.choose(f, main))
        // manda o ficheiro aberto, como no botão ao lado do main
        val more = f + ("app/src/main/kotlin/outro-teste.kt" to "suspend fun main(args: Array<String>) { }")
        assertEquals("Outro_testeKt", Console.choose(more, "app/src/main/kotlin/outro-teste.kt")); assertEquals("com.exemplo.jogo.MainKt", Console.choose(more, "app/build.gradle.kts"))
        assertEquals("a.Jogo", Console.mainOf("app/src/main/kotlin/a/X.kt", "@file:JvmName(\"Jogo\")\npackage a\nfun main() = Unit"))
        assertNull(Console.mainOf("app/src/main/kotlin/X.kt", "object X { fun main() { } }\n// fun main()"))
        assertTrue(Console.isConsole("plugins {\n    kotlin(\"jvm\")\n    application\n}")); assertFalse(Console.isConsole("plugins { id(\"com.android.application\") }")); assertFalse(Console.isConsole(null as String?))
        val g = f[AppConfig.GRADLE]!!; val co = "org.jetbrains.kotlinx.kotlinx-coroutines-core-jvm.jar"
        assertTrue(Console.allows("org.jetbrains.kotlin.kotlin-stdlib.jar", g)); assertFalse(Console.allows("androidx.compose.ui.ui-android.jar", g))
        assertFalse(Console.allows(co, g)); assertTrue(Console.allows(co, Gradle.add(g, "implementation", "org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")))
        d.deleteRecursively()
    }
}
