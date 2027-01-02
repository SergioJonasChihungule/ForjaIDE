package pt.forja.ide

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ThemeMode(private val text: Int) { SYSTEM(R.string.system), LIGHT(R.string.light), DARK(R.string.dark); val label: String get() = tr(text) }

/** Preferências. O token do GitHub é cifrado com uma chave que não sai do Android Keystore. */
class Store(context: Context) {
    private val p = context.getSharedPreferences("forja", Context.MODE_PRIVATE)

    var theme: ThemeMode
        get() = ThemeMode.entries.firstOrNull { it.name == p.getString("theme", null) } ?: ThemeMode.DARK
        set(v) { p.edit().putString("theme", v.name).apply() }
    var fontSize: Int
        get() = p.getInt("font", 13)
        set(v) { p.edit().putInt("font", v).apply() }
    /** A vista da árvore de ficheiros. */
    var treeView: pt.forja.core.ProjectTree.View
        get() = pt.forja.core.ProjectTree.View.entries.firstOrNull { it.name == p.getString("treeView", null) } ?: pt.forja.core.ProjectTree.View.ANDROID
        set(v) { p.edit().putString("treeView", v.name).apply() }
    /** O utilizador já passou pelo ecrã de instalação. */
    var setupSeen: Boolean
        get() = p.getBoolean("setup", false)
        set(v) { p.edit().putBoolean("setup", v).apply() }
    /** A pasta do projeto que estava aberto, para voltar a ele ao abrir a Forja; nulo depois de o fechar. */
    var lastProject: String?
        get() = p.getString("lastProject", null)
        set(v) { p.edit().putString("lastProject", v).apply() }
    /** O botão de compilar usa o Gradle em vez do compilador da Forja. */
    var useGradle: Boolean
        get() = p.getBoolean("gradle", false)
        set(v) { p.edit().putBoolean("gradle", v).apply() }
    var openAfter: Boolean
        get() = p.getBoolean("openAfter", true)
        set(v) { p.edit().putBoolean("openAfter", v).apply() }
    var login: String
        get() = p.getString("login", "") ?: ""
        set(v) { p.edit().putString("login", v).apply() }

    var gitName: String
        get() = p.getString("gitName", "")!!.ifEmpty { login }
        set(v) { p.edit().putString("gitName", v.trim()).apply() }
    var gitEmail: String
        get() = p.getString("gitEmail", "")!!.ifEmpty { if (login.isEmpty()) "" else "$login@users.noreply.github.com" }
        set(v) { p.edit().putString("gitEmail", v.trim()).apply() }
    /** Ao receber, põe os commits daqui por cima em vez de criar uma junção. */
    var gitRebase: Boolean
        get() = p.getBoolean("gitRebase", false)
        set(v) { p.edit().putBoolean("gitRebase", v).apply() }
    var model: String
        get() = p.getString("model", "")!!.ifEmpty { pt.forja.core.Assistant.MODELS[0].first }
        set(v) { p.edit().putString("model", v).apply() }

    var token: String? get() = secret("token"); set(v) = keep("token", v)
    /** Chave da API da Anthropic, da própria pessoa. */
    var aiKey: String? get() = secret("aiKey"); set(v) = keep("aiKey", v)

    private fun secret(name: String): String? = try {
            p.getString(name, null)?.let { s ->
                val b = Base64.decode(s, Base64.NO_WRAP)
                val c = Cipher.getInstance(ALGO)
                c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
                String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
            }
        } catch (_: Exception) { null }
    private fun keep(name: String, v: String?) {
            if (v == null) { p.edit().remove(name).apply(); return }
            val c = Cipher.getInstance(ALGO)
            c.init(Cipher.ENCRYPT_MODE, key())
            p.edit().putString(name, Base64.encodeToString(c.iv + c.doFinal(v.toByteArray()), Base64.NO_WRAP)).apply()
        }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        )
        return g.generateKey()
    }

    private companion object { const val ALGO = "AES/GCM/NoPadding"; const val ALIAS = "forja-token" }
}
