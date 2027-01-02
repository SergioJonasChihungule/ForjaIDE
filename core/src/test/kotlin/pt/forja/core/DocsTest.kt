package pt.forja.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocsTest {
    private fun DocBlock.show() = "$kind $text"

    @Test fun lerKDoc() {
        val t = Docs.clean("""
            /**
             * Uma coluna, com os [itens][Item] em **lista**.
             * Continua aqui.
             *
             * # Uso
             * - primeiro
             *   ainda o primeiro
             * - segundo
             *
             * ```
             * @Composable
             * fun A() {
             *     B()
             * }
             * ```
             *
             * @sample a.b.Exemplo
             * @param modifier o [Modifier] a usar,
             * em duas linhas
             * @param content - o que vai dentro
             * @return nada
             * @throws IllegalStateException se correr mal
             * @see androidx.compose.Row
             */""".trimIndent())
        val d = Docs.parse(t)
        assertEquals(listOf("TEXT Uma coluna, com os [itens][Item] em **lista**. Continua aqui.", "HEAD Uso", "ITEM primeiro ainda o primeiro", "ITEM segundo", "CODE @Composable\nfun A() {\n    B()\n}"), d.about.map { it.show() })
        assertEquals(listOf("modifier" to "o [Modifier] a usar, em duas linhas", "content" to "o que vai dentro"), d.params)
        assertEquals("nada", d.returns); assertEquals(listOf("IllegalStateException" to "se correr mal"), d.throws); assertEquals(listOf("androidx.compose.Row"), d.see)
        assertEquals("o que vai dentro", Docs.property(t, "content")); assertEquals(null, Docs.property(t, "outro"))
        assertEquals("Curta", Docs.clean("/** Curta */")); assertTrue(Docs.parse("").empty)
    }

    @Test fun partesDaLinha() {
        val l = Docs.inline("Usa `a * b * c` e **isto**, com [Modifier.padding], [um texto](https://a.pt/x) ou [outro][a.B]. Não 2 * 3 * 4 nem a_b_c, *sim*.")
        assertEquals(listOf("a * b * c", "Modifier.padding".substringAfterLast('.'), "outro"), l.filter { it.code }.map { it.text })
        assertEquals(listOf("isto"), l.filter { it.bold }.map { it.text }); assertEquals(listOf("sim"), l.filter { it.italic }.map { it.text })
        assertEquals("https://a.pt/x", l.single { it.link != null }.link)
        assertEquals("Usa a * b * c e isto, com padding, um texto ou outro. Não 2 * 3 * 4 nem a_b_c, sim.", l.joinToString("") { it.text })
    }

    @Test fun lerJavadoc() {
        val d = Docs.parse(Docs.fromJava(Docs.clean("""
            /**
             * Send a {@link #DEBUG} log message &amp; more, see {@link android.view.View#setTag(int, Object) the tag} or {@link android.view.View#setTag(int, Object)}.
             * <p>Second <b>bold</b> for {@code Map<String, {a}>} &lt;x&gt;.
             * <ul>
             * <li>one
             * <li>two</li>
             * </ul>
             * <pre class="prettyprint">
             * if (a &lt; b) {
             *     c();
             * }</pre>
             * See <a href="https://developer.android.com/a">the guide</a>.
             * @param tag Used to identify the source. This value may be {@code null}.
             * @return A positive value
             */""".trimIndent())))
        assertEquals(listOf(
            "TEXT Send a `DEBUG` log message & more, see `the tag` or `View.setTag()`.", "TEXT Second **bold** for `Map<String, {a}>` <x>.", "ITEM one", "ITEM two",
            "CODE if (a < b) {\n    c();\n}", "TEXT See [the guide](https://developer.android.com/a)."
        ), d.about.map { it.show() })
        assertEquals(listOf("tag" to "Used to identify the source. This value may be `null`."), d.params); assertEquals("A positive value", d.returns)
    }

    @Test fun encurtar() {
        val t = (1..50).joinToString("\n\n") { "Parágrafo $it." } + "\n@param a o primeiro"
        val s = Docs.shorten(t, 100); assertTrue(s, s.length < 160 && s.endsWith("…\n\n@param a o primeiro") && s.startsWith("Parágrafo 1."))
        assertEquals("curto", Docs.shorten("curto", 100))
    }

    @Test fun ondeHaUmaFuncao() {
        fun at(s: String): String? { val i = s.indexOf('|'); val t = s.removeRange(i, i + 1); return Docs.functionAt(t, i)?.let { t.substring(it.first, it.last + 1) } }
        for ((s, w) in listOf("  Co|lumn(a)" to "Column", "Column| { }" to "Column", "|Column{ }" to "Column", "a.pad|ding(1)" to "padding", "remember<List<Int>> { }\nmuta|bleStateOf<(Int) -> Unit>(x)" to "mutableStateOf", "fun Sau|dar() {" to "Saudar", "fun <T> List<T>.ulti|mo() = 1" to "ultimo", "a.map(::dob|ro)" to "dobro", "\"\${so|ma(1)} x\"" to "soma", "class A : Ba|se() {" to "Base"))
            assertEquals(s, w, at(s))
        for (s in listOf("val no|me = 1", "no|me = 2", "class Pes|soa(val a: Int)", "class A : Ba|se {", "fun f(): In|t {", "import a.b.Col|umn", "// Col|umn(a)", "\"Col|umn(a)\"", "\"\${a} Col|umn(a)\"", "i|f (a) b", "1|2", "a, | b", "object Coi|sa {"))
            assertEquals(s, null, at(s))
    }
}
