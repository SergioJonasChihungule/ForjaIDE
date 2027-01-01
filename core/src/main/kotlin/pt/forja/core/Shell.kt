package pt.forja.core

import java.io.File
import java.io.IOException

class TermRun(val text: String, val color: Int, val bold: Boolean)

/** Texto de terminal: trata `\r`, cores ANSI e ignora as restantes sequências. */
class TermBuffer(private val max: Int = 3000) {
    private class Cell(val c: Char, val color: Int, val bold: Boolean)
    private val done = ArrayList<List<TermRun>>()
    private var line = ArrayList<Cell>()
    private var col = 0
    private var color = -1
    private var bold = false
    private var pending = ""

    fun lines(): List<List<TermRun>> = if (line.isEmpty()) done.toList() else done + listOf(runs(line))
    fun text(): String = lines().joinToString("\n") { l -> l.joinToString("") { it.text } }
    fun clear() { done.clear(); line.clear(); col = 0 }

    fun feed(s0: String) {
        val s = pending + s0
        pending = ""
        var i = 0
        while (i < s.length) {
            when (val c = s[i]) {
                '\n' -> { done.add(runs(line)); if (done.size > max) done.subList(0, done.size - max).clear(); line = ArrayList(); col = 0 }
                '\r' -> col = 0
                '\b' -> if (col > 0) col--
                '\t' -> do put(' ') while (col % 8 != 0)
                '\u001B' -> {
                    val e = escapeEnd(s, i)
                    if (e < 0) { if (s.length - i < 64) pending = s.substring(i); return }
                    if (s[i + 1] == '[' && s[e - 1] == 'm') sgr(s.substring(i + 2, e - 1))
                    if (s[i + 1] == '[' && s[e - 1] == 'K') while (line.size > col) line.removeAt(line.size - 1)
                    i = e; continue
                }
                else -> if (c >= ' ') put(c)
            }
            i++
        }
    }
    private fun put(c: Char) { val x = Cell(c, color, bold); if (col < line.size) line[col] = x else line.add(x); col++ }

    /** Posição a seguir à sequência que começa em [i], ou -1 se ainda não chegou toda. */
    private fun escapeEnd(s: String, i: Int): Int {
        if (i + 1 >= s.length) return -1
        if (s[i + 1] == ']') { for (k in i + 2 until s.length) if (s[k] == '\u0007') return k + 1; return -1 }
        if (s[i + 1] != '[') return i + 2
        for (k in i + 2 until s.length) if (s[k] in '@'..'~') return k + 1
        return -1
    }
    private fun sgr(p: String) {
        for (n in p.split(';').map { it.toIntOrNull() ?: 0 }) when (n) {
            0 -> { color = -1; bold = false }
            1 -> bold = true
            22 -> bold = false
            39 -> color = -1
            in 30..37 -> color = n - 30
            in 90..97 -> color = n - 90
        }
    }
    private fun runs(l: List<Cell>): List<TermRun> {
        val out = ArrayList<TermRun>()
        var i = 0
        while (i < l.size) {
            var j = i
            while (j < l.size && l[j].color == l[i].color && l[j].bold == l[i].bold) j++
            out.add(TermRun(String(CharArray(j - i) { l[i + it].c }), l[i].color, l[i].bold)); i = j
        }
        return out
    }
}

/**
 * Uma shell persistente ligada por pipes. Não há pseudo-terminal: programas de ecrã inteiro como `vi` não funcionam.
 * Depois de cada comando a shell escreve uma marca invisível com o código de saída, o pid e a pasta atual.
 */
class ShellSession(
    private val shell: String, dir: File, env: Map<String, String>,
    private val onText: (String) -> Unit, private val onDone: (code: Int, dir: String) -> Unit, private val onExit: () -> Unit = {}
) {
    private val process = ProcessBuilder(shell).directory(dir).redirectErrorStream(true).apply { environment().putAll(env) }.start()
    private val input = process.outputStream
    @Volatile private var pid = ""

    init {
        Thread({ read() }, "terminal").apply { isDaemon = true }.start()
        write("$MARK\n")
    }

    private fun write(s: String) { try { synchronized(input) { input.write(s.toByteArray()); input.flush() } } catch (_: IOException) { } }
    fun run(command: String) = write("eval '" + command.replace("'", "'\\''") + "'; $MARK\n")
    /** Texto para o programa que está a correr. */
    fun type(text: String) = write(text)
    /** Para o que estiver a correr e os processos que isso abriu, mas não a shell. O `pkill` do Android nem sempre o faz, por isso procuram-se aqui. */
    fun interrupt(signal: String = "INT") {
        val l = children(pid.toIntOrNull() ?: return)
        if (l.isNotEmpty()) try { ProcessBuilder(shell, "-c", "kill -$signal ${l.joinToString(" ")}").start() } catch (_: IOException) { }
    }
    private fun children(of: Int): List<Int> {
        val parents = File("/proc").list().orEmpty().mapNotNull { it.toIntOrNull() }.mapNotNull { p ->
            try { File("/proc/$p/status").useLines { l -> l.firstOrNull { it.startsWith("PPid:") }?.substringAfter(':')?.trim()?.toIntOrNull() }?.let { p to it } } catch (_: IOException) { null }
        }
        val out = ArrayList<Int>(); var level = listOf(of)
        while (level.isNotEmpty()) { level = parents.filter { it.second in level && it.first !in out }.map { it.first }; out += level }
        return out
    }
    fun close() { interrupt(); process.destroy() }

    private fun read() {
        val r = process.inputStream.reader()
        val buf = CharArray(8192)
        var held = ""
        try {
            while (true) {
                val n = r.read(buf)
                if (n < 0) break
                var s = held + String(buf, 0, n)
                held = ""
                while (true) {
                    val a = s.indexOf('\u0001')
                    if (a < 0) { if (s.isNotEmpty()) onText(s); break }
                    if (a > 0) onText(s.substring(0, a))
                    val b = s.indexOf('\u0001', a + 1)
                    if (b < 0) { held = s.substring(a); break }
                    val f = s.substring(a + 1, b).split('\u0002', limit = 3)
                    // a primeira marca é a do arranque: ainda não acabou comando nenhum
                    if (f.size == 3) { val first = pid.isEmpty(); pid = f[1]; if (!first) onDone(f[0].toIntOrNull() ?: 0, f[2]) }
                    s = s.substring(b + 1)
                }
            }
        } catch (_: IOException) { }
        onExit()
    }
    private companion object { const val MARK = "printf '\\001%s\\002%s\\002%s\\001' \"\$?\" \"\$\$\" \"\$PWD\"" }
}
