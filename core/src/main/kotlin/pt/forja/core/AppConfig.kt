package pt.forja.core

/** Os valores de `app/build.gradle.kts` que mais se mudam. O resto do ficheiro fica como está. */
data class AppConfig(val applicationId: String, val minSdk: Int, val targetSdk: Int, val versionCode: Int, val versionName: String) {
    companion object {
        const val GRADLE = "app/build.gradle.kts"
        const val MANIFEST = "app/src/main/AndroidManifest.xml"
        private fun rx(k: String) = Regex("(?m)^(?!\\s*//)(.*?\\b$k\\s*=\\s*)(\"[^\"]*\"|\\d+)")
        private fun get(s: String, k: String) = rx(k).find(s)?.groupValues?.get(2)?.trim('"')

        fun namespace(files: Map<String, String>): String? = files[GRADLE]?.let { get(it, "namespace") }
        fun read(s: String): AppConfig? {
            return AppConfig(get(s, "applicationId") ?: get(s, "namespace") ?: return null, get(s, "minSdk")?.toIntOrNull() ?: return null, get(s, "targetSdk")?.toIntOrNull() ?: return null, get(s, "versionCode")?.toIntOrNull() ?: 1, get(s, "versionName") ?: "1.0")
        }
        fun write(s: String, c: AppConfig): String {
            require(Regex("[a-zA-Z]\\w*(\\.[a-zA-Z]\\w*)+").matches(c.applicationId)) { "Identificador inválido. Usa algo como com.exemplo.app" }
            val compile = get(s, "compileSdk")?.toIntOrNull() ?: 35
            require(c.minSdk in 21..c.targetSdk) { "A versão mínima tem de ficar entre 21 e a versão alvo" }
            require(c.targetSdk <= compile) { "A versão alvo não pode passar de $compile, a do SDK instalado" }
            require(c.versionCode > 0) { "O número da versão tem de ser maior do que zero" }
            require(c.versionName.isNotBlank() && c.versionName.none { it in "\"\\$\n" }) { "Nome da versão inválido" }
            val old = read(s)
            var out = s
            fun put(k: String, v: String, same: Boolean) {
                if (same) return
                val m = rx(k).find(out)
                if (m != null) { val g = m.groups[2]!!.range; out = out.replaceRange(g.first, g.last + 1, v); return }
                val d = requireNotNull(Regex("defaultConfig\\s*\\{[ \\t]*\\n").find(out)) { "Não encontrei defaultConfig em $GRADLE" }
                out = out.replaceRange(d.range.last + 1, d.range.last + 1, "        $k = $v\n")
            }
            put("applicationId", "\"${c.applicationId}\"", c.applicationId == old?.applicationId); put("minSdk", "${c.minSdk}", c.minSdk == old?.minSdk); put("targetSdk", "${c.targetSdk}", c.targetSdk == old?.targetSdk)
            put("versionCode", "${c.versionCode}", c.versionCode == old?.versionCode); put("versionName", "\"${c.versionName}\"", c.versionName == old?.versionName)
            return out
        }

        private val PERMISSION = Regex("[ \\t]*<uses-permission\\b[^>]*?android:name=\"android\\.permission\\.(\\w+)\"[^>]*?/>[ \\t]*\\n?")
        fun permissions(manifest: String): Set<String> = PERMISSION.findAll(manifest.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")).map { it.groupValues[1] }.toSet()
        fun setPermission(manifest: String, name: String, on: Boolean): String {
            if (!on) return PERMISSION.replace(manifest) { if (it.groupValues[1] == name) "" else it.value }
            if (name in permissions(manifest)) return manifest
            val line = "    <uses-permission android:name=\"android.permission.$name\" />\n"
            val last = PERMISSION.findAll(manifest).lastOrNull()
            if (last != null) return manifest.replaceRange(last.range.last + 1, last.range.last + 1, (if (last.value.endsWith("\n")) "" else "\n") + line)
            val m = requireNotNull(Regex("<manifest\\b[^>]*>[ \\t]*\\n?").find(manifest)) { "O manifesto está incompleto" }
            return manifest.replaceRange(m.range.last + 1, m.range.last + 1, (if (m.value.endsWith("\n")) "" else "\n") + line)
        }
        val COMMON_PERMISSIONS = listOf(
            "INTERNET" to "Usar a Internet", "ACCESS_NETWORK_STATE" to "Saber se há rede", "CAMERA" to "Câmara", "RECORD_AUDIO" to "Microfone", "POST_NOTIFICATIONS" to "Mostrar notificações", "VIBRATE" to "Vibrar",
            "ACCESS_COARSE_LOCATION" to "Localização aproximada", "ACCESS_FINE_LOCATION" to "Localização exata", "READ_MEDIA_IMAGES" to "Ler imagens", "READ_CONTACTS" to "Ler contactos", "BLUETOOTH_CONNECT" to "Ligar por Bluetooth",
            "FOREGROUND_SERVICE" to "Serviço em primeiro plano", "RECEIVE_BOOT_COMPLETED" to "Arrancar com o telemóvel"
        )
        /** O sistema só concede estas se a app as pedir enquanto corre. */
        val RUNTIME = setOf("CAMERA", "RECORD_AUDIO", "POST_NOTIFICATIONS", "ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "READ_MEDIA_IMAGES", "READ_CONTACTS", "BLUETOOTH_CONNECT")
    }
}
