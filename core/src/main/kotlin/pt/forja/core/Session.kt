package pt.forja.core

import java.io.File

/** Os ficheiros abertos num projeto, para voltarem quando ele for aberto outra vez. Fica em `.forja`, fora do Git. */
object Session {
    /** [at] é a posição do cursor. */
    data class Tab(val path: String, val at: Int, val active: Boolean)

    private const val MAX = 20
    private fun file(root: File) = File(root, ".forja/abertos.txt")

    fun encode(l: List<Tab>): String {
        // com ficheiros a mais ficam os últimos, e sempre o que está à vista
        val last = l.takeLast(MAX)
        val keep = if (l.size <= MAX || last.any { it.active }) last else listOfNotNull(l.firstOrNull { it.active }) + last.drop(1)
        return keep.filter { '\n' !in it.path }.joinToString("") { "${if (it.active) "*" else "-"} ${it.at} ${it.path}\n" }
    }

    /** Uma linha estragada é ignorada: perder um separador não pode impedir o projeto de abrir. */
    fun decode(s: String): List<Tab> = s.lines().mapNotNull { x ->
        val p = x.split(' ', limit = 3)
        val at = p.getOrNull(1)?.toIntOrNull()
        if (p.size < 3 || at == null || at < 0 || p[2].isEmpty() || p[2].startsWith("/") || ".." in p[2].split('/')) null else Tab(p[2], at, p[0] == "*")
    }.distinctBy { it.path }.take(MAX)

    fun read(root: File): List<Tab> = try { decode(file(root).readText()) } catch (_: java.io.IOException) { emptyList() }
    fun write(root: File, l: List<Tab>) { file(root).let { it.parentFile!!.mkdirs(); it.writeText(encode(l)) } }
}
