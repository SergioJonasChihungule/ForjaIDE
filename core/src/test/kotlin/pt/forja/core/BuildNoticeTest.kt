package pt.forja.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildNoticeTest {
    private fun error(n: Int, s: Severity = Severity.ERROR) = Problem("app/src/main/java/a/Main.kt", 0, 1, n, "Falta o nome $n\nsegunda linha", s)

    @Test fun progresso() {
        assertEquals(40, BuildNotice.building("Loja", "A compilar Kotlin", 0.4f).progress)
        assertEquals(100, BuildNotice.installing("Loja", 3f).progress)
        assertEquals(-1, BuildNotice.done("Loja", "Instalado", "").progress)
    }

    @Test fun umErroDizOnde() {
        val n = BuildNotice.failed("Loja", "A compilação falhou", listOf(error(3, Severity.WARNING), error(12)))
        assertEquals("Main.kt:12 Falta o nome 12", n.text)
        assertEquals(listOf("Main.kt:12 Falta o nome 12"), n.lines)
    }

    @Test fun muitosErrosFicamResumidos() {
        val n = BuildNotice.failed("Loja", "A compilação falhou", (1..9).map { error(it) })
        assertTrue(n.text, n.text.startsWith("9 erros. Main.kt:1 "))
        assertEquals(5, n.lines.size); assertEquals("e mais 5", n.lines.last())
    }

    @Test fun semErrosDizOMotivo() {
        assertEquals("Sem memória", BuildNotice.failed("Loja", "Sem memória\nmais", emptyList()).text)
        assertEquals("Toca para ver porquê", BuildNotice.failed("Loja", "A compilação falhou", emptyList()).text)
        assertEquals("Toca para ver porquê", BuildNotice.failed("Loja", "", emptyList()).text)
        assertEquals(300, BuildNotice.failed("Loja", "x".repeat(900), emptyList()).text.length)
    }
}
