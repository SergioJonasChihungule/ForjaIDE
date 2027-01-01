package pt.forja.core

import org.junit.Assert.assertEquals
import org.junit.Test

class UnderlineTest {
    private fun parts(s: String, a: Int, b: Int) = Editing.underlines(s, a, b).map { (x, y) -> s.substring(x, y) }

    @Test fun numaLinha() = assertEquals(listOf("nome"), parts("val n = nome\n", 8, 12))

    @Test fun variasLinhasSemAIndentacao() {
        val s = "a(\n    b,\n\n    c  \n)"
        assertEquals(listOf("a(", "b,", "c", ")"), parts(s, 0, s.length))
    }

    @Test fun semNadaVisivelMarcaOPonto() {
        assertEquals(listOf(4 to 4), Editing.underlines("a(b\n", 4, 4))
        assertEquals(listOf(3 to 3), Editing.underlines("a(b\n", 3, 4))
        assertEquals(listOf(0 to 0), Editing.underlines("", 0, 1))
    }

    /** Com o texto a mudar, um problema pode trazer posições que já não existem. */
    @Test fun posicoesForaDoTexto() {
        assertEquals(listOf(3 to 3), Editing.underlines("abc", 10, 20))
        assertEquals(listOf("bc"), parts("abc", 1, 99))
        assertEquals(listOf(2 to 2), Editing.underlines("abc", 2, 1))
    }
}
