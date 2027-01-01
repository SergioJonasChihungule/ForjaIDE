package pt.forja.ide

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

object Storage {
    /** A partir do Android 11 é o "Acesso a todos os ficheiros"; antes, a permissão clássica. */
    fun full(c: Context): Boolean = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else classic(c)

    /** Quem aceitou a permissão da versão 0.3 continua a ver os projetos que já criou. */
    fun usable(c: Context): Boolean = full(c) || classic(c)

    private fun classic(c: Context) = c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}

/** Devolve a ação que pede o acesso. [onResult] é chamado no regresso, com a resposta. */
@Composable
fun rememberStorageRequest(onResult: (Boolean) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { onResult(Storage.full(ctx)) }
    val classic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onResult(it) }
    return {
        if (Build.VERSION.SDK_INT < 30) classic.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) else try {
            page.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName)))
        } catch (_: ActivityNotFoundException) {
            // alguns fabricantes só têm a lista geral de aplicações
            page.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }
}
