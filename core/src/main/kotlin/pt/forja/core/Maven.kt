package pt.forja.core

import org.w3c.dom.Element
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import javax.xml.parsers.DocumentBuilderFactory

data class Coordinate(val group: String, val name: String, val version: String) {
    val key get() = "$group:$name"
    override fun toString() = "$group:$name:$version"
}
/** [file] é o .jar ou o .aar tal como foi publicado. */
class Artifact(val at: Coordinate, val file: File) { val aar get() = file.extension == "aar" }

/** Vai buscar um ficheiro. Devolve null se não existir no servidor. */
fun interface Fetch { fun get(url: String): ByteArray? }

object Http : Fetch {
    override fun get(url: String): ByteArray? {
        var u = url
        repeat(6) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false; c.connectTimeout = 20_000; c.readTimeout = 60_000; c.setRequestProperty("User-Agent", "Forja-IDE")
            try {
                val code = c.responseCode
                if (code in 300..399) { u = URL(URL(u), c.getHeaderField("Location") ?: throw IOException("Redirecionamento inválido")).toString(); if (!u.startsWith("https://")) throw IOException("Redirecionamento inseguro"); return@repeat }
                if (code == 404 || code == 403 || code == 410) return null
                if (code >= 400) throw IOException("O servidor respondeu $code a $url")
                val size = c.contentLengthLong
                val b = c.inputStream.use { it.readBytes() }
                if (size >= 0 && c.contentEncoding == null && b.size.toLong() != size) throw IOException("Descarga incompleta: $url")
                return b
            } finally { c.disconnect() }
        }
        throw IOException("Demasiados redirecionamentos: $url")
    }
}

/**
 * Encontra bibliotecas e tudo aquilo de que precisam, como o Gradle: fica a versão mais alta de cada uma.
 * Guarda o que descarrega em [cache], por isso só a primeira vez precisa de rede.
 */
class Maven(private val cache: File, extra: List<String> = emptyList(), private val http: Fetch = Http, private val say: (String) -> Unit = {}, private val pause: Long = 1000) {
    private val extra = extra.filter { it != GOOGLE && it != CENTRAL }
    private class Edge(val group: String, val name: String, val version: String?, val exclusions: Set<String>)
    private class Pom(val packaging: String, val edges: List<Edge>, val managed: Map<String, String>, val props: Map<String, String>, val redirect: Coordinate?)
    private val poms = java.util.concurrent.ConcurrentHashMap<String, Pom>()

    private fun repos(group: String): List<String> = (if (group.startsWith("androidx.") || group.startsWith("com.google.") || group.startsWith("com.android")) listOf(GOOGLE, CENTRAL) else listOf(CENTRAL, GOOGLE)) + extra
    private fun local(c: Coordinate, ext: String) = File(cache, "${c.group.replace('.', '/')}/${c.name}/${c.version}/${c.name}-${c.version}.$ext")
    private fun file(c: Coordinate, ext: String): File? {
        require(listOf(c.group, c.name, c.version).all { Regex("[\\w.+-]+").matches(it) && ".." !in it }) { "Biblioteca inválida: $c" }
        val f = local(c, ext)
        if (f.isFile) return f
        for (r in repos(c.group)) {
            val u = "$r/${c.group.replace('.', '/')}/${c.name}/${c.version}/${c.name}-${c.version}.$ext"
            if (ext == "jar" || ext == "aar") say("A descarregar ${c.name}-${c.version}.$ext")
            val b = fetch(u, c) ?: continue
            if (ext == "jar" || ext == "aar") fetch("$u.sha1", c)?.let { s ->
                val want = s.toString(Charsets.US_ASCII).trim().take(40).lowercase()
                val got = java.security.MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }
                if (want != got) throw IOException("O ficheiro de $c chegou danificado. Tenta de novo.")
            }
            f.parentFile!!.mkdirs()
            val tmp = File.createTempFile("parte", null, f.parentFile)
            tmp.writeBytes(b)
            if (!tmp.renameTo(f) && !f.isFile) { tmp.delete(); throw IOException("Não foi possível guardar $f") }
            tmp.delete()
            return f
        }
        return null
    }

    /** Uma quebra de rede num ficheiro não deita abaixo a compilação: volta a tentar antes de desistir. */
    private fun fetch(url: String, c: Coordinate): ByteArray? {
        for (wait in listOf(pause, pause * 3, 0L)) try { return http.get(url) } catch (e: IOException) {
            if (wait > 0) { Thread.sleep(wait); continue }
            throw when (e) {
                is java.net.UnknownHostException -> IOException("Sem Internet para descarregar $c. Liga a Internet e compila de novo: só é preciso da primeira vez.", e)
                is java.net.SocketException, is java.io.InterruptedIOException, is javax.net.ssl.SSLException -> IOException("A ligação à Internet falhou ao descarregar $c. O que já chegou fica guardado: compila de novo para continuar.", e)
                else -> e
            }
        }
        return null
    }

    private fun kids(e: Element) = (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? Element }
    private fun Element.kid(n: String) = kids(this).firstOrNull { it.tagName == n }
    private fun Element.text(n: String) = kid(n)?.textContent?.trim()?.takeIf { it.isNotEmpty() }

    private fun pom(c: Coordinate, depth: Int = 0): Pom = poms[c.toString()] ?: run {
        if (depth > 12) throw IOException("POM em ciclo: $c")
        val f = file(c, "pom") ?: throw IOException("Não encontrei $c. Confirma o nome e a versão.")
        val raw = f.readText()
        val root = DocumentBuilderFactory.newInstance().apply { try { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (_: Exception) { } }.newDocumentBuilder().parse(raw.trim().byteInputStream()).documentElement
        val parent = root.kid("parent")?.let { p -> pom(Coordinate(p.text("groupId")!!, p.text("artifactId")!!, p.text("version")!!), depth + 1) }
        val props = HashMap(parent?.props ?: emptyMap())
        root.kid("properties")?.let { kids(it).forEach { p -> props[p.tagName] = p.textContent.trim() } }
        for (k in listOf("project.", "pom.", "")) { props[k + "version"] = c.version; props[k + "groupId"] = c.group; props[k + "artifactId"] = c.name }
        root.kid("parent")?.let { p -> props["project.parent.version"] = p.text("version")!!; props["project.parent.groupId"] = p.text("groupId")!! }
        fun v(s: String?): String? { var x = s ?: return null; repeat(6) { if ("\${" !in x) return x; x = Regex("\\$\\{([^}]+)\\}").replace(x) { m -> props[m.groupValues[1]] ?: m.value } }; return x }
        val managed = HashMap(parent?.managed ?: emptyMap())
        val own = HashMap<String, String>()
        root.kid("dependencyManagement")?.kid("dependencies")?.let { kids(it).forEach { d ->
            val g = v(d.text("groupId"))!!; val n = v(d.text("artifactId"))!!; val x = v(d.text("version")) ?: return@forEach
            if (d.text("scope") == "import") pom(Coordinate(g, n, lower(x)), depth + 1).managed.forEach { (k, y) -> managed[k] = y } else own["$g:$n"] = lower(x)
        } }
        managed += own
        val edges = root.kid("dependencies")?.let { l -> kids(l).mapNotNull { d ->
            val scope = d.text("scope") ?: "compile"
            if (scope !in setOf("compile", "runtime") || v(d.text("optional")) == "true" || d.text("classifier") != null) return@mapNotNull null
            val g = v(d.text("groupId"))!!; val n = v(d.text("artifactId"))!!
            Edge(g, n, v(d.text("version"))?.let { lower(it) } ?: managed["$g:$n"], d.kid("exclusions")?.let { x -> kids(x).map { it.text("groupId") + ":" + it.text("artifactId") }.toSet() } ?: emptySet())
        } } ?: emptyList()
        val moved = root.kid("distributionManagement")?.kid("relocation")?.let { Coordinate(v(it.text("groupId")) ?: c.group, v(it.text("artifactId")) ?: c.name, v(it.text("version")) ?: c.version) }
        Pom(root.text("packaging") ?: "jar", edges + (parent?.edges ?: emptyList()), managed, props, moved ?: if ("published-with-gradle-metadata" in raw) multiplatform(c) else null).also { poms[c.toString()] = it }
    }

    /** Uma biblioteca multiplataforma só aponta para a variante de cada sistema. Escolhe a do Android ou, sem ela, a da JVM. */
    @Suppress("UNCHECKED_CAST")
    private fun multiplatform(c: Coordinate): Coordinate? {
        val f = file(c, "module") ?: return null
        val variants = (Json.parse(f.readText()) as Map<String, Any?>)["variants"] as? List<Map<String, Any?>> ?: return null
        val l = variants.mapNotNull { v ->
            val to = v["available-at"] as? Map<String, Any?> ?: return@mapNotNull null
            val a = v["attributes"] as? Map<String, Any?> ?: emptyMap()
            val usage = a["org.gradle.usage"] as? String ?: ""
            if (a["org.gradle.category"] == "documentation" || a["org.gradle.category"] == "platform" || "metadata" in usage || "sources" in usage) return@mapNotNull null
            val rank = when (a["org.jetbrains.kotlin.platform.type"]) { "androidJvm" -> 0; "jvm" -> if (a["org.gradle.jvm.environment"] == "android") 1 else 2; else -> return@mapNotNull null }
            rank to Coordinate(to["group"] as String, to["module"] as String, to["version"] as String)
        }
        return l.minByOrNull { it.first }?.second
    }

    /** As versões que um BOM define. */
    fun platform(c: Coordinate): Map<String, String> = pom(c).managed

    /** [provided] diz o que já existe noutro lado: não se descarrega nem se segue. */
    fun resolve(roots: List<Coordinate>, managed: Map<String, String> = emptyMap(), provided: (String) -> Boolean = { false }): List<Artifact> {
        if (roots.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(6)
        fun <A, B> all(l: Collection<A>, f: (A) -> B): List<B> = l.map { pool.submit(Callable { f(it) }) }.map { try { it.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e } }
        try {
            val chosen = HashMap<String, String>()
            var nodes: Map<String, Coordinate>
            var turns = 0
            while (true) {
                val seen = LinkedHashMap<String, Coordinate>(); var changed = false
                var level: List<Edge> = roots.map { Edge(it.group, it.name, it.version, emptySet()) }
                while (level.isNotEmpty()) {
                    val next = LinkedHashMap<String, Pair<Coordinate, Set<String>>>()
                    for (e in level) {
                        val k = "${e.group}:${e.name}"
                        if (provided(k)) continue
                        val v = listOfNotNull(e.version, managed[k], chosen[k]).maxWithOrNull(::compare) ?: throw IOException("Falta a versão de $k")
                        if (chosen.put(k, v) != v && k in seen) changed = true
                        if (k !in seen) { val c = Coordinate(e.group, e.name, v); seen[k] = c; next[k] = c to e.exclusions }
                    }
                    level = all(next.values) { (c, ex) ->
                        val p = pom(c)
                        val out = p.redirect?.let { listOf(Edge(it.group, it.name, it.version, emptySet())) } ?: p.edges
                        out.filter { x -> "${x.group}:${x.name}" !in ex && "${x.group}:*" !in ex && "*:*" !in ex }.map { Edge(it.group, it.name, it.version, it.exclusions + ex) }
                    }.flatten()
                }
                nodes = seen
                if (!changed) break
                if (++turns > 40) throw IOException("As versões das bibliotecas não chegam a acordo")
            }
            return all(nodes.values) { c ->
                val p = pom(c)
                if (p.redirect != null || p.packaging == "pom") null else {
                    val order = if (p.packaging == "aar") listOf("aar", "jar") else listOf("jar", "aar")
                    Artifact(c, order.firstNotNullOfOrNull { file(c, it) } ?: throw IOException("$c não tem .jar nem .aar"))
                }
            }.filterNotNull()
        } finally { pool.shutdownNow() }
    }

    companion object {
        const val GOOGLE = "https://dl.google.com/dl/android/maven2"
        const val CENTRAL = "https://repo.maven.apache.org/maven2"

        /** De um intervalo, como `[1.0,2.0)`, fica o limite de baixo. */
        fun lower(v: String): String = if (v.firstOrNull() in listOf('[', '(')) v.trim('[', ']', '(', ')').split(',').let { it[0].ifBlank { it.last() } }.trim() else v

        private val RANK = listOf("dev", "snapshot", "alpha", "a", "beta", "b", "eap", "m", "milestone", "cr", "rc", "", "ga", "final", "release")
        fun compare(a: String, b: String): Int {
            fun parts(s: String) = Regex("\\d+|[A-Za-z]+").findAll(s).map { it.value.lowercase() }.toList()
            fun rank(s: String) = RANK.indexOf(s).let { if (it < 0) RANK.size else if (it > 11) 11 else it }
            val x = parts(a); val y = parts(b)
            for (i in 0 until maxOf(x.size, y.size)) {
                val p = x.getOrNull(i); val q = y.getOrNull(i)
                val pn = p?.toBigIntegerOrNull() ?: if (p == null && q?.get(0)?.isDigit() == true) java.math.BigInteger.ZERO else null
                val qn = q?.toBigIntegerOrNull() ?: if (q == null && p?.get(0)?.isDigit() == true) java.math.BigInteger.ZERO else null
                val r = when {
                    pn != null && qn != null -> pn.compareTo(qn)
                    pn != null -> 1
                    qn != null -> -1
                    else -> rank(p ?: "").compareTo(rank(q ?: "")).let { if (it == 0 && rank(p ?: "") == RANK.size) p!!.compareTo(q!!) else it }
                }
                if (r != 0) return r
            }
            return 0
        }
    }
}
