package pt.forja.core

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

class HttpError(val code: Int, message: String) : IOException(message)
class RemoteChanged(val repo: String) : Exception("O repositório $repo tem alterações que não foram feitas aqui")

class BuildStep(val name: String, val status: String, val conclusion: String?)
class BuildResult(val success: Boolean, val apk: File?, val log: String, val problems: List<Problem>, val url: String)

/**
 * Compila projetos com o GitHub Actions: envia o código num commit, espera pela execução e descarrega o APK.
 * O token só é enviado para [api]; os redirecionamentos de descarga são seguidos sem ele.
 */
class GitHub(private val token: String, private val api: String = "https://api.github.com") {
    @Volatile var cancelled = false

    private fun open(method: String, url: String, body: Any?, auth: Boolean): HttpURLConnection {
        if (cancelled) throw InterruptedException("Compilação cancelada")
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = 20_000; c.readTimeout = 60_000
        // O Android aceita PATCH; a JVM de secretária não, e só aí se usa o cabeçalho alternativo
        try { c.requestMethod = method } catch (_: java.net.ProtocolException) { c.requestMethod = "POST"; c.setRequestProperty("X-HTTP-Method-Override", method) }
        c.setRequestProperty("User-Agent", "Forja-IDE")
        if (auth) {
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(Json.write(body).toByteArray()) }
        }
        return c
    }

    @Suppress("UNCHECKED_CAST")
    private fun call(method: String, path: String, body: Any? = null): Map<String, Any?> {
        val c = open(method, api + path, body, true)
        try {
            val code = c.responseCode
            val text = (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            if (code >= 400) {
                val m = try { (Json.parse(text) as Map<String, Any?>)["message"] as? String } catch (_: Exception) { null }
                throw HttpError(code, when (code) {
                    401 -> "Token do GitHub inválido ou expirado"
                    403 -> "O GitHub recusou o pedido: ${m ?: "sem permissão"}"
                    else -> "GitHub $code: ${m ?: "erro"}"
                })
            }
            return if (text.isBlank()) emptyMap() else Json.parse(text) as? Map<String, Any?> ?: emptyMap()
        } finally { c.disconnect() }
    }

    private fun download(path: String): ByteArray {
        var c = open("GET", if (path.startsWith("http")) path else api + path, null, true)
        var hops = 0
        while (c.responseCode in 300..399) {
            val l = c.getHeaderField("Location") ?: throw IOException("Redirecionamento inválido")
            c.disconnect()
            if (++hops > 5) throw IOException("Demasiados redirecionamentos")
            c = open("GET", l, null, false)
        }
        if (c.responseCode >= 400) throw HttpError(c.responseCode, "Falha na descarga (${c.responseCode})")
        return c.inputStream.use { it.readBytes() }
    }

    @Suppress("UNCHECKED_CAST") private fun Map<String, Any?>.obj(k: String) = this[k] as Map<String, Any?>
    @Suppress("UNCHECKED_CAST") private fun Map<String, Any?>.arr(k: String) = this[k] as? List<Map<String, Any?>> ?: emptyList()

    fun login(): String = call("GET", "/user")["login"] as String

    /** Envia os ficheiros para o ramo principal. Devolve o sha do commit. */
    fun push(owner: String, repo: String, files: Map<String, ByteArray>, message: String, lastSha: String?, force: Boolean, onProgress: (String) -> Unit): Pair<String, String> {
        val r = "/repos/$owner/$repo"
        var fresh = false
        val info = try { call("GET", r) } catch (e: HttpError) {
            if (e.code != 404) throw e
            onProgress("A criar o repositório privado $owner/$repo")
            fresh = true
            call("POST", "/user/repos", mapOf("name" to repo, "private" to true, "auto_init" to true))
        }
        val branch = info["default_branch"] as? String ?: "main"
        var head: String? = null
        for (i in 0 until 6) {
            try { head = call("GET", "$r/git/ref/heads/$branch").obj("object")["sha"] as String; break } catch (e: HttpError) {
                if (e.code != 404 && e.code != 409) throw e
                if (!fresh) throw HttpError(e.code, "O repositório está vazio. Cria um commit inicial ou usa outro nome.")
                Thread.sleep(POLL / 5)
            }
        }
        if (head == null) throw IOException("O repositório ainda não está pronto. Tenta de novo.")
        if (!fresh && !force && head != lastSha) throw RemoteChanged("$owner/$repo")
        val tree = ArrayList<Map<String, Any?>>()
        var n = 0
        for ((p, b) in files) {
            n++
            val text = asText(b)
            val e = linkedMapOf<String, Any?>("path" to p, "mode" to if (p == "gradlew") "100755" else "100644", "type" to "blob")
            if (text != null) e["content"] = text else {
                onProgress("A enviar $p ($n/${files.size})")
                e["sha"] = call("POST", "$r/git/blobs", mapOf("content" to Base64.getEncoder().encodeToString(b), "encoding" to "base64"))["sha"]
            }
            tree.add(e)
        }
        onProgress("A enviar ${files.size} ficheiros")
        val t = call("POST", "$r/git/trees", mapOf("tree" to tree))["sha"]
        val c = call("POST", "$r/git/commits", mapOf("message" to message, "tree" to t, "parents" to listOf(head)))["sha"] as String
        call("PATCH", "$r/git/refs/heads/$branch", mapOf("sha" to c, "force" to false))
        return c to branch
    }

    private fun asText(b: ByteArray): String? {
        if (b.any { it.toInt() == 0 }) return null
        val s = b.toString(Charsets.UTF_8)
        return if (s.toByteArray().contentEquals(b)) s else null
    }

    /** Espera pela execução do commit [sha] e devolve o resultado. */
    fun await(owner: String, repo: String, sha: String, outDir: File, onSteps: (List<BuildStep>) -> Unit): BuildResult {
        val r = "/repos/$owner/$repo"
        var id: Long? = null
        var url = ""
        val t0 = System.currentTimeMillis()
        while (true) {
            if (System.currentTimeMillis() - t0 > TIMEOUT) throw IOException("A compilação excedeu 30 minutos")
            if (id == null) {
                val run = call("GET", "$r/actions/runs?head_sha=$sha").arr("workflow_runs").let { apkRun(it, patient = System.currentTimeMillis() - t0 < 20 * POLL) }
                if (run == null) {
                    if (System.currentTimeMillis() - t0 > 40 * POLL) throw IOException("O GitHub Actions não arrancou. Confirma que está ativo no repositório.")
                } else { id = (run["id"] as Number).toLong(); url = run["html_url"] as? String ?: "" }
            }
            if (id != null) {
                val run = call("GET", "$r/actions/runs/$id")
                val jobs = call("GET", "$r/actions/runs/$id/jobs").arr("jobs")
                onSteps(jobs.flatMap { it.arr("steps") }.map { BuildStep(it["name"] as String, it["status"] as String, it["conclusion"] as? String) })
                if (run["status"] == "completed") {
                    if (run["conclusion"] == "success") return BuildResult(true, apk(r, id, outDir), "", emptyList(), url)
                    val log = jobs.firstOrNull { it["conclusion"] == "failure" }?.let {
                        try { download("$r/actions/jobs/${(it["id"] as Number).toLong()}/logs").toString(Charsets.UTF_8) } catch (e: IOException) { "Não foi possível obter o registo: ${e.message}" }
                    } ?: "A execução terminou com o estado: ${run["conclusion"]}"
                    val clean = BuildLog.clean(log)
                    return BuildResult(false, null, clean, BuildLog.problems(clean), url)
                }
            }
            Thread.sleep(POLL)
        }
    }

    /** De todos os fluxos de um commit, o que faz o APK. Os outros podem aparecer primeiro: só ao fim de um tempo se aceita um qualquer. */
    private fun apkRun(runs: List<Map<String, Any?>>, patient: Boolean): Map<String, Any?>? {
        fun named(s: String) = runs.firstOrNull { (it["path"] as? String)?.substringAfterLast('/')?.contains(s, true) ?: true }
        return named("forja") ?: named("apk") ?: if (patient) null else runs.firstOrNull()
    }

    private fun apk(r: String, id: Long, dir: File): File {
        val a = call("GET", "$r/actions/runs/$id/artifacts").arr("artifacts").firstOrNull() ?: throw IOException("A compilação terminou sem gerar um APK")
        val zip = download("$r/actions/artifacts/${(a["id"] as Number).toLong()}/zip")
        java.util.zip.ZipInputStream(zip.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.name.endsWith(".apk")) { dir.mkdirs(); return File(dir, "app-debug.apk").also { f -> f.outputStream().use { z.copyTo(it) } } }
            }
        }
        throw IOException("O artefacto não contém um APK")
    }

    companion object {
        var POLL = 5000L
        const val TIMEOUT = 30 * 60_000L

        /** O token colado, sem espaços nem quebras de linha. Um carácter estranho rebentava no cabeçalho, com o token escrito na mensagem de erro. */
        fun cleanToken(s: String): String {
            val t = s.filterNot { it.isWhitespace() || it == '\u200B' || it == '\uFEFF' }
            require(t.isNotEmpty()) { "Cola aqui o token" }
            require(t.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' }) { "Isto não parece um token do GitHub: só tem letras, números e _. Copia-o outra vez." }
            // colar por cima do que já lá estava deixa restos à frente ou dois tokens seguidos: vale o último
            return t.split(PREFIX).lastOrNull { PREFIX.find(it)?.range?.first == 0 } ?: t
        }
        private val PREFIX = Regex("(?=gh[pousr]_|github_pat_)")

        /** O que se pode dizer de um token sem o revelar: o tipo, o tamanho e o que parece estar errado. */
        fun describe(token: String): String {
            val kind = listOf("github_pat_", "ghp_", "gho_", "ghu_", "ghs_", "ghr_").firstOrNull { token.startsWith(it) }
            val n = token.length
            return when {
                kind == "ghp_" && n < 40 -> "Foi enviado um token ghp_ com $n caracteres, mas costuma ter 40: faltam ${40 - n}."
                kind == "ghp_" && n > 40 -> "Foi enviado um token ghp_ com $n caracteres, mas costuma ter 40: há ${n - 40} a mais."
                kind == "github_pat_" && n < 93 -> "Foi enviado um token github_pat_ com $n caracteres, mas costuma ter 93: está cortado."
                kind != null -> "Foi enviado um token $kind com $n caracteres, o tamanho habitual: se está certo, expirou ou foi apagado no GitHub."
                else -> "O texto enviado, com $n caracteres, não começa por ghp_ nem github_pat_. Confirma que é o token e não a palavra-passe."
            }
        }

        /** O motivo de uma ligação falhada, em palavras de quem a está a fazer. */
        fun explain(e: Exception): String = when (e) {
            is HttpError -> if (e.code == 401) "O GitHub não aceitou este token." else e.message!!
            is java.net.UnknownHostException, is java.net.ConnectException, is java.net.NoRouteToHostException -> "Não foi possível chegar ao GitHub. Vê se tens Internet."
            is java.net.SocketTimeoutException -> "O GitHub demorou demasiado a responder. Tenta outra vez."
            is javax.net.ssl.SSLException -> "A ligação segura ao GitHub falhou. Vê se a data e a hora do telemóvel estão certas."
            else -> e.message ?: e.javaClass.simpleName
        }
    }
}

object BuildLog {
    fun clean(s: String) = s.lines().joinToString("\n") { it.replace(Regex("^\\uFEFF?\\d{4}-\\d\\d-\\d\\dT[\\d:.]+Z "), "").replace(Regex("\u001B\\[[;\\d]*m"), "") }

    private val KT = Regex("^(e|w): (?:file://)?(.+?\\.kts?):(\\d+):(\\d+):? (.*)$")
    private val JAVA = Regex("^(.+?\\.(?:java|xml)):(\\d+):(?:\\d+:)? ?(error|warning)?:? ?(.*)$")
    fun problems(log: String): List<Problem> {
        val out = ArrayList<Problem>()
        for (l in log.lines()) {
            KT.find(l)?.let { m -> val (k, f, ln, c, msg) = m.destructured; out.add(Problem(rel(f), 0, 0, ln.toInt(), msg, if (k == "e") Severity.ERROR else Severity.WARNING, col = c.toInt())) }
                ?: JAVA.find(l)?.let { m -> val (f, ln, k, msg) = m.destructured; if ('/' in f) out.add(Problem(rel(f), 0, 0, ln.toInt(), msg, if (k == "warning") Severity.WARNING else Severity.ERROR)) }
        }
        if (out.none { it.severity == Severity.ERROR }) {
            val ls = log.lines()
            val i = ls.indexOfFirst { it.startsWith("* What went wrong:") }
            if (i >= 0) out.add(Problem("", 0, 0, 0, ls.drop(i + 1).takeWhile { it.isNotBlank() }.joinToString("\n"), Severity.ERROR))
        }
        return out.distinctBy { Triple(it.file, it.line, it.message) }
    }
    /** `/home/runner/work/repo/repo/app/...` passa a `app/...`. */
    private fun rel(p: String) = p.replace(Regex("^.*/work/[^/]+/[^/]+/"), "")
}
