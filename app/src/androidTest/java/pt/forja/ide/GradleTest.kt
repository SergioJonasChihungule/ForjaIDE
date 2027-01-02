package pt.forja.ide

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import pt.forja.core.Project
import pt.forja.core.Severity
import pt.forja.core.Templates
import java.io.File

/** O Gradle verdadeiro dentro da app. Corre no fluxo gradle.yml, com rede: não faz parte da prova sem Internet. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class GradleTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val tools = Tools(ctx)
    private val gradle = GradleTool(ctx, tools)
    private val dir = File(ctx.cacheDir, "provaGradle")
    private fun log(s: String) { if (s.isNotBlank() && "%" !in s) println("FORJA " + s.trim()) }

    @Test fun a_instala() {
        tools.install(::log); gradle.install(null, ::log); assertTrue(gradle.installed)
        assertTrue("Falta o comando", File(tools.bin, "gradle").canExecute())
    }
    @Test fun b_compila() {
        dir.deleteRecursively(); dir.mkdirs()
        val p = Templates.create(dir, "lista", "com.exemplo.lista", "lista")
        val out = File(dir, "app.apk"); val t = System.currentTimeMillis()
        val r = gradle.build(p.root, ":app:assembleDebug", out, ::log)
        println("FORJA gradle ${(System.currentTimeMillis() - t) / 1000} s"); assertTrue(r.log.takeLast(3000), r.success)
        val info = ctx.packageManager.getPackageArchiveInfo(out.path, 0); assertEquals("com.exemplo.lista", info?.packageName)
    }
    /** Um erro no código chega ao painel com o ficheiro e a linha. */
    @Test fun c_aponta() {
        val p = Project(File(dir, "lista")); val f = p.texts().keys.first { it.endsWith("MainActivity.kt") }
        p.write(f, p.read(f) + "\nval errado: Int = \"a\"\n")
        val r = gradle.build(p.root, ":app:assembleDebug", File(dir, "app.apk"), ::log)
        assertTrue(!r.success && r.apk == null); assertTrue(r.problems.joinToString { it.file + ":" + it.line + " " + it.message }, r.problems.any { it.severity == Severity.ERROR && it.file == f && it.line > 1 })
    }
    @Test fun d_terminal() {
        val o = ProcessBuilder("/system/bin/sh", File(tools.bin, "gradle").path, "--version").directory(File(dir, "lista")).redirectErrorStream(true).start().inputStream.bufferedReader().readText()
        assertTrue(o, "Gradle 8.9" in o)
    }
}
