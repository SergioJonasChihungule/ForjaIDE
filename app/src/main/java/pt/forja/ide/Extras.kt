package pt.forja.ide

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import pt.forja.core.Variants
import pt.forja.core.AppConfig
import pt.forja.core.Palette
import pt.forja.core.Resources
import pt.forja.core.Scaffold
import pt.forja.core.Signing
import pt.forja.core.Translations
import java.io.File

/** O que vai ser publicado, lido de `app/build.gradle.kts`. */
class Target(val id: String, val version: String, val minSdk: Int)
/** [path] é a cópia deixada no projeto, onde o Gradle a poria. */
class SignedApk(val file: File, val name: String, val fingerprint: String, val path: String)

/** Estado das ferramentas de criação e publicação. Tal como em [Studio], os ficheiros só mudam por [IdeViewModel.rewrite]. */
class Extras(private val vm: IdeViewModel, private val app: Application, private val scope: CoroutineScope) {
    var busy by mutableStateOf(false); private set
    var target by mutableStateOf<Target?>(null); private set
    var signed by mutableStateOf<SignedApk?>(null); private set
    /** Há chave guardada para o identificador do APK, e se já se fez uma cópia dela. */
    var hasKey by mutableStateOf(false); private set
    var keyCopied by mutableStateOf(false); private set
    var importing by mutableStateOf<ByteArray?>(null)
    /** Erro a mostrar quando se abre o analisador. */
    var crash by mutableStateOf("")

    /** [alone] para o que altera ficheiros do projeto. */
    private fun go(alone: Boolean = true, block: suspend () -> Unit) = scope.launch {
        busy = true
        try { if (alone) vm.editing.withLock { block() } else block() } catch (e: CancellationException) { throw e } catch (e: Exception) { vm.message = e.message ?: e.javaClass.simpleName } finally { busy = false }
    }
    fun opened() { target = null; crash = ""; signed = null; hasKey = false; importing = null }

    // ---- ficheiros novos, tema e traduções ----

    fun scaffold(kind: Scaffold.Kind, name: String, sub: String) = go {
        val t = vm.allTexts
        val m = withContext(Dispatchers.Default) { Scaffold.make(t, kind, name, sub) }
        vm.rewrite(m.files); vm.studio.hide(); vm.openFile(m.open)
        vm.message = tr(R.string.created_x, m.open.substringAfterLast('/'))
    }
    fun create(path: String, code: String) = go {
        require(path !in vm.allTexts) { tr(R.string.already_exists_in_this_folder, path.substringAfterLast('/')) }
        vm.rewrite(mapOf(path to code)); vm.studio.hide(); vm.openFile(path)
    }
    fun theme(seed: Long, mood: Palette.Mood) = go {
        val path = requireNotNull(Palette.themeFile(vm.allTexts)) { tr(R.string.the_project_has_no_file_with_lightcolorschem) }
        vm.rewrite(mapOf(path to Palette.write(vm.allTexts[path]!!, seed, mood)))
        vm.message = tr(R.string.theme_changed_in_see_the_result_in, path.substringAfterLast('/'))
    }
    fun addLanguage(code: String) = go {
        require(Translations.validCode(code)) { tr(R.string.invalid_code_use_something_like_en_or) }
        require(Translations.path(code) !in vm.allTexts) { tr(R.string.that_language_already_exists) }
        vm.rewrite(mapOf(Translations.path(code) to "<resources>\n</resources>\n"))
    }
    /** Um texto vazio apaga a tradução, e o Android volta a usar o original. */
    fun translate(code: String, name: String, text: String) = go {
        val p = Translations.path(code)
        vm.rewrite(mapOf(p to if (text.isBlank()) Resources.remove(vm.allTexts[p] ?: return@go, "string", name) else Resources.put(vm.allTexts[p], "string", name, Resources.escape(text))))
    }
    fun removeOrphans(code: String) = go {
        val p = Translations.path(code)
        vm.rewrite(mapOf(p to Translations.orphans(vm.allTexts, code).fold(vm.allTexts[p] ?: return@go) { s, n -> Resources.remove(s, "string", n) }))
    }

    // ---- assinar para publicar ----

    private fun keyFile(id: String) = File(app.filesDir, "chaves/${id.filter { it.isLetterOrDigit() || it == '.' || it == '_' }}.p12")
    private fun copiedFlag(id: String) = File(keyFile(id).path + ".copiada")
    private fun refreshKey(id: String) { hasKey = keyFile(id).exists(); keyCopied = copiedFlag(id).exists() }

    fun loadTarget() {
        val c = vm.allTexts[AppConfig.GRADLE]?.let { AppConfig.read(it) }
        val t = c?.let { Target(it.applicationId, "${it.versionName} (${it.versionCode})", maxOf(it.minSdk, 24)) }
        if (t?.id != target?.id || t?.version != target?.version) signed = null
        target = t; if (t != null) refreshKey(t.id)
    }
    fun createKey(name: String, organization: String, password: String) = go(false) {
        val id = target?.id ?: return@go
        withContext(Dispatchers.Default) { Signing.save(Signing.create(name, organization), keyFile(id), password); copiedFlag(id).delete() }
        refreshKey(id); vm.message = tr(R.string.key_created_save_a_copy_now)
    }
    fun pickKey(u: Uri) = go(false) { importing = withContext(Dispatchers.IO) { app.contentResolver.openInputStream(u)?.use { it.readBytes() } } ?: error(tr(R.string.could_not_open_the_file)) }
    fun importKey(password: String) = go(false) {
        val id = target?.id ?: return@go; val b = importing ?: return@go
        withContext(Dispatchers.Default) {
            Signing.load(b, password)
            val f = keyFile(id); f.parentFile!!.mkdirs(); f.writeBytes(b); copiedFlag(id).writeText("")
        }
        importing = null; refreshKey(id); vm.message = tr(R.string.key_imported)
    }
    fun exportKey(u: Uri) = go(false) {
        val id = target?.id ?: return@go
        copy(keyFile(id), u); withContext(Dispatchers.IO) { copiedFlag(id).writeText("") }
        refreshKey(id); vm.message = tr(R.string.copy_saved_keep_the_password_with_it)
    }
    fun exportSigned(u: Uri) = go(false) { copy(signed?.file ?: return@go, u); vm.message = tr(R.string.file_saved) }
    private suspend fun copy(f: File, u: Uri) = withContext(Dispatchers.IO) { app.contentResolver.openOutputStream(u, "wt")?.use { o -> f.inputStream().use { it.copyTo(o) } } ?: error(tr(R.string.could_not_write_the_file)) }

    /** Compila uma versão de publicação do código atual e assina-a com a chave da app. */
    fun sign(password: String, bundle: Boolean = false) = go(false) {
        val a = target ?: return@go; val p = vm.project ?: return@go; val title = p.name
        // a mesma escolha que o OfflineBuilder faz para publicar
        val v = vm.variants.takeIf { it.isNotEmpty() }?.let { l -> Variants.publishing(l, vm.variant ?: l.first()) }
        /** Só vai para o projeto depois de verificado: uma falha não estraga o que lá estava. */
        fun place(f: File, path: String) = path.also { f.copyTo(p.output(it), true) }
        signed = null
        // antes de compilar, para uma palavra-passe errada se saber logo
        val k = withContext(Dispatchers.IO) { Signing.load(keyFile(a.id).readBytes(), password) }
        val dir = File(app.cacheDir, "apk/assinar/$title")
        val built = File(dir, "compilado.apk"); val raw = File(dir, "por-assinar.apk"); val out = File(dir, "app-release.apk")
        try {
            if (!vm.buildRelease(built, bundle)) { vm.studio.hide(); vm.message = tr(R.string.the_code_has_errors_fix_them_and); return@go }
            val name = "${title.replace(Regex("[^\\w.-]+"), "-")}-${a.version.substringBefore(' ')}"
            if (bundle) {
                val aab = File(dir, "app-release.aab"); aab.delete()
                signed = withContext(Dispatchers.IO) {
                    // um .aab leva só a assinatura de .jar; a do APK é posta pelo Google Play
                    @Suppress("DEPRECATION") val s = ApkSigner.SignerConfig.Builder("release", k.key, listOf(k.cert)).build()
                    ApkSigner.Builder(listOf(s)).setInputApk(built).setOutputApk(aab).setMinSdkVersion(24).setV1SigningEnabled(true).setV2SigningEnabled(false).setV3SigningEnabled(false).build().sign()
                    java.util.jar.JarFile(aab, true).use { j -> for (e in j.entries()) { j.getInputStream(e).use { i -> val b = ByteArray(8192); while (i.read(b) >= 0) Unit }; check(e.isDirectory || e.name.startsWith("META-INF/") || e.codeSigners?.size == 1) { tr(R.string.was_not_signed, e.name) } } }
                    SignedApk(aab, "$name.aab", Signing.fingerprint(k.cert), place(aab, v?.bundle ?: "app/build/outputs/bundle/release/app-release.aab"))
                }
                return@go
            }
            signed = withContext(Dispatchers.IO) {
                Signing.release(built, raw)
                @Suppress("DEPRECATION") val s = ApkSigner.SignerConfig.Builder("release", k.key, listOf(k.cert)).build()
                ApkSigner.Builder(listOf(s)).setInputApk(raw).setOutputApk(out).setMinSdkVersion(a.minSdk).setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(true).build().sign()
                val r = ApkVerifier.Builder(out).setMinCheckedPlatformVersion(a.minSdk).build().verify()
                check(r.isVerified) { tr(R.string.the_signature_did_not_pass_verification, r.errors.firstOrNull() ?: tr(R.string.unknown_reason)) }
                SignedApk(out, "$name.apk", Signing.fingerprint(k.cert), place(out, v?.apk ?: "${Variants.APKS}/release/app-release.apk"))
            }
        } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { built.delete(); raw.delete(); if (signed == null) out.delete() } }
    }
    fun share() {
        val s = signed ?: return
        try {
            val u = FileProvider.getUriForFile(app, app.packageName + ".files", s.file, s.name)
            val i = Intent(Intent.ACTION_SEND).setType(if (s.name.endsWith(".aab")) "application/octet-stream" else "application/vnd.android.package-archive").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            app.startActivity(Intent.createChooser(i, tr(R.string.share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) { vm.message = tr(R.string.could_not_share, e.message) }
    }
}
