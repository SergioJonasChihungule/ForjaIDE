package pt.forja.ide

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.system.Os
import pt.forja.core.BuildLog
import pt.forja.core.BuildResult
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * O Gradle verdadeiro, com o plugin oficial do Android, a correr no telemóvel. É opcional e fica à parte das ferramentas da Forja:
 * demora mais e da primeira vez precisa de rede, mas aceita qualquer projeto, plugin ou tarefa.
 *
 * Precisa de um Java mais completo do que o das ferramentas. O `aapt2` é o das ferramentas, porque o do Gradle só corre em PC.
 * O que aqui se faz está provado em `toolchain/gradle-prova.sh` e `toolchain/build-tools.sh`: mudou aqui, muda lá.
 */
class GradleTool(private val context: Context, private val tools: Tools) {
    private val root = File(context.filesDir, "gradle")
    private val jdk = File(root, "java-$JAVA")
    private val sdk = File(root, "sdk")
    private val home = File(root, "casa")
    private val builds = File(root, "saida")
    private val abi = Build.SUPPORTED_ABIS.firstOrNull { it in JDKS }
    @Volatile private var process: java.lang.Process? = null
    @Volatile private var cancelled = false

    private fun dist(version: String) = File(root, "gradle-$version")
    private fun ok(d: File) = File(d, "pronto").exists()
    /** O Java e o SDK estão cá, e há pelo menos um Gradle. */
    val installed get() = ok(jdk) && ok(sdk) && root.listFiles().orEmpty().any { it.name.startsWith("gradle-") && ok(it) }
    val downloadSize get() = (JDKS[abi]?.size ?: 0) + PLATFORM.size + GRADLE.size
    fun size(): Long = root.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
    fun remove() { root.deleteRecursively(); File(tools.bin, "gradle").delete() }

    /** A versão que o projeto pede no `gradle-wrapper.properties`, como faria o `gradlew`. */
    private fun wanted(project: File?): String = project?.let { File(it, "gradle/wrapper/gradle-wrapper.properties") }?.takeIf { it.isFile }?.readText()?.let { Regex("gradle-([\\w.\\-]+?)-(?:bin|all)\\.zip").find(it)?.groupValues?.get(1) } ?: VERSION

    fun install(project: File?, print: (String) -> Unit) {
        tools.cancelled = false
        val java = JDKS[abi] ?: throw IOException(tr(R.string.the_compiler_is_only_available_for_64_2, Build.SUPPORTED_ABIS.joinToString()))
        val kit = tools.installed() ?: throw IOException(tr(R.string.the_build_tools_are_missing))
        root.mkdirs()
        if (!installed && context.filesDir.usableSpace < NEEDED) throw IOException(tr(R.string.you_need_mb_free_and_there_are, NEEDED / 1_000_000, context.filesDir.usableSpace / 1_000_000))
        part(jdk, "OpenJDK 17", java, print) { File(jdk, it) }
        (File(jdk, "jdk/bin").listFiles().orEmpty().toList() + File(jdk, "jdk/lib/jspawnhelper")).filter { it.exists() }.forEach { Os.chmod(it.path, 448) }
        // as imagens dos recursos do Android ocupam muito e o plugin não as lê
        part(sdk, "Android SDK 35", PLATFORM, print) { n -> if ("/skins/" in n || Regex("/data/res/(?!values/)").containsMatchIn(n)) null else File(sdk, "platforms/$n") }
        buildTools()
        val v = wanted(project)
        if (!ok(dist(v))) part(dist(v), "Gradle $v", if (v == VERSION) GRADLE else release(v), print) { n -> File(dist(v), n.substringAfter('/')) }
        configure(kit); wrapper(kit)
        print("\u001B[32m" + tr(R.string.gradle_ready) + "\u001B[0m\n")
    }
    private fun part(dir: File, name: String, d: Download, print: (String) -> Unit, where: (String) -> File?) {
        if (ok(dir)) return
        dir.deleteRecursively(); dir.mkdirs()
        val zip = File(root, dir.name + ".zip")
        tools.fetchZip(name, d, zip, root, print, where)
        File(dir, "pronto").writeText("")
        zip.delete()
    }
    /** Outra versão do Gradle: a assinatura é a que ele publica ao lado do ficheiro. */
    private fun release(v: String): Download {
        val u = "https://services.gradle.org/distributions/gradle-$v-bin.zip"
        fun open(u: String, method: String) = (URL(u).openConnection() as HttpURLConnection).apply { requestMethod = method; connectTimeout = 20_000; readTimeout = 30_000 }
        val sum = open("$u.sha256", "GET").run { try { if (responseCode != 200) throw IOException(tr(R.string.gradle_version_not_found, v)); inputStream.bufferedReader().readText().trim().take(64) } finally { disconnect() } }
        return Download(u, sum, open(u, "HEAD").run { try { contentLengthLong } finally { disconnect() } }.takeIf { it > 0 } ?: throw IOException(tr(R.string.gradle_version_not_found, v)))
    }

    /** As build-tools do SDK só existem para PC. Com o `aapt2` à parte, o plugin não corre nenhuma: só quer vê-las lá. */
    private fun buildTools() {
        val d = File(sdk, "build-tools/34.0.0")
        if (File(d, "source.properties").exists()) return
        listOf("renderscript/include", "renderscript/clang-include").forEach { File(d, it).mkdirs() }
        TOOLS.forEach { File(d, it).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(0)) } }
        File(jdk, "core-lambda-stubs.jar").copyTo(File(d, "core-lambda-stubs.jar"), true)
        File(d, "source.properties").writeText("Pkg.UserSrc=false\nPkg.Revision=34.0.0\n")
    }

    private val tmp get() = File(context.cacheDir, "gradle").apply { mkdirs() }
    private fun options(): List<String> {
        val ram = ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }.totalMem / 1_000_000
        return listOf("-Xmx${(ram / 3).coerceIn(1024, 2560)}m", "-XX:MaxMetaspaceSize=768m", "-Xss4m") + common()
    }
    private fun common() = listOf("-XX:+UseSerialGC", "-XX:-UsePerfData", "-XX:TieredStopAtLevel=1", "-Djava.io.tmpdir=${tmp.path}", "-Duser.home=${home.path}", "-Djdk.lang.Process.launchMechanism=VFORK", "-Djava.awt.headless=true", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")

    /** O que aqui fica vale mais do que o `gradle.properties` do projeto: a memória que um PC aguenta fechava o telemóvel. */
    private fun configure(kit: File) {
        val g = File(home, ".gradle").apply { mkdirs() }
        File(g, "gradle.properties").writeText(listOf(
            "org.gradle.jvmargs=" + options().joinToString(" "), "org.gradle.vfs.watch=false", "org.gradle.native=false", "org.gradle.parallel=false", "org.gradle.workers.max=2",
            "kotlin.compiler.execution.strategy=in-process", "android.aapt2FromMavenOverride=" + File(kit, "bin/aapt2").path
        ).joinToString("\n") + "\n")
        // a pasta do projeto pode estar na memória partilhada, que é lenta e não deixa executar nem bloquear ficheiros
        File(g, "init.d/forja.gradle").apply { parentFile!!.mkdirs() }.writeText("def saida = System.getenv('FORJA_BUILD')\nif (saida) gradle.beforeProject { p -> p.layout.buildDirectory.set(new File(saida, p.path == ':' ? 'raiz' : p.path.substring(1).replace(':', '/'))) }\n")
        // a mesma chave de testes que a Forja usa, para um APK instalar por cima do outro
        File(home, ".android/debug.keystore").let { k -> if (!k.exists()) { k.parentFile!!.mkdirs(); File(kit, "debug.keystore").takeIf { it.exists() }?.copyTo(k) } }
    }
    private fun environment(kit: File): Map<String, String> = mapOf(
        "JAVA_HOME" to File(jdk, "jdk").path, "HOME" to home.path, "TMPDIR" to tmp.path, "GRADLE_USER_HOME" to File(home, ".gradle").path, "ANDROID_HOME" to sdk.path, "ANDROID_USER_HOME" to File(home, ".android").path, "LANG" to "C.UTF-8",
        "LD_LIBRARY_PATH" to listOf(File(jdk, "jdk/lib"), File(jdk, "jdk/lib/server"), File(jdk, "native"), File(kit, "native")).joinToString(":") { it.path }
    )
    private fun launcher(version: String): File = File(dist(version), "lib").listFiles().orEmpty().let { l -> l.firstOrNull { Regex("gradle-launcher-\\d.*\\.jar").matches(it.name) } ?: l.first { it.name.startsWith("gradle-gradle-cli-main-") } }
    /** Este processo só fala com o que compila, que tem a memória de [options]. */
    private fun command(version: String) = listOf(File(jdk, "jdk/bin/java").path, "-Xmx192m") + common() + listOf("-Dorg.gradle.native=false", "-cp", launcher(version).path, "org.gradle.launcher.GradleMain")

    /** Junta `gradle` aos comandos do terminal. Corre na pasta onde se estiver. */
    private fun wrapper(kit: File) {
        val env = environment(kit).entries.joinToString("\n") { (k, v) -> "export $k='$v'" }
        File(tools.bin, "gradle").apply {
            writeText("#!/system/bin/sh\n$env\nexport FORJA_BUILD='${builds.path}'/\$(basename \"\$PWD\")\nmkdir -p \"\$FORJA_BUILD\"\n" +
                "exec ${command(VERSION).joinToString(" ") { "'$it'" }} --no-daemon --project-cache-dir \"\$FORJA_BUILD/.cache\" \"\$@\" 2>&1\n")
            Os.chmod(path, 448)
        }
    }

    /** Corre [task] e copia o APK que ela fizer para [out]. */
    fun build(project: File, task: String, out: File, onLine: (String) -> Unit): BuildResult {
        cancelled = false
        val kit = tools.installed() ?: throw IOException(tr(R.string.the_build_tools_are_missing))
        val version = wanted(project)
        if (!installed || !ok(dist(version))) install(project) { l -> l.trim('\r', '\n').takeIf { it.isNotBlank() && "%" !in it }?.let(onLine) }
        configure(kit)
        val to = File(builds, project.name).apply { mkdirs() }
        val apks = File(to, "app/outputs/apk")
        apks.deleteRecursively()
        val p = ProcessBuilder(command(version) + listOf("--no-daemon", "--console=plain", "--project-cache-dir", File(to, ".cache").path, task)).directory(project).redirectErrorStream(true).apply {
            environment().apply {
                remove("LD_PRELOAD"); putAll(environment(kit)); put("FORJA_BUILD", to.path)
                // a própria Forja: o que só se faz com o NDK e o código-fonte do Android vem da instalada
                if (File(project, "builder/src/main/kotlin/pt/forja/builder/Main.kt").isFile) put("FORJA_PROPRIA", tools.self().path)
            }
        }.start()
        process = p
        val log = StringBuilder()
        val code = try {
            p.inputStream.bufferedReader().useLines { ls -> for (l in ls) { if (NOISE.containsMatchIn(l)) continue; onLine(l); if (log.length < 400_000) log.append(l).append('\n') } }
            p.waitFor()
        } finally { process = null }
        if (cancelled) throw IOException(tr(R.string.cancelled))
        val text = log.toString()
        val apk = apks.walkTopDown().filter { it.extension == "apk" }.maxByOrNull { it.lastModified() }
        if (code == 137 || code == 9 || "Gradle build daemon disappeared" in text) throw IOException(tr(R.string.android_stopped_the_compiler_because_memory))
        if (code == 0 && apk != null) { out.parentFile?.mkdirs(); apk.copyTo(out, true) }
        return BuildResult(code == 0, out.takeIf { code == 0 && apk != null }, text, BuildLog.problems(text.replace(project.canonicalPath + "/", "").replace(project.path + "/", "")), "")
    }
    fun cancel() { cancelled = true; process?.destroyForcibly(); stopAll() }
    /** O processo que compila não é filho deste: sem isto continuava a ocupar memória depois de parar. */
    private fun stopAll() = File("/proc").listFiles().orEmpty().filter { it.name.all(Char::isDigit) }.forEach { d ->
        val c = try { File(d, "cmdline").readText() } catch (_: IOException) { "" }
        if (jdk.path in c && "org.gradle" in c) Process.killProcess(d.name.toInt())
    }

    companion object {
        /** Número do pacote em `toolchain/JAVA`. */
        const val JAVA = 1
        /** O que se usa quando o projeto não diz. O plugin do Android 8.7 não aceita mais antigo. */
        const val VERSION = "8.9"
        private const val NEEDED = 1_500_000_000L
        private val NOISE = Regex("^(WARNING: )?linker: Warning")
        private val TOOLS = listOf("aapt", "aapt2", "aidl", "d8", "dexdump", "zipalign", "split-select", "bcc_compat", "llvm-rs-cc", "lld", "lld-bin/lld", "aarch64-linux-android-ld", "arm-linux-androideabi-ld", "i686-linux-android-ld", "mipsel-linux-android-ld", "x86_64-linux-android-ld", "lib/d8.jar", "lib/apksigner.jar", "lib64/libLLVM_android.so")
        private const val BASE = "https://github.com/SergioJonasChihungule/ForjaIDE/releases/download/java-$JAVA/"
        private val JDKS = mapOf("arm64-v8a" to Download(BASE + "jdk-aarch64.zip", "ab03703d256f766e9ebdcb837cff57b584aa92c2fb43d63958317402c8b58102", 32_777_394), "x86_64" to Download(BASE + "jdk-x86_64.zip", "362d3d574e112fd6f83b2b8f8985a2de7ee03461de30af95a0c670a10408afa8", 32_528_416))
        private val GRADLE = Download("https://services.gradle.org/distributions/gradle-8.9-bin.zip", "d725d707bfabd4dfdc958c624003b3c80accc03f7037b5122c4b1d0ef15cecab", 136_114_148)
        private val PLATFORM = Tools.PLATFORM
    }
}
