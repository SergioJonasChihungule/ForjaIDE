package pt.forja.ide

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import pt.forja.core.Templates
import java.io.File

@RunWith(AndroidJUnit4::class)
class OfflineTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val shots = ctx.getExternalFilesDir(null)!!

    @Test fun compilaOsModelos() {
        val dir = File(ctx.cacheDir, "teste").apply { deleteRecursively(); mkdirs() }
        for (t in Templates.ALL) {
            val p = Templates.create(dir, t.id, "com.exemplo." + t.id, t.id)
            val t0 = System.currentTimeMillis()
            val r = OfflineBuilder(ctx).build(p.root, File(shots, t.id + ".apk")) { println("FORJA ${t.id} $it") }
            println("FORJA ${t.id} ${System.currentTimeMillis() - t0} ms")
            assertTrue(r.log, r.success)
        }
    }

    @Test fun apontaErros() {
        val dir = File(ctx.cacheDir, "teste2").apply { deleteRecursively(); mkdirs() }
        val p = Templates.create(dir, "x", "com.exemplo.x", "vazio")
        val f = p.file("app/src/main/java/com/exemplo/x/MainActivity.kt")
        f.appendText("\nval errado: Int = \"texto\"\n")
        val r = OfflineBuilder(ctx).build(p.root, File(dir, "x.apk")) { }
        assertEquals(r.log, listOf("app/src/main/java/com/exemplo/x/MainActivity.kt"), r.problems.map { it.file })
        assertEquals(f.readLines().size, r.problems[0].line)
    }

    /** Percorre a interface: criar projeto, compilar e chegar ao instalador. */
    @Test fun interfaceCompleta() {
        val d = UiDevice.getInstance(inst)
        fun shot(n: String) = d.takeScreenshot(File(shots, "$n.png"))
        ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        fun tap(s: androidx.test.uiautomator.BySelector) { val o = d.wait(Until.findObject(s), 30_000); if (o == null) shot("falhou"); assertNotNull("$s", o); o.click() }
        tap(By.text("Novo projeto")); tap(By.text("Criar"))
        d.wait(Until.hasObject(By.textContains("MainActivity.kt")), 30_000)
        tap(By.text("Dividir")); assertTrue("A pré-visualização não apareceu", d.wait(Until.hasObject(By.text("Tocaste 0 vezes")), 20_000)); shot("1-dividir")
        tap(By.text("Tocar")); assertTrue("O botão da pré-visualização não respondeu", d.wait(Until.hasObject(By.text("Tocaste 1 vezes")), 10_000))
        tap(By.desc("Compilar e instalar")); Thread.sleep(6000); shot("2-compilar")
        // o instalador do sistema abre por cima quando o APK fica pronto
        val ok = d.wait(Until.hasObject(By.pkg(java.util.regex.Pattern.compile(".*packageinstaller.*"))), 300_000)
        Thread.sleep(1500); shot("3-fim")
        assertTrue("O instalador não abriu", ok)
    }
}
