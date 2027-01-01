package pt.forja.core

import org.junit.Assert.*
import org.junit.Test

class LogsTest {
    private fun l(t: String, lv: Char, tag: String, msg: String, tid: Int = 4321) = "01-01 12:20:$t  4321  $tid $lv ${tag.padEnd(8)}: $msg"

    @Test fun mensagem() {
        val e = Logs.group(listOf("--------- beginning of main", l("00.123", 'D', "Ecra", "abriu: 1"))).single()
        assertEquals(listOf("12:20:00.123", "D", "Ecra", "abriu: 1"), listOf(e.time, e.level.toString(), e.tag, e.text))
        assertEquals("12:20:00.123 D Ecra: abriu: 1", e.export())
        assertEquals("", Logs.group(listOf("01-01 12:20:00.123  1  1 I A       :")).single().text)
    }
    @Test fun pilhaFicaJunta() {
        val t = Logs.group(listOf(l("01.000", 'E', "Rede", "falhou"), l("01.000", 'E', "Rede", "java.io.IOException: sem rede"), l("01.000", 'E', "Rede", "\tat com.a.B.c(B.kt:7)"), l("01.001", 'E', "Rede", "Caused by: java.lang.Error"), l("01.001", 'E', "Rede", "\t... 3 more"), l("01.001", 'E', "Rede", "outra")))
        assertEquals(listOf(5, 1), t.map { it.lines.size }); assertTrue(t[0].isTrace); assertFalse(t[1].isTrace)
        val f = Logs.group(listOf("FATAL EXCEPTION: main", "Process: com.a, PID: 1", "java.lang.Error: x", "\tat a.b(C.kt:1)").map { l("02.000", 'E', "AndroidRuntime", it) })
        assertEquals(4, f.single().lines.size)
    }
    @Test fun mensagensSeguidasFicamSeparadas() {
        assertEquals(listOf("a", "b"), Logs.group(listOf(l("01.000", 'D', "X", "a"), l("01.000", 'D', "X", "b"))).map { it.text })
        assertEquals(2, Logs.group(listOf(l("01.000", 'D', "X", "a"), l("01.000", 'D', "X", "  b", 9))).size)
    }
    @Test fun repeticoes() {
        val e = Logs.group(List(5) { l("0$it.000", 'I', "X", "igual") } + l("06.000", 'I', "X", "outra"))
        assertEquals(listOf(5, 1), e.map { it.count }); assertEquals("12:20:00.000", e[0].time); assertTrue(e[0].export().endsWith("(×5)"))
    }
    @Test fun arranqueEFalha() {
        val e = Logs.group(listOf("—— com.a arrancou ——", l("01.000", 'D', "X", "a"), "sem cabeçalho", "E java.lang.Error: x", "E \tat com.a.B.c(B.kt:7)", "E ", "—— com.a arrancou ——"))
        assertEquals(listOf(LogEntry.Kind.START, LogEntry.Kind.MESSAGE, LogEntry.Kind.CRASH, LogEntry.Kind.START), e.map { it.kind })
        assertEquals("com.a arrancou", e[0].text); assertEquals("a\nsem cabeçalho", e[1].text); assertEquals(2, e[2].lines.size)
    }
    @Test fun ruido() {
        val all = Logs.group(listOf(
            l("01.000", 'I', "ViewRootImpl@6c1[MainActivity]", "setView"), l("01.000", 'D', "InsetsController", "state=InsetsState: {mDisplayFrame=Rect(0, 0 - 1080, 2400)}"), l("01.000", 'I', "VRI[MainActivity]@6c1", "x"),
            l("01.000", 'W', "xemplo.minhaapp", "Accessing hidden method"), l("01.000", 'D', "com.exemplo.minhaapp", "meu"), l("01.000", 'E', "OpenGLRenderer", "grave"), l("01.000", 'I', "Choreographer", "Skipped 60 frames!"), l("01.000", 'W', "Ecra", "cuidado")))
        val v = Logs.view(all, pkg = "com.exemplo.minhaapp")
        assertEquals(4, v.noise); assertEquals(listOf("meu", "grave", "Skipped 60 frames!", "cuidado"), v.shown.map { it.text }); assertEquals(1, v.warnings); assertEquals(1, v.errors)
        assertEquals(8, Logs.view(all, noise = true).shown.size)
        assertEquals(listOf("grave"), Logs.view(all, 'E').shown.map { it.text })
        assertEquals(listOf("cuidado"), Logs.view(all, query = "ecra").shown.map { it.text })
        assertEquals(1, Logs.view(all, muted = setOf("Ecra")).muted)
    }
}
