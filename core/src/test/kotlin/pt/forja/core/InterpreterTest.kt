package pt.forja.core

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class InterpreterTest {
    private fun interp(src: String, cfg: PreviewConfig = PreviewConfig()): Interpreter {
        val f = Parser(src, "A.kt").parseFile()
        assertEquals(f.errors.joinToString { "${it.message} @${Editing.lineOf(src, it.pos)}" }, 0, f.errors.size)
        return Interpreter(listOf(f), cfg)
    }
    private fun List<UiNode>.all(): List<UiNode> = ArrayList<UiNode>().also { l -> forEach { n -> n.walk { x, _ -> l.add(x) } } }
    private fun List<UiNode>.texts() = all().filter { it.name == "Text" }.map { it.args["text"].toString() }
    /** Avalia instruções e devolve os textos emitidos por `Text(...)`. */
    private fun run(body: String, decls: String = "") = interp("$decls\n@Composable fun T() {\n$body\n}").compose("T").texts()

    @Test fun contador() {
        val i = interp("""
            @Composable fun C() {
                var n by remember { mutableStateOf(0) }
                Column(Modifier.padding(8.dp)) {
                    Text("n=${'$'}n")
                    Button(onClick = { n++ }) { Text("mais") }
                }
            }""")
        var t = i.compose("C")
        assertEquals(listOf("n=0", "mais"), t.texts())
        repeat(3) { i.event(t.all().first { it.name == "Button" }.args["onClick"]); t = i.compose("C") }
        assertEquals("n=3", t.texts()[0])
        assertEquals(listOf(Rec("padding", listOf(null to Dp(8f)))), (t[0].args["modifier"] as ModV).ops)
    }

    @Test fun estadoPorElementoEDesaparecimento() {
        val i = interp("""
            @Composable fun Cel(k: Int) { var on by remember { mutableStateOf(false) }; Switch(checked = on, onCheckedChange = { on = it }); Text("${'$'}k ${'$'}on") }
            @Composable fun L() { var show by remember { mutableStateOf(true) }
                Button({ show = !show }) { }
                if (show) for (k in 0 until 3) Cel(k) }""")
        var t = i.compose("L")
        i.event(t.all().filter { it.name == "Switch" }[1].args["onCheckedChange"], true)
        t = i.compose("L"); assertEquals(listOf("0 false", "1 true", "2 false"), t.texts())
        i.event(t.all().first { it.name == "Button" }.args["onClick"]); t = i.compose("L"); assertTrue(t.texts().isEmpty())
        i.event(t.all().first { it.name == "Button" }.args["onClick"]); assertEquals(listOf("0 false", "1 false", "2 false"), i.compose("L").texts())
    }

    @Test fun linguagem() {
        assertEquals(listOf("7"), run("Text(\"\${1 + 2 * 3}\")"))
        assertEquals(listOf("3 1", "2.5"), run("Text(\"\${10 / 3} \${10 % 3}\"); Text(\"\${5 / 2f}\")"))
        assertEquals(listOf("b"), run("val x = 5\nText(when { x < 3 -> \"a\"; x in 4..6 -> \"b\"; else -> \"c\" })"))
        assertEquals(listOf("2,4,6"), run("Text(listOf(1, 2, 3).map { it * 2 }.joinToString(\",\"))"))
        assertEquals(listOf("Ana 30", "Rui 20"), run("listOf(P(\"Rui\", 20), P(\"Ana\", 30)).sortedByDescending { it.age }.forEach { (n, a) -> Text(\"\$n \$a\") }", "data class P(val name: String, val age: Int)"))
        assertEquals(listOf("P(name=x, age=2)", "true"), run("val p = P(\"x\", 1)\nText(p.copy(age = 2).toString()); Text(\"\${p == P(\"x\", 1)}\")", "data class P(val name: String, val age: Int)"))
        assertEquals(listOf("vazio"), run("val s: String? = null\nText(s?.uppercase() ?: \"vazio\")"))
        assertEquals(listOf("6"), run("var t = 0\nfor (i in 1..10) { if (i == 4) break; t += i }\nText(\"\$t\")"))
        assertEquals(listOf("20"), run("Text(\"\${f(4)}\")", "fun f(n: Int): Int { if (n <= 0) return 0; listOf(1).forEach { if (it == 5) return 9 }; return n * 5 }"))
        assertEquals(listOf("1.50 €"), run("Text(\"%.2f €\".format(1.5).replace(\",\", \".\"))"))
        assertEquals(listOf("apanhado"), run("try { \"x\".toInt() } catch (e: NumberFormatException) { Text(\"apanhado\") }"))
        assertEquals(listOf("ABC"), run("Text(\"abc\".grande())", "fun String.grande() = uppercase()"))
        assertEquals(listOf("a", "c"), run("for (x in listOf(\"a\", \"b\", \"c\")) { if (x == \"b\") continue\nText(x) }"))
    }

    @Test fun classes() {
        val d = """
            sealed interface R { data class Ok(val v: Int) : R; data object Load : R; class Err(val m: String) : R }
            enum class Cor(val nome: String) { A("azul"), B("bege"); fun max() = nome.uppercase() }
            object Conf { const val X = 4; fun dobro() = X * 2 }
            open class Base(val a: Int) { open fun f() = "base${'$'}a" }
            class Filha : Base(7) { override fun f() = "filha${'$'}a" ; companion object { val Z = 9 } }
            fun desc(r: R) = when (r) { is R.Ok -> "ok ${'$'}{r.v}"; R.Load -> "load"; is R.Err -> r.m }
        """
        assertEquals(listOf("ok 3", "load", "e"), run("Text(desc(R.Ok(3))); Text(desc(R.Load)); Text(desc(R.Err(\"e\")))", d))
        assertEquals(listOf("azul,bege", "BEGE", "1"), run("Text(Cor.entries.joinToString(\",\") { it.nome }); Text(Cor.B.max()); Text(\"\${Cor.valueOf(\"B\").ordinal}\")", d))
        assertEquals(listOf("8", "filha7", "9"), run("Text(\"\${Conf.dobro()}\"); Text(Filha().f()); Text(\"\${Filha.Z}\")", d))
    }

    @Test fun viewModelComFluxo() {
        val i = interp("""
            data class S(val n: Int = 0, val l: List<String> = emptyList())
            class Vm : ViewModel() { private val _s = MutableStateFlow(S()); val s: StateFlow<S> = _s.asStateFlow()
                fun add() { _s.update { it.copy(n = it.n + 1, l = it.l + "x${'$'}{it.n}") } } }
            @Composable fun V(vm: Vm = viewModel()) { val s by vm.s.collectAsState(); Text(s.l.joinToString()); Button(onClick = vm::add) {} }""")
        val t = i.compose("V")
        i.event(t[1].args["onClick"]); i.event(t[1].args["onClick"])
        assertEquals(listOf("x0, x1"), i.compose("V").texts())
    }

    @Test fun derivadoEConteudo() {
        val i = interp("""
            @Composable fun Cartao(titulo: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) { Card(modifier) { Text(titulo); content() } }
            @Composable fun V() { var a by remember { mutableStateOf("") }; val ok by remember { derivedStateOf { a.length > 2 } }
                Cartao("T", Modifier.fillMaxWidth()) { TextField(a, { a = it }); Text("${'$'}ok") } }""")
        val t = i.compose("V")
        assertEquals(listOf("T", "false"), t.texts())
        i.event(t.all().first { it.name == "TextField" }.args["onValueChange"], "abcd")
        assertEquals(listOf("T", "true"), i.compose("V").texts())
    }

    @Test fun errosTemLocalizacao() {
        fun e(b: String): InterpError = try { run(b); throw AssertionError("devia falhar") } catch (x: InterpError) { x }
        assertTrue(e("while (true) { }").message!!.contains("ciclo infinito"))
        assertTrue(e("Text(naoExiste)").message!!.contains("naoExiste"))
        assertTrue(e("Text(\"\${listOf(1)[4]}\")").message!!.contains("limites"))
        try { interp("fun r(n: Int): Int = r(n + 1)\n@Composable fun T() { Text(\"\${r(1)}\") }").compose("T"); fail() } catch (x: InterpError) { assertTrue(x.message!!.contains("Recurs")) }
    }

    @Test fun elseDoWhenDepoisDeUmIf() {
        assertEquals(listOf("3"), interp("fun f(k: String): Int {\n    var r = 0\n    when (k) {\n        \"a\" -> if (r > 0) r = 1 else if (r < 0) r = 2\n        else -> r = 3\n    }\n    return r\n}\n@Composable fun T() { Text(\"${'$'}{f(\"b\")}\") }").compose("T").texts())
    }

    @Test fun descobrePreviews() {
        val p = interp("@Preview(name = \"Escuro\", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)\n@Preview(widthDp = 200)\n@Composable fun P() { Text(\"\") }").previews()
        assertEquals(listOf("Escuro", "P"), p.map { it.title }); assertEquals(true, p[0].dark); assertEquals(200, p[1].widthDp)
    }

    @Test fun recursos() {
        assertEquals(listOf("Olá Ana"), interp("@Composable fun T() { Text(stringResource(R.string.oi, \"Ana\")) }", PreviewConfig(strings = mapOf("oi" to "Olá %1\$s"))).compose("T").texts())
    }

    @Test fun canvas() {
        val i = interp("@Composable fun T() { Canvas(Modifier.size(9.dp)) { drawCircle(Color.Red, radius = size.minDimension / 2); drawLine(Color.Blue, Offset(0f, 0f), Offset(size.width, 1f)) } }")
        val c = i.draw(i.compose("T")[0].args["onDraw"] ?: error("sem onDraw"), 100f, 50f, 1f)
        assertEquals(listOf("drawCircle", "drawLine"), c.map { it.name }); assertEquals(25f, c[0]["radius"])
        assertEquals(100f, (c[1].pos(2) as Rec)["x"])
    }

    @Test fun modelosDeProjeto() {
        val dir = Files.createTempDirectory("forja").toFile()
        for (t in Templates.ALL) {
            val p = Templates.create(dir, "Ação & ${t.id}", "com.exemplo.app", t.id)
            val ix = ProjectIndex(); val fs = p.texts(); ix.update(fs)
            fs.forEach { (f, s) -> assertEquals("$f: " + ix.problems(f, s).joinToString { "${it.line} ${it.message}" }, 0, ix.problems(f, s).size) }
            // a galeria desenha isto antes de haver projeto; sem Compose é uma amostra
            val g = ProjectIndex().also { it.update(Templates.sample(t)) }.files()
            val s = Interpreter(g, PreviewConfig()); assertTrue(t.id, s.compose(s.previews().single().function).isNotEmpty()); assertEquals("${t.id} ${s.warnings}", 0, s.warnings.size)
            val i = Interpreter(ix.files(), PreviewConfig(strings = p.strings()))
            if (t.group == Templates.Group.KOTLIN) { assertEquals(t.id, 0, i.previews().size); continue }
            val pv = i.previews().single()
            var tree = i.compose(pv.function)
            assertEquals("${t.id} ${i.warnings}", 0, i.warnings.size)
            when (t.id) {
                "vazio" -> { i.event(tree.all().first { it.name == "Button" }.args["onClick"]); assertTrue(i.compose(pv.function).texts().contains("Tocaste 1 vezes")) }
                "lista" -> {
                    i.event(tree.all().first { it.name == "OutlinedTextField" }.args["onValueChange"], "Ler")
                    tree = i.compose(pv.function)
                    assertEquals(3, tree.all().count { it.name == "ListItem" || it.name == "TopAppBar" })
                }
                "navegacao" -> { i.event(tree.all().filter { it.name == "NavigationBarItem" }[2].args["onClick"]); assertTrue(i.compose(pv.function).texts().contains("O teu perfil")) }
                "entrar" -> {
                    fun enter() { i.event(tree.all().last { it.name == "Button" }.args["onClick"]); tree = i.compose(pv.function) }
                    enter(); assertTrue("${tree.texts()}", "Escreve um email válido" in tree.texts())
                    listOf("ana@exemplo.pt", "segredo").forEachIndexed { n, x -> i.event(tree.all().filter { it.name == "OutlinedTextField" }[n].args["onValueChange"], x); tree = i.compose(pv.function) }
                    enter(); assertTrue("${tree.texts()}", "ana@exemplo.pt" in tree.texts())
                }
                "painel" -> {
                    assertTrue("388" in tree.texts() && "55" in tree.texts())
                    assertEquals(7, i.draw(tree.all().first { it.name == "Canvas" }.args["onDraw"]!!, 300f, 100f, 1f).size)
                    i.event(tree.all().filter { it.name == "FilterChip" }[1].args["onClick"]); assertTrue("1393" in i.compose(pv.function).texts())
                }
                "definicoes" -> { i.event(tree.all().filter { it.name == "Switch" }[2].args["onCheckedChange"], true); assertTrue("Volume: 60%" in i.compose(pv.function).texts()) }
                "conversa" -> {
                    i.event(tree.all().first { it.name == "OutlinedTextField" }.args["onValueChange"], "Sim!"); tree = i.compose(pv.function)
                    i.event(tree.all().first { it.name == "IconButton" }.args["onClick"]); assertEquals(listOf("Recebido!", "Sim!"), i.compose(pv.function).texts().filter { it == "Recebido!" || it == "Sim!" })
                }
                "loja" -> {
                    repeat(2) { n -> i.event(tree.all().filter { it.name == "FilledTonalIconButton" }[n].args["onClick"]); tree = i.compose(pv.function) }
                    assertTrue("${tree.texts()}", "Total 2,30 €" in tree.texts())
                }
                "perfil" -> { i.event(tree.all().first { it.name == "Button" }.args["onClick"]); assertTrue("249" in i.compose(pv.function).texts()) }
            }
        }
        dir.deleteRecursively()
    }

    @Test fun ecraRealista() {
        val i = interp("""
            package a.b
            import androidx.compose.material3.*
            private val Verde = Color(0xFF2F5D50)
            data class Produto(val id: Int, val nome: String, val preco: Double, val tags: List<String> = listOf("novo"))
            sealed class Estado { object Vazio : Estado(); data class Cheio(val itens: List<Produto>) : Estado() }
            object Repo { val todos: List<Produto> by lazy { List(12) { Produto(it, "Produto ${'$'}it", it * 1.5) } } }
            private fun Double.euros(): String = "%.2f".format(this).replace(',', '.') + " €"
            fun Modifier.cartao(on: Boolean) = this
                .fillMaxWidth()
                .then(if (on) Modifier.border(1.dp, Verde, RoundedCornerShape(8.dp)) else Modifier)
            @OptIn(ExperimentalMaterial3Api::class)
            @Composable
            fun Loja(estado: Estado = Estado.Cheio(Repo.todos), onAbrir: (Produto) -> Unit = {}) {
                var filtro by rememberSaveable { mutableStateOf("") }
                var tab by remember { mutableIntStateOf(0) }
                var dialogo by remember { mutableStateOf<Produto?>(null) }
                val carrinho = remember { mutableStateMapOf<Int, Int>() }
                val snack = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                val cor by animateColorAsState(if (tab == 0) Verde else MaterialTheme.colorScheme.primary, label = "")
                Scaffold(
                    snackbarHost = { SnackbarHost(snack) },
                    floatingActionButton = { ExtendedFloatingActionButton(text = { Text("Total ${'$'}{carrinho.values.sum()}") }, icon = { Icon(Icons.Default.ShoppingCart, null) }, onClick = { scope.launch { snack.showSnackbar("ok") } }) },
                ) { inner ->
                    Column(Modifier.padding(inner).background(Brush.verticalGradient(listOf(cor.copy(alpha = 0.2f), Color.Transparent)))) {
                        TabRow(selectedTabIndex = tab) { listOf("Tudo", "Novos").forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) } }
                        when (estado) {
                            is Estado.Vazio -> Text("Nada")
                            is Estado.Cheio -> LazyVerticalGrid(columns = GridCells.Fixed(2), contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.weight(1f)) {
                                item(span = { GridItemSpan(maxLineSpan) }) { Text("Catálogo", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)) }
                                items(estado.itens.filter { it.nome.contains(filtro, ignoreCase = true) }, key = { it.id }) { p ->
                                    Card(onClick = { dialogo = p }, modifier = Modifier.cartao(p.id in carrinho)) {
                                        Text(p.nome, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(p.preco.euros())
                                        IconButton(onClick = { carrinho[p.id] = (carrinho[p.id] ?: 0) + 1 }) { Icon(Icons.Filled.Add, "Juntar") }
                                    }
                                }
                            }
                        }
                    }
                    dialogo?.let { p -> AlertDialog(onDismissRequest = { dialogo = null }, confirmButton = { TextButton(onClick = { onAbrir(p); dialogo = null }) { Text("Abrir") } }, title = { Text(p.nome) }) }
                }
            }""")
        var t = i.compose("Loja")
        assertEquals(i.warnings.toString(), 0, i.warnings.size)
        assertEquals(12, t.all().count { it.name == "Card" }); assertTrue("4.50 €" in t.texts())
        i.event(t.all().filter { it.name == "IconButton" }[3].args["onClick"]); i.event(t.all().filter { it.name == "Card" }[2].args["onClick"])
        t = i.compose("Loja")
        assertTrue(t.texts().toString(), "Total 1" in t.texts()); assertEquals(1, t.all().count { it.name == "AlertDialog" })
        assertEquals(1, t.all().count { n -> n.name == "Card" && (n.args["modifier"] as ModV).ops.any { it.name == "border" } })
        var m = ""; i.onMessage = { m = it }; i.event(t.all().first { it.name == "ExtendedFloatingActionButton" }.args["onClick"]); assertEquals("ok", m)
        val t0 = System.nanoTime(); repeat(50) { i.compose("Loja") }; assertTrue((System.nanoTime() - t0) / 50 < 50_000_000)
    }
}
