package pt.forja.core

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class Snapshot(val time: Long, val file: File)

/** Um projeto numa pasta. Os caminhos são sempre relativos e nunca saem da raiz. */
class Project(val root: File) {
    val name: String get() = root.name

    fun file(path: String): File {
        val f = File(root, path).canonicalFile
        require(f == root.canonicalFile || f.path.startsWith(root.canonicalPath + File.separator)) { "Caminho fora do projeto: $path" }
        return f
    }
    /** O lugar de um ficheiro gerado em `app/build`, com a pasta já criada e fora do Git, mesmo que o projeto não tenha `.gitignore`. */
    fun output(path: String): File = file(path).also { f ->
        f.parentFile!!.mkdirs()
        File(root, "app/build/.gitignore").let { if (!it.exists()) it.writeText("*\n") }
    }
    fun rel(f: File) = f.relativeTo(root).invariantSeparatorsPath

    fun all(): List<File> = root.walkTopDown().onEnter { it == root || it.name !in SKIP }.filter { it.isFile }.sortedBy { it.path }.toList()
    fun texts(): Map<String, String> = all().filter { isText(it.name) && it.length() < MAX_TEXT }.associate { rel(it) to it.readText() }
    fun read(path: String) = file(path).readText()

    /** Guarda o ficheiro e mantém a versão anterior no histórico local. */
    fun write(path: String, text: String) = synchronized(WRITING) {
        // a gravação automática e as ferramentas podem gravar o mesmo ficheiro ao mesmo tempo
        val f = file(path)
        if (f.exists()) { if (f.readText() == text) return@synchronized; snapshot(path, f) }
        f.parentFile!!.mkdirs()
        // fora da árvore do projeto: a análise e o compilador leem as pastas enquanto se grava e não podem encontrar ficheiros a meio
        val tmp = File(root, ".forja/gravar.tmp").also { it.parentFile!!.mkdirs() }
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
        Unit
    }

    private fun histDir(path: String) = File(root, ".forja/historico/" + path.replace('/', '!'))
    private fun snapshot(path: String, f: File) {
        val d = histDir(path); d.mkdirs()
        val now = System.currentTimeMillis()
        val l = history(path)
        if (l.isNotEmpty() && now - l[0].time < SNAP_GAP) return
        f.copyTo(File(d, now.toString()), true)
        l.drop(MAX_SNAPS - 1).forEach { it.file.delete() }
    }
    fun history(path: String): List<Snapshot> = histDir(path).listFiles()?.mapNotNull { f -> f.name.toLongOrNull()?.let { Snapshot(it, f) } }?.sortedByDescending { it.time } ?: emptyList()

    /** Todas as pastas, mesmo as vazias: uma pasta acabada de criar tem de aparecer na árvore. */
    fun folders(): List<String> = root.walkTopDown().onEnter { it == root || it.name !in SKIP }.filter { it.isDirectory && it != root }.map { rel(it) }.sorted().toList()
    fun createFolder(path: String) {
        val f = file(path)
        require(!f.exists()) { "Já existe: $path" }
        check(f.mkdirs()) { "Não foi possível criar a pasta" }
    }
    fun rename(path: String, new: String) {
        require(new.isNotBlank() && '/' !in new && new != "..") { "Nome inválido" }
        val f = file(path); val t = File(f.parentFile, new)
        require(!t.exists()) { "Já existe: $new" }
        check(f.renameTo(t)) { "Não foi possível mudar o nome" }
    }
    fun delete(path: String) { val f = file(path); require(f != root.canonicalFile); check(f.deleteRecursively()) { "Não foi possível apagar" } }

    fun packageOf(path: String): String = path.substringBeforeLast('/', "").let { d ->
        listOf("src/main/java", "src/main/kotlin", "src/test/java", "src/androidTest/java").firstNotNullOfOrNull { r -> if ("$r/" in "$d/") d.substringAfter(r).trim('/').replace('/', '.') else null } ?: ""
    }

    /** Código equivalente à classe R, para o editor reconhecer `R.string.nome` sem compilar. */
    fun resourceClass(): String {
        val ns = File(root, "app/build.gradle.kts").takeIf { it.exists() }?.readText()?.let { Regex("namespace\\s*=\\s*\"([^\"]+)\"").find(it)?.groupValues?.get(1) } ?: return ""
        val m = java.util.TreeMap<String, java.util.TreeSet<String>>()
        fun put(t: String, n: String) { m.getOrPut(t) { java.util.TreeSet() }.add(n.replace('.', '_')) }
        File(root, "app/src/main/res").listFiles().orEmpty().filter { it.isDirectory }.forEach { d ->
            val t = d.name.substringBefore('-')
            d.listFiles().orEmpty().forEach { f ->
                if (t == "values") Regex("<(string|color|dimen|style|bool|integer|plurals|string-array|item)\\s[^>]*?name=\"([^\"]+)\"").findAll(f.readText()).forEach { x -> if (x.groupValues[1] != "item") put(when (x.groupValues[1]) { "string-array" -> "array"; else -> x.groupValues[1] }, x.groupValues[2]) }
                else { put(t, f.name.substringBefore('.')); if (f.extension == "xml") Regex("@\\+id/(\\w+)").findAll(f.readText()).forEach { put("id", it.groupValues[1]) } }
            }
        }
        return "package $ns\n\nobject R {\n" + m.entries.joinToString("") { (t, l) -> "    object $t {\n" + l.joinToString("") { "        const val `$it`: Int = 0\n" } + "    }\n" } + "}\n"
    }

    /** A variante escolhida em Variantes, ou a de testes se não se escolheu nenhuma. */
    fun variant(): Variant? = Variants.read(root).takeIf { it.isNotEmpty() }?.let { Variants.pick(it, Variants.chosen(root)) }
    fun applicationId(): String? = variant()?.applicationId

    fun strings(): Map<String, String> = resource("string").mapValues { (_, v) -> v.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">") }
    fun colors(): Map<String, Long> = resource("color").mapNotNull { (k, v) ->
        val h = v.removePrefix("#"); val n = h.toLongOrNull(16) ?: return@mapNotNull null
        when (h.length) { 6 -> k to (n or 0xFF000000); 8 -> k to n; else -> null }
    }.toMap()
    private fun resource(tag: String): Map<String, String> {
        val out = HashMap<String, String>()
        root.walkTopDown().onEnter { it.name !in SKIP }.filter { it.extension == "xml" && it.parentFile?.name == "values" }.forEach { f ->
            Regex("<$tag\\s+name=\"([^\"]+)\"[^>]*>(.*?)</$tag>", RegexOption.DOT_MATCHES_ALL).findAll(f.readText()).forEach { out[it.groupValues[1]] = it.groupValues[2].trim() }
        }
        return out
    }

    fun payload(): Map<String, ByteArray> = all().filter { !it.name.endsWith("~") }.associate { rel(it) to it.readBytes() }

    fun exportZip(out: OutputStream) = ZipOutputStream(out).use { z ->
        for (f in all()) { z.putNextEntry(ZipEntry(name + "/" + rel(f))); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
    }

    companion object {
        val SKIP = setOf(".git", ".gradle", ".idea", ".forja", "build", ".kotlin")
        private val TEXT = setOf("kt", "kts", "java", "xml", "json", "gradle", "properties", "toml", "yml", "yaml", "md", "txt", "pro", "gitignore", "html", "css", "js", "svg", "csv", "sh", "markdown")
        const val MAX_TEXT = 1_000_000L
        private val WRITING = Any()
        private const val SNAP_GAP = 60_000L
        private const val MAX_SNAPS = 40
        private const val MAX_ZIP = 300_000_000L
        fun isText(n: String) = n.substringAfterLast('.', "").lowercase() in TEXT || n == "gradlew"

        /** Extrai um ZIP para uma pasta nova, recusando caminhos que saiam dela. */
        fun importZip(input: InputStream, parent: File, wanted: String): Project {
            val dir = unique(parent, wanted)
            dir.mkdirs()
            try {
                var total = 0L
                ZipInputStream(input).use { z ->
                    val buf = ByteArray(16384)
                    while (true) {
                        val e = z.nextEntry ?: break
                        val f = File(dir, e.name).canonicalFile
                        require(f.path.startsWith(dir.canonicalPath + File.separator) || f == dir.canonicalFile) { "ZIP inseguro: ${e.name}" }
                        if (e.isDirectory) { f.mkdirs(); continue }
                        f.parentFile!!.mkdirs()
                        f.outputStream().use { o -> while (true) { val n = z.read(buf); if (n < 0) break; total += n; require(total < MAX_ZIP) { "O ZIP é demasiado grande" }; o.write(buf, 0, n) } }
                    }
                }
                val kids = dir.listFiles() ?: emptyArray()
                require(kids.isNotEmpty()) { "O ficheiro não é um ZIP válido" }
                // desembrulha a pasta única típica dos ZIP exportados
                if (kids.size == 1 && kids[0].isDirectory && kids[0].name != "app") {
                    val tmp = File(parent, dir.name + ".tmp~")
                    check(kids[0].renameTo(tmp)); dir.deleteRecursively(); check(tmp.renameTo(dir))
                }
                return Project(dir)
            } catch (e: Exception) { dir.deleteRecursively(); throw e }
        }
        fun unique(parent: File, n: String): File {
            val base = n.replace(Regex("[^\\w\\- .]"), "").trim(' ', '.').ifEmpty { "Projeto" }
            var f = File(parent, base); var i = 2
            while (f.exists()) f = File(parent, "$base ${i++}")
            return f
        }
    }
}

object Templates {
    enum class Group(val title: String, val about: String) {
        COMPOSE("Compose", "Ecrãs declarados em Kotlin com Material 3. É a forma atual de fazer apps Android."),
        KOTLIN("Kotlin puro", "Sem Compose nem bibliotecas: programas de consola, que correm no terminal, e apps com as vistas do Android.")
    }
    /** [id] também é nome de pacote nas provas: só letras minúsculas. [learn] é o que o modelo mostra como se faz. */
    class Template(val id: String, val title: String, val description: String, val learn: List<String>, val group: Group = Group.COMPOSE) {
        /** Sem Android: não dá um APK, corre no terminal. */
        val console get() = id == "consola"
    }
    val ALL = listOf(
        Template("vazio", "Atividade Compose vazia", "Um ecrã com um botão contador", listOf("Estado", "Botão")),
        Template("lista", "Lista de tarefas", "ViewModel, LazyColumn e campos de texto", listOf("ViewModel", "LazyColumn", "Campo de texto")),
        Template("navegacao", "Navegação por separadores", "Barra inferior, NavHost e três ecrãs", listOf("NavHost", "Barra inferior")),
        Template("entrar", "Início de sessão", "Email e palavra-passe com validação, e o ecrã a seguir", listOf("Validação", "Teclado", "Troca de ecrã")),
        Template("painel", "Painel com gráfico", "Indicadores, gráfico de barras e últimas encomendas", listOf("Canvas", "Cartões", "Filtros")),
        Template("definicoes", "Definições", "Interruptores, tema escuro a funcionar e confirmação", listOf("Tema escuro", "Switch", "Diálogo")),
        Template("conversa", "Conversa", "Balões de mensagens, envio e resposta automática", listOf("ViewModel", "Lista invertida", "Teclado")),
        Template("loja", "Loja com carrinho", "Grelha de produtos, categorias e total", listOf("Grelha", "Filtros", "Contador")),
        Template("perfil", "Perfil", "Fotografia, números, botão de seguir e separadores", listOf("Separadores", "Grelha")),
        Template("consola", "Programa de consola", "Kotlin sem Android: lê do teclado e escreve no terminal", listOf("fun main", "readln", "Sem Android"), Group.KOTLIN),
        Template("simples", "Atividade Kotlin vazia", "Um contador com vistas criadas em código", listOf("Activity", "Vistas em código"), Group.KOTLIN),
        Template("xml", "Ecrã com XML", "Conta com gorjeta: desenho em XML e lógica em Kotlin", listOf("Layout XML", "findViewById", "Recursos"), Group.KOTLIN),
        Template("notas", "Bloco de notas", "Lista que fica guardada no telemóvel", listOf("ListView", "SharedPreferences", "Diálogo"), Group.KOTLIN),
        Template("formulario", "Formulário de registo", "Campos com erros, condições e botão que só ativa no fim", listOf("EditText", "Validação"), Group.KOTLIN),
        Template("calculadora", "Calculadora", "Teclado completo, com as contas numa classe à parte", listOf("LinearLayout", "Lógica separada"), Group.KOTLIN),
        Template("jogo", "Jogo da raquete", "Vista desenhada à mão, animada e com toque", listOf("Canvas", "Toque", "Animação"), Group.KOTLIN)
    )
    fun find(id: String): Template = requireNotNull(ALL.find { it.id == id }) { "Modelo desconhecido: $id" }

    private fun res(n: String): ByteArray = Templates::class.java.getResourceAsStream("/forja/$n")?.use { it.readBytes() } ?: error("Recurso em falta: $n")

    fun validPackage(pkg: String) = Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+").matches(pkg) && pkg.split('.').none { it in Lexer.KEYWORDS || it in JAVA_KW }

    private fun model(n: String, pkg: String) = res("modelos/$n.txt").toString(Charsets.UTF_8).replace("@PKG@", pkg)

    /** O que o interpretador desenha na galeria: o próprio modelo ou, sem Compose, uma amostra parecida com ele. */
    fun sample(t: Template): Map<String, String> =
        if (t.group == Group.KOTLIN) mapOf("Amostra.kt" to model(t.id + ".amostra", "a.b")) else code(t, "a.b").filterKeys { it.endsWith(".kt") }

    /** O código de cada modelo, com os caminhos a partir de `app/src/main`. */
    private fun code(t: Template, pkg: String): Map<String, String> {
        if (t.console) return mapOf("kotlin/" + pkg.replace('.', '/') + "/Main.kt" to model(t.id, pkg))
        val src = "java/" + pkg.replace('.', '/')
        val out = LinkedHashMap<String, String>()
        if (t.group == Group.COMPOSE) out["$src/ui/theme/Theme.kt"] = THEME.trimStart('\n').replace("@PKG@", pkg)
        else if (t.id != "xml") out["$src/ui/Views.kt"] = model("vistas", pkg)
        if (t.id == "xml") out["res/layout/activity_main.xml"] = model("xml.layout", pkg)
        out["$src/MainActivity.kt"] = when (t.id) { "vazio" -> EMPTY; "lista" -> LIST; "navegacao" -> NAV; else -> null }?.trimStart('\n')?.replace("@PKG@", pkg) ?: model(t.id, pkg)
        return out
    }

    fun create(parent: File, name: String, pkg: String, template: String): Project {
        val kind = find(template); val compose = kind.group == Group.COMPOSE
        require(name.isNotBlank()) { "O nome não pode ficar vazio" }
        require(validPackage(pkg)) { "Pacote inválido. Usa algo como com.exemplo.app" }
        val dir = Project.unique(parent, name)
        val p = Project(dir)
        fun t(path: String, s: String) { val f = File(dir, path); f.parentFile!!.mkdirs(); f.writeText(s.trimStart('\n')) }
        fun b(path: String, r: String) { val f = File(dir, path); f.parentFile!!.mkdirs(); f.writeBytes(res(r)) }
        val esc = name.replace("&", "&amp;").replace("<", "&lt;").replace("'", "\\'").replace("\"", "\\\"")
        t("settings.gradle.kts", SETTINGS.replace("@NAME@", name.replace(Regex("[^\\w\\- ]"), "").ifBlank { "Projeto" }))
        t("build.gradle.kts", if (compose) ROOT else plain(ROOT)); t("gradle.properties", PROPS)
        t("gradle/wrapper/gradle-wrapper.properties", WRAPPER)
        b("gradle/wrapper/gradle-wrapper.jar", "wrapper.bin"); b("gradlew", "gradlew"); b("gradlew.bat", "gradlew.bat")
        t(".gitignore", IGNORE)
        if (kind.console) {
            t("build.gradle.kts", CONSOLE_ROOT); t("gradle.properties", PROPS.lines().filterNot { "android" in it }.joinToString("\n"))
            t(".github/workflows/forja.yml", WORKFLOW.replace("Compilar APK", "Compilar o programa").replace("assembleDebug", ":app:installDist").replace("name: apk\n", "name: programa\n").replace("app/build/outputs/apk/debug/*.apk", "app/build/install").replace("  apk:\n", "  programa:\n"))
            t("app/build.gradle.kts", CONSOLE_APP.replace("@PKG@", pkg))
            code(kind, pkg).forEach { (path, s) -> t("app/src/main/$path", s) }
            return p
        }
        b("app/debug.keystore", "debug.keystore")
        t(".github/workflows/forja.yml", WORKFLOW)
        t("app/build.gradle.kts", (if (compose) APP else plain(APP)).replace("@PKG@", pkg)); t("app/proguard-rules.pro", "# Regras do R8 para a versão release\n")
        t("app/src/main/AndroidManifest.xml", if (compose) MANIFEST else MANIFEST.replace("            android:exported=\"true\">", KOTLIN_ACTIVITY))
        t("app/src/main/res/values/strings.xml", "<resources>\n    <string name=\"app_name\">$esc</string>\n" + (if (template == "xml") XML_STRINGS else "") + "</resources>\n")
        if (compose) t("app/src/main/res/values/themes.xml", "<resources>\n    <style name=\"Theme.App\" parent=\"android:Theme.Material.Light.NoActionBar\" />\n</resources>\n")
        else for ((d, dark) in listOf("values" to false, "values-night" to true)) {
            t("app/src/main/res/$d/themes.xml", VIEW_THEME.replace("@PARENT@", if (dark) "android:Theme.Material.NoActionBar" else "android:Theme.Material.Light.NoActionBar").replace("@LIGHT@", "${!dark}"))
            t("app/src/main/res/$d/colors.xml", if (dark) colors("9FD3C3", "E2C19F", "141613") else colors("2F5D50", "B5651D", "FBF9F4"))
        }
        t("app/src/main/res/drawable/ic_launcher.xml", ICON)
        code(kind, pkg).forEach { (path, s) -> t("app/src/main/$path", s) }
        return p
    }

    /** O mesmo projeto sem Compose: sem o plugin, sem `buildFeatures` e sem dependências. */
    private fun plain(s: String) = s.lines().filterNot { "plugin.compose" in it }.joinToString("\n").replace(Regex("    buildFeatures \\{.*?\n    \\}\n", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("\ndependencies \\{.*?\n\\}\n", RegexOption.DOT_MATCHES_ALL), "")
    private fun colors(brand: String, accent: String, background: String) = "<resources>\n    <color name=\"brand\">#$brand</color>\n    <color name=\"accent\">#$accent</color>\n    <color name=\"background\">#$background</color>\n</resources>\n"
    /** Vistas criadas em código não se guardam sozinhas ao rodar: a atividade mantém-se e elas adaptam-se. */
    private const val KOTLIN_ACTIVITY = "            android:configChanges=\"orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden\"\n            android:exported=\"true\"\n            android:windowSoftInputMode=\"adjustResize\">"
    private const val XML_STRINGS = "    <string name=\"title\">Conta e gorjeta</string>\n    <string name=\"bill\">Valor da conta</string>\n    <string name=\"tip\">Gorjeta: %1\$d%%</string>\n    <string name=\"tip_choose\">Escolher a gorjeta</string>\n    <string name=\"total\">Total</string>\n"
    private const val VIEW_THEME = """
<resources>
    <style name="Theme.App" parent="@PARENT@">
        <item name="android:colorPrimary">@color/brand</item>
        <item name="android:colorAccent">@color/accent</item>
        <item name="android:windowBackground">@color/background</item>
        <item name="android:statusBarColor">@color/background</item>
        <item name="android:windowLightStatusBar">@LIGHT@</item>
    </style>
</resources>
"""

    private const val CONSOLE_ROOT = """
plugins {
    id("org.jetbrains.kotlin.jvm") version "2.0.21" apply false
}
"""
    private const val CONSOLE_APP = """
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

application {
    mainClass = "@PKG@.MainKt"
}

// Sem isto, "gradle run" não deixa escrever no programa
tasks.named<JavaExec>("run") {
    standardInput = System.`in`
}
"""

    private val JAVA_KW = setOf("int", "new", "public", "static", "void", "default", "switch", "case", "final", "native", "long", "float", "double", "short", "byte", "char", "boolean", "import", "enum")

    internal const val IGNORE = "*.iml\n.gradle/\n.idea/\n.kotlin/\n.forja/\nbuild/\nlocal.properties\n"
    private const val SETTINGS = """
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "@NAME@"
include(":app")
"""
    private const val ROOT = """
plugins {
    id("com.android.application") version "8.7.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
}
"""
    private const val PROPS = """
org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
android.useAndroidX=true
kotlin.code.style=official
"""
    private const val WRAPPER = """
distributionBase=GRADLE_USER_HOME
distributionPath=wrapper/dists
distributionUrl=https\://services.gradle.org/distributions/gradle-8.9-bin.zip
networkTimeout=10000
zipStoreBase=GRADLE_USER_HOME
zipStorePath=wrapper/dists
"""
    internal const val WORKFLOW = """
name: Forja
on:
  push:
  workflow_dispatch:
permissions:
  contents: read
concurrency:
  group: forja-${'$'}{{ github.ref }}
  cancel-in-progress: true
jobs:
  apk:
    runs-on: ubuntu-latest
    timeout-minutes: 30
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: 17
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: "8.9"
      - name: Compilar APK
        run: gradle assembleDebug --console=plain
      - uses: actions/upload-artifact@v4
        with:
          name: apk
          path: app/build/outputs/apk/debug/*.apk
          retention-days: 7
"""
    private const val APP = """
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "@PKG@"
    compileSdk = 35

    defaultConfig {
        applicationId = "@PKG@"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    signingConfigs {
        // Chave de testes fixa, para cada nova versão instalar por cima da anterior
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.3")
}
"""
    private const val MANIFEST = """
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <application
        android:allowBackup="true"
        android:icon="@drawable/ic_launcher"
        android:label="@string/app_name"
        android:supportsRtl="true"
        android:theme="@style/Theme.App">
        <activity
            android:name=".MainActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>

</manifest>
"""
    private const val ICON = """
<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="#2F5D50"
        android:pathData="M0,0h108v108h-108z" />
    <path
        android:fillColor="#F4EBDD"
        android:pathData="M34,34h40v10h-29v10h22v10h-22v14h-11z" />
</vector>
"""
    private const val THEME = """
package @PKG@.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF2F5D50),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCDE8DD),
    onPrimaryContainer = Color(0xFF0B3B2E),
    secondary = Color(0xFF7A5C3E),
    secondaryContainer = Color(0xFFEFE0CF),
    onSecondaryContainer = Color(0xFF3A2812),
    background = Color(0xFFFBF9F4),
    surface = Color(0xFFFBF9F4),
    surfaceVariant = Color(0xFFE7E5DA),
    onSurfaceVariant = Color(0xFF55574F),
    surfaceContainer = Color(0xFFF1EFE7),
    surfaceContainerHighest = Color(0xFFE9E7DE)
)

private val Dark = darkColorScheme(
    primary = Color(0xFF9FD3C3),
    onPrimary = Color(0xFF07382C),
    primaryContainer = Color(0xFF1F4D40),
    onPrimaryContainer = Color(0xFFCDE8DD),
    secondary = Color(0xFFE2C19F),
    secondaryContainer = Color(0xFF52402C),
    onSecondaryContainer = Color(0xFFEFE0CF),
    background = Color(0xFF141613),
    surface = Color(0xFF141613),
    surfaceVariant = Color(0xFF3F423B),
    onSurfaceVariant = Color(0xFFC3C6BC),
    surfaceContainer = Color(0xFF1E211D),
    surfaceContainerHighest = Color(0xFF2E312B)
)

@Composable
fun AppTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) Dark else Light,
        content = content
    )
}
"""
    private const val EMPTY = """
package @PKG@

import @PKG@.ui.theme.AppTheme
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                CounterScreen()
            }
        }
    }
}

@Composable
fun CounterScreen() {
    var count by rememberSaveable { mutableIntStateOf(0) }
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Olá, Android!", style = MaterialTheme.typography.headlineMedium)
            Text("Tocaste ${'$'}count vezes")
            Button(onClick = { count++ }) {
                Text("Tocar")
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CounterPreview() {
    AppTheme {
        CounterScreen()
    }
}
"""
    private const val LIST = """
package @PKG@

import @PKG@.ui.theme.AppTheme
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel

data class Task(val id: Int, val title: String, val done: Boolean = false)

class TaskViewModel : ViewModel() {
    private var nextId = 3
    val tasks = mutableStateListOf(Task(1, "Comprar pão"), Task(2, "Ligar à Ana", done = true))

    fun add(title: String) {
        if (title.isNotBlank()) tasks.add(Task(nextId++, title.trim()))
    }

    fun toggle(task: Task) {
        val index = tasks.indexOfFirst { it.id == task.id }
        if (index >= 0) tasks[index] = task.copy(done = !task.done)
    }

    fun remove(task: Task) {
        tasks.remove(task)
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                TaskScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskScreen(viewModel: TaskViewModel = viewModel()) {
    var text by remember { mutableStateOf("") }
    Scaffold(
        topBar = { TopAppBar(title = { Text("Tarefas") }) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("Nova tarefa") },
                    singleLine = true
                )
                IconButton(onClick = {
                    viewModel.add(text)
                    text = ""
                }) {
                    Icon(Icons.Default.Add, contentDescription = "Adicionar")
                }
            }
            LazyColumn(Modifier.fillMaxWidth()) {
                items(viewModel.tasks, key = { it.id }) { task ->
                    TaskRow(task, onToggle = { viewModel.toggle(task) }, onDelete = { viewModel.remove(task) })
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
fun TaskRow(task: Task, onToggle: () -> Unit, onDelete: () -> Unit) {
    ListItem(
        headlineContent = {
            Text(task.title, textDecoration = if (task.done) TextDecoration.LineThrough else null)
        },
        leadingContent = { Checkbox(checked = task.done, onCheckedChange = { onToggle() }) },
        trailingContent = {
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Apagar")
            }
        }
    )
}

@Preview(showBackground = true)
@Composable
private fun TaskPreview() {
    AppTheme {
        TaskScreen(viewModel = remember { TaskViewModel() })
    }
}
"""
    private const val NAV = """
package @PKG@

import @PKG@.ui.theme.AppTheme
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController

enum class Screen(val route: String, val label: String, val icon: ImageVector) {
    Home("home", "Início", Icons.Default.Home),
    Search("search", "Pesquisa", Icons.Default.Search),
    Profile("profile", "Perfil", Icons.Default.Person)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                MainScreen()
            }
        }
    }
}

@Composable
fun MainScreen() {
    val navController = rememberNavController()
    val entry by navController.currentBackStackEntryAsState()
    val current = entry?.destination?.route ?: Screen.Home.route
    Scaffold(
        bottomBar = {
            NavigationBar {
                Screen.entries.forEach { screen ->
                    NavigationBarItem(
                        selected = current == screen.route,
                        onClick = {
                            navController.navigate(screen.route) {
                                popUpTo(Screen.Home.route)
                                launchSingleTop = true
                            }
                        },
                        icon = { Icon(screen.icon, contentDescription = null) },
                        label = { Text(screen.label) }
                    )
                }
            }
        }
    ) { padding ->
        NavHost(navController, startDestination = Screen.Home.route, modifier = Modifier.padding(padding)) {
            composable(Screen.Home.route) { Title("Bem-vindo") }
            composable(Screen.Search.route) { Title("Pesquisa") }
            composable(Screen.Profile.route) { Title("O teu perfil") }
        }
    }
}

@Composable
fun Title(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.headlineMedium)
    }
}

@Preview(showBackground = true)
@Composable
private fun MainPreview() {
    AppTheme {
        MainScreen()
    }
}
"""
}
