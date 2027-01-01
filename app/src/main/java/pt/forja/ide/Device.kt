package pt.forja.ide

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException

/** Registos recebidos da app em desenvolvimento. */
object AppLog {
    val lines = mutableStateListOf<String>()
    /** Única app cujos registos são aceites: a última instalada a partir do IDE. */
    @Volatile var expected: String? = null
    @Volatile var open = false
    var crash by mutableStateOf<String?>(null)
    private val main = Handler(Looper.getMainLooper())

    fun add(s: String) { main.post { lines.addAll(s.trimEnd('\n').split('\n')); if (lines.size > 4000) lines.removeRange(0, lines.size - 3000) } }
    fun failed(s: String) { add(s.lines().joinToString("\n") { "E $it" }); main.post { crash = s } }
}

/** Ponto de entrada dos registos. As apps compiladas pela Forja chamam-no através da classe `pt.forja.registo.Registo`. */
class AppLogProvider : ContentProvider() {
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val who = callingPackage
        if (who != null) DebugLink.call(context!!, who, AppLog.open && who == AppLog.expected, method, extras)?.let { return it }
        val ok = AppLog.open && callingPackage != null && callingPackage == AppLog.expected
        if (ok) {
            val t = extras?.getString("texto")?.take(200_000) ?: ""
            when (method) { "inicio" -> AppLog.add("—— ${callingPackage} arrancou ——"); "linhas" -> AppLog.add(t); "falha" -> AppLog.failed(t) }
        }
        return Bundle().apply { putBoolean("aceite", ok) }
    }
    /** Cada app só recebe o código que é dela. */
    override fun openFile(u: Uri, mode: String): android.os.ParcelFileDescriptor {
        val l = Patch.files(context!!, callingPackage ?: throw SecurityException()); val i = u.lastPathSegment?.toIntOrNull()
        return android.os.ParcelFileDescriptor.open(l.getOrNull(i ?: -1) ?: throw java.io.FileNotFoundException(), android.os.ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}

/** Instala com uma sessão do sistema, para se conhecer o progresso e o resultado. */
class Installer(private val app: Application) {
    private val action = app.packageName + ".INSTALADO"
    private var receiver: BroadcastReceiver? = null

    /** [ask] recebe o ecrã de confirmação do sistema. [done] recebe null quando correu bem, ou a mensagem de erro. Chamar fora da thread principal. */
    fun install(apk: File, onProgress: (Int) -> Unit, ask: (Intent) -> Unit, done: (String?) -> Unit) {
        val pi = app.packageManager.packageInstaller
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        p.setSize(apk.length())
        // atualizações de apps instaladas por nós podem dispensar a confirmação
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(p)
        try {
            pi.openSession(id).use { s ->
                s.openWrite("app.apk", 0, apk.length()).use { o ->
                    apk.inputStream().use { i ->
                        val buf = ByteArray(1 shl 16); var n = 0L
                        while (true) { val r = i.read(buf); if (r < 0) break; o.write(buf, 0, r); n += r; onProgress((n * 90 / apk.length()).toInt()) }
                    }
                    s.fsync(o)
                }
                register(id, ask, done)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                s.commit(PendingIntent.getBroadcast(app, id, Intent(action).setPackage(app.packageName), flags).intentSender)
            }
        } catch (e: IOException) { pi.abandonSession(id); throw e }
    }

    private fun register(id: Int, ask: (Intent) -> Unit, done: (String?) -> Unit) {
        receiver?.let { try { app.unregisterReceiver(it) } catch (_: IllegalArgumentException) { } }
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != id) return
                val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    @Suppress("DEPRECATION") val screen = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    ask(screen.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return
                }
                receiver = null
                try { app.unregisterReceiver(this) } catch (_: IllegalArgumentException) { }
                val m = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                done(when {
                    st == PackageInstaller.STATUS_SUCCESS -> null
                    st == PackageInstaller.STATUS_FAILURE_ABORTED -> "Instalação cancelada"
                    st == PackageInstaller.STATUS_FAILURE_STORAGE -> "Não há espaço para instalar a app"
                    st == PackageInstaller.STATUS_FAILURE_CONFLICT || "UPDATE_INCOMPATIBLE" in m -> "Já existe uma app com este nome de pacote assinada com outra chave. Desinstala-a primeiro."
                    "VERSION_DOWNGRADE" in m -> "A app instalada é mais recente. Aumenta versionCode ou desinstala-a."
                    else -> "A instalação falhou: $m"
                })
            }
        }
        receiver = r
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") app.registerReceiver(r, IntentFilter(action))
    }

    fun installed(pkg: String): Boolean = app.packageManager.getLaunchIntentForPackage(pkg) != null
    fun launch(pkg: String): Boolean {
        val i = app.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); return true
    }
    /** Traz a app para a frente como estava. */
    fun front(pkg: String) { app.packageManager.getLaunchIntentForPackage(pkg)?.let { app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    fun details(pkg: String) = app.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    fun uninstall(pkg: String) = app.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
