package pt.forja.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SessionTest {
    @Test fun voltaIgual() {
        val root = File.createTempFile("sessao", "").apply { delete(); mkdirs() }
        try {
            assertEquals(emptyList<Session.Tab>(), Session.read(root))
            val l = listOf(Session.Tab("app/src/Main.kt", 12, false), Session.Tab("notas com espaços.txt", 0, true))
            Session.write(root, l); assertEquals(l, Session.read(root))
        } finally { root.deleteRecursively() }
    }

    @Test fun linhasEstragadasNaoImpedemDeAbrir() {
        assertEquals(listOf(Session.Tab("a.kt", 3, true)), Session.decode("* 3 a.kt\n- x b.kt\n- -1 c.kt\n- 2\n- 0 ../fora.kt\n- 0 /etc/hosts\n- 9 a.kt\n\n"))
    }

    @Test fun comMuitosFicaSempreOAtivo() {
        val l = Session.decode(Session.encode((1..50).map { Session.Tab("$it.kt", 0, it == 1) }))
        assertEquals(20, l.size); assertTrue(l.first() == Session.Tab("1.kt", 0, true)); assertEquals("50.kt", l.last().path)
    }
}
