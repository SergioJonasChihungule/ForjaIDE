package pt.forja.builder

import pt.forja.core.AppConfig
import pt.forja.core.Libraries
import pt.forja.core.Project
import pt.forja.core.Recipe
import pt.forja.core.Templates
import pt.forja.core.Variants
import java.io.File
import kotlin.system.exitProcess

/** Gera os modelos numa pasta. Com mais dois argumentos, pacote de ferramentas e cache, prepara também as bibliotecas da app de prova ou da que se indicar a seguir. */
fun main(args: Array<String>) {
    val dir = File(args[0])
    if (args.size == 1) {
        dir.deleteRecursively(); dir.mkdirs()
        Templates.ALL.forEach { Templates.create(dir, it.id, "com.exemplo." + it.id, it.id) }
    }
    if (!File(dir, "completa").isDirectory) Sample.full(dir)
    val p = Project(File(dir, args.getOrNull(3) ?: "completa"))
    if (args.size > 1) { Libraries.prepare(p.root, File(args[1]), File(args[2]), say = ::println).forEach { println("AVISO $it") }; println("${Libraries.read(p.root).size} bibliotecas"); exitProcess(0) }
}

/** App de prova: Room, Hilt, serialização, um módulo à parte, BuildConfig e testes unitários. */
object Sample {
    /** Um sabor e um tipo de testes, com código, textos e manifesto próprios. */
    private fun variants(p: Project) {
        p.write(AppConfig.GRADLE, Variants.addFlavor(Variants.addType(p.read(AppConfig.GRADLE), "ensaio"), "gratis").replace("            applicationIdSuffix = \".gratis\"\n", ""))
        p.write("app/src/gratis/java/com/exemplo/completa/Plano.kt", "package com.exemplo.completa\n\nobject Plano { val nome = \"gratis \" + BuildConfig.FLAVOR + \" \" + BuildConfig.BUILD_TYPE }\n")
        // se entrasse na compilação, dava erro
        p.write("app/src/release/java/com/exemplo/completa/SoPublicar.kt", "package com.exemplo.completa\n\nval soPublicar: Boolean = !BuildConfig.DEBUG\n")
        p.write("app/src/ensaio/java/com/exemplo/completa/SoEnsaio.kt", "package com.exemplo.completa\n\nval soPublicar: String = Plano.nome\n")
        p.write("app/src/ensaio/res/values/strings.xml", "<resources>\n    <string name=\"app_name\">Completa em ensaio</string>\n</resources>\n")
        p.write("app/src/ensaio/AndroidManifest.xml", "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">\n    <uses-permission android:name=\"android.permission.VIBRATE\" />\n    <application android:largeHeap=\"true\" />\n</manifest>\n")
    }

    fun full(dir: File): Project {
        val p = Templates.create(dir, "completa", "com.exemplo.completa", "vazio")
        val files = listOf("Room", "Hilt", "Serialização de Kotlin", "JUnit").fold(p.texts()) { t, r -> t + Recipe.ALL.first { it.title == r }.apply(t) }
        files.forEach { (k, v) -> p.write(k, v) }
        val g = p.file(AppConfig.GRADLE)
        g.writeText(g.readText().replace("dependencies {\n", "dependencies {\n    implementation(project(\":dados\"))\n").replace("versionName = \"1.0\"\n", "versionName = \"1.0\"\n        buildConfigField(\"String\", \"SAUDACAO\", \"\\\"Forja\\\"\")\n").replace("compose = true\n", "compose = true\n        buildConfig = true\n"))
        variants(p)
        p.file("settings.gradle.kts").appendText("include(\":dados\")\n")
        p.write("dados/build.gradle.kts", """
            plugins {
                id("com.android.library")
                id("org.jetbrains.kotlin.android")
                id("com.google.devtools.ksp")
            }
            android { namespace = "com.exemplo.dados"; compileSdk = 35 }
            dependencies {
                api("androidx.room:room-runtime:2.6.1")
                implementation("androidx.room:room-ktx:2.6.1")
                implementation("com.google.dagger:hilt-android:2.52")
                ksp("androidx.room:room-compiler:2.6.1")
            }
        """.trimIndent())
        p.write("dados/src/main/AndroidManifest.xml", "<manifest />")
        p.write("dados/src/main/res/values/strings.xml", "<resources>\n    <string name=\"rotulo\">Notas</string>\n</resources>\n")
        p.write("dados/src/main/java/com/exemplo/dados/Dados.kt", """
            package com.exemplo.dados

            import android.content.Context
            import androidx.room.*
            import dagger.Module
            import dagger.Provides
            import dagger.hilt.InstallIn
            import dagger.hilt.android.qualifiers.ApplicationContext
            import dagger.hilt.components.SingletonComponent
            import javax.inject.Singleton
            import kotlinx.coroutines.flow.Flow

            @Entity data class Nota(@PrimaryKey(autoGenerate = true) val id: Long = 0, val texto: String)
            @Dao interface Notas {
                @Insert suspend fun juntar(n: Nota)
                @Query("DELETE FROM Nota") suspend fun limpar()
                @Query("SELECT * FROM Nota ORDER BY id") fun todas(): Flow<List<Nota>>
            }
            @Database(entities = [Nota::class], version = 1, exportSchema = false) abstract class Base : RoomDatabase() { abstract fun notas(): Notas }

            @Module @InstallIn(SingletonComponent::class) object Fornece {
                @Provides @Singleton fun base(@ApplicationContext c: Context): Base = Room.databaseBuilder(c, Base::class.java, "notas").build()
                @Provides fun notas(b: Base): Notas = b.notas()
            }
            fun rotulo(c: Context) = c.getString(R.string.rotulo)
        """.trimIndent())
        p.write("app/src/main/java/com/exemplo/completa/MainActivity.kt", """
            package com.exemplo.completa

            import android.app.Application
            import android.os.Bundle
            import androidx.activity.ComponentActivity
            import androidx.activity.compose.setContent
            import androidx.activity.viewModels
            import androidx.compose.foundation.layout.safeDrawingPadding
            import androidx.compose.material3.Text
            import androidx.compose.runtime.collectAsState
            import androidx.compose.runtime.getValue
            import androidx.compose.ui.Modifier
            import androidx.lifecycle.ViewModel
            import androidx.lifecycle.viewModelScope
            import com.exemplo.dados.Nota
            import com.exemplo.dados.Notas
            import com.exemplo.dados.rotulo
            import dagger.hilt.android.AndroidEntryPoint
            import dagger.hilt.android.HiltAndroidApp
            import dagger.hilt.android.lifecycle.HiltViewModel
            import javax.inject.Inject
            import kotlinx.coroutines.launch
            import kotlinx.serialization.Serializable
            import kotlinx.serialization.decodeFromString
            import kotlinx.serialization.json.Json

            @HiltAndroidApp class App : Application()
            @Serializable data class Marca(val nome: String)
            internal fun ler(s: String) = Json.decodeFromString<Marca>(s).nome

            @HiltViewModel class Ecra @Inject constructor(notas: Notas) : ViewModel() {
                val todas = notas.todas()
                init { viewModelScope.launch { notas.limpar(); repeat(3) { notas.juntar(Nota(texto = "n${'$'}it")) } } }
            }
            @AndroidEntryPoint class MainActivity : ComponentActivity() {
                private val ecra: Ecra by viewModels()
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    setContent {
                        val l by ecra.todas.collectAsState(emptyList())
                        Text(rotulo(this) + ": " + l.size + " " + ler("{\"nome\":\"" + BuildConfig.SAUDACAO + "\"}"), Modifier.safeDrawingPadding())
                    }
                }
            }
        """.trimIndent())
        p.write("app/src/test/java/com/exemplo/completa/LerTest.kt", """
            package com.exemplo.completa

            import org.junit.Assert.assertEquals
            import org.junit.Test

            class LerTest {
                @Test fun leONome() = assertEquals("Ana", ler("{\"nome\":\"Ana\"}"))
                @Test fun falhaDeProposito() = assertEquals(5, 2 + 2)
            }
        """.trimIndent())
        val m = p.file(AppConfig.MANIFEST); m.writeText(m.readText().replace("<application\n", "<application\n        android:name=\".App\"\n"))
        return p
    }
}
