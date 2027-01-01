package pt.forja.core

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Texto seguido com o mesmo aspeto. As cores vão de 0 a 7; -1 é a normal. */
class TermRun(val text: String, val color: Int, val bold: Boolean, val back: Int = -1, val inverse: Boolean = false)

/** Cores e estilo com que se escreve a seguir. */
internal data class Pen(val color: Int = -1, val bold: Boolean = false, val back: Int = -1, val inverse: Boolean = false) {
    fun sgr(l: List<Int>): Pen {
        var p = this; var i = 0
        while (i < l.size) {
            when (val n = l[i]) {
                0 -> p = Pen()
                1 -> p = p.copy(bold = true)
                22 -> p = p.copy(bold = false)
                7 -> p = p.copy(inverse = true)
                27 -> p = p.copy(inverse = false)
                39 -> p = p.copy(color = -1)
                49 -> p = p.copy(back = -1)
                in 30..37 -> p = p.copy(color = n - 30)
                in 90..97 -> p = p.copy(color = n - 90)
                in 40..47 -> p = p.copy(back = n - 40)
                in 100..107 -> p = p.copy(back = n - 100)
                38, 48 -> {
                    // 38;5;N é uma cor de 256 e 38;2;R;G;B uma qualquer: fica a mais parecida das 8
                    val c = if (l.getOrNull(i + 1) == 5) { i += 2; near(l.getOrElse(i) { 0 }) } else if (l.getOrNull(i + 1) == 2) { i += 4; near(l.getOrElse(i - 2) { 0 }, l.getOrElse(i - 1) { 0 }, l.getOrElse(i) { 0 }) } else -1
                    p = if (n == 38) p.copy(color = c) else p.copy(back = c)
                }
            }
            i++
        }
        return p
    }
    private fun near(n: Int): Int = when { n < 16 -> n % 8; n >= 232 -> if (n < 244) 0 else 7; else -> (n - 16).let { near(it / 36 * 51, it / 6 % 6 * 51, it % 6 * 51) } }
    private fun near(r: Int, g: Int, b: Int) = (if (r > 110) 1 else 0) + (if (g > 110) 2 else 0) + if (b > 110) 4 else 0
}
internal class Glyph(val c: Char, val pen: Pen)

private fun runs(l: List<Glyph>): List<TermRun> {
    val out = ArrayList<TermRun>()
    var i = 0
    while (i < l.size) {
        var j = i
        while (j < l.size && l[j].pen == l[i].pen) j++
        val p = l[i].pen
        out.add(TermRun(String(CharArray(j - i) { l[i + it].c }), p.color, p.bold, p.back, p.inverse)); i = j
    }
    return out
}

/**
 * O ecrã de um programa que escreve onde quer, como o `vi` ou o `top`. Linhas e colunas contam a partir de 0.
 * [alt]: o programa pediu um ecrã só para ele, que desaparece quando acaba.
 */
class TermScreen(cols: Int, rows: Int, val alt: Boolean) {
    var cols = cols; private set
    var rows = rows; private set
    private val blank = Glyph(' ', Pen())
    private var grid = Array(rows) { Array(cols) { blank } }
    var row = 0; private set
    var col = 0; private set
    var cursor = true; internal set
    /** As setas passam a enviar outra sequência. */
    var appKeys = false; internal set
    private var wrap = true; private var late = false
    private var top = 0; private var bottom = rows - 1
    private var saved = 0 to 0

    fun lines(): List<List<TermRun>> = grid.map { runs(it.asList()) }
    fun text(): String = grid.joinToString("\n") { r -> String(CharArray(cols) { r[it].c }).trimEnd() }
    /** O que tem para mostrar, sem as linhas vazias do fim. */
    internal fun content(): List<List<TermRun>> = grid.dropLastWhile { r -> r.all { it.c == ' ' } }.map { r -> runs(r.asList().dropLastWhile { it.c == ' ' }) }

    fun resize(c: Int, r: Int) {
        if (c == cols && r == rows || c < 1 || r < 1) return
        // com menos linhas, perdem-se as de cima e o cursor continua à vista
        val cut = maxOf(0, row - r + 1)
        grid = Array(r) { y -> Array(c) { x -> grid.getOrNull(y + cut)?.getOrNull(x) ?: blank } }
        cols = c; rows = r; top = 0; bottom = r - 1; row = (row - cut).coerceIn(0, r - 1); col = col.coerceIn(0, c - 1); late = false
    }
    internal fun put(c: Char, pen: Pen) {
        if (late && wrap) { col = 0; down() }
        late = false
        grid[row][col] = Glyph(c, pen)
        if (col < cols - 1) col++ else late = true
    }
    private fun move(r: Int, c: Int) { row = r.coerceIn(0, rows - 1); col = c.coerceIn(0, cols - 1); late = false }
    internal fun home() = move(row, 0)
    internal fun back() = move(row, col - 1)
    internal fun tab() = move(row, (col / 8 + 1) * 8)
    internal fun down() { late = false; if (row == bottom) scroll(top, 1) else if (row < rows - 1) row++ }
    internal fun up() { late = false; if (row == top) scroll(top, -1) else if (row > 0) row-- }
    internal fun save() { saved = row to col }
    internal fun restore() = move(saved.first, saved.second)
    /** Sobe [n] linhas a zona entre [from] e o fundo; negativo desce. */
    private fun scroll(from: Int, n: Int) {
        if (from > bottom) return
        val k = n.coerceIn(-(bottom - from + 1), bottom - from + 1)
        val old = grid.copyOf()
        for (y in from..bottom) grid[y] = (y + k).let { if (it in from..bottom) old[it] else Array(cols) { blank } }
    }
    private fun wipe(r: Int, a: Int, b: Int) { for (x in a.coerceAtLeast(0)..b.coerceAtMost(cols - 1)) grid[r][x] = blank }
    private fun shift(n: Int) { val l = grid[row]; val old = l.copyOf(); for (x in col until cols) l[x] = (x + n).let { if (it in col until cols) old[it] else blank } }

    internal fun csi(p: List<Int>, private: Boolean, end: Char) {
        fun n(i: Int = 0) = p.getOrElse(i) { 0 }.coerceIn(1, 9999)
        when (end) {
            'H', 'f' -> move(n() - 1, n(1) - 1)
            'A' -> move(row - n(), col); 'B', 'e' -> move(row + n(), col); 'C', 'a' -> move(row, col + n()); 'D' -> move(row, col - n())
            'E' -> move(row + n(), 0); 'F' -> move(row - n(), 0); 'G', '`' -> move(row, n() - 1); 'd' -> move(n() - 1, col)
            'J' -> when (p.getOrElse(0) { 0 }) { 0 -> { wipe(row, col, cols); for (y in row + 1 until rows) wipe(y, 0, cols) }; 1 -> { for (y in 0 until row) wipe(y, 0, cols); wipe(row, 0, col) }; else -> for (y in 0 until rows) wipe(y, 0, cols) }
            'K' -> when (p.getOrElse(0) { 0 }) { 0 -> wipe(row, col, cols); 1 -> wipe(row, 0, col); else -> wipe(row, 0, cols) }
            'X' -> wipe(row, col, col + n() - 1)
            'P' -> shift(n()); '@' -> shift(-n())
            'L' -> if (row in top..bottom) scroll(row, -n()); 'M' -> if (row in top..bottom) scroll(row, n())
            'S' -> scroll(top, n()); 'T' -> scroll(top, -n())
            'r' -> if (!private) { val a = n() - 1; val b = (if (p.getOrElse(1) { 0 } == 0) rows else n(1)).coerceAtMost(rows) - 1; if (a < b) { top = a; bottom = b } else { top = 0; bottom = rows - 1 }; move(0, 0) }
            's' -> if (!private) save(); 'u' -> if (!private) restore()
            'h', 'l' -> if (private) for (x in p) when (x) { 1 -> appKeys = end == 'h'; 7 -> wrap = end == 'h'; 25 -> cursor = end == 'h' }
        }
    }
}

/**
 * O que o terminal mostra. Normalmente são linhas seguidas, sem largura fixa, com `\r` e cores ANSI.
 * Quando um programa põe o cursor num sítio do ecrã, passa a haver [screen], até ele acabar.
 */
class TermBuffer(private val max: Int = 3000, private val reply: (String) -> Unit = {}) {
    private val done = ArrayList<List<TermRun>>()
    private var line = ArrayList<Glyph>()
    private var col = 0
    private var pen = Pen()
    private var pending = ""
    private var cols = 80; private var rows = 24
    var screen: TermScreen? = null; private set

    fun lines(): List<List<TermRun>> = if (line.isEmpty()) done.toList() else done + listOf(runs(line))
    fun text(): String = lines().joinToString("\n") { l -> l.joinToString("") { it.text } }
    fun clear() { done.clear(); line.clear(); col = 0 }
    fun resize(c: Int, r: Int) { cols = c; rows = r; screen?.resize(c, r) }
    /** O programa acabou. O último ecrã fica à vista, a não ser que fosse só dele. */
    fun finish() {
        leave(); pending = ""; pen = Pen()
    }
    private fun leave() { val s = screen ?: return; screen = null; if (!s.alt) { s.content().forEach { add(it) } } }
    private fun enter(alt: Boolean): TermScreen {
        screen?.let { if (it.alt || !alt) return it }
        leave()
        if (line.isNotEmpty()) { add(runs(line)); line = ArrayList(); col = 0 }
        return TermScreen(cols, rows, alt).also { screen = it }
    }
    private fun add(l: List<TermRun>) { done.add(l); if (done.size > max) done.subList(0, done.size - max).clear() }

    fun feed(s0: String) {
        val s = pending + s0
        pending = ""
        var i = 0
        while (i < s.length) {
            val g = screen
            when (val c = s[i]) {
                '\n' -> if (g != null) g.down() else { add(runs(line)); line = ArrayList(); col = 0 }
                '\r' -> if (g != null) g.home() else col = 0
                '\b' -> if (g != null) g.back() else if (col > 0) col--
                '\t' -> if (g != null) g.tab() else do put(' ') while (col % 8 != 0)
                '\u001B' -> {
                    val e = escapeEnd(s, i)
                    // por acabar: espera pelo resto, mas não para sempre
                    if (e < 0) { if (s.length - i < 4096) pending = s.substring(i); return }
                    escape(s, i, e); i = e; continue
                }
                else -> if (c >= ' ' && c != '\u007F') { if (g != null) g.put(c, pen) else put(c) }
            }
            i++
        }
    }
    private fun put(c: Char) { val x = Glyph(c, pen); if (col < line.size) line[col] = x else line.add(x); col++ }

    private fun escape(s: String, a: Int, e: Int) {
        val g = screen
        if (s[a + 1] != '[') { when (s[a + 1]) { '7' -> g?.save(); '8' -> g?.restore(); 'D' -> g?.down(); 'M' -> g?.up(); 'E' -> g?.let { it.home(); it.down() }; 'c' -> pen = Pen() }; return }
        val body = s.substring(a + 2, e - 1); val end = s[e - 1]
        val private = body.startsWith("?")
        if (body.isNotEmpty() && body[0] in "<=>") return
        val p = body.trimStart('?').takeWhile { it.isDigit() || it in ";:" }.split(';', ':').map { it.toIntOrNull() ?: 0 }
        when {
            end == 'm' -> pen = pen.sgr(p)
            private && (end == 'h' || end == 'l') && p.any { it == 1049 || it == 1047 || it == 47 } -> if (end == 'h') enter(true) else if (g?.alt == true) leave()
            !private && (end == 'H' || end == 'f' || end == 'r') && g == null -> enter(false).csi(p, false, end)
            end == 'n' -> if (p[0] == 6) reply("\u001B[${(g?.row ?: 0) + 1};${(g?.col ?: col) + 1}R") else if (p[0] == 5) reply("\u001B[0n")
            end == 'c' && !private -> reply("\u001B[?6c")
            g != null -> g.csi(p, private, end)
            end == 'K' -> if (p[0] == 2) line.indices.forEach { line[it] = Glyph(' ', Pen()) } else if (p[0] == 0) while (line.size > col) line.removeAt(line.size - 1)
        }
    }

    /** Posição a seguir à sequência que começa em [i], ou -1 se ainda não chegou toda. */
    private fun escapeEnd(s: String, i: Int): Int {
        if (i + 1 >= s.length) return -1
        when (s[i + 1]) {
            // título da janela e afins: acabam em BEL ou ESC \
            ']', 'P', '_', '^' -> { for (k in i + 2 until s.length) { if (s[k] == '\u0007') return k + 1; if (s[k] == '\\' && s[k - 1] == '\u001B') return k + 1 }; return -1 }
            '(', ')', '*', '+', '#', ' ', '%' -> return if (i + 2 < s.length) i + 3 else -1
            '[' -> { for (k in i + 2 until s.length) if (s[k] in '@'..'~') return k + 1; return -1 }
            else -> return i + 2
        }
    }
}

/** A ligação a uma shell: por onde entram os comandos, por onde se escreve para o programa e por onde sai o texto. */
interface ShellLink {
    val commands: OutputStream
    val keys: OutputStream
    val output: InputStream
    /** É um terminal a sério: os programas leem de `/dev/tty` e podem ocupar o ecrã inteiro. */
    val tty: Boolean
    fun resize(cols: Int, rows: Int) {}
    /** Volta ao modo normal depois de um programa acabar. */
    fun reset() {}
    fun close()
    /** A shell acabou e já não há nada para ler. */
    fun ended() {}
}

/** Sem pseudo-terminal: tudo por tubos. O `vi` e o `top` não funcionam. */
class PipeLink(shell: String, dir: File, env: Map<String, String>) : ShellLink {
    private val process = ProcessBuilder(shell).directory(dir).redirectErrorStream(true).apply { environment().putAll(env) }.start()
    override val commands: OutputStream get() = process.outputStream
    override val keys: OutputStream get() = process.outputStream
    override val output: InputStream get() = process.inputStream
    override val tty = false
    override fun close() = process.destroy()
}

/**
 * Uma shell persistente. Os comandos entram sempre por um tubo, para ela não fazer eco; num [ShellLink.tty] cada comando lê do terminal.
 * Depois de cada comando a shell escreve uma marca invisível com o código de saída, o pid e a pasta atual.
 */
class ShellSession(
    private val shell: String, dir: File, env: Map<String, String>,
    private val onText: (String) -> Unit, private val onDone: (code: Int, dir: String) -> Unit, private val onExit: () -> Unit = {},
    private val link: ShellLink = PipeLink(shell, dir, env)
) {
    val tty get() = link.tty
    @Volatile private var pid = ""

    init {
        Thread({ read() }, "terminal").apply { isDaemon = true }.start()
        // o CTRL+C é para o programa, não para a shell; CTRL+Z deixava-a parada sem forma de voltar
        write(link.commands, (if (link.tty) "trap : INT QUIT; trap '' TSTP TTIN TTOU; " else "") + "$MARK\n")
    }

    private fun write(o: OutputStream, s: String) { try { synchronized(o) { o.write(s.toByteArray()); o.flush() } } catch (_: IOException) { } }
    fun run(command: String) = write(link.commands, "eval '" + command.replace("'", "'\\''") + "'${if (link.tty) " </dev/tty" else ""}; $MARK\n")
    /** Texto para o programa que está a correr. */
    fun type(text: String) = write(link.keys, text)
    fun resize(cols: Int, rows: Int) = link.resize(cols, rows)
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
    fun close() { interrupt(); link.close() }

    private fun read() {
        val r = link.output.reader()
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
                    if (f.size == 3) { val first = pid.isEmpty(); pid = f[1]; if (!first) { link.reset(); onDone(f[0].toIntOrNull() ?: 0, f[2]) } }
                    s = s.substring(b + 1)
                }
            }
        } catch (_: IOException) { }
        link.ended(); onExit()
    }
    private companion object { const val MARK = "printf '\\001%s\\002%s\\002%s\\001' \"\$?\" \"\$\$\" \"\$PWD\"" }
}
