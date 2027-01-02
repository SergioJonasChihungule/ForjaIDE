package pt.forja.ide

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import pt.forja.core.Edit
import pt.forja.core.Editing
import pt.forja.core.Templates
import java.io.File
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class OfflineTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val shots = ctx.getExternalFilesDir(null)!!

    @Test fun b_compilaOsModelos() {
        val dir = File(ctx.cacheDir, "teste").apply { deleteRecursively(); mkdirs() }
        for (t in Templates.ALL) {
            val p = Templates.create(dir, t.id, "com.exemplo." + t.id, t.id)
            val t0 = System.currentTimeMillis()
            val r = OfflineBuilder(ctx).build(p.root, File(shots, t.id + if (t.console) ".args" else ".apk"), { s, run -> println("FORJA ${t.id} $s $run") }, mode = if (t.console) "consola" else "testar")
            println("FORJA ${t.id} ${System.currentTimeMillis() - t0} ms")
            assertTrue(r.log, r.success)
        }
    }

    @Test fun c_apontaErros() {
        val dir = File(ctx.cacheDir, "teste2").apply { deleteRecursively(); mkdirs() }
        val p = Templates.create(dir, "x", "com.exemplo.x", "vazio")
        val f = p.file("app/src/main/java/com/exemplo/x/MainActivity.kt")
        f.appendText("\nval errado: Int = \"texto\"\n")
        val r = OfflineBuilder(ctx).build(p.root, File(dir, "x.apk"), { _, _ -> })
        assertEquals(r.log, listOf("app/src/main/java/com/exemplo/x/MainActivity.kt"), r.problems.map { it.file })
        assertEquals(f.readLines().size, r.problems[0].line)
    }

    /** O que se junta ao APK quando a Forja se compila a si própria. */
    @Test fun c_aForjaLevaOSeuMotor() {
        val d = Tools(ctx).self(); val all = d.walkTopDown().filter { it.isFile }.map { it.relativeTo(d).path }.toList()
        for (n in listOf("core", "builder", "java-sql", "java-desktop")) assertTrue("$all", "assets/motor/forja-$n.jar" in all)
        assertTrue("$all", "assets/xml/android.txt" in all && all.any { it.startsWith("lib/") && it.endsWith("/libforjapty.so") })
        val t = File(d, "assets/motor/forja-core.jar").lastModified(); Thread.sleep(1100); Tools(ctx).self()
        assertEquals("Não devia refazer", t, File(d, "assets/motor/forja-core.jar").lastModified())
    }

    /** Uma Forja instalada sem o motor: abrir um projeto fechava-a. */
    @Test fun c_semMotorNaoFecha() {
        val files = File(ctx.cacheDir, "semmotor").apply { deleteRecursively(); mkdirs() }
        // os recursos do APK dos testes não têm a pasta "motor"
        val bare = object : android.content.ContextWrapper(ctx) {
            override fun getAssets() = inst.context.assets
            override fun getFilesDir() = files
        }
        val tools = Tools(bare); val kit = File(files, "ferramentas/v1").apply { mkdirs() }; File(kit, "pronto").writeText("1")
        val e = try { tools.java(kit, 64, "X"); null } catch (e: NoEngine) { e }
        assertTrue("Devia dizer que falta o motor", e != null)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.Job())
        val a = Analyzer(bare, scope, tools)
        inst.runOnMainSync { a.start(files) { } }
        val end = System.currentTimeMillis() + 10_000
        while (a.state == AnalysisState.STARTING && System.currentTimeMillis() < end) Thread.sleep(50)
        assertEquals(AnalysisState.NO_ENGINE, a.state)
        // com o motor da versão anterior ainda no disco, continua a servir
        val motor = File(files, "motor").apply { mkdirs() }
        listOf("core", "builder", "java-sql", "java-desktop").forEach { File(motor, "forja-$it.jar").writeText("") }
        File(motor, "versao").writeText("outra")
        assertTrue(tools.java(kit, 64, "X").command().any { it.endsWith("forja-java-sql.jar") })
        files.deleteRecursively()
    }

    private val d = UiDevice.getInstance(inst)
    private fun shot(n: String) = d.takeScreenshot(File(shots, "$n.png"))
    private fun tap(s: BySelector) {
        repeat(3) {
            val o = d.wait(Until.findObject(s), 8_000) ?: again { d.wait(Until.findObject(s), 22_000) }; if (o == null) fail("$s")
            // uma lista que se redesenha entre encontrar e tocar: procura de novo
            try { o.click(); return } catch (_: androidx.test.uiautomator.StaleObjectException) { Thread.sleep(300) }
        }
        fail("$s, sempre a mudar")
    }
    private fun see(s: BySelector, ms: Long = 20_000) { if (!d.wait(Until.hasObject(s), minOf(ms, 8_000)) && !again { d.wait(Until.hasObject(s), ms) }) fail("$s") }
    /** O UiAutomator guarda uma cópia do ecrã que às vezes fica para trás: deita-a fora e procura de novo. */
    private fun <T> again(f: () -> T): T { if (android.os.Build.VERSION.SDK_INT >= 34) inst.uiAutomation.clearCache(); return f() }
    private fun fail(what: String) {
        shot("falhou")
        val o = java.io.ByteArrayOutputStream(); d.dumpWindowHierarchy(o)
        throw AssertionError("Não apareceu $what. No ecrã: " + Regex("text=\"([^\"]+)\"").findAll(o.toString()).joinToString(" | ") { it.groupValues[1] }.takeLast(900) + " CLASSES " + Regex("class=\"([^\"]+)\"[^>]*content-desc=\"([^\"]*)\"[^>]*bounds=\"([^\"]*)\"").findAll(o.toString()).joinToString(" ") { it.groupValues.drop(1).joinToString(":") }.takeLast(2500))
    }
    /** Começa na lista de projetos: sem isto, abria o do teste anterior. */
    private fun start() { Store(ctx).lastProject = null; ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }

    /** Primeira abertura, com rede. No fim desliga-a: tudo o resto tem de funcionar offline. */
    @Test fun a_instalaAsFerramentas() {
        start()
        tap(By.text("Começar")); shot("1-armazenamento")
        tap(By.text("Conceder permissão"))
        // página "Acesso a todos os ficheiros" do sistema
        see(By.pkg("com.android.settings")); shot("1b-acesso"); tap(By.textContains("manage all files"))
        // o interruptor muda de classe conforme a versão do Android; a linha inteira é clicável em todas
        for (i in 1..50) { if (android.os.Environment.isExternalStorageManager()) break; Thread.sleep(100) }
        assertTrue("O acesso não ficou ativo", android.os.Environment.isExternalStorageManager())
        d.pressBack()
        see(By.text("Instalar ambiente")); shot("2-ambiente"); tap(By.text("Instalar ambiente"))
        see(By.textContains("OpenJDK 17, Kotlin")); shot("3-instalar")
        see(By.text("Concluir"), 600_000); see(By.textContains("Ferramentas prontas")); shot("4-pronto")
        tap(By.text("Concluir"))
        d.executeShellCommand("svc wifi disable"); d.executeShellCommand("svc data disable")
        tap(By.desc("Terminal"))
        fun type(c: String) {
            see(By.clazz("android.widget.EditText"))
            d.findObject(By.clazz("android.widget.EditText")).apply { click(); text = c }
            assertTrue(d.wait(Until.hasObject(By.clazz("android.widget.EditText").text(c)), 10_000)); Thread.sleep(700); d.pressEnter()
            // num emulador lento o Enter pode chegar antes de o campo estar pronto
            if (!d.wait(Until.gone(By.clazz("android.widget.EditText").text(c)), 3000)) d.pressEnter()
        }
        type("java -version 2>&1 | head -1; echo soma $((20 + 22))"); see(By.textContains("openjdk version")); see(By.text("soma 42"))
        type("cd /system; pwd"); see(By.text("/system")); see(By.text("CTRL+C")); shot("5-terminal")
    }

    private fun create(template: String = "Atividade Compose vazia") { tap(By.text("Novo projeto")); tap(By.text(template)); tap(By.text("Criar projeto")) }

    /** Percorre a interface: criar projeto, pré-visualizar, compilar e chegar ao instalador. */
    @Test fun d_interfaceCompleta() {
        start()
        d.executeShellCommand("appops set pt.forja.ide REQUEST_INSTALL_PACKAGES allow")
        create()
        see(By.textContains("MainActivity.kt"))
        assertTrue("O projeto devia ficar na memória partilhada", File("/sdcard/ForjaProjetos/Minha app/app/build.gradle.kts").exists())
        tap(By.desc("Dividir")); see(By.text("Tocaste 0 vezes")); tap(By.text("Tocar")); see(By.text("Tocaste 1 vezes")); shot("6-dividir")
        tap(By.desc("Compilar e instalar"))
        see(By.desc("Compilação em curso")); shot("6-onda")
        // o instalador do sistema abre por cima quando o APK fica pronto
        see(By.pkg(Pattern.compile(".*packageinstaller.*")), 300_000); shot("7-instalador")
        tap(By.pkg(Pattern.compile(".*packageinstaller.*")).text(Pattern.compile("(?i)install|update")))
        // a app abre sozinha e os registos dela chegam ao IDE
        see(By.pkg("com.exemplo.minhaapp").text("Olá, Android!"), 60_000); shot("7-app"); Thread.sleep(3000)
        ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        see(By.desc("Painel inferior")); assertTrue("A onda devia sumir no fim", d.wait(Until.gone(By.desc("Compilação em curso")), 10_000)); assertEquals("Abrir a app não pode tapar o código", null, ide { it.vm.panel }); tap(By.desc("Painel inferior")); see(By.text("Registos da app")); Thread.sleep(1500)
        val logs = ide { AppLog.lines.toList() }; shot("7-registos")
        println("FORJA registos da app: ${logs.size} linhas, ${logs.take(2)}")
        assertTrue("Não chegaram registos da app: $logs", logs.size > 3 && logs[0].contains("com.exemplo.minhaapp arrancou"))
        // sem alterações, a segunda compilação reaproveita tudo e atualiza a app
        val t0 = System.currentTimeMillis(); tap(By.desc("Compilar e instalar"))
        val end = t0 + 120_000
        while (System.currentTimeMillis() < end && ide { a -> a.vm.output.none { it.startsWith("COMPILADO COM SUCESSO") } }) Thread.sleep(200)
        println("FORJA recompilar sem alterações: ${System.currentTimeMillis() - t0} ms")
        assertEquals(4, ide { a -> a.vm.output.count { it.endsWith("SEM ALTERAÇÕES") } }); shot("7-saida")
        see(By.pkg("com.exemplo.minhaapp").text("Olá, Android!"), 60_000); println("FORJA atualizada sem perguntar")
    }

    private fun <T> ide(f: (MainActivity) -> T): T {
        // escrito no fio principal e lido neste: tem de ser atómico
        val r = java.util.concurrent.atomic.AtomicReference<T>()
        // com a app de prova à frente, o IDE está parado mas continua a trabalhar
        val read = Runnable { val m = ActivityLifecycleMonitorRegistry.getInstance(); r.set(f(listOf(Stage.RESUMED, Stage.PAUSED, Stage.STARTED, Stage.STOPPED).firstNotNullOf { s -> m.getActivitiesInStage(s).filterIsInstance<MainActivity>().firstOrNull() })) }
        // dentro de um await já se está no fio principal
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) read.run() else inst.runOnMainSync(read)
        return r.get()
    }
    /** Um import a mais: o painel propõe a correção e um toque resolve. */
    @Test fun da_corrigeComUmToque() {
        start()
        tap(By.text("Minha app")); see(By.clazz("android.widget.EditText")); Thread.sleep(1500)
        val before = ide { it.vm.current!!.value.text }
        ide { a -> a.vm.apply(a.vm.current!!) { Edit(it.text.replaceFirst("import ", "import android.util.Log\nimport "), 0) } }
        Thread.sleep(3000)
        println("FORJA sugestão " + ide { a -> val f = a.vm.current!!; "aba=${f.problems.map { it.message }} direto=${a.vm.index.problems(f.path, f.value.text).map { it.message }} abas=${a.vm.tabs.size} mensagem=${a.vm.message}" } + " início=" + ide { it.vm.current!!.value.text.take(90) }.replace('\n', '|'))
        ide { it.vm.ask(Panel.PROBLEMS) }; see(By.text("Problemas 1")); see(By.text("Import não utilizado")); see(By.text("Corrigir tudo")); shot("7b-sugestao")
        tap(By.text("Remover import")); see(By.text("Sem problemas."))
        assertEquals(before, ide { it.vm.current!!.value.text })
    }

    /** A folha de baixo segue o dedo, fica onde é largada e sai da frente quando se escreve código. */
    @Test fun db_painelArrastavel() {
        d.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
        start(); tap(By.text("Minha app")); see(By.clazz("android.widget.EditText")); see(By.desc("Painel inferior")); Thread.sleep(1500)
        fun pill() = d.findObject(By.desc("Painel inferior")).visibleCenter
        fun drag(by: Int) { val p = pill(); d.swipe(p.x, p.y, p.x, p.y + by, 60); Thread.sleep(900) }
        fun editor() = ide { it.vm.current!!.window.height }
        assertTrue("Fechada, a folha não mostra separadores", !d.hasObject(By.text("Saída de compilação")))
        val whole = editor(); val y0 = pill().y; shot("7c-fechada")
        drag(-200); see(By.text("Saída de compilação")); val y1 = pill().y; shot("7c-aberta")
        assertTrue("A barra devia ter subido com o dedo: $y0 para $y1", y0 - y1 in 150..230)
        drag(-80); val y2 = pill().y; assertTrue("Devia ficar mais alta: $y1 para $y2", y1 - y2 in 40..110); shot("7c-mais-alta")
        assertTrue("O editor devia ter encolhido", editor() < whole - 150)
        // a escrever código: a folha dá lugar aos símbolos e volta depois
        ide { a -> a.vm.sheetHeight = 200f }; Thread.sleep(900)
        val box = d.findObject(By.clazz("android.widget.EditText")).visibleBounds; d.click(box.centerX(), box.top + 40)
        see(By.desc("Anular")); Thread.sleep(1200); shot("7c-teclado")
        assertTrue("O teclado devia estar aberto", ide { it.window.decorView.rootWindowInsets.isVisible(android.view.WindowInsets.Type.ime()) })
        assertTrue("Com o teclado aberto a folha não pode aparecer", !d.hasObject(By.text("Saída de compilação")) && !d.hasObject(By.desc("Painel inferior")))
        d.pressBack(); see(By.text("Saída de compilação")); see(By.desc("Painel inferior"))
        // a escrever dentro da folha, é ela que fica
        ide { it.vm.ask(Panel.LOGCAT) }; tap(By.text("Filtrar por etiqueta ou texto")); Thread.sleep(1800); shot("7c-filtro")
        assertTrue("O filtro tem de continuar à vista", d.hasObject(By.text("Filtrar por etiqueta ou texto")) && !d.hasObject(By.desc("Anular")))
        d.pressBack(); see(By.desc("Painel inferior")); Thread.sleep(900)
        drag(350); assertEquals("Arrastar até baixo fecha", null, ide { it.vm.panel }); assertTrue(!d.hasObject(By.text("Saída de compilação")))
    }

    /** Na saída da compilação nenhuma linha quebra: desliza-se para o lado e os números ficam. */
    @Test fun dba_saidaNumaLinha() {
        start(); tap(By.text("Minha app")); see(By.clazz("android.widget.EditText")); Thread.sleep(1500)
        val long = "e: " + "comprida ".repeat(40) + "fim"
        ide { a -> a.vm.sheetHeight = 320f; a.vm.output.clear(); a.vm.output.addAll(listOf("linha curta", long)); a.vm.ask(Panel.BUILD) }
        // a última linha: o texto das outras fica tapado, para o UiAutomator, pela área de toque da linha seguinte
        see(By.text(long)); see(By.text("2")); Thread.sleep(900); shot("7c-saida")
        fun box(s: String) = again { d.findObject(By.text(s)) }.visibleBounds
        val whole = box(long); val number = box("2")
        assertEquals("A linha comprida quebrou", number.height(), whole.height())
        assertEquals("O texto devia seguir para lá da borda", d.displayWidth, whole.right)
        var n = 0
        while (box(long).right >= d.displayWidth && n++ < 25) { d.swipe(d.displayWidth * 9 / 10, whole.centerY(), d.displayWidth / 5, whole.centerY(), 10); Thread.sleep(600) }
        shot("7c-saida-ao-lado")
        assertTrue("O fim da linha não apareceu", box(long).right < d.displayWidth)
        assertEquals("O número da linha tem de ficar no sítio", number, box("2"))
    }

    /** O ruído do Android fica escondido, cada mensagem é um bloco e o erro leva ao código. */
    @Test fun dc_registosOrganizados() {
        start(); tap(By.text("Minha app")); see(By.clazz("android.widget.EditText")); Thread.sleep(1500)
        fun l(s: Int, lv: Char, tag: String, m: String) = "01-01 12:20:0$s.000  4321  4321 $lv $tag: $m\n"
        ide { a -> a.vm.sheetHeight = 420f; a.vm.ask(Panel.LOGCAT); AppLog.lines.clear()
            AppLog.add("—— com.exemplo.minhaapp arrancou ——\n" + l(1, 'I', "InsetsController", "state=InsetsState: {mDisplayFrame=Rect(0, 0 - 1080, 2400)}") + l(1, 'D', "ViewRootImpl@6c1[MainActivity]", "setView") +
                l(2, 'D', "Ecra", "lista pronta") + l(3, 'I', "Rede", "a tentar").repeat(3) + l(4, 'W', "Rede", "resposta lenta") +
                listOf("sem rede", "java.io.IOException: falhou", "\tat com.exemplo.minhaapp.MainActivity.onCreate(MainActivity.kt:5)", "\tat android.app.Activity.performCreate(Activity.java:9000)", "\tat android.app.Activity.performCreate(Activity.java:8900)").joinToString("") { l(5, 'E', "Rede", it) }) }
        see(By.text("Escondidas: 2 do Android")); see(By.text("lista pronta")); see(By.text("×3")); see(By.text("Avisos 1")); see(By.text("Erros 1")); shot("7d-registos")
        assertTrue("O ruído não pode aparecer", !d.hasObject(By.textContains("mDisplayFrame")))
        tap(By.text("Mostrar")); see(By.text("Esconder ruído")); shot("7d-ruido"); tap(By.text("Esconder ruído")); see(By.text("Escondidas: 2 do Android"))
        // o UiAutomator guarda uma cópia do ecrã que pode não acompanhar o interior de uma linha clicável
        fun fresh(w: String) {
            Thread.sleep(1500); if (android.os.Build.VERSION.SDK_INT >= 34) inst.uiAutomation.clearCache()
            val o = java.io.ByteArrayOutputStream(); d.dumpWindowHierarchy(o)
            println("FORJA registos $w: " + Regex("text=\"([^\"]+)\"[^>]*bounds=\"([^\"]*)\"").findAll(o.toString()).map { it.groupValues[1].take(30).replace("&#10;", "/") + it.groupValues[2] }.toList().takeLast(14))
        }
        fresh("antes"); tap(By.text("mais 2 linhas")); fresh("depois"); see(By.text("Explicar")); shot("7d-erro")
        tap(By.text("MainActivity.kt:5")); Thread.sleep(1000)
        assertEquals(5, ide { a -> val f = a.vm.current!!; Editing.lineOf(f.value.text, f.value.selection.start) })
    }

    /** Só com código mudado, a app recebe-o sem instalador; depois para numa linha, mostra as variáveis e continua. */
    @Test fun dd_aplicarEDepurar() {
        start(); tap(By.text("Minha app")); see(By.clazz("android.widget.EditText")); Thread.sleep(1500)
        fun edit(a: String, b: String) = ide { x -> x.vm.apply(x.vm.current!!) { assertTrue(it.text, a in it.text); Edit(it.text.replace(a, b), 0) } }
        edit("Olá, Android!", "Olá, mudança!"); ide { it.vm.build() }
        await("aplicar o código", 120_000) { it.phase == BuildPhase.FAILED || it.output.any { l -> "sem reinstalar" in l } }
        assertTrue(ide { it.vm.output.joinToString("\n") }, ide { a -> a.vm.output.any { "sem reinstalar" in it } })
        see(By.pkg("com.exemplo.minhaapp").text("Olá, mudança!"), 30_000); println("FORJA código aplicado sem reinstalar"); shot("7e-aplicado")
        // o APK da vez anterior já não serve: sai da pasta, e volta quando for pedido
        val apk = ide { it.vm.project!! }.file(pt.forja.core.Variants.APK); assertFalse("Ficou um APK desatualizado", apk.exists())
        ide { it.vm.makeApk() }; await("gerar o APK", 180_000) { it.phase == BuildPhase.FAILED || it.result?.apk != null }
        assertTrue(ide { it.vm.output.joinToString("\n") }, apk.length() > 0 && ide { a -> a.vm.output.any { "APK: " in it } })
        ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); see(By.desc("Painel inferior"))

        edit("onClick = { count++ }", "onClick = {\n                val antes = count * 10\n                count = antes / 10 + 1\n            }")
        val line = ide { a -> val f = a.vm.current!!; (Editing.lineOf(f.value.text, f.value.text.indexOf("val antes"))).also { a.vm.breakpoints.toggle(f, it); a.vm.output.clear(); a.vm.build() } }
        assertEquals(1, ide { it.vm.breakpoints.list.size })
        await("preparar a depuração", 120_000) { it.phase == BuildPhase.FAILED || it.output.any { l -> "sem reinstalar" in l } }
        for (i in 1..2) {
            tap(By.pkg("com.exemplo.minhaapp").text("Tocar"))
            await("parar na linha", 30_000) { DebugLink.stop != null }
            val s = ide { DebugLink.stop!! }
            assertEquals(line, s.line); assertEquals(ide { it.vm.current!!.path }, s.file)
            see(By.text("Linha seguinte"), 20_000); shot("7e-parado")
            // acima de 5 s sem responder, o Android fechava a app
            if (i == 1) { Thread.sleep(15_000); assertTrue("A app foi fechada enquanto estava parada", ide { DebugLink.stop === s }) }
            ide { it.vm.debug("seguinte") }; await("avançar uma linha", 20_000) { DebugLink.stop != null && DebugLink.stop !== s }
            val n = ide { DebugLink.stop!! }; assertEquals(line + 1, n.line); assertEquals("" + n.variables.map { it.name + "=" + it.value }, "${(i - 1) * 10}", n.variables.first { it.name == "antes" }.value)
            ide { it.vm.debug("continuar") }; see(By.pkg("com.exemplo.minhaapp").text("Tocaste $i vezes"), 20_000)
        }
        ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); see(By.desc("Painel inferior"))
        ide { it.vm.ask(Panel.DEBUG) }; await("contar recomposições", 20_000) { DebugLink.counts.any { c -> c.name == "CounterScreen" && c.ran >= 1 } }; shot("7e-recomposicoes")
        ide { a -> a.vm.breakpoints.remove(a.vm.breakpoints.list[0]) }
    }

    /** Fora do ecrã a compilação continua, a notificação conta cada estado e um toque leva ao sítio certo. Nem fechar a Forja a para. */
    @Test fun de_compilaEmSegundoPlano() {
        val m = ctx.getSystemService(android.app.NotificationManager::class.java)
        fun title(id: Int) = m.activeNotifications.firstOrNull { it.id == id }?.notification?.extras?.getCharSequence("android.title")?.toString()
        fun wait(what: String, ms: Long, f: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!f()) { if (System.currentTimeMillis() > end) { shot("falhou"); throw AssertionError("$what. Em curso: ${title(BuildService.RUNNING)}. Resultado: ${title(BuildService.RESULT)}") }; Thread.sleep(50) } }
        fun result(s: String) { wait("Faltou o resultado '$s'", 180_000) { title(BuildService.RESULT)?.contains(s) == true }; wait("A notificação de progresso devia sumir", 10_000) { title(BuildService.RUNNING) == null } }
        fun follow(s: String) { d.openNotification(); see(By.textContains(s)); shot("7f-notificacao"); tap(By.textContains(s)) }
        fun write(s: String) = ide { x -> x.vm.apply(x.vm.current!!) { Edit(s, 0) } }
        start(); tap(By.text("Minha app")); see(By.clazz("android.widget.EditText")); Thread.sleep(1500)
        val before = ide { it.vm.current!!.value.text }

        // sai-se a meio: o código novo fica à espera e o toque recomeça a app
        write("$before\nprivate val fora = 1\n"); ide { it.vm.build() }
        wait("Não avisou que está a compilar", 20_000) { title(BuildService.RUNNING) == "A compilar Minha app" }
        d.pressHome(); result("Código novo pronto"); follow("Toca para recomeçar")
        see(By.pkg("com.exemplo.minhaapp").textContains("Olá"), 30_000); Thread.sleep(2500)

        // com um erro, diz onde está e o toque abre essa linha
        ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); see(By.desc("Painel inferior"))
        write("$before\nval errado: Int = \"texto\"\n"); ide { it.vm.build() }; d.pressHome()
        result("A compilação falhou"); follow("MainActivity.kt:")
        see(By.desc("Painel inferior")); Thread.sleep(1000)
        assertEquals("Erros: " + ide { a -> a.vm.buildProblems.map { "${it.file}:${it.line} ${it.severity} ${a.vm.logTarget("${it.file}:${it.line}")}" } + "painel ${a.vm.panel}" }, before.lines().size + 1, ide { a -> val f = a.vm.current!!; Editing.lineOf(f.value.text, f.value.selection.start) })
        assertEquals("Ao voltar, a notificação sai", null, title(BuildService.RESULT))

        // tirar a Forja dos recentes não para a compilação, e o projeto continua aberto
        write(before); ide { it.vm.build() }
        wait("Não voltou a avisar", 20_000) { title(BuildService.RUNNING) != null }
        ide { it.finishAndRemoveTask() }; result("Código novo pronto")
        start(); see(By.desc("Painel inferior")); assertEquals("Minha app", ide { it.vm.project?.name }); assertEquals(BuildPhase.OK, ide { it.vm.phase })

        // parar a partir da notificação
        write("$before\nprivate val parar = 1\n"); ide { it.vm.build() }
        wait("Não avisou antes de parar", 20_000) { title(BuildService.RUNNING) != null }
        m.activeNotifications.first { it.id == BuildService.RUNNING }.notification.actions[0].actionIntent.send()
        await("parar pela notificação", 10_000) { it.phase == BuildPhase.IDLE && it.buildStatus == "Compilação parada" }
        wait("Parada, a notificação devia sumir", 10_000) { title(BuildService.RUNNING) == null }
        write(before); Thread.sleep(1500)
    }

    private fun cursor(what: String) {
        Thread.sleep(1500); d.waitForIdle()
        val s = ide { a ->
            val f = a.vm.current!!
            val line = Editing.lineOf(f.value.text, f.value.selection.start)
            // posição no texto desenhado, não calculada: foi a conta que falhou com a letra do sistema aumentada
            val r = f.layout!!.getCursorRect(f.value.selection.start)
            val pad = 8 * a.resources.displayMetrics.density
            val y = r.top + pad
            val ok = y >= f.vertical.value && r.bottom + pad <= f.vertical.value + f.window.height
            val sp = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, a.vm.fontSize * LINE, a.resources.displayMetrics)
            val ime = a.window.decorView.rootWindowInsets.isVisible(android.view.WindowInsets.Type.ime())
            Triple(ok && ime, line, "$what: linha $line, y $y, deslocado ${f.vertical.value}, janela ${f.window}, teclado $ime, letra ${a.resources.configuration.fontScale}, linha real ${f.layout!!.getLineTop(2) - f.layout!!.getLineTop(1)}, em sp $sp")
        }
        println("FORJA cursor ${s.third}"); shot("8-$what")
        assertTrue(s.third, s.first)
    }

    /** O cursor tem de continuar à vista com o teclado aberto, ao escrever e em linhas compridas. */
    @Test fun e_cursorComTeclado() = cursorComTeclado("")

    @Test fun f_cursorComLetraGrande() {
        d.executeShellCommand("settings put system font_scale 1.3"); Thread.sleep(2000)
        try { cursorComTeclado("-letra-grande") } finally { d.executeShellCommand("settings put system font_scale 1.0") }
    }

    private fun cursorComTeclado(s: String) {
        d.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
        start()
        tap(By.text("Minha app")); see(By.clazz("android.widget.EditText")); Thread.sleep(2000)
        val b = d.findObject(By.clazz("android.widget.EditText")).visibleBounds
        // a barra de estado flutua sobre o fundo: toca logo acima dela
        fun low() = ide { it.vm.current!!.window.height } - 30
        d.click(b.centerX(), b.top + low())
        cursor("tocar-em-baixo$s")
        assertTrue("O toque devia ter ido para uma linha baixa", ide { Editing.lineOf(it.vm.current!!.value.text, it.vm.current!!.value.selection.start) } > 8)
        repeat(30) { d.pressEnter() }; cursor("trinta-linhas$s")
        inst.sendStringSync("x".repeat(90)); cursor("linha-comprida$s")
        assertTrue("Devia deslizar para o lado", ide { it.vm.current!!.horizontal.value } > 0)
        d.pressEnter(); cursor("linha-nova$s")
        assertEquals("Devia voltar ao início da linha", 0, ide { it.vm.current!!.horizontal.value })
        // fechar o teclado e tocar por baixo da última linha: ao reabrir, o teclado não pode tapar o cursor
        d.pressBack(); Thread.sleep(1500)
        val c = d.findObject(By.clazz("android.widget.EditText")).visibleBounds
        d.click(c.centerX(), c.top + low()); cursor("reabrir$s")
    }

    private fun until(what: String, f: (IdeViewModel) -> Boolean) { for (i in 1..100) { if (ide { f(it.vm) }) return; Thread.sleep(100) }; shot("falhou"); throw AssertionError("Não aconteceu: $what. Mensagem: ${ide { it.vm.message }}") }
    /** Escreve no primeiro campo do ecrã; repete se ele for redesenhado a meio. */
    private fun write(text: String) {
        for (i in 1..10) { Thread.sleep(600); try { val e = d.findObject(By.clazz("android.widget.EditText")); e.text = text; Thread.sleep(300); if (android.os.Build.VERSION.SDK_INT >= 34) inst.uiAutomation.clearCache(); if (!d.findObject(By.clazz("android.widget.EditText")).text.isNullOrEmpty()) return } catch (_: androidx.test.uiautomator.StaleObjectException) { } }
        fail("o texto escrito")
    }
    private fun tool(t: Tool, expect: BySelector, n: String) { ide { it.vm.studio.show(t) }; see(expect); Thread.sleep(700); shot("9-$n"); ide { it.vm.studio.hide() } }

    /** Usa as ferramentas num projeto novo e confirma que o que elas escrevem compila. */
    @Test fun h_ferramentas() {
        start()
        create(); see(By.textContains("MainActivity.kt"))
        val name = ide { it.vm.project!!.name }
        assertEquals("Minha app 2", name)
        tap(By.desc("Procurar em todo o lado")); see(By.clazz("android.widget.EditText")); Thread.sleep(800)
        d.findObject(By.clazz("android.widget.EditText")).text = "strings"; see(By.text("strings.xml")); shot("9-procurar"); tap(By.text("strings.xml"))
        until("abrir strings.xml") { it.current?.name == "strings.xml" && it.studio.tool == null }
        tap(By.desc("Ferramentas")); see(By.text("Substituir no projeto")); shot("9-ferramentas"); tap(By.text("Inspecionar código")); see(By.textContains("Nenhum problema")); shot("9-inspecionar")
        d.pressBack(); see(By.text("Substituir no projeto")); d.pressBack()

        ide { a ->
            val main = a.vm.tree.first { it.endsWith("MainActivity.kt") }
            a.vm.openFile(main); val s = a.vm.current!!.value.text
            a.vm.goTo(main, s.indexOf("\"", s.indexOf("Text(")) + 1); a.vm.studio.askExtract()
        }
        see(By.text("Extrair texto para recurso")); shot("9-extrair"); tap(By.text("Extrair"))
        until("extrair o texto") { "stringResource(R.string." in it.current!!.value.text }
        ide { a ->
            val s = a.vm.studio
            s.put("color", "marca", "#FF8800"); s.put("string", "ajuda", pt.forja.core.Resources.escape("D'Ávila & \"Filhos\" <3"))
        }
        until("criar recursos") { it.allTexts[pt.forja.core.Resources.COLORS]?.contains("marca") == true && it.allTexts[pt.forja.core.Resources.STRINGS]!!.contains("ajuda") }
        ide { a -> a.vm.studio.launcher(materialIcon("RocketLaunch", "Filled")!!, 0xFF474FB8, 0xFFFFFFFF) }
        until("mudar o ícone") { it.allTexts["app/src/main/res/drawable/ic_launcher.xml"]!!.contains("scaleX") }
        // arcos, duas tonalidades e nomes começados por algarismos
        for ((n, st) in listOf("Settings" to "Outlined", "Home" to "TwoTone", "10k" to "Rounded", "Android" to "Sharp")) { ide { a -> a.vm.studio.drawable(n, materialIcon(n, st)!!) }; until("criar $n") { vm -> vm.tree.any { it.endsWith("ic_${n.lowercase()}.xml") } } }
        ide { a -> a.vm.studio.permission("CAMERA", true); val g = a.vm.allTexts[pt.forja.core.AppConfig.GRADLE]!!; a.vm.studio.configure(pt.forja.core.AppConfig.read(g)!!.copy(versionCode = 7, versionName = "2.1")) }
        until("mudar a configuração") { it.allTexts[pt.forja.core.AppConfig.GRADLE]!!.contains("versionCode = 7") && it.allTexts[pt.forja.core.AppConfig.MANIFEST]!!.contains("CAMERA") }
        ide { it.vm.studio.toggleMark() }; until("marcar") { it.studio.marks.size == 1 }

        assertTrue("Devia haver muitos ícones", ide { it.vm.studio }.iconNames.size > 1000)
        tool(Tool.BOOKMARKS, By.textContains("linha"), "marcadores")
        tool(Tool.RESOURCES, By.text("R.string.ajuda"), "recursos"); tool(Tool.VECTOR, By.textEndsWith(" ícones"), "icones"); tool(Tool.COLOR, By.textContains("contraste"), "cor")
        tool(Tool.CONFIG, By.text("Identificador da app"), "estrutura"); tool(Tool.REPLACE, By.text("Substituir por"), "substituir")
        tool(Tool.INSPECT, By.textContains("color/marca"), "inspecionar-avisos")

        val p = ide { it.vm.saveAll(); it.vm.project!! }
        val r = OfflineBuilder(ctx).build(p.root, p.output(pt.forja.core.Variants.APK), { _, _ -> })
        assertTrue(r.log, r.success)
        tool(Tool.APK, By.textContains("versão 2.1 (7)"), "apk")
    }

    /** Tudo o que as ferramentas de criar escrevem tem de compilar, e o APK assinado tem de sair sem modo de testes. */
    @Test fun i_criarEPublicar() {
        start()
        create(); see(By.textContains("MainActivity.kt"))
        ide { it.vm.studio.show(Tool.NEW) }; tap(By.text("Ecrã com ViewModel")); see(By.textContains("Subpacote")); shot("10-novo"); ide { it.vm.studio.hide() }
        for (k in pt.forja.core.Scaffold.Kind.entries) {
            val n = "Novo" + k.name.lowercase().filter { it.isLetter() }.replaceFirstChar { it.uppercase() }
            ide { it.vm.studio.extras.scaffold(k, n, "ui.modelos") }; until("criar $k") { vm -> vm.tree.any { "/ui/modelos/$n" in it } }
        }
        val json = "{\"id\": 1, \"preço\": 2.5, \"class\": true, \"tags\": [\"a\", null], \"pedidos\": [{\"nota\": null, \"linhas\": [[1], [2.5]]}, {\"total\": 9999999999}]}"
        ide { a -> val d = pt.forja.core.Scaffold.folder(a.vm.allTexts)!!; a.vm.studio.extras.create("$d/Encomenda.kt", pt.forja.core.JsonToKotlin.convert(json, "Encomenda", pt.forja.core.Scaffold.packageOf(d), true)) }
        until("criar as classes do JSON") { vm -> vm.tree.any { it.endsWith("/Encomenda.kt") } }
        ide { it.vm.studio.extras.theme(0xFF474FB8, pt.forja.core.Palette.Mood.BRIGHT) }; until("mudar o tema") { vm -> vm.allTexts.any { it.key.endsWith("Theme.kt") && "surfaceContainerHighest" in it.value } }
        ide { it.vm.studio.extras.addLanguage("en") }; until("juntar a língua") { "app/src/main/res/values-en/strings.xml" in it.allTexts }
        tool(Tool.TRANSLATE, By.textContains("por traduzir"), "traducoes")
        ide { it.vm.studio.extras.translate("en", "app_name", "My app's \"best\"") }; until("traduzir") { "My app" in it.allTexts["app/src/main/res/values-en/strings.xml"]!! }
        tool(Tool.THEME, By.text("Principal"), "tema"); tool(Tool.JSON, By.text("Exemplo de JSON"), "json")
        ide { it.vm.studio.show(Tool.CRASH) }; see(By.clazz("android.widget.EditText"))
        write("java.lang.NumberFormatException: For input string: \"a\"\n\tat com.exemplo.minhaapp.MainActivity.onCreate(MainActivity.kt:12)")
        see(By.textContains("toIntOrNull")); shot("9-erro"); ide { it.vm.studio.hide() }

        ide { it.vm.studio.show(Tool.SIGN) }; see(By.text("O teu nome ou marca")); shot("10-chave")
        ide { it.vm.studio.extras.createKey("José Ávila", "Forja", "segredo") }; see(By.text("Guardar cópia")); see(By.text("Compilar e assinar")); shot("10-copia")
        ide { it.vm.studio.extras.sign("errada") }; Thread.sleep(1500); assertTrue("Não pode assinar com a palavra-passe errada", ide { it.vm.studio.extras.signed == null })
        ide { it.vm.studio.extras.sign("segredo") }; await("não assinou", 600_000) { it.studio.extras.signed != null || it.phase == BuildPhase.FAILED }; assertTrue(ide { it.vm.output.joinToString("\n") }, ide { it.vm.studio.extras.signed != null }); shot("10-assinado")
        val f = ide { it.vm.studio.extras.signed!!.file }
        @Suppress("DEPRECATION") val i = ctx.packageManager.getPackageArchiveInfo(f.path, android.content.pm.PackageManager.GET_SIGNATURES or android.content.pm.PackageManager.GET_PROVIDERS)!!
        assertTrue("O envio de registos não pode ir na versão publicada", i.providers.orEmpty().none { "registo" in it.name })
        assertEquals("O APK não pode ficar em modo de testes", 0, i.applicationInfo!!.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)
        @Suppress("DEPRECATION") val cert = java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(i.signatures!![0].toByteArray().inputStream()) as java.security.cert.X509Certificate
        assertTrue(cert.subjectX500Principal.name, "Ávila" in cert.subjectX500Principal.name)
        // a prova final é feita em emulator.sh: o Android instala-o e abre-o
        f.copyTo(File(shots, "publicado.apk"), true)
        assertEquals("O APK assinado devia estar no projeto", f.length(), ide { it.vm.project!! }.file("app/build/outputs/apk/release/app-release.apk").length())
        ide { it.vm.studio.extras.sign("segredo", true) }; Thread.sleep(1000); await("não gerou o .aab", 600_000) { !it.studio.extras.busy }
        val aab = ide { it.vm.studio.extras.signed }; assertTrue(ide { it.vm.output.joinToString("\n") + it.vm.message }, aab != null && aab.name.endsWith(".aab"))
        aab!!.file.copyTo(File(shots, "publicado.aab"), true)
        ide { it.vm.studio.hide() }
    }

    /** O "+" de cada pasta: cria uma pasta e um ficheiro com os toques, e prova que todos os recursos propostos compilam. */
    @Test fun j_criarNaPasta() {
        start()
        create(); see(By.textContains("MainActivity.kt"))
        val src = "app/src/main/java/com/exemplo/minhaapp"; val res = "app/src/main/res"
        tap(By.desc("Ficheiros")); for (t in listOf("manifests", "kotlin+java", "res", "Gradle Scripts")) see(By.text(t)); see(By.desc("Criar em com.exemplo.minhaapp")); Thread.sleep(800); shot("11-arvore")
        // a outra vista mostra as pastas do disco, e volta-se à primeira sem perder o sítio
        tap(By.desc("Mudar a vista")); tap(By.text("Projeto")); see(By.desc("Criar em minhaapp")); Thread.sleep(500); shot("11-arvore-projeto")
        tap(By.desc("Mudar a vista")); tap(By.text("Android")); tap(By.desc("Criar em com.exemplo.minhaapp"))
        see(By.text("Ficheiro")); see(By.text("Mais usados aqui")); Thread.sleep(500); shot("11-perguntar"); tap(By.text("Pasta"))
        tap(By.text("data")); Thread.sleep(500); shot("11-pasta"); tap(By.text("Criar"))
        until("criar a pasta vazia") { "$src/data" in it.folders }
        tap(By.desc("Criar em data")); tap(By.text("Ficheiro")); see(By.text("Para esta pasta")); Thread.sleep(500); shot("11-tipos"); tap(By.text("Classe de dados"))
        // aqui o teclado abre sozinho: o botão tem de continuar à vista por cima dele
        see(By.text("Cria Produto.kt")); Thread.sleep(1500); shot("11-nome"); tap(By.text("Criar"))
        until("abrir o ficheiro criado") { it.current?.path == "$src/data/Produto.kt" && "data class Produto(" in it.current!!.value.text }
        // os recursos só se provam com o aapt2
        for (f in listOf("values", "values-night", "values-en", "drawable", "layout", "menu", "anim", "animator", "color", "xml", "raw")) for (o in ide { a -> pt.forja.core.NewFile.place(a.vm.allTexts, a.vm.tree, "$res/$f").best }) {
            val before = ide { it.vm.tree.size }
            ide { a -> a.vm.create("$res/$f", o, pt.forja.core.NewFile.suggest(a.vm.allTexts, a.vm.tree, "$res/$f", o)) }; until("criar ${o.title} em $f") { it.tree.size > before }
        }
        val p = ide { it.vm.saveAll(); it.vm.project!! }
        val r = OfflineBuilder(ctx).build(p.root, File(ctx.cacheDir, "criar.apk"), { _, _ -> }); assertTrue(r.log, r.success)
    }

    /** A galeria: experimenta-se o ecrã antes de criar, e um projeto de Kotlin puro não propõe nada do Compose. */
    @Test fun k_galeriaDeModelos() {
        start()
        tap(By.text("Novo projeto")); see(By.text("Lista de tarefas")); Thread.sleep(2500); shot("12-compose")
        tap(By.text("Atividade Compose vazia")); see(By.text("Tocaste 0 vezes")); tap(By.text("Tocar")); see(By.text("Tocaste 1 vezes")); shot("12-experimentar")
        d.pressBack(); see(By.text("Lista de tarefas")); tap(By.text("Kotlin puro")); see(By.text("Programa de consola")); Thread.sleep(2500); shot("12-kotlin")
        assertTrue("O Compose não pode aparecer aqui", !d.hasObject(By.text("Lista de tarefas")))
        d.swipe(d.displayWidth / 2, d.displayHeight * 3 / 4, d.displayWidth / 2, d.displayHeight / 3, 40); Thread.sleep(800)
        tap(By.text("Ecrã com XML")); see(By.text("Criar projeto")); Thread.sleep(1000); shot("12-xml"); tap(By.text("Criar projeto")); see(By.textContains("MainActivity.kt"))
        until("abrir o projeto") { vm -> vm.tree.any { it.endsWith("layout/activity_main.xml") } }
        ide { it.vm.mode = Mode.DESIGN }; see(By.textContains("Kotlin puro, sem Compose")); ide { it.vm.mode = Mode.CODE }
        await("a análise não arrancou") { it.analyzer.state == AnalysisState.READY }; Thread.sleep(3000)
        assertEquals(emptyList<String>(), ide { a -> a.vm.current!!.problems.map { "${it.line}: ${it.message}" } })
        ide { it.vm.studio.show(Tool.NEW) }; see(By.text("Activity")); assertTrue("Sem Compose não se propõe um ecrã", !d.hasObject(By.text("Ecrã com ViewModel"))); ide { it.vm.studio.hide() }
        ide { it.vm.studio.extras.scaffold(pt.forja.core.Scaffold.Kind.ACTIVITY, "Detalhe", "") }; until("criar a Activity") { vm -> vm.tree.any { it.endsWith("DetalheActivity.kt") } }
        val p = ide { it.vm.saveAll(); it.vm.project!! }
        val r = OfflineBuilder(ctx).build(p.root, File(ctx.cacheDir, "puro.apk"), { _, _ -> }); assertTrue(r.log, r.success)
    }

    /** Um programa sem Android: compila, corre no terminal, recebe o que se escreve e mostra os erros no código. */
    @Test fun l_programaDeConsola() {
        start()
        tap(By.text("Novo projeto")); tap(By.text("Kotlin puro")); tap(By.text("Programa de consola")); see(By.textContains("sem Android nem APK")); shot("13-modelo"); tap(By.text("Criar projeto"))
        see(By.desc("Compilar e correr")); until("abrir o main") { it.current?.name == "Main.kt" && it.console }
        await("a análise não arrancou") { it.analyzer.state == AnalysisState.READY }; Thread.sleep(3000)
        assertEquals(emptyList<String>(), ide { a -> a.vm.current!!.problems.map { "${it.line}: ${it.message}" } })
        fun seen(v: IdeViewModel) = v.terminal.lines.joinToString("\n") { l -> l.joinToString("") { it.text } }
        fun text() = ide { seen(it.vm) }
        tap(By.desc("Compilar e correr"))
        await("o programa não perguntou", 120_000) { "O teu palpite: " in seen(it) }; shot("13-correr")
        assertTrue(text(), "Pensei num número de 1 a 100." in text())
        ide { it.vm.terminal.submit("olá") }; await("não leu a resposta") { "Escreve um número inteiro." in seen(it) }
        // procura por metades até acertar
        var lo = 1; var hi = 100
        while ("Acertaste!" !in text() && lo <= hi) {
            val n = (lo + hi) / 2; val before = text().length
            ide { it.vm.terminal.submit("$n") }; await("não respondeu a $n") { Regex("É maior|É menor|Acertaste").containsMatchIn(seen(it).drop(before)) }
            if ("É maior" in text().drop(before)) lo = n + 1 else hi = n - 1
        }
        assertTrue(text(), "Acertaste!" in text()); shot("13-acertou")
        ide { it.vm.terminal.submit("n") }; await("não terminou") { !it.terminal.busy && it.buildStatus == "O programa terminou" }; assertTrue(text(), "Até à próxima!" in text())
        // correr outra vez com o programa anterior à espera tem de o parar
        ide { it.vm.build() }; await("não voltou a correr") { Regex("Pensei num").findAll(seen(it)).count() == 2 && it.terminal.busy }
        ide { it.vm.build() }; await("não substituiu o programa") { Regex("Pensei num").findAll(seen(it)).count() == 3 && it.terminal.busy }
        // argumentos: o main passa a recebê-los com um toque, ficam guardados, e no terminal valem só dessa vez
        ide { a -> a.vm.panel = null; a.vm.apply(a.vm.current!!) { Edit("package com.exemplo.minhaapp\n\nfun main() {\n}\n", 0) } }; Thread.sleep(1500)
        tap(By.desc("Mais ações")); tap(By.text("Argumentos do programa")); see(By.text("Este main não recebe argumentos.")); tap(By.text("Acrescentar args ao main"))
        until("mudar o main") { "fun main(args: Array<String>)" in it.current!!.value.text }
        ide { a -> a.vm.apply(a.vm.current!!) { Edit(it.text.replace("{\n}", "{\n    println(\"Recebi \" + args.joinToString(\"|\"))\n}"), 0) } }
        write("Ana 'Rio Ave'"); see(By.text("args[1] = \"Rio Ave\"")); shot("13-argumentos"); tap(By.text("Correr"))
        await("não recebeu os argumentos") { "Recebi Ana|Rio Ave" in seen(it) && !it.terminal.busy }; assertEquals("Ana 'Rio Ave'", ide { it.vm.arguments })
        ide { it.vm.terminal.submit("forja correr só isto") }; await("não recebeu os do terminal") { "Recebi só|isto" in seen(it) && !it.terminal.busy }; assertEquals("Ana 'Rio Ave'", ide { it.vm.arguments })
        ide { a -> val f = a.vm.current!!; a.vm.apply(f) { Edit(it.text + "\nval errado: Int = \"texto\"\n", 0) }; a.vm.build() }
        await("devia falhar") { it.phase == BuildPhase.FAILED }; assertTrue(ide { it.vm.output.joinToString("\n") }, ide { a -> a.vm.output.any { "Main.kt" in it } })
        ide { it.vm.terminal.interrupt() }
    }

    private fun type(text: String) { inst.sendStringSync(text); Thread.sleep(300) }
    private fun await(what: String, ms: Long = 90_000, f: (IdeViewModel) -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (ide { f(it.vm) }) return; Thread.sleep(200) }
        shot("falhou")
        throw AssertionError("$what: " + ide { a -> a.vm.analyzer.state.name + " | " + a.vm.buildStatus + " | " + a.vm.terminal.lines.takeLast(6).joinToString("/") { l -> l.joinToString("") { it.text } } + " | " + a.vm.current!!.problems.joinToString { it.message } + " | " + a.vm.current!!.completions.take(8).joinToString { it.label } + " | " + a.vm.current!!.value.text.takeLast(160) } + " | " + File(ctx.cacheDir, "analise.log").takeIf { it.exists() }?.readText()?.takeLast(1500))
    }

    /** Erros de tipos, sugestões do compilador e correções, tal como se usam no editor. */
    @Test fun g_editorComCompilador() {
        start(); tap(By.text("Minha app"))
        await("a análise não arrancou") { it.analyzer.state == AnalysisState.READY }
        // os testes do cursor deixam este ficheiro com texto a meio dos imports
        ide { a -> a.vm.apply(a.vm.current!!) { Edit("package com.exemplo.minhaapp\n\nimport androidx.compose.material3.Text\nimport androidx.compose.runtime.Composable\n\n@Composable\nfun Saudar() {\n    Text(\"Bom dia\")\n}\n\n", 0) } }; Thread.sleep(1500)
        val end = ide { a -> a.vm.current!!.value.text.length }
        ide { a -> a.vm.goTo(a.vm.current!!.path, end) }
        for (i in 1..10) { tap(By.clazz("android.widget.EditText")); Thread.sleep(700); if (ide { it.vm.current!!.focused }) break } // sem foco, o que se escreve perde-se
        ide { a -> val f = a.vm.current!!; f.value = f.value.copy(selection = androidx.compose.ui.text.TextRange(f.value.text.length)) }; Thread.sleep(500)
        val t0 = System.currentTimeMillis()
        type("fun teste(nome: String) {\nval n: Int = nome\n")
        await("não assinalou o tipo errado") { v -> v.current!!.problems.any { "Tipo incompatível" in it.message && it.fixes.isNotEmpty() } }
        println("FORJA erro de tipo assinalado em ${System.currentTimeMillis() - t0} ms"); shot("9-erro")
        type("print(\"oi $")
        await("não sugeriu as variáveis") { v -> v.current!!.completions.map { it.label }.containsAll(listOf("nome", "n")) }; shot("9-variaveis")
        val t1 = System.currentTimeMillis()
        type("nome\")\nnome.subst")
        await("não sugeriu membros de String") { v -> v.current!!.completions.any { it.label == "substringBefore" && it.type == "String" } }
        println("FORJA sugestões do compilador em ${System.currentTimeMillis() - t1} ms"); see(By.textContains("substring(")); shot("9-sugestoes")
        ide { a -> val f = a.vm.current!!; val p = f.problems.first { "Tipo incompatível" in it.message }; f.value = f.value.copy(selection = androidx.compose.ui.text.TextRange(p.start)); f.completions = emptyList() }
        tap(By.textContains("toInt()")); await("a correção não resolveu o erro") { v -> v.current!!.value.text.contains("val n: Int = nome.toInt()") && v.current!!.problems.none { "Tipo incompatível" in it.message } }; shot("9-corrigido")
    }

    /** Os nomes dos parâmetros aparecem logo ao escrever, antes do que só se parece com eles. */
    @Test fun g_nomesDosParametros() {
        start(); tap(By.text("Minha app")); await("a análise não arrancou") { it.analyzer.state == AnalysisState.READY }
        await("o índice não foi lido") { it.index.signatures.of(pt.forja.core.CallSite("Column", false, emptySet())).isNotEmpty() }
        val code = "package com.exemplo.minhaapp\n\nimport androidx.compose.foundation.layout.Column\nimport androidx.compose.material3.Text\nimport androidx.compose.runtime.Composable\n\n@Composable\nfun Saudar() {\n    Column() {\n        Text(\"Home\")\n    }\n}\n"
        ide { a -> a.vm.apply(a.vm.current!!) { Edit(code, 0) } }; Thread.sleep(1500)
        for (i in 1..10) { tap(By.clazz("android.widget.EditText")); Thread.sleep(700); if (ide { it.vm.current!!.focused }) break }
        ide { a -> val f = a.vm.current!!; f.value = f.value.copy(selection = androidx.compose.ui.text.TextRange(code.indexOf("Column()") + 7)) }; Thread.sleep(500)
        val t = System.currentTimeMillis()
        type("verti"); await("não sugeriu o parâmetro") { v -> v.current!!.completions.firstOrNull()?.label == "verticalArrangement =" }
        println("FORJA nome do parâmetro em ${System.currentTimeMillis() - t} ms"); Thread.sleep(1500); shot("9-parametros")
        assertEquals("verticalArrangement =", ide { it.vm.current!!.completions.first().label })
        type("\n"); await("Enter não aceitou o parâmetro") { v -> v.current!!.value.text.contains("Column(verticalArrangement = )") }
    }

    /** Tocar no nome de uma função mostra a documentação, sem rede; uma vírgula mostra os parâmetros que faltam. */
    @Test fun g_documentacaoEParametrosEmFalta() {
        start(); tap(By.text("Minha app")); await("a análise não arrancou") { it.analyzer.state == AnalysisState.READY }
        await("o índice não foi lido") { it.index.signatures.of(pt.forja.core.CallSite("Column", false, emptySet())).isNotEmpty() }
        val code = "package com.exemplo.minhaapp\n\nimport androidx.compose.foundation.layout.Column\nimport androidx.compose.material3.Text\nimport androidx.compose.runtime.Composable\nimport androidx.compose.ui.Modifier\n\n/** Diz olá a quem chega. */\n@Composable\nfun Saudar() {\n    val nome = 1\n    Column(Modifier) {\n        Text(\"Home\", maxLines = 1)\n    }\n}\n"
        ide { a -> a.vm.apply(a.vm.current!!) { Edit(code, 0) } }; Thread.sleep(1500)
        fun text() = ide { it.vm.current!!.value.text }
        fun touch(o: Int) { val p = ide { a -> val t = a.vm.current!!.touch!!; t.spot(o)!!.center + t.origin }; d.click(p.x.toInt(), p.y.toInt()); Thread.sleep(600) }
        // o primeiro toque abre o teclado e mexe o ecrã
        touch(code.indexOf("val nome") + 6); Thread.sleep(1500)
        assertEquals("Uma variável não tem documentação a mostrar", null, ide { it.vm.current!!.doc })

        val t = System.currentTimeMillis(); touch(code.indexOf("Column(Mod") + 3)
        await("a documentação não apareceu", 40_000) { "@param verticalArrangement" in (it.current!!.doc?.info?.text ?: "") }
        println("FORJA documentação em ${System.currentTimeMillis() - t} ms"); Thread.sleep(800); shot("9-documentacao")
        assertTrue("A documentação não pode fechar o teclado", ide { it.window.decorView.rootWindowInsets.isVisible(android.view.WindowInsets.Type.ime()) })
        tap(By.desc("Abrir em ecrã inteiro")); see(By.textContains("vertical sequence")); Thread.sleep(500); shot("9-documentacao-inteira"); d.pressBack()
        Thread.sleep(800); tap(By.desc("Fechar a documentação")); Thread.sleep(500); assertEquals(null, ide { it.vm.current!!.doc })
        touch(code.indexOf("Saudar") + 3); await("faltou a documentação do projeto", 40_000) { it.current!!.doc?.info?.text == "Diz olá a quem chega." }; see(By.text("Diz olá a quem chega."))

        // a vírgula, escrita: só o que falta, e o `{ }` já conta como content
        fun labels() = ide { a -> a.vm.current!!.completions.map { it.label } }
        ide { a -> val f = a.vm.current!!; f.value = f.value.copy(selection = androidx.compose.ui.text.TextRange(code.indexOf("(Modifier)") + 9)) }; Thread.sleep(500)
        type(","); await("não mostrou o que falta") { v -> v.current!!.completions.isNotEmpty() }; Thread.sleep(3000); shot("9-em-falta")
        assertEquals(listOf("verticalArrangement =", "horizontalAlignment ="), labels())
        // Enter muda de linha e a lista continua
        type("\n"); await("Enter fechou a lista") { v -> v.current!!.completions.size == 2 && "Column(Modifier,\n" in v.current!!.value.text }
        tap(By.text("horizontalAlignment =")); Thread.sleep(500); assertTrue(text(), Regex("Column\\(Modifier,\\s+horizontalAlignment = \\s*\\)").containsMatchIn(text()))
        // e tocada, numa chamada já escrita
        touch(text().indexOf(", maxLines") + 1); await("o toque na vírgula não mostrou o que falta") { v -> v.current!!.completions.any { it.label == "modifier =" } }; Thread.sleep(2500)
        labels().let { l -> assertTrue("$l", "text =" !in l && "maxLines =" !in l && "color =" in l) }; shot("9-virgula-tocada")
        // um nome que o compilador não conhece: diz porquê, em vez de desaparecer
        ide { a -> a.vm.apply(a.vm.current!!) { Edit(code.replace("val nome = 1", "naoExiste(1)"), 0) } }; Thread.sleep(1500)
        touch(text().indexOf("naoExiste") + 3); await("o cartão desapareceu sem explicar", 60_000) { it.current!!.doc?.info?.trouble == DocTrouble.UNKNOWN }; see(By.textContains("não conhece naoExiste"))
    }

    /** A lâmpada na linha do cursor: corrige erros, abre submenus e altera outros ficheiros. */
    @Test fun g_lampada() {
        start(); tap(By.text("Minha app")); await("o ficheiro não abriu", 20_000) { it.current != null }
        val code = "package com.exemplo.minhaapp\n\nimport androidx.compose.material3.Text\nimport androidx.compose.runtime.Composable\n\n@Composable\nfun Saudar() {\n    Text(\"Bom dia\")\n}\n"
        fun caret(what: String) {
            ide { a -> val f = a.vm.current!!; f.value = f.value.copy(selection = androidx.compose.ui.text.TextRange(f.value.text.indexOf(what) + 1)) }; Thread.sleep(1200)
        }
        fun code() = ide { it.vm.current!!.value.text }
        ide { a -> a.vm.apply(a.vm.current!!) { pt.forja.core.Edit(code, 0) } }
        tap(By.clazz("android.widget.EditText")); caret("Text(\"")
        tap(By.desc("Ações para esta linha")); see(By.text("Apagar Text")); Thread.sleep(500); shot("10-lampada")
        assertTrue("O menu não pode fechar o teclado", ide { it.window.decorView.rootWindowInsets.isVisible(android.view.WindowInsets.Type.ime()) })
        tap(By.text("Envolver com")); see(By.text("Column")); Thread.sleep(500); shot("10-submenu"); tap(By.text("Box")); Thread.sleep(500)
        assertTrue(code(), code().contains("    Box {\n        Text(\"Bom dia\")\n    }") && code().contains("import androidx.compose.foundation.layout.Box"))
        caret("Bom dia"); tap(By.desc("Ações para esta linha")); tap(By.text("Extrair para strings.xml (bom_dia)")); Thread.sleep(2500)
        assertTrue(code(), code().contains("Text(stringResource(R.string.bom_dia))"))
        assertTrue(File("/sdcard/ForjaProjetos/Minha app/app/src/main/res/values/strings.xml").readText().contains("<string name=\"bom_dia\">Bom dia</string>"))
        // um nome sem import: lâmpada vermelha com a correção em primeiro lugar
        ide { a -> a.vm.apply(a.vm.current!!) { pt.forja.core.Edit(code.replace("    Text(", "    Spacer(Modifier)\n    Text("), 0) } }
        caret("Spacer("); tap(By.desc("Corrigir erro")); see(By.textContains("Importar tudo o que falta")); Thread.sleep(500); shot("10-erro"); tap(By.textContains("Importar tudo o que falta")); Thread.sleep(500)
        assertTrue(code(), code().contains("import androidx.compose.foundation.layout.Spacer") && code().contains("import androidx.compose.ui.Modifier"))
    }

    /** Enter aceita a sugestão com um teclado físico e com o do ecrã, que só escreve a mudança de linha. */
    @Test fun g_enterAceitaSugestao() {
        start(); tap(By.text("Minha app")); await("o ficheiro não abriu", 20_000) { it.current != null }
        fun text() = ide { it.vm.current!!.value.text }
        for (screen in listOf(true, false)) {
            val code = "package com.exemplo.minhaapp\n\nimport androidx.compose.runtime.Composable\n\n@Composable\nfun Saudar() {\n    \n}\n"
            ide { a -> a.vm.apply(a.vm.current!!) { Edit(code, 0) } }
            tap(By.clazz("android.widget.EditText"))
            ide { a -> val f = a.vm.current!!; f.value = f.value.copy(selection = androidx.compose.ui.text.TextRange(code.indexOf("\n}"))) }; Thread.sleep(500)
            type("Colu"); await("não sugeriu Column em ${text()}", 20_000) { v -> v.current!!.completions.firstOrNull()?.label == "Column" }
            if (screen) ide { a -> val f = a.vm.current!!; val at = f.value.selection.start; a.vm.onEdit(f, androidx.compose.ui.text.input.TextFieldValue(f.value.text.replaceRange(at, at, "\n"), androidx.compose.ui.text.TextRange(at + 1))) } else type("\n")
            Thread.sleep(500)
            assertTrue(text(), text().contains("import androidx.compose.foundation.layout.Column\n") && text().contains("\n    Column") && !text().contains("Colu\n"))
        }
        // `text` aparece no import, mas não é um nome completo; apagar uma letra não fecha a lista; a mudança de linha pode trazer letras
        val code = "package com.exemplo.minhaapp\n\nimport androidx.compose.runtime.Composable\nimport androidx.compose.ui.text.TextStyle\n\n@Composable\nfun Saudar() {\n    \n}\n"
        fun fresh() { ide { a -> val f = a.vm.current!!; a.vm.apply(f) { Edit(code, code.indexOf("\n}")) } }; Thread.sleep(1000) }
        fun open() = await("a lista devia estar aberta", 20_000) { v -> v.current!!.completions.isNotEmpty() && v.current!!.chosen >= 0 }
        fresh(); type("text"); open(); type("\n"); assertTrue(text(), "\n    text\n" !in text() && ide { it.vm.current!!.completions.isEmpty() })
        fresh(); type("Colum"); open(); d.pressDelete(); Thread.sleep(300); open(); type("\n"); assertTrue(text(), "\n    Column" in text() && "Colu\n" !in text())
        fresh(); type("Col"); open()
        ide { a -> val f = a.vm.current!!; val at = f.value.selection.start; a.vm.onEdit(f, androidx.compose.ui.text.input.TextFieldValue(f.value.text.replaceRange(at, at, "umn\n"), androidx.compose.ui.text.TextRange(at + 4))) }; Thread.sleep(300)
        assertTrue(text(), "\n    Column" in text() && "\n    Column\n" !in text())
    }

    /** Os pares fecham-se com o teclado e com a barra de símbolos, e envolvem o que estiver selecionado. */
    @Test fun g_fechaPares() {
        start(); tap(By.text("Minha app")); await("o ficheiro não abriu", 20_000) { it.current != null }
        fun text() = ide { it.vm.current!!.value.text }
        val code = text()
        ide { a -> a.vm.apply(a.vm.current!!) { Edit("\n", 0) } }
        tap(By.clazz("android.widget.EditText")); ide { a -> val f = a.vm.current!!; f.value = f.value.copy(selection = androidx.compose.ui.text.TextRange(0)) }; Thread.sleep(500)
        type("f("); assertEquals("f()\n", text()); type("\"a \${"); assertEquals("f(\"a \${}\")\n", text())
        // escrever os fechos passa por cima dos que já lá estão
        type("1}\")"); assertEquals("f(\"a \${1}\")\n", text())
        ide { a -> a.vm.insert(a.vm.current!!, "[") }; assertEquals("f(\"a \${1}\")[]\n", text()); d.pressDelete(); Thread.sleep(300); assertEquals("f(\"a \${1}\")\n", text())
        ide { a -> val f = a.vm.current!!; f.value = f.value.copy(selection = androidx.compose.ui.text.TextRange(0, 1)); a.vm.insert(f, "(") }; assertEquals("(f)(\"a \${1}\")\n", text()); shot("9-pares")
        ide { a -> a.vm.apply(a.vm.current!!) { Edit(code, 0) } }
    }

    /** Premir seleciona a palavra e a seleção segue o dedo, mesmo quando o texto desliza; escrever uma abertura envolve-a. */
    @Test fun g_selecaoSegueODedo() {
        start(); tap(By.text("Minha app")); await("o ficheiro não abriu", 20_000) { it.current != null }
        fun text() = ide { it.vm.current!!.value.text }
        fun sel() = ide { a -> a.vm.current!!.value.selection.let { it.min to it.max } }
        val before = text()
        val code = (10..99).joinToString("\n") { "val nome$it = $it" } + "\n"
        ide { a -> a.vm.apply(a.vm.current!!) { Edit(code, 0) } }; Thread.sleep(1500)
        val dp = ctx.resources.displayMetrics.density
        fun at(o: Int) = ide { a -> val t = a.vm.current!!.touch!!; t.spot(o)!!.center + t.origin }
        var t0 = 0L
        fun send(action: Int, x: Float, y: Float) {
            val now = android.os.SystemClock.uptimeMillis(); if (action == android.view.MotionEvent.ACTION_DOWN) t0 = now
            val e = android.view.MotionEvent.obtain(t0, now, action, x, y, 0); e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            inst.uiAutomation.injectInputEvent(e, true); e.recycle()
        }
        fun down(x: Float, y: Float) = send(android.view.MotionEvent.ACTION_DOWN, x, y)
        fun up(x: Float, y: Float) = send(android.view.MotionEvent.ACTION_UP, x, y)
        fun move(x: Float, y: Float, tx: Float, ty: Float) { for (i in 1..20) { send(android.view.MotionEvent.ACTION_MOVE, x + (tx - x) * i / 20, y + (ty - y) * i / 20); Thread.sleep(15) } }

        // premir e arrastar três linhas para baixo
        val a = code.indexOf("nome12"); val b = code.indexOf("nome15") + 4
        val p = at(a + 3); val q = at(b)
        down(p.x, p.y); Thread.sleep(900); assertEquals("Devia selecionar a palavra", a to a + 6, sel())
        move(p.x, p.y, q.x, q.y); Thread.sleep(200); shot("9-selecao"); assertEquals("A seleção devia estar debaixo do dedo", a to b, sel())
        // e voltar para trás sem levantar
        move(q.x, q.y, p.x, p.y); Thread.sleep(200); assertEquals(a to a + 6, sel()); move(p.x, p.y, q.x, q.y); Thread.sleep(200); up(q.x, q.y)
        Thread.sleep(2000); assertEquals(a to b, sel()); shot("9-selecao-menu")

        // a pega do fim, até à borda de baixo: o texto desliza e a seleção continua debaixo do dedo
        val h = ide { x -> val t = x.vm.current!!.touch!!; val r = t.spot(b)!!; androidx.compose.ui.geometry.Offset(r.left + 10 * dp, r.bottom + 10 * dp) + t.origin }
        val edge = ide { x -> x.vm.current!!.touch!!.origin.y + x.vm.current!!.window.height - 4 }
        val scrolled = ide { it.vm.current!!.vertical.value }
        down(h.x, h.y); move(h.x, h.y, h.x, edge); Thread.sleep(1500); shot("9-selecao-desliza")
        val y = ide { x -> val t = x.vm.current!!.touch!!; t.spot(x.vm.current!!.value.selection.max)!!.center.y + t.origin.y }
        up(h.x, edge)
        assertTrue("O texto devia deslizar: $scrolled", ide { it.vm.current!!.vertical.value } > scrolled + 50)
        assertEquals("O início não pode mexer", a, sel().first)
        assertTrue("A seleção fugiu do dedo: $y, dedo em $edge", edge - y in 0f..(60 * dp))

        // escrever uma abertura envolve, seja a seleção de uma linha ou de várias
        for ((open, close) in listOf("\"" to "\"", "'" to "'", "[" to "]", "(" to ")", "{" to "}")) for (z in listOf(a + 6, b)) {
            ide { x -> x.vm.apply(x.vm.current!!) { Edit(code, a, z) } }; Thread.sleep(300)
            type(open); assertEquals(code.substring(0, a) + open + code.substring(a, z) + close + code.substring(z), text()); assertEquals(a + 1 to z + 1, sel())
        }
        ide { x -> x.vm.apply(x.vm.current!!) { Edit(before, 0) } }
    }

    /** Um layout escrito no teclado, só com as sugestões, e outro com o que já há no projeto. */
    @Test fun g_xmlComSugestoes() {
        start(); tap(By.text("Minha app")); await("o ficheiro não abriu", 20_000) { it.current != null }
        ide { a -> a.vm.studio.extras.create("app/src/main/res/layout/prova.xml", "<LinearLayout xmlns:android=\"http://schemas.android.com/apk/res/android\"\n    android:layout_width=\"match_parent\"\n    android:layout_height=\"match_parent\">\n    \n</LinearLayout>\n") }
        await("o layout não abriu", 20_000) { it.current!!.path.endsWith("prova.xml") }
        fun text() = ide { it.vm.current!!.value.text }
        fun offers(l: String) = await("não sugeriu $l em ${text()}", 20_000) { v -> v.current!!.completions.any { it.label == l } }
        tap(By.clazz("android.widget.EditText"))
        ide { a -> val f = a.vm.current!!; f.value = f.value.copy(selection = androidx.compose.ui.text.TextRange(f.value.text.indexOf("\n</Linear"))) }; Thread.sleep(500)
        type("<Butt"); offers("Button"); Thread.sleep(500); shot("11-xml-elemento"); see(By.text("Sugerir")); tap(By.text("Button"))
        // largura e altura: cada escolha salta para a seguinte
        offers("wrap_content"); tap(By.text("wrap_content")); Thread.sleep(700); offers("match_parent"); tap(By.text("wrap_content")); Thread.sleep(500)
        type(" tex"); offers("android:text"); shot("11-xml-atributo"); tap(By.text("android:text"))
        type("@app"); offers("@string/app_name"); shot("11-xml-recurso"); tap(By.textStartsWith("@string/app_name")); Thread.sleep(500)
        type(" /"); Thread.sleep(700)
        assertTrue(text(), text().contains("    <Button\n        android:layout_width=\"wrap_content\"\n        android:layout_height=\"wrap_content\" android:text=\"@string/app_name\" />\n</LinearLayout>"))
        ide { a -> a.vm.format(a.vm.current!!) }; Thread.sleep(300)
        val good = text(); assertTrue(good, good.contains("        android:layout_height=\"wrap_content\"\n        android:text=\"@string/app_name\" />\n"))
        ide { a -> val f = a.vm.current!!; f.value = f.value.copy(selection = androidx.compose.ui.text.TextRange(f.value.text.indexOf("android:text"))); a.vm.comment(f) }; Thread.sleep(300)
        assertTrue(text(), text().contains("    <!-- <Button\n") && text().contains(" /> -->\n")); ide { a -> a.vm.comment(a.vm.current!!) }; assertEquals(good, text())
        // um atributo mal escrito fica assinalado, corrige-se com um toque e explica-se
        ide { a -> a.vm.apply(a.vm.current!!) { Edit(it.text.replace("android:text=", "android:txet="), it.text.indexOf("android:text=") + 9) } }
        await("não assinalou o atributo", 20_000) { v -> v.current!!.problems.any { "android:txet não existe" in it.message } }; shot("11-xml-aviso")
        tap(By.text("Mudar para android:text")); await("não corrigiu o atributo", 20_000) { v -> v.current!!.value.text == good && v.current!!.problems.isEmpty() }
        ide { it.vm.describe() }; see(By.textContains("De preferência um @string")); shot("11-xml-explicar"); tap(By.text("Fechar"))
        File("/sdcard/ForjaProjetos/Minha app/app/src/main/res/layout/prova.xml").let { f -> ide { it.vm.deleteFile("app/src/main/res/layout/prova.xml") }; Thread.sleep(1500); assertTrue("O ficheiro de prova ficou no projeto", !f.exists()) }
    }

    /** Git sem rede e mudanças feitas na pré-visualização. */
    @Test fun k_gitEEdicaoVisual() {
        start()
        create(); see(By.textContains("MainActivity.kt"))
        val path = ide { it.vm.current!!.path }
        fun idle(what: String) { Thread.sleep(300); await(what, 60_000) { it.studio.work.run { !busy && !reading } } }
        ide { it.vm.studio.show(Tool.GIT) }; idle("ler o Git"); tap(By.text("Criar repositório")); idle("criar o repositório")
        see(By.text("Commit")); shot("12-git")
        ide { a -> a.vm.studio.work.commit("Início", a.vm.studio.work.status!!.changes.map { it.path }) }; idle("commit")
        assertEquals("" + ide { it.vm.message }, listOf("Início"), ide { a -> a.vm.studio.work.commits.map { it.message } }); assertEquals(0, ide { it.vm.studio.work.status!!.changes.size })
        ide { it.vm.studio.hide(); it.vm.mode = Mode.DESIGN; it.vm.preview.inspect = true }
        await("desenhar", 30_000) { it.preview.tree.isNotEmpty() }
        fun text() = ide { a -> var n: pt.forja.core.UiNode? = null; a.vm.preview.tree.forEach { r -> r.walk { x, _ -> if (n == null && x.name == "Text") n = x } }; n!! }
        text().let { n -> ide { it.vm.preview.inspected = n } }; see(By.text("Duplicar")); shot("12-visual")
        text().let { n -> ide { a -> a.vm.visual(n.file, n.pos, { t -> pt.forja.core.Visual.set(t, n.pos, "fontSize", "31.sp", listOf(pt.forja.core.Visual.SP)) }) } }
        await("mudar a letra", 30_000) { it.preview.inspected?.args?.get("fontSize") != null }
        val code = ide { it.vm.allTexts[path]!! }; assertTrue(code, "fontSize = 31.sp" in code && "import androidx.compose.ui.unit.sp" in code); assertEquals("Text", ide { it.vm.preview.inspected!!.name })
        ide { it.vm.preview.inspect = false; it.vm.mode = Mode.CODE; it.vm.studio.show(Tool.GIT) }; idle("ler mudanças")
        assertEquals(listOf(path), ide { a -> a.vm.studio.work.status!!.changes.map { it.path } })
        ide { it.vm.studio.work.compare(path) }; idle("comparar"); see(By.textContains("31.sp")); shot("12-diferencas"); ide { it.vm.studio.work.diff = null }
        ide { it.vm.studio.work.discard(path) }; idle("desfazer"); assertTrue("O editor tem de mostrar o ficheiro reposto", ide { "31.sp" !in it.vm.current!!.value.text })
        // preparar, gravar, ramos e guardar de lado, com os botões do ecrã
        ide { a -> a.vm.studio.extras.create("notas.txt", "uma\n") }; Thread.sleep(1500); ide { it.vm.studio.show(Tool.GIT) }; idle("ler o ficheiro novo")
        // uma leitura em curso não esconde o que já se sabia nem impede de mexer
        ide { a -> val w = a.vm.studio.work; w.refresh(); assertTrue("O Git tem de ficar à vista enquanto lê", w.reading && !w.busy && w.status!!.changes.size == 1 && w.commits.isNotEmpty()); w.stageAll(); assertEquals("Preparar tem de se ver logo", listOf("notas.txt"), w.status!!.staged.map { it.path }) }; idle("adicionar tudo"); assertEquals(listOf("notas.txt"), ide { a -> a.vm.studio.work.status!!.staged.map { it.path } }); see(By.textContains("Preparado")); shot("12-git-preparado")
        ide { it.vm.studio.work.commitStaged("Notas", false, false) {} }; idle("gravar o preparado"); assertEquals(listOf("Notas", "Início"), ide { a -> a.vm.studio.work.commits.map { it.message } })
        // alguém envia um commit: aparece no histórico antes de ser recebido
        val root = ide { it.vm.project!!.root }; val other = File(ctx.cacheDir, "outro").apply { deleteRecursively() }
        pt.forja.core.Git.clone("file:" + root.path, other, null); File(other, "servidor.txt").writeText("x\n"); pt.forja.core.Git(other, "Bia", "bia@x.y").run { stageAll(); commitStaged("Do servidor") }
        File(root, ".git/config").appendText("\n[remote \"origin\"]\n\turl = file:${other.path}\n\tfetch = +refs/heads/*:refs/remotes/origin/*\n[branch \"main\"]\n\tremote = origin\n\tmerge = refs/heads/main\n")
        ide { it.vm.studio.show(Tool.GIT) }; await("ver o servidor", 60_000) { it.studio.work.run { !busy && !seeking && !reading && status?.behind == 1 } }
        assertEquals("Notas", ide { it.vm.studio.work.last!!.message }); tap(By.text("Histórico")); see(By.text("Do servidor")); see(By.text("Por receber")); shot("12-git-por-receber")
        tap(By.text("Receber 1")); await("receber", 60_000) { it.studio.work.run { !busy && !reading && status?.behind == 0 } }
        assertEquals("" + ide { it.vm.message }, "Do servidor", ide { it.vm.studio.work.last!!.message }); assertTrue(File(root, "servidor.txt").exists())
        ide { it.vm.studio.work.removeRemote("origin") }; idle("tirar o remoto"); other.deleteRecursively()
        ide { it.vm.studio.work.checkout("teste", true) }; idle("criar ramo")
        tap(By.text("Histórico")); see(By.text("Notas")); shot("12-git-historico"); tap(By.text("Ramos")); see(By.text("Criar ramo")); see(By.text("teste")); shot("12-git-ramos")
        tap(By.text("Remotos")); see(By.text("Ligar repositório")); shot("12-git-remotos"); tap(By.text("Definições")); see(By.text("Quem assina os commits")); shot("12-git-definicoes")
        ide { a -> a.vm.studio.extras.create("lado.txt", "x") }; Thread.sleep(1500); ide { it.vm.studio.show(Tool.GIT); }; idle("ler"); ide { it.vm.studio.work.stash("meio") }; idle("guardar de lado"); assertEquals("" + ide { it.vm.message }, listOf("meio"), ide { a -> a.vm.studio.work.stashes.map { it.message } }); assertTrue(ide { it.vm.studio.work.status!!.changes.isEmpty() })
        ide { it.vm.studio.work.unstash(0, true) }; idle("repor"); assertEquals(listOf("lado.txt"), ide { a -> a.vm.studio.work.status!!.changes.map { it.path } })
        // o mesmo Git, no menu lateral
        ide { it.vm.studio.hide() }; tap(By.desc("Ficheiros")); tap(By.text("Git")); idle("abrir o Git no menu"); see(By.text("Adicionar tudo")); see(By.text("lado.txt")); shot("12-git-menu")
        tap(By.text("Ramos")); see(By.text("Criar ramo")); tap(By.text("Ficheiros")); see(By.text("Toque longo para mais ações")); d.pressBack()
        ide { it.vm.studio.show(Tool.ASSISTANT) }; see(By.text("Chave da API")); shot("12-assistente"); ide { it.vm.studio.hide() }
    }

    /** As outras páginas do menu lateral: assistente, definições, variantes e fechar o projeto. */
    @Test fun m_menuLateral() {
        start(); create(); see(By.textContains("MainActivity.kt"))
        tap(By.desc("Ficheiros")); tap(By.text("IA")); see(By.text("Assistente de IA")); see(By.text("Chave da API")); shot("12-menu-ia")
        tap(By.text("Definições")); see(By.text("Letra do editor: 13")); shot("12-menu-definicoes")
        tap(By.text("Variantes")); see(By.text("debug")); tap(By.text("release")); see(By.text("Compilar release")); assertEquals("release", ide { it.vm.variant!!.name }); shot("12-menu-variantes")
        ide { it.vm.newVariant("ensaio", false) }; see(By.text("Compilar ensaio")); assertEquals("com.exemplo.minhaapp.ensaio", ide { it.vm.appId })
        val own = ide { it.vm.project!! }; val built = File(ctx.cacheDir, "ensaio.apk")
        val r = OfflineBuilder(ctx).build(own.root, built, { _, _ -> }); assertTrue(r.log, r.success)
        @Suppress("DEPRECATION") ctx.packageManager.getPackageArchiveInfo(built.path, 0)!!.let { assertEquals("com.exemplo.minhaapp.ensaio 1.0-ensaio", it.packageName + " " + it.versionName) }
        tap(By.text("Fechar")); see(By.text("Novo projeto")); assertEquals(null, ide { it.vm.project })
    }

    /** Um terminal a sério: programas de ecrã inteiro, com as teclas a irem diretamente para eles, e o `git`. */
    @Test fun n_terminalEcraInteiro() {
        start(); create(); see(By.textContains("MainActivity.kt")); ide { it.vm.ask(Panel.TERMINAL) }; see(By.text("CTRL+D")); Thread.sleep(1000)
        fun seen() = ide { a -> a.vm.terminal.lines.joinToString("\n") { l -> l.joinToString("") { it.text } } }
        fun shown() = ide { a -> a.vm.terminal.screen?.lines?.joinToString("\n") { l -> l.joinToString("") { it.text }.trimEnd() } }
        fun run(c: String) { ide { it.vm.terminal.submit(c) }; await("não acabou: $c", 30_000) { !it.terminal.busy } }
        run("test -t 0 && test -t 1 && echo sou um terminal"); assertTrue(seen(), "\nsou um terminal" in seen())
        run("stty size"); println("FORJA terminal: " + seen().lines().last())
        ide { it.vm.terminal.submit("top") }; await("o top não abriu", 20_000) { it.terminal.screen != null }; Thread.sleep(1500); shot("14-top"); assertTrue(shown()!!, "PID" in shown()!!)
        write("q"); await("o top não fechou com q", 20_000) { it.terminal.screen == null && !it.terminal.busy }
        run("command -v vi || echo sem vi")
        if ("sem vi" !in seen().lines().last()) {
            ide { it.vm.terminal.submit("vi prova.txt") }; await("o vi não abriu", 20_000) { it.terminal.screen != null }; Thread.sleep(800)
            write("iescrito no vi"); await("o vi não recebeu o texto", 20_000) { a -> a.terminal.screen!!.lines.any { l -> "escrito no vi" in l.joinToString("") { it.text } } }; shot("14-vi")
            tap(By.text("ESC")); Thread.sleep(300); write(":wq\n"); await("o vi não gravou", 20_000) { it.terminal.screen == null && !it.terminal.busy }
            run("cat prova.txt && rm prova.txt"); assertTrue(seen(), seen().trimEnd().endsWith("escrito no vi"))
        } else println("FORJA este Android não traz vi")
        run("git init"); run("git add . && git commit -m 'Do terminal'"); run("git log --oneline"); assertTrue(seen(), seen().trimEnd().endsWith("Do terminal")); shot("14-git")
        val f = ide { it.vm.current!! }; val before = ide { f.value.text }
        ide { a -> a.vm.apply(f) { Edit(it.text + "\n// a mais\n", 0) } }; run("git status -s"); assertTrue("o que está no editor conta: " + seen(), "MainActivity.kt" in seen().lines().takeLast(2).joinToString(" "))
        run("git restore ."); await("o editor não mostrou o ficheiro reposto", 20_000) { f.value.text == before }
        run("cat /proc/self/status | git log"); assertTrue(seen(), "git help" in seen().takeLast(200)); ide { it.vm.panel = null }
    }

    /** Os ficheiros abertos voltam com o projeto, no mesmo sítio, e o separador escolhido abre o menu para fechar. */
    @Test fun n_ficheirosAbertosVoltam() {
        start(); create(); see(By.textContains("MainActivity.kt"))
        val name = ide { it.vm.project!!.name }; val main = ide { it.vm.current!!.path }
        val strings = "app/src/main/res/values/strings.xml"; val gradle = "app/build.gradle.kts"
        ide { a -> a.vm.openFile(gradle); a.vm.openFile(main); a.vm.openFile(strings, 2) }; Thread.sleep(800); shot("14-separadores")
        ide { it.vm.close() }; see(By.text("Novo projeto")); ide { a -> a.vm.open(a.vm.projects.first { it.name == name }) }
        await("os ficheiros não voltaram", 20_000) { it.tabs.size == 3 }
        assertEquals(listOf(main, gradle, strings), ide { a -> a.vm.tabs.map { it.path } }); assertEquals(strings, ide { it.vm.current!!.path })
        assertEquals(2, ide { a -> val f = a.vm.current!!; Editing.lineOf(f.value.text, f.value.selection.start) })
        tap(By.text("strings.xml")); tap(By.text("Fechar os outros")); until("fechar os outros") { v -> v.tabs.map { it.path } == listOf(strings) }
        tap(By.text("strings.xml")); tap(By.text("Fechar")); until("fechar o último") { it.tabs.isEmpty() && it.current == null }
        // as três vistas ficam à distância de um toque
        ide { it.vm.openFile(main) }; tap(By.desc("Design")); until("abrir o design") { it.mode == Mode.DESIGN }; tap(By.desc("Código")); until("voltar ao código") { it.mode == Mode.CODE }; shot("14-barra")
    }

    /** Fechar a Forja e voltar a abri-la leva ao mesmo projeto, com os mesmos ficheiros; fechar o projeto leva à lista. */
    @Test fun n_voltaAoProjetoAoReabrir() {
        // tira a Forja dos recentes, o que deita fora o estado dela, e abre-a como no ícone
        fun again() {
            ide { it.finishAndRemoveTask() }; Thread.sleep(2000)
            ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        start(); create(); see(By.textContains("MainActivity.kt"))
        val root = ide { it.vm.project!!.root.path }; val main = ide { it.vm.current!!.path }
        val strings = "app/src/main/res/values/strings.xml"; val gradle = "app/build.gradle.kts"
        ide { a -> a.vm.openFile(gradle); a.vm.openFile(strings, 2) }; Thread.sleep(1500)
        assertEquals("Guardados sem sair do ecrã", listOf(main, gradle, strings), pt.forja.core.Session.read(File(root)).map { it.path })

        // o botão Voltar sai da Forja e não fecha o projeto
        val old = ide { it.vm }
        d.pressBack(); assertTrue("Voltar devia sair da Forja", d.wait(Until.gone(By.desc("Painel inferior")), 10_000))
        assertEquals(root, ide { it.vm.project?.root?.path })

        again(); see(By.desc("Painel inferior")); await("os ficheiros não voltaram", 20_000) { it.tabs.size == 3 }; shot("14-reaberta")
        assertTrue("Devia ser um estado novo", ide { it.vm } !== old)
        assertEquals(root, ide { it.vm.project?.root?.path }); assertEquals(listOf(main, gradle, strings), ide { a -> a.vm.tabs.map { it.path } })
        assertEquals(strings, ide { it.vm.current!!.path }); assertEquals(2, ide { a -> val f = a.vm.current!!; Editing.lineOf(f.value.text, f.value.selection.start) })

        // depois de uma falha fica na lista, mas não se esquece do projeto
        ForjaApp.crashFile(ctx.applicationContext as android.app.Application).writeText("falha de teste")
        again(); tap(By.text("Continuar")); see(By.text("Novo projeto")); assertEquals(null, ide { it.vm.project })
        again(); see(By.desc("Painel inferior")); assertEquals(root, ide { it.vm.project?.root?.path })

        ide { it.vm.close() }; see(By.text("Novo projeto")); again(); see(By.text("Novo projeto")); assertEquals(null, ide { it.vm.project })
    }

    /** Uma pergunta sem resposta fica na conversa, com o motivo e um botão para repetir: antes desaparecia sem explicação. */
    @Test fun m_assistenteDizPorqueFalhou() {
        start(); create(); see(By.textContains("MainActivity.kt"))
        ide { it.vm.store.aiKey = "sk-ant-chave-de-teste-sem-valor" }
        try {
            tap(By.desc("Ficheiros")); tap(By.text("IA")); tap(By.text("Explica o que faz o ficheiro aberto"))
            // sem rede
            see(By.textContains("Vê se tens Internet"), 60_000); see(By.text("Explica o que faz o ficheiro aberto")); see(By.text("Tentar de novo")); shot("12-ia-sem-resposta")
        } finally { ide { it.vm.store.aiKey = null } }
    }

    /** Uma ligação falhada diz porquê no próprio diálogo, à vista com o teclado aberto. */
    @Test fun m_ligarAoGitHubDizPorqueFalhou() {
        start(); see(By.text("Novo projeto"))
        ide { it.vm.askToken = true }; see(By.text("Ligar ao GitHub"))
        ide { it.vm.connect("ghp_ção") }; see(By.textContains("não parece um token")); shot("12-token-errado")
        // sem rede
        ide { it.vm.connect("ghp_abc") }; see(By.textContains("Vê se tens Internet"), 30_000)
        assertEquals("", ide { it.vm.store.login }); assertEquals(null, ide { it.vm.store.token })
        tap(By.text("Cancelar")); await("fechar o diálogo", 10_000) { !it.askToken && !it.connecting && it.connectError == null }
    }

    /** Volta a ligar a rede: descarrega uma biblioteca com um toque, compila com ela e corre testes unitários. */
    @Test fun z_bibliotecasETestes() {
        d.executeShellCommand("svc wifi enable"); d.executeShellCommand("svc data enable")
        for (i in 1..60) { if (try { java.net.InetAddress.getByName("repo.maven.apache.org"); true } catch (_: java.io.IOException) { false }) break; Thread.sleep(1000) }
        start()
        create(); see(By.textContains("MainActivity.kt"))
        fun idle(what: String, ms: Long = 120_000) { Thread.sleep(500); await(what, ms) { !it.studio.work.busy } }
        ide { it.vm.studio.show(Tool.LIBRARIES) }; see(By.text("Room")); shot("13-bibliotecas")
        for (r in listOf("Gson", "JUnit")) { ide { a -> a.vm.studio.work.add(pt.forja.core.Recipe.ALL.first { it.title == r }) }; idle("juntar $r"); assertTrue("$r: " + ide { it.vm.message }, ide { !it.vm.studio.work.missing }) }
        ide { it.vm.studio.hide() }
        ide { a -> a.vm.studio.extras.create("app/src/test/java/com/exemplo/minhaapp/ContaTest.kt", "package com.exemplo.minhaapp\n\nimport com.google.gson.Gson\nimport org.junit.Assert.assertEquals\n\nclass ContaTest {\n    @org.junit.Test fun certo() = assertEquals(\"[1,2]\", Gson().toJson(listOf(1, 2)))\n    @org.junit.Test fun errado() = assertEquals(1, 2)\n}\n") }
        Thread.sleep(2000)
        ide { it.vm.studio.show(Tool.TESTS); it.vm.studio.work.test() }; idle("correr os testes", 300_000)
        assertEquals(ide { a -> a.vm.studio.work.tests.joinToString("\n") { it.message } }, listOf("certo ok", "errado falhou"), ide { a -> a.vm.studio.work.tests.map { it.method + " " + it.result } }); shot("13-testes")
        val p = ide { it.vm.project!! }
        val r = OfflineBuilder(ctx).build(p.root, File(ctx.cacheDir, "gson.apk"), { s, run -> println("FORJA gson $s $run") }); assertTrue(r.log, r.success)
        ide { it.vm.studio.hide() }
    }
}
