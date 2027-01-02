package pt.forja.ide

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import java.io.File

class ForjaApp : Application() {
    // antes de onCreate: os ContentProvider arrancam primeiro
    override fun attachBaseContext(base: Context) { super.attachBaseContext(base); self = this }
    /** Onde [tr] lê os textos. Com a Forja fora do ecrã, o Android repõe na aplicação a língua do telemóvel, e as notificações saíam nela em vez da escolhida para a Forja. */
    var words: Context = this; private set
    fun speak(c: Configuration) { words = createConfigurationContext(Configuration().apply { setLocales(c.locales) }) }
    override fun onCreate() {
        super.onCreate()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { crashFile(this).writeText(e.stackTraceToString().take(8000)) } catch (_: Exception) { }
            before?.uncaughtException(t, e)
        }
    }
    companion object {
        lateinit var self: ForjaApp; private set
        fun crashFile(a: Application) = File(a.filesDir, "falha.txt")
    }
}

class MainActivity : ComponentActivity() {
    internal lateinit var vm: IdeViewModel; private set
    private lateinit var keep: Keep
    /** Veio-se de um toque na notificação. */
    private var followed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ForjaApp.self.speak(resources.configuration)
        keep = Keep.of(savedInstanceState != null); vm = keep.enter(application)
        // ao recriar o ecrã, a intenção ainda é a antiga
        followed = savedInstanceState == null && intent?.action == BuildService.FOLLOW
        addOnNewIntentListener { i: Intent -> if (i.action == BuildService.FOLLOW) followed = true }
        enableEdgeToEdge()
        setContent {
            val dark = vm.theme == ThemeMode.DARK || vm.theme == ThemeMode.SYSTEM && isSystemInDarkTheme()
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(0, 0) { dark }
                enableEdgeToEdge(bars, bars)
            }
            ForjaTheme(vm.theme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Root(vm) }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        keep.stop()
    }

    override fun onStart() {
        super.onStart()
        keep.start()
    }

    override fun onResume() {
        super.onResume()
        vm.arrive(followed); followed = false
    }

    override fun onDestroy() {
        super.onDestroy()
        keep.leave(isChangingConfigurations)
    }
}
