package pt.forja.core

class PreviewConfig(
    val dark: Boolean = false, val widthDp: Int = 360, val heightDp: Int = 720,
    val strings: Map<String, String> = emptyMap(), val colors: Map<String, Long> = emptyMap()
)

class PreviewInfo(val function: String, val title: String, val showBackground: Boolean, val widthDp: Int?, val heightDp: Int?, val dark: Boolean?, val file: String, val pos: Int)

class ArgV(val name: String?, val value: Any?, val trailing: Boolean = false)

/**
 * Executa código Compose sem o compilar. O resultado é uma árvore de [UiNode] que a aplicação desenha com
 * componentes reais. O estado de `remember` é guardado pela posição da chamada, como no Compose.
 */
class Interpreter(val files: List<KtFile>, val config: PreviewConfig = PreviewConfig()) {
    private val funs = HashMap<String, MutableList<FunDecl>>()
    private val exts = HashMap<String, MutableList<FunDecl>>()
    private val extProps = HashMap<String, MutableList<PropDecl>>()
    private val props = HashMap<String, PropDecl>()
    private val propCells = HashMap<String, Cell>()
    private val classes = HashMap<String, ClassV>()
    private val global = Env(null)

    val warnings = LinkedHashSet<String>()
    var onMessage: (String) -> Unit = {}

    // composição
    private var cur: ArrayList<UiNode>? = null
    private var path = 17L
    private val occ = HashMap<Long, Int>()
    private val memo = HashMap<String, Pair<List<Any?>, Any?>>()
    private var used = HashSet<String>()
    private var file = ""
    private var steps = 0
    private var depth = 0

    private class ReturnEx(val label: String?, val v: Any?) : RuntimeException(null, null, false, false)
    private class JumpEx(val isBreak: Boolean) : RuntimeException(null, null, false, false)
    private object NotFound

    init {
        for (f in files) for (d in f.decls) when (d) {
            is FunDecl -> (if (d.receiver != null) exts else funs).getOrPut(d.name) { ArrayList() }.add(d)
            is PropDecl -> if (d.receiver != null) extProps.getOrPut(d.name) { ArrayList() }.add(d) else d.names.forEach { props[it] = d }
            is ClassDecl -> classes[d.name] = makeClass(d, global)
        }
    }

    private fun makeClass(d: ClassDecl, parent: Env): ClassV {
        val c = ClassV(d, Env(parent))
        d.members.filterIsInstance<ClassDecl>().forEach { m ->
            m.file = d.file
            c.nested[m.name] = makeClass(m, c.env)
        }
        return c
    }

    fun previews(): List<PreviewInfo> {
        val out = ArrayList<PreviewInfo>()
        val all = funs.values.flatten().filter { it.has("Composable") && it.params.all { p -> p.default != null } }
        for (f in all) for (a in f.annotations) if (a.name.substringAfterLast('.') == "Preview") {
            fun arg(n: String): Any? = a.args.firstOrNull { it.name == n }?.let { x -> (x.value as? Lit)?.value }
            val night = a.args.any { it.name == "uiMode" && mentions(it.value, "UI_MODE_NIGHT_YES") }
            out.add(PreviewInfo(f.name, arg("name") as? String ?: f.name, arg("showBackground") == true, arg("widthDp") as? Int, arg("heightDp") as? Int, if (night) true else null, f.file, f.pos))
        }
        if (out.isEmpty()) all.filter { !it.name.endsWith("Theme") }.forEach { out.add(PreviewInfo(it.name, it.name, true, null, null, null, it.file, it.pos)) }
        return out.sortedWith(compareBy({ it.file }, { it.pos }))
    }

    private fun mentions(e: Expr, n: String): Boolean = when (e) {
        is Name -> e.name == n
        is Member -> e.name == n
        is Infix -> mentions(e.l, n) || mentions(e.r, n)
        else -> false
    }

    /** Executa a função e devolve a árvore. Lança [InterpError] com a localização quando falha. */
    fun compose(function: String): List<UiNode> {
        val f = funs[function]?.firstOrNull { it.params.all { p -> p.default != null } }
            ?: throw InterpError("A função $function não existe ou exige parâmetros", "", 0)
        val out = ArrayList<UiNode>()
        cur = out; path = 17; occ.clear(); used = HashSet(); steps = 0; depth = 0
        try {
            guarded(f.file, f.pos) { callFun(f, emptyList(), null, global) }
        } finally { cur = null }
        memo.keys.retainAll(used)
        return out
    }

    /** Executa um callback (clique, alteração de texto...). A seguir deve chamar-se [compose] outra vez. */
    fun event(fn: Any?, vararg args: Any?): Any? {
        if (fn !is Fn) return null
        steps = 0; depth = 0; cur = null
        return guarded(file, 0) { fn.call(args.toList()) }
    }

    /** Executa `onDraw` de um Canvas e devolve os comandos de desenho, com as medidas em píxeis. */
    fun draw(fn: Any?, w: Float, h: Float, density: Float): List<Rec> {
        if (fn !is Fn) return emptyList()
        steps = 0; depth = 0; cur = null
        val s = DrawV(w, h, density)
        guarded(file, 0) { fn.call(emptyList(), s) }
        return s.cmds
    }
    private class DrawV(val w: Float, val h: Float, val density: Float) { val cmds = ArrayList<Rec>() }

    private inline fun <R> guarded(f: String, pos: Int, body: () -> R): R = try { body() } catch (e: InterpError) { throw e } catch (e: UserThrow) {
        throw InterpError("Exceção não tratada: ${e.value}", f, pos)
    } catch (e: ReturnEx) { throw InterpError("'return' fora de sítio", f, pos) } catch (e: JumpEx) {
        throw InterpError("'break' ou 'continue' fora de um ciclo", f, pos)
    } catch (e: StackOverflowError) { throw InterpError("Recursão demasiado profunda", f, pos) }

    private fun err(m: String, e: Expr): Nothing = throw InterpError(m, file, e.pos)

    // ---- funções e classes do utilizador ----

    private inner class Closure(val l: Lambda, val env: Env, val f: String, val label: String?) : Fn {
        override fun call(args: List<Any?>, self: Any?): Any? {
            val e = Env(env, self)
            if (!l.explicit) { if (args.isNotEmpty()) e.set("it", args[0]) } else l.params.forEachIndexed { i, ns ->
                val a = args.getOrNull(i)
                if (ns.size == 1) e.set(ns[0], a) else ns.forEachIndexed { k, n -> e.set(n, component(a, k)) }
            }
            val save = file; file = f
            return deeper(l) { try { block(l.body, e) } catch (r: ReturnEx) { if (r.label != null && r.label == label) r.v else throw r } finally { file = save } }
        }
    }

    private inline fun <R> deeper(at: Expr?, body: () -> R): R {
        if (++depth > 500) throw InterpError("Recursão demasiado profunda", file, at?.pos ?: 0)
        try { return body() } finally { depth-- }
    }

    private fun bind(ps: List<Param>, args: List<ArgV>, env: Env, what: String, sink: (Param, Any?) -> Unit) {
        val vals = HashMap<String, Any?>()
        var i = 0
        for (a in args) when {
            a.name != null -> { if (ps.none { it.name == a.name }) throw InterpError("$what não tem o parâmetro '${a.name}'", file, curPos); vals[a.name] = a.value }
            a.trailing -> vals[ps.lastOrNull()?.name ?: throw InterpError("$what não aceita uma lambda", file, curPos)] = a.value
            else -> {
                val p = ps.getOrNull(i) ?: throw InterpError("Demasiados argumentos para $what", file, curPos)
                if (p.vararg) { @Suppress("UNCHECKED_CAST") (vals.getOrPut(p.name) { ArrayList<Any?>() } as MutableList<Any?>).add(a.value) } else { vals[p.name] = a.value; i++ }
            }
        }
        for (p in ps) {
            val v = when {
                vals.containsKey(p.name) -> vals[p.name]
                p.default != null -> expected(p.type) { eval(p.default, env) }
                p.vararg -> emptyList<Any?>()
                else -> throw InterpError("Falta o argumento '${p.name}' em $what", file, curPos)
            }
            env.set(p.name, coerce(v, p.type)); sink(p, env.vars[p.name]!!.v)
        }
    }
    private var curPos = 0
    private var expectedType: String? = null
    private inline fun <R> expected(t: String?, body: () -> R): R { val s = expectedType; expectedType = t; try { return body() } finally { expectedType = s } }

    private fun coerce(v: Any?, type: String?): Any? = when {
        type == null || v !is Number -> v
        type.startsWith("Long") && v is Int -> v.toLong()
        type.startsWith("Double") && v is Int -> v
        else -> v
    }

    private fun callFun(f: FunDecl, args: List<ArgV>, self: Any?, env: Env): Any? = deeper(null) {
        val e = Env(env, self)
        val save = file
        bind(f.params, args, e, f.name) { _, _ -> }
        if (f.file.isNotEmpty()) file = f.file
        try {
            val b = f.body ?: return@deeper null
            if (b is Block) { block(b, e); Unit } else expected(f.ret) { eval(b, e) }
        } catch (r: ReturnEx) { if (r.label == null || r.label == f.name) r.v else throw r } finally { file = save }
    }

    private fun instantiate(c: ClassV, args: List<ArgV>): Obj {
        if (c.decl.kind == "interface") throw InterpError("Não é possível criar uma instância da interface ${c.name}", file, curPos)
        val o = Obj(c)
        initInto(o, c, args)
        return o
    }

    private fun initInto(o: Obj, c: ClassV, args: List<ArgV>) {
        val e = Env(c.env, o)
        val save = file
        bind(c.decl.ctor, args, e, c.name) { p, v -> if (p.prop) o.fields[p.name] = Cell(v) }
        if (c.decl.file.isNotEmpty()) file = c.decl.file
        try {
            for ((n, a) in c.decl.supers) findClass(n.substringBefore('<'), c.env)?.let { s ->
                if (s.decl.kind != "interface") initInto(o, s, evalArgs(a, e))
            }
            for (m in c.decl.members) if (m is PropDecl && m.receiver == null && m.getter == null) {
                if (m.delegate != null) o.fields[m.name] = delegate(eval(m.delegate, e))
                else if (m.init != null) o.fields[m.name] = Cell(coerce(expected(m.type) { eval(m.init, e) }, m.type))
                else o.fields.putIfAbsent(m.name, Cell(null))
            }
            c.decl.inits.forEach { block(it as Block, e) }
        } finally { file = save }
    }

    private fun delegate(v: Any?): Cell = when (v) {
        is StateV -> Cell(v, true)
        is LazyV -> Cell(v, true)
        else -> Cell(v)
    }
    private class LazyV(val f: Fn) { val v by lazy(LazyThreadSafetyMode.NONE) { f.call(emptyList()) } }
    private fun read(c: Cell): Any? = if (c.delegated) (c.v as? StateV)?.value ?: (c.v as? LazyV)?.v else c.v
    private fun write(c: Cell, v: Any?) { if (c.delegated && c.v is StateV) (c.v as StateV).value = v else c.v = v }

    private fun companion(c: ClassV): Obj? {
        c.companion?.let { return it }
        val d = c.nested.values.firstOrNull { it.decl.kind == "companion" } ?: return null
        val o = Obj(d); c.companion = o; initInto(o, d, emptyList())
        return o
    }
    private fun entries(c: ClassV): List<Obj> {
        if (c.entries.isEmpty() && c.decl.entries.isNotEmpty()) c.entries = c.decl.entries.mapIndexed { i, (n, a) ->
            Obj(c).also { o -> o.ordinal = i; initInto(o, c, evalArgs(a, c.env)); o.fields["name"] = Cell(n); o.fields["ordinal"] = Cell(i) }
        }
        return c.entries
    }
    private fun classValue(c: ClassV): Any = if (c.decl.kind == "object" || c.decl.kind == "companion") c.instance ?: Obj(c).also { c.instance = it; initInto(it, c, emptyList()) } else c

    private fun findClass(n: String, env: Env? = null): ClassV? {
        val parts = n.removeSuffix("?").split('.')
        var e = env
        var c: ClassV? = classes[parts[0]]
        while (c == null && e != null) {
            (e.self as? Obj)?.let { c = it.cls.nested[parts[0]] }
            e = e.parent
        }
        if (c == null && parts.size == 1) c = classes.values.firstNotNullOfOrNull { deepNested(it, parts[0]) }
        for (k in parts.drop(1)) c = c?.nested?.get(k)
        return c
    }
    private fun deepNested(c: ClassV, n: String): ClassV? = c.nested[n] ?: c.nested.values.firstNotNullOfOrNull { deepNested(it, n) }

    private fun supers(c: ClassV): List<ClassV> = c.decl.supers.mapNotNull { findClass(it.first.substringBefore('<'), c.env) }
    private fun method(c: ClassV, n: String): Pair<FunDecl, ClassV>? {
        c.decl.members.forEach { if (it is FunDecl && it.name == n && it.receiver == null) return it.also { f -> f.file = c.decl.file } to c }
        return supers(c).firstNotNullOfOrNull { method(it, n) }?.takeIf { it.first.body != null }
    }
    private fun getter(c: ClassV, n: String): Pair<PropDecl, ClassV>? {
        c.decl.members.forEach { if (it is PropDecl && it.name == n && it.getter != null) return it to c }
        return supers(c).firstNotNullOfOrNull { getter(it, n) }
    }
    private fun isA(c: ClassV, n: String): Boolean = c.name == n || c.decl.supers.any { it.first.substringBefore('<').substringAfterLast('.') == n } || supers(c).any { isA(it, n) }

    private fun objGet(o: Obj, n: String): Any? {
        o.fields[n]?.let { return read(it) }
        getter(o.cls, n)?.let { (p, c) -> return runGetter(p.getter!!, Env(c.env, o)) }
        return NotFound
    }
    private fun runGetter(g: Expr, e: Env): Any? = if (g is Block) try { block(g, e); Unit } catch (r: ReturnEx) { r.v } else eval(g, e)

    private fun statics(c: ClassV, n: String): Any? {
        entries(c).firstOrNull { it.toString() == n }?.let { return it }
        c.nested[n]?.let { return classValue(it) }
        companion(c)?.let { val v = objGet(it, n); if (v !== NotFound) return v }
        return NotFound
    }

    private fun typeIs(v: Any?, type0: String): Boolean {
        val type = type0.trim()
        if (v == null) return type.endsWith("?")
        val t = type.removeSuffix("?").substringBefore('<').substringAfterLast('.')
        return when (t) {
            "Any" -> true
            "Int" -> v is Int; "Long" -> v is Long; "Float" -> v is Float; "Double" -> v is Double; "Number" -> v is Number
            "String" -> v is String; "CharSequence" -> v is String; "Char" -> v is Char; "Boolean" -> v is Boolean
            "List", "MutableList", "Collection", "Iterable", "ArrayList", "SnapshotStateList" -> v is List<*> || v is Set<*> && t != "List"
            "Set", "MutableSet" -> v is Set<*>; "Map", "MutableMap" -> v is Map<*, *>
            "Dp" -> v is Dp; "Color" -> v is ColorV || v is Sym; "Modifier" -> v is ModV; "TextUnit" -> v is Sp
            "Pair" -> v is Pair<*, *>; "Exception", "Throwable", "RuntimeException", "IllegalArgumentException", "IllegalStateException", "NumberFormatException" -> v is Rec && v.name == "Exception"
            else -> if (v is Obj) isA(v.cls, t) else if (v is ClassV) false else v is Sym || v is Rec || classes[t] == null
        }
    }

    // ---- nomes ----

    private fun lookup(n: String, env: Env): Any? {
        var e: Env? = env
        while (e != null) {
            e.vars[n]?.let { return read(it) }
            when (val s = e.self) {
                null -> {}
                is Obj -> {
                    val v = objGet(s, n); if (v !== NotFound) return v
                    var c: ClassV? = s.cls
                    while (c != null) { val x = statics(c, n); if (x !== NotFound) return x; c = supers(c).firstOrNull() }
                    outer(s.cls, n).let { if (it !== NotFound) return it }
                    extProps[n]?.firstOrNull { typeIs(s, it.receiver!!) }?.let { return runGetter(it.getter!!, Env(global, s)) }
                }
                else -> { val v = nativeField(s, n); if (v !== NotFound && v !is Sym) return v }
            }
            e = e.parent
        }
        return NotFound
    }
    private fun outer(c: ClassV, n: String): Any? {
        for (k in classes.values) if (deepNested(k, c.name) === c) { val x = statics(k, n); if (x !== NotFound) return x }
        return NotFound
    }

    private fun name(n: String, env: Env, e: Expr): Any? {
        if (n == "this") { var x: Env? = env; while (x != null) { if (x.self != null) return x.self; x = x.parent }; err("'this' não está disponível aqui", e) }
        val v = lookup(n, env)
        if (v !== NotFound) return v
        props[n]?.let { return read(topProp(n, it)) }
        findClass(n, env)?.let { return classValue(it) }
        return when (n) {
            "Modifier" -> ModV(emptyList())
            "Unit" -> Unit
            "viewModelScope", "lifecycleScope", "context" -> Sym(n)
            "currentCoroutineContext" -> Sym(n)
            else -> if (n[0].isUpperCase() || n in PKG_ROOTS) Sym(n) else err("Nome desconhecido na pré-visualização: $n", e)
        }
    }

    private fun topProp(n: String, d: PropDecl): Cell {
        if (d.getter != null) return Cell(runGetter(d.getter, global))
        propCells[n]?.let { return it }
        val save = file; file = d.file
        val sc = cur; cur = null
        try {
            if (d.names.size > 1) { val v = eval(d.init!!, global); d.names.forEachIndexed { i, x -> propCells[x] = Cell(component(v, i)) } }
            else propCells[n] = if (d.delegate != null) delegate(eval(d.delegate, global)) else Cell(d.init?.let { x -> coerce(expected(d.type) { eval(x, global) }, d.type) })
        } finally { file = save; cur = sc }
        return propCells[n]!!
    }

    // ---- avaliação ----

    private fun block(b: Block, env: Env): Any? {
        var r: Any? = Unit
        for (s in b.stmts) r = eval(s, env)
        return r
    }
    private fun scoped(e: Expr, env: Env): Any? = if (e is Block) block(e, Env(env)) else eval(e, env)
    private fun truth(e: Expr, env: Env): Boolean = eval(e, env) as? Boolean ?: err("Esperava uma condição Boolean", e)

    private fun eval(e: Expr, env: Env): Any? {
        if (++steps > MAX_STEPS) err("A execução demorou demasiado (ciclo infinito?)", e)
        return try { eval0(e, env) } catch (x: InterpError) { throw x } catch (x: ReturnEx) { throw x } catch (x: JumpEx) { throw x } catch (x: UserThrow) { throw x } catch (x: RuntimeException) {
            err(when (x) {
                is ClassCastException -> "Tipo incompatível nesta expressão"
                is IndexOutOfBoundsException -> "Índice fora dos limites: ${x.message}"
                is NullPointerException -> "Valor nulo inesperado"
                else -> x.message ?: x.javaClass.simpleName
            }, e)
        }
    }

    private fun eval0(e: Expr, env: Env): Any? = when (e) {
        is Lit -> e.value
        is Template -> buildString { e.parts.forEach { append(show(eval(it, env))) } }
        is Name -> name(e.name, env, e)
        is Member -> {
            val t = eval(e.target, env)
            if (t == null && e.safe) null else field(t, e.name, e)
        }
        is Call -> call(e, env)
        is Index -> {
            val t = eval(e.target, env)
            val k = eval(e.args[0], env)
            when (t) {
                is List<*> -> t[k as Int]
                is Map<*, *> -> t[k]
                is String -> t[k as Int]
                else -> method(t, "get", listOf(ArgV(null, k)), e)
            }
        }
        is Unary -> when (e.op) {
            "!" -> !truth(e.e, env)
            "-" -> when (val v = eval(e.e, env)) { is Dp -> Dp(-v.v); is Sp -> Sp(-v.v, v.em); else -> Num.neg(v) }
            "+" -> eval(e.e, env)
            else -> { val v = Num.op(e.op.take(1), eval(e.e, env) as Number, 1); assign(e.e, v, env); v }
        }
        is Postfix -> {
            val v = eval(e.e, env)
            if (e.op == "!!") v ?: err("O valor é nulo (!!)", e) else { assign(e.e, Num.op(e.op.take(1), v as Number, 1), env); v }
        }
        is Binary -> binary(e, env)
        is Infix -> infix(e, env)
        is Assign -> {
            if (e.op == "=") assign(e.target, eval(e.value, env), env) else {
                val old = eval(e.target, env)
                val v = eval(e.value, env)
                val op = e.op.dropLast(1)
                if (old is MutableCollection<*> && (op == "+" || op == "-") && !isVar(e.target, env)) {
                    @Suppress("UNCHECKED_CAST") val m = old as MutableCollection<Any?>
                    if (op == "+") { if (v is Collection<*>) m.addAll(v) else m.add(v) } else if (v is Collection<*>) m.removeAll(v.toSet()) else m.remove(v)
                } else assign(e.target, arith(op, old, v, e), env)
            }
            Unit
        }
        is TypeCheck -> typeIs(eval(e.e, env), e.type) != e.neg
        is Cast -> { val v = eval(e.e, env); if (typeIs(v, e.type) || v is Number) v else if (e.safe) null else err("Não é possível converter para ${e.type}", e) }
        is Lambda -> Closure(e, env, file, null)
        is Block -> block(e, Env(env))
        is If -> branch(e.id) { if (truth(e.cond, env)) scoped(e.then, env) else if (e.els != null) scoped(e.els, env) else Unit }
        is When -> whenE(e, env)
        is For -> {
            val it = eval(e.iter, env)
            for (x in iter(it, e)) {
                val n = Env(env)
                if (e.names.size == 1) n.set(e.names[0], x) else e.names.forEachIndexed { i, k -> n.set(k, component(x, i)) }
                try { scoped(e.body, n) } catch (j: JumpEx) { if (j.isBreak) break }
            }
            Unit
        }
        is While -> {
            if (e.doWhile) do { try { scoped(e.body, env) } catch (j: JumpEx) { if (j.isBreak) break } } while (truth(e.cond, env))
            else while (truth(e.cond, env)) { try { scoped(e.body, env) } catch (j: JumpEx) { if (j.isBreak) break } }
            Unit
        }
        is Return -> throw ReturnEx(e.label, e.e?.let { eval(it, env) } ?: if (e.e == null) Unit else null)
        is Jump -> throw JumpEx(e.isBreak)
        is Throw -> throw UserThrow(eval(e.e, env))
        is Try -> try { block(e.body, Env(env)) } catch (x: UserThrow) { caught(e, env, x.value, x) } catch (x: InterpError) {
            caught(e, env, Rec("Exception", listOf("message" to x.message)), x)
        } finally { e.fin?.let { block(it, Env(env)) } }
        is FunRef -> funRef(e, env)
        is ObjectLit -> { e.decl.file = file; Obj(ClassV(e.decl, env)).also { initInto(it, it.cls, emptyList()) } }
        is DeclStmt -> { declare(e.decl, env, e); Unit }
    }

    private fun caught(e: Try, env: Env, v: Any?, x: RuntimeException): Any? {
        val c = e.catch ?: throw x
        return block(c, Env(env).also { it.set(e.catchName!!, v) })
    }

    private inline fun <R> branch(id: Int, body: () -> R): R { val s = path; path = s * 31 + id; try { return body() } finally { path = s } }

    private fun isVar(t: Expr, env: Env): Boolean {
        if (t !is Name) return false
        var e: Env? = env
        while (e != null) { e.vars[t.name]?.let { return it.delegated && it.v is StateV }; e = e.parent }
        return false
    }

    private fun declare(d: Decl, env: Env, at: Expr) {
        when (d) {
            is PropDecl -> {
                if (d.delegate != null) { env.vars[d.name] = delegate(eval(d.delegate, env)); return }
                val v = d.init?.let { x -> coerce(expected(d.type) { eval(x, env) }, d.type) }
                if (d.names.size == 1) env.set(d.name, v) else d.names.forEachIndexed { i, n -> if (n != "_") env.set(n, component(v, i)) }
            }
            is FunDecl -> { d.file = file; env.set(d.name, object : Fn { override fun call(args: List<Any?>, self: Any?) = callFun(d, args.map { ArgV(null, it) }, self, env) }); localFuns[d.name] = d to env }
            is ClassDecl -> { d.file = file; classes[d.name] = makeClass(d, env) }
        }
    }
    private val localFuns = HashMap<String, Pair<FunDecl, Env>>()

    private fun whenE(e: When, env: Env): Any? {
        val en = Env(env)
        val s = e.subject?.let { eval(it, env) }
        if (e.bind != null) en.set(e.bind, s)
        for (b in e.branches) {
            val hit = b.conds.any { c ->
                when (c.kind) {
                    "else" -> true
                    "is" -> typeIs(s, c.type!!) != c.neg
                    "in" -> contains(eval(c.e!!, en), s, e) != c.neg
                    else -> if (e.subject == null) truth(c.e!!, en) else same(eval(c.e!!, en), s)
                }
            }
            if (hit) return branch(b.body.id) { scoped(b.body, en) }
        }
        return Unit
    }

    private fun same(a: Any?, b: Any?): Boolean = if (a is Number && b is Number && a.javaClass != b.javaClass) Num.compare(a, b) == 0 else a == b

    private fun assign(t: Expr, v: Any?, env: Env) {
        when (t) {
            is Name -> {
                var e: Env? = env
                while (e != null) {
                    e.vars[t.name]?.let { write(it, v); return }
                    (e.self as? Obj)?.let { o ->
                        val c = o.fields[t.name] ?: companion(o.cls)?.fields?.get(t.name)
                        if (c != null) { write(c, v); return }
                    }
                    if (e.self is StateV && t.name == "value") { (e.self as StateV).value = v; return }
                    e = e.parent
                }
                val p = props[t.name] ?: err("Variável desconhecida: ${t.name}", t)
                write(topProp(t.name, p), v)
            }
            is Member -> when (val o = eval(t.target, env)) {
                null -> if (!t.safe) err("Valor nulo inesperado", t)
                is StateV -> o.value = v
                is Obj -> write(o.fields[t.name] ?: err("${o.cls.name} não tem '${t.name}'", t), v)
                else -> {}
            }
            is Index -> {
                val o = eval(t.target, env)
                val k = eval(t.args[0], env)
                @Suppress("UNCHECKED_CAST")
                when (o) {
                    is MutableList<*> -> (o as MutableList<Any?>)[k as Int] = v
                    is MutableMap<*, *> -> (o as MutableMap<Any?, Any?>)[k] = v
                    else -> err("Não é possível atribuir por índice", t)
                }
            }
            else -> err("Atribuição inválida", t)
        }
    }

    private fun binary(e: Binary, env: Env): Any? {
        when (e.op) {
            "&&" -> return truth(e.l, env) && truth(e.r, env)
            "||" -> return truth(e.l, env) || truth(e.r, env)
            "?:" -> return eval(e.l, env) ?: eval(e.r, env)
        }
        val a = eval(e.l, env)
        val b = eval(e.r, env)
        return when (e.op) {
            "==" -> same(a, b); "!=" -> !same(a, b)
            "===" -> a === b || a is Number && a == b; "!==" -> a !== b
            "<" -> compare(a, b, e) < 0; ">" -> compare(a, b, e) > 0; "<=" -> compare(a, b, e) <= 0; ">=" -> compare(a, b, e) >= 0
            ".." -> range(a, b, false, e); "..<" -> range(a, b, true, e)
            "in" -> contains(b, a, e)
            else -> arith(e.op, a, b, e)
        }
    }

    private fun range(a: Any?, b: Any?, excl: Boolean, e: Expr): Any? = when {
        a is Int && b is Int -> a..(if (excl) b - 1 else b)
        a is Char && b is Char -> a..b
        a is Long || b is Long -> (a as Number).toLong()..(b as Number).toLong()
        a is Number && b is Number -> a.toFloat()..b.toFloat()
        else -> err("Intervalo inválido", e)
    }

    private fun contains(c: Any?, x: Any?, e: Expr): Boolean = when (c) {
        is IntRange -> x is Number && x.toLong() in c.first.toLong()..c.last.toLong()
        is LongRange -> x is Number && x.toLong() in c
        is CharRange -> x is Char && x in c
        is ClosedFloatingPointRange<*> -> x is Number && x.toFloat() in (c.start as Float)..(c.endInclusive as Float)
        is Collection<*> -> c.contains(x)
        is Map<*, *> -> c.containsKey(x)
        is String -> if (x is Char) c.contains(x) else c.contains(x as String)
        else -> method(c, "contains", listOf(ArgV(null, x)), e) == true
    }

    private fun compare(a: Any?, b: Any?, e: Expr?): Int = when {
        a is Number && b is Number -> Num.compare(a, b)
        a is String && b is String -> a.compareTo(b)
        a is Char && b is Char -> a.compareTo(b)
        a is Boolean && b is Boolean -> a.compareTo(b)
        a is Dp && b is Dp -> a.v.compareTo(b.v)
        a is Sp && b is Sp -> a.v.compareTo(b.v)
        a is Obj && b is Obj && a.ordinal >= 0 -> a.ordinal.compareTo(b.ordinal)
        else -> throw InterpError("Não é possível comparar ${kind(a)} com ${kind(b)}", file, e?.pos ?: curPos)
    }

    private fun arith(op: String, a: Any?, b: Any?, e: Expr): Any? = when {
        a is Number && b is Number -> {
            if ((op == "/" || op == "%") && b !is Float && b !is Double && a !is Float && a !is Double && b.toLong() == 0L) throw UserThrow(Rec("Exception", listOf("message" to "divisão por zero")))
            Num.op(op, a, b)
        }
        a is String && op == "+" -> a + show(b)
        a is Char && b is Number -> if (op == "+") a + b.toInt() else a - b.toInt()
        a is Char && b is Char && op == "-" -> a - b
        a is Char && b is String && op == "+" -> a.toString() + b
        a is Dp && b is Dp -> when (op) { "+" -> Dp(a.v + b.v); "-" -> Dp(a.v - b.v); "/" -> a.v / b.v; else -> err("Operação inválida entre Dp", e) }
        a is Dp && b is Number -> Dp(Num.op(op, a.v, b.toFloat()) as Float)
        a is Number && b is Dp && op == "*" -> Dp(a.toFloat() * b.v)
        a is Sp && b is Number -> Sp(Num.op(op, a.v, b.toFloat()) as Float, a.em)
        a is Set<*> && op == "+" -> if (b is Collection<*>) a + b else a + setOf(b)
        a is Set<*> && op == "-" -> if (b is Collection<*>) a - b.toSet() else a - setOf(b)
        a is Collection<*> && op == "+" -> if (b is Collection<*>) a.toList() + b else a.toList() + listOf(b)
        a is Collection<*> && op == "-" -> if (b is Collection<*>) a.toList() - b.toSet() else a.toMutableList().also { it.remove(b) }
        a is Map<*, *> && op == "+" -> if (b is Pair<*, *>) a + b else a + (b as Map<*, *>)
        a is Map<*, *> && op == "-" -> a - b
        a is Obj -> method(a, when (op) { "+" -> "plus"; "-" -> "minus"; "*" -> "times"; "/" -> "div"; else -> "rem" }, listOf(ArgV(null, b)), e)
        a is Sym || a is Rec -> a
        else -> err("Operação '$op' inválida entre ${kind(a)} e ${kind(b)}", e)
    }

    private fun kind(v: Any?): String = when (v) { null -> "null"; is Obj -> v.cls.name; is List<*> -> "List"; is Map<*, *> -> "Map"; is Fn -> "função"; else -> v.javaClass.simpleName }

    private fun infix(e: Infix, env: Env): Any? {
        val a = eval(e.l, env)
        val b = eval(e.r, env)
        exts[e.name]?.firstOrNull { typeIs(a, it.receiver!!) }?.let { return callFun(it, listOf(ArgV(null, b)), a, global) }
        return when (e.name) {
            "to" -> Pair(a, b)
            "until" -> (a as Int) until (b as Int)
            "downTo" -> (a as Int) downTo (b as Int)
            "step" -> (a as IntProgression) step (b as Int)
            "and" -> if (a is Boolean) a && b as Boolean else if (a is Int && b is Int) a and b else (a as Number).toLong() and (b as Number).toLong()
            "or" -> if (a is Boolean) a || b as Boolean else if (a is Int && b is Int) a or b else (a as Number).toLong() or (b as Number).toLong()
            "xor" -> if (a is Boolean) a xor (b as Boolean) else (a as Int) xor (b as Int)
            "shl" -> if (a is Int) a shl (b as Int) else (a as Long) shl (b as Int)
            "shr" -> if (a is Int) a shr (b as Int) else (a as Long) shr (b as Int)
            "provides" -> Rec("provides", listOf(null to a, null to b))
            "togetherWith", "with" -> Sym("transition")
            else -> method(a, e.name, listOf(ArgV(null, b)), e)
        }
    }

    private fun component(v: Any?, i: Int): Any? = when (v) {
        is Pair<*, *> -> if (i == 0) v.first else v.second
        is Triple<*, *, *> -> when (i) { 0 -> v.first; 1 -> v.second; else -> v.third }
        is Map.Entry<*, *> -> if (i == 0) v.key else v.value
        is IndexedValue<*> -> if (i == 0) v.index else v.value
        is List<*> -> v[i]
        is StateV -> if (i == 0) v.value else Native { a -> v.value = a[0]; Unit }
        is Obj -> v.cls.decl.ctor.getOrNull(i)?.let { read(v.fields[it.name]!!) }
        else -> null
    }

    private fun iter(v: Any?, e: Expr): Iterable<Any?> = when (v) {
        is Iterable<*> -> v
        is Map<*, *> -> v.entries
        is String -> v.asIterable()
        else -> err("Não é possível percorrer ${kind(v)}", e)
    }

    private fun funRef(e: FunRef, env: Env): Any? {
        if (e.name == "class") return Sym("class")
        if (e.target == null) {
            funs[e.name]?.firstOrNull()?.let { f -> return Native { a -> callFun(f, a.map { ArgV(null, it) }, null, global) } }
            val v = lookup(e.name, env)
            if (v is Fn) return v
            findClass(e.name, env)?.let { c -> return Native { a -> instantiate(c, a.map { ArgV(null, it) }) } }
        }
        val t = if (e.target != null) eval(e.target, env) else name("this", env, e)
        return if (t is Sym || t is ClassV) Native { a -> if (hasField(a[0], e.name)) field(a[0], e.name, e) else method(a[0], e.name, a.drop(1).map { ArgV(null, it) }, e) }
        else Native { a -> method(t, e.name, a.map { ArgV(null, it) }, e) }
    }
    private fun hasField(v: Any?, n: String) = if (v is Obj) objGet(v, n) !== NotFound else v != null && nativeField(v, n) !== NotFound

    private fun show(v: Any?): String = when (v) {
        is Obj -> method(v.cls, "toString")?.let { (f, c) -> callFun(f, emptyList(), v, c.env).toString() } ?: v.toString()
        is Collection<*> -> v.joinToString(", ", "[", "]") { show(it) }
        else -> v.toString()
    }

    // ---- campos ----

    private fun field(v: Any?, n: String, e: Expr): Any? {
        if (v == null) { err("Acesso a '$n' num valor nulo", e) }
        extProps[n]?.firstOrNull { typeIs(v, it.receiver!!) }?.let { return runGetter(it.getter!!, Env(global, v)) }
        if (v is Obj) { val r = objGet(v, n); if (r !== NotFound) return r; val s = statics(v.cls, n); if (s !== NotFound) return s; err("${v.cls.name} não tem '$n'", e) }
        if (v is ClassV) {
            if (n == "entries" && v.decl.kind == "enum") return entries(v)
            val s = statics(v, n); if (s !== NotFound) return s
            err("${v.name} não tem '$n'", e)
        }
        val r = nativeField(v, n)
        if (r === NotFound) err("Propriedade não suportada na pré-visualização: ${kind(v)}.$n", e)
        return r
    }

    private fun nativeField(v: Any, n: String): Any? = when (v) {
        is Number -> when (n) { "dp" -> Dp(v.toFloat()); "sp" -> Sp(v.toFloat()); "em" -> Sp(v.toFloat(), true); "seconds", "milliseconds", "minutes" -> v; "absoluteValue" -> if (Num.compare(v, 0) < 0) Num.neg(v) else v; else -> NotFound }
        is String -> when (n) { "length" -> v.length; "indices" -> v.indices; "lastIndex" -> v.lastIndex; else -> NotFound }
        is Char -> if (n == "code") v.code else NotFound
        is IntRange -> when (n) { "first", "start" -> v.first; "last", "endInclusive" -> v.last; else -> NotFound }
        is ClosedFloatingPointRange<*> -> when (n) { "start" -> v.start; "endInclusive" -> v.endInclusive; else -> NotFound }
        is Collection<*> -> when (n) { "size" -> v.size; "indices" -> 0 until v.size; "lastIndex" -> v.size - 1; else -> NotFound }
        is Map<*, *> -> when (n) { "size" -> v.size; "keys" -> v.keys; "values" -> v.values; "entries" -> v.entries; else -> NotFound }
        is Map.Entry<*, *> -> when (n) { "key" -> v.key; "value" -> v.value; else -> NotFound }
        is IndexedValue<*> -> when (n) { "index" -> v.index; "value" -> v.value; else -> NotFound }
        is Pair<*, *> -> when (n) { "first" -> v.first; "second" -> v.second; else -> NotFound }
        is Triple<*, *, *> -> when (n) { "first" -> v.first; "second" -> v.second; "third" -> v.third; else -> NotFound }
        is StateV -> when (n) { "value", "intValue", "floatValue", "longValue", "doubleValue" -> v.value; else -> NotFound }
        is Dp -> if (n == "value") v.v else NotFound
        is Sp -> if (n == "value") v.v else NotFound
        is ColorV -> when (n) { "alpha" -> v.a; "red" -> v.r; "green" -> v.g; "blue" -> v.b; else -> NotFound }
        is DrawV -> when (n) {
            "size" -> Rec("Size", listOf("width" to v.w, "height" to v.h)); "center" -> Rec("Offset", listOf("x" to v.w / 2, "y" to v.h / 2))
            "density" -> v.density; else -> NotFound
        }
        is Rec -> when {
            v.args.any { it.first == n } -> v[n]
            v.name == "Size" && n == "minDimension" -> minOf((v["width"] as Number).toFloat(), (v["height"] as Number).toFloat())
            v.name == "Size" && n == "maxDimension" -> maxOf((v["width"] as Number).toFloat(), (v["height"] as Number).toFloat())
            v.name == "Size" && n == "center" -> Rec("Offset", listOf("x" to (v["width"] as Number).toFloat() / 2, "y" to (v["height"] as Number).toFloat() / 2))
            v.name == "Exception" -> null
            v.name in SCROLLS -> if (n.startsWith("is") || n.startsWith("can")) false else 0
            v.name == "NavEntry" && n == "destination" -> v
            else -> Sym(v.name + "()." + n)
        }
        is NavV -> when (n) { "currentDestination", "currentBackStackEntry" -> entryOf(v); "previousBackStackEntry" -> if (v.stack.size > 1) entryOf(v) else null; else -> NotFound }
        is PagerV -> when (n) { "currentPage", "settledPage", "targetPage" -> v.page; "pageCount" -> v.count; else -> 0f }
        is SnackV -> null
        is Sym -> symField(v, n)
        else -> NotFound
    }

    private fun symField(v: Sym, n: String): Any? {
        val s = v.path + "." + n
        return when {
            v.path == "Color" -> ColorV.NAMED[n] ?: Sym(s)
            s == "LocalContext.current" || s == "LocalView.current" -> Sym(s)
            n == "screenWidthDp" -> config.widthDp
            n == "screenHeightDp" -> config.heightDp
            s == "Int.MAX_VALUE" -> Int.MAX_VALUE; s == "Int.MIN_VALUE" -> Int.MIN_VALUE
            s == "Long.MAX_VALUE" -> Long.MAX_VALUE; s == "Float.MAX_VALUE" -> Float.MAX_VALUE; s == "Math.PI" -> Math.PI
            s == "Build.VERSION.SDK_INT" -> 35
            v.path == "Build.VERSION_CODES" -> mapOf("O" to 26, "P" to 28, "Q" to 29, "R" to 30, "S" to 31, "TIRAMISU" to 33, "UPSIDE_DOWN_CAKE" to 34)[n] ?: 35
            else -> Sym(s)
        }
    }

    // ---- chamadas ----

    private fun evalArgs(l: List<Arg>, env: Env, label: String? = null): List<ArgV> {
        val out = ArrayList<ArgV>(l.size)
        for (a in l) {
            val x = a.value
            val v = if (x is Lambda) Closure(x, env, file, label) else expected(null) { eval(x, env) }
            if (a.spread) (v as Iterable<*>).forEach { out.add(ArgV(null, it)) } else out.add(ArgV(a.name, v, a.trailing))
        }
        return out
    }

    private fun call(e: Call, env: Env): Any? {
        val c = e.callee
        val save = path
        path = save * 31 + e.id
        try {
            if (c is Member) {
                val t = eval(c.target, env)
                if (t == null) {
                    if (c.safe) return null
                    if (c.name !in setOf("toString", "let", "also", "run", "apply", "isNullOrEmpty", "isNullOrBlank", "orEmpty", "takeIf") && exts[c.name] == null) err("Chamada de '${c.name}' num valor nulo", e)
                }
                val args = evalArgs(e.args, env, c.name)
                curPos = e.pos
                return method(t, c.name, args, e)
            }
            if (c !is Name) {
                val f = eval(c, env) as? Fn ?: err("Isto não é uma função", e)
                return f.call(evalArgs(e.args, env).map { it.value })
            }
            val n = c.name
            // variáveis locais, membros e recetores implícitos
            var en: Env? = env
            var implicit: List<ArgV>? = null
            while (en != null) {
                en.vars[n]?.let { cell ->
                    val f = read(cell)
                    val args = evalArgs(e.args, env, n); curPos = e.pos
                    localFuns[n]?.let { (d, de) -> if (de === en) return callFun(d, args, null, de) }
                    if (f is Fn) return f.call(args.map { it.value })
                    if (f == null) err("'$n' é nulo", e)
                    return method(f, "invoke", args, e)
                }
                val s = en.self
                if (s is Obj) {
                    method(s.cls, n)?.let { (f, k) -> val a = evalArgs(e.args, env, n); curPos = e.pos; return callFun(f, a, s, Env(k.env, s)) }
                    val fv = s.fields[n]?.let { read(it) }
                    if (fv is Fn) return fv.call(evalArgs(e.args, env, n).map { it.value })
                    var k: ClassV? = s.cls
                    while (k != null) {
                        companion(k)?.let { co -> method(co.cls, n)?.let { (f, kk) -> val a = evalArgs(e.args, env, n); curPos = e.pos; return callFun(f, a, co, Env(kk.env, co)) } }
                        k = supers(k).firstOrNull()
                    }
                } else if (s != null && funs[n] == null) {
                    exts[n]?.firstOrNull { typeIs(s, it.receiver!!) }?.let { f -> val a = evalArgs(e.args, env, n); curPos = e.pos; return callFun(f, a, s, global) }
                    if (s !is Sym && s !is Rec && (s !is ModV || n in MODIFIER_NAMES) && n !in Library.COMPOSABLES) {
                        val a = implicit ?: evalArgs(e.args, env, n).also { implicit = it }
                        val r = native(s, n, a, e)
                        if (r !== NotFound) return r
                    }
                }
                en = en.parent
            }
            funs[n]?.let { l ->
                val args = evalArgs(e.args, env, n); curPos = e.pos
                val f = l.firstOrNull { fits(it, args) } ?: l[0]
                return callFun(f, args, null, global)
            }
            findClass(n, env)?.let { k -> val a = evalArgs(e.args, env, n); curPos = e.pos; return instantiate(k, a) }
            exts[n]?.let { l ->
                var x: Env? = env
                while (x != null) { val s = x.self; if (s != null) l.firstOrNull { typeIs(s, it.receiver!!) }?.let { f -> return callFun(f, evalArgs(e.args, env, n), s, global) }; x = x.parent }
                if (cur != null) return callFun(l[0], evalArgs(e.args, env, n), Sym("scope"), global)
            }
            curPos = e.pos
            val exp = expectedType
            val args = implicit ?: evalArgs(e.args, env, n)
            curPos = e.pos
            expectedType = exp
            val r = builtin(n, args, e)
            if (r !== NotFound) return r
            if (n in Library.COMPOSABLES) return emit(n, args, e)
            Library.VALUES[n]?.let { ps -> return rec(n, args, ps) }
            if (n[0].isUpperCase() && cur != null) {
                warnings.add("$n não é suportado na pré-visualização")
                return emit(n, args, e)
            }
            if (n[0].isUpperCase()) return rec(n, args, emptyList())
            err("Função não suportada na pré-visualização: $n", e)
        } finally { path = save }
    }

    private fun fits(f: FunDecl, args: List<ArgV>): Boolean =
        args.size <= f.params.size && args.all { a -> a.name == null || f.params.any { it.name == a.name } } &&
            args.filter { it.name == null && !it.trailing }.withIndex().all { (i, a) -> i < f.params.size && (a.value == null || a.value is Fn || typeIs(a.value, f.params[i].type)) }

    private fun rec(n: String, args: List<ArgV>, ps: List<String>): Rec {
        var i = 0
        return Rec(n, args.map { a -> (a.name ?: ps.getOrNull(i++)) to a.value })
    }

    private fun collect(block: () -> Unit): List<UiNode> {
        val save = cur
        val l = ArrayList<UiNode>()
        cur = l
        try { block() } finally { cur = save }
        return l
    }

    private fun emit(n: String, args: List<ArgV>, e: Expr): Any? {
        val out = cur ?: err("$n só pode ser chamado durante a composição (dentro de uma função @Composable)", e)
        val ps0 = Library.COMPOSABLES[n] ?: emptyList()
        // `Card(onClick = ...)` e `Surface(onClick = ...)` têm sobrecargas com onClick no início
        val ps = if ((n.endsWith("Card") || n == "Surface") && args.firstOrNull()?.let { it.name == null && it.value is Fn && !it.trailing } == true) listOf("onClick") + ps0 else ps0
        val vals = LinkedHashMap<String, Any?>()
        var i = 0
        for (a in args) {
            val k = a.name ?: if (a.trailing) (if (n == "TopAppBar") "actions" else ps.lastOrNull()?.takeIf { it != "route" } ?: "content") else ps.getOrNull(i++) ?: err("Demasiados argumentos para $n", e)
            vals[if (k == "tabs") "content" else k] = a.value
        }
        val plain = LinkedHashMap<String, Any?>()
        val slots = LinkedHashMap<String, List<UiNode>>()
        val occN = occ.merge(path, 1, Int::plus)!!
        val key = path * 1000003 + occN
        for ((k, v) in vals) when {
            v !is Fn || k.length > 2 && k.startsWith("on") && k[2].isUpperCase() || k in RAW -> plain[k] = v
            k in VALUE_FN -> plain[k] = v.call(emptyList())
            n == "AnimatedVisibility" && vals["visible"] == false -> {}
            n == "DropdownMenu" && vals["expanded"] == false -> {}
            n == "NavHost" -> slots["content"] = navHost(vals, v)
            else -> slots[k] = collect {
                val s = path
                path = s * 31 + k.hashCode() + occN
                try {
                    when {
                        n == "Scaffold" && k == "content" -> v.call(listOf(Sym("@scaffoldPadding")))
                        (n == "AnimatedContent" || n == "Crossfade") && k == "content" -> v.call(listOf(vals["targetState"]))
                        n.endsWith("Pager") && k == "content" -> {
                            val c = (vals["state"] as? PagerV)?.count ?: 1
                            for (p in 0 until minOf(c, 20)) item(emptyMap()) { v.call(listOf(p)) }
                        }
                        else -> v.call(listOf(Sym("scope")), Sym("scope"))
                    }
                } finally { path = s }
            }
        }
        out.add(UiNode(n, plain, slots, file, e.pos, key))
        return Unit
    }

    private fun item(args: Map<String, Any?>, block: () -> Unit) {
        val l = collect(block)
        cur?.add(UiNode("Item", args, mapOf("content" to l), file, curPos, path * 31 + occ.merge(path, 1, Int::plus)!!))
    }

    // ---- navegação ----

    private val routes = ArrayList<Pair<String, Fn>>()
    private fun navHost(vals: Map<String, Any?>, builder: Fn): List<UiNode> {
        val nav = vals["navController"] as? NavV ?: NavV()
        val start = vals["startDestination"] as? String ?: throw InterpError("Só são suportadas rotas em texto no NavHost", file, curPos)
        nav.start = start
        if (nav.stack.isEmpty()) nav.stack.add(start)
        val save = ArrayList(routes); routes.clear()
        return collect {
            builder.call(emptyList())
            val r = nav.stack.last()
            val mine = ArrayList(routes)
            routes.clear(); routes.addAll(save)
            val hit = mine.firstNotNullOfOrNull { (p, f) -> matchRoute(p, r)?.let { it to f } } ?: throw InterpError("Rota desconhecida: $r", file, curPos)
            branch(r.hashCode()) { hit.second.call(listOf(Rec("NavEntry", listOf("arguments" to Bundle(hit.first), "route" to r)))) }
        }
    }
    private fun matchRoute(p: String, r: String): Map<String, String>? {
        val a = p.substringBefore('?').split('/')
        val b = r.substringBefore('?').split('/')
        if (a.size != b.size) return null
        val m = HashMap<String, String>()
        for (i in a.indices) if (a[i].startsWith("{") && a[i].endsWith("}")) m[a[i].drop(1).dropLast(1)] = b[i] else if (a[i] != b[i]) return null
        r.substringAfter('?', "").split('&').filter { '=' in it }.forEach { m[it.substringBefore('=')] = it.substringAfter('=') }
        return m
    }
    private fun entryOf(n: NavV): Rec? = n.stack.lastOrNull()?.let { Rec("NavEntry", listOf("route" to it, "arguments" to Bundle(emptyMap()))) }

    // ---- funções de biblioteca ----

    private fun remember(keys: List<Any?>, f: Fn): Any? {
        if (cur == null) return f.call(emptyList())
        val k = "$path#${occ.merge(path, 1, Int::plus)}"
        used.add(k)
        memo[k]?.let { if (it.first == keys) return it.second }
        val v = f.call(emptyList())
        memo[k] = keys to v
        return v
    }

    private fun builtin(n: String, a: List<ArgV>, e: Expr): Any? {
        val v = a.map { it.value }
        fun named(k: String, i: Int): Any? = a.firstOrNull { it.name == k }?.value ?: a.filter { it.name == null }.getOrNull(i)?.value
        fun fn(): Fn = v.lastOrNull { it is Fn } as? Fn ?: err("$n precisa de uma lambda", e)
        return when (n) {
            "remember", "rememberSaveable" -> remember(a.filter { !it.trailing && it.name !in setOf("saver", "stateSaver", "calculation") }.map { it.value }.filter { it !is Fn }, fn())
            "mutableStateOf", "mutableIntStateOf", "mutableFloatStateOf", "mutableLongStateOf", "mutableDoubleStateOf", "MutableStateFlow", "MutableSharedFlow", "MutableLiveData" -> StateV(v.firstOrNull())
            "derivedStateOf" -> DerivedV(fn())
            "mutableStateListOf", "mutableListOf", "arrayListOf" -> ArrayList(v)
            "listOf", "arrayOf", "intArrayOf", "floatArrayOf", "sequenceOf", "persistentListOf" -> v.toList()
            "listOfNotNull" -> v.filterNotNull()
            "emptyList" -> emptyList<Any?>(); "emptySet" -> emptySet<Any?>(); "emptyMap" -> emptyMap<Any?, Any?>()
            "setOf" -> LinkedHashSet(v); "mutableSetOf" -> LinkedHashSet(v)
            "mapOf", "mutableMapOf", "mutableStateMapOf", "linkedMapOf", "hashMapOf" -> LinkedHashMap<Any?, Any?>().also { m -> v.forEach { p -> p as Pair<*, *>; m[p.first] = p.second } }
            "ArrayList" -> ArrayList((v.firstOrNull() as? Collection<*>) ?: emptyList<Any?>())
            "List", "MutableList", "Array" -> MutableList(named("size", 0) as Int) { i -> fn().call(listOf(i)) }
            "buildList" -> ArrayList<Any?>().also { fn().call(listOf(it), it) }
            "buildString" -> StringBuilder().also { fn().call(listOf(it), it) }.toString()
            "Pair" -> Pair(v[0], v[1]); "Triple" -> Triple(v[0], v[1], v[2])
            "maxOf" -> v.reduce { x, y -> if (compare(x, y, e) >= 0) x else y }
            "minOf", "min" -> v.reduce { x, y -> if (compare(x, y, e) <= 0) x else y }
            "max" -> v.reduce { x, y -> if (compare(x, y, e) >= 0) x else y }
            "abs" -> v[0].let { if (Num.compare(it as Number, 0) < 0) Num.neg(it) else it }
            "sin", "cos", "tan", "sqrt", "floor", "ceil", "round", "ln", "exp" -> math(n, v[0] as Number)
            "repeat" -> { for (i in 0 until v[0] as Int) fn().call(listOf(i)); Unit }
            "run" -> fn().call(emptyList())
            "with" -> fn().call(listOf(v[0]), v[0])
            "lazy" -> LazyV(fn())
            "println", "print" -> { onMessage(show(v.firstOrNull() ?: "")); Unit }
            "require", "check" -> { if (v[0] != true) throw UserThrow(exc("Condição falhou")); Unit }
            "error", "TODO" -> throw UserThrow(exc(show(v.firstOrNull() ?: "Por implementar")))
            "Exception", "RuntimeException", "IllegalStateException", "IllegalArgumentException", "Throwable" -> exc(v.firstOrNull()?.let { show(it) })
            "key" -> { val s = path; path = s * 31 + a.filter { !it.trailing }.map { it.value }.hashCode(); try { fn().call(emptyList()) } finally { path = s } }
            "Color" -> when {
                v.size == 1 && v[0] is Number -> (v[0] as Number).let { ColorV(it.toLong() and 0xFFFFFFFFL) }
                v.all { it is Int } -> ColorV.of((named("red", 0) as Int) / 255f, (named("green", 1) as Int) / 255f, (named("blue", 2) as Int) / 255f, ((named("alpha", 3) as? Int) ?: 255) / 255f)
                else -> ColorV.of((named("red", 0) as Number).toFloat(), (named("green", 1) as Number).toFloat(), (named("blue", 2) as Number).toFloat(), (named("alpha", 3) as? Number)?.toFloat() ?: 1f)
            }
            "Dp" -> Dp((v[0] as Number).toFloat())
            "isSystemInDarkTheme" -> config.dark
            "stringResource" -> resource(v[0], v.drop(1))
            "colorResource" -> config.colors[(v[0] as? Sym)?.path?.substringAfterLast('.')]?.let { ColorV(it) } ?: ColorV.NAMED["Gray"]
            "dimensionResource" -> Dp(8f)
            "LaunchedEffect", "DisposableEffect", "SideEffect", "BackHandler", "ReportDrawn" -> {
                if (n == "LaunchedEffect") warnings.add("LaunchedEffect não é executado na pré-visualização"); Unit
            }
            "delay", "enableEdgeToEdge", "awaitCancellation" -> Unit
            "launch", "async", "withContext", "coroutineScope", "runBlocking", "synchronized" -> fn().call(emptyList())
            "rememberCoroutineScope", "CoroutineScope" -> Sym("CoroutineScope")
            "rememberUpdatedState" -> StateV(v[0])
            "rememberNavController" -> remember(emptyList(), Native { NavV() })
            "composable" -> { routes.add((named("route", 0) as? String ?: err("Só são suportadas rotas em texto", e)) to fn()); Unit }
            "rememberPagerState" -> remember(emptyList(), Native { PagerV(((a.firstOrNull { it.name == "pageCount" || it.trailing }?.value ?: v.lastOrNull()) as? Fn)?.call(emptyList()) as? Int ?: 1, a.firstOrNull { it.name == "initialPage" }?.value as? Int ?: 0) })
            "SnackbarHostState" -> SnackV()
            "viewModel", "hiltViewModel", "koinViewModel" -> {
                val t = (e as? Call)?.typeArgs?.firstOrNull() ?: expectedType ?: err("Não consigo determinar o tipo do ViewModel; use viewModel<Tipo>()", e)
                val c = findClass(t) ?: err("Classe desconhecida: $t", e)
                vms.getOrPut(t) { instantiate(c, emptyList()) }
            }
            "CompositionLocalProvider" -> {
                val c = collect { fn().call(emptyList()) }
                cur?.add(UiNode(n, mapOf("values" to a.filter { !it.trailing && it.name == null }.map { it.value }), mapOf("content" to c), file, e.pos, path)); Unit
            }
            "item", "stickyHeader" -> { item(mapOf("full" to (named("span", 9) != null))) { fn().call(listOf(Sym("scope"))) }; Unit }
            "items", "itemsIndexed" -> {
                val src = a.firstOrNull { it.name == "items" || it.name == "count" }?.value ?: v.first()
                val l: List<Any?> = if (src is Int) (0 until minOf(src, MAX_ITEMS)).toList() else iter(src, e).take(MAX_ITEMS)
                val f = (a.firstOrNull { it.trailing || it.name == "itemContent" }?.value ?: err("Falta o conteúdo de $n", e)) as Fn
                val kf = a.firstOrNull { it.name == "key" }?.value as? Fn
                if (src is Collection<*> && src.size > MAX_ITEMS) warnings.add("A pré-visualização mostra só os primeiros $MAX_ITEMS elementos da lista")
                l.forEachIndexed { i, x ->
                    val k = kf?.call(if (n == "items") listOf(x) else listOf(i, x)) ?: i
                    branch(k.hashCode()) { item(emptyMap()) { f.call(if (n == "items") listOf(x) else listOf(i, x)) } }
                }
                Unit
            }
            "buildAnnotatedString" -> StringBuilder().also { fn().call(listOf(it), it) }.toString()
            "withStyle" -> fn().call(emptyList())
            else -> if (n.startsWith("animate") && n.endsWith("AsState")) StateV(named("targetValue", 0)) else NotFound
        }
    }
    private val vms = HashMap<String, Obj>()
    private fun exc(m: String?) = Rec("Exception", listOf("message" to m))

    private fun resource(id: Any?, args: List<Any?>): String {
        val n = (id as? Sym)?.path?.substringAfterLast('.') ?: return "?"
        val s = config.strings[n] ?: "@string/$n"
        return if (args.isEmpty()) s else try { s.format(*args.toTypedArray()) } catch (_: Exception) { s }
    }

    private fun math(n: String, x: Number): Any {
        val d = x.toDouble()
        val r = when (n) { "sin" -> Math.sin(d); "cos" -> Math.cos(d); "tan" -> Math.tan(d); "sqrt" -> Math.sqrt(d); "floor" -> Math.floor(d); "ceil" -> Math.ceil(d); "round" -> Math.rint(d); "ln" -> Math.log(d); else -> Math.exp(d) }
        return if (x is Float) r.toFloat() else r
    }

    // ---- métodos ----

    private fun method(t: Any?, n: String, a: List<ArgV>, e: Expr): Any? {
        exts[n]?.firstOrNull { typeIs(t, it.receiver!!) }?.let { return callFun(it, a, t, global) }
        if (t is Obj) {
            method(t.cls, n)?.let { (f, c) -> return callFun(f, a, t, Env(c.env, t)) }
            t.fields[n]?.let { val f = read(it); if (f is Fn) return f.call(a.map { x -> x.value }) }
            when (n) {
                "copy" -> {
                    val o = Obj(t.cls)
                    t.fields.forEach { (k, c) -> o.fields[k] = Cell(c.v, c.delegated) }
                    var i = 0
                    a.forEach { x -> val k = x.name ?: t.cls.decl.ctor[i++].name; o.fields[k] = Cell(x.value) }
                    return o
                }
                "equals" -> return t == a[0].value
                "compareTo" -> return compare(t, a[0].value, e)
                "hashCode" -> return t.hashCode()
                "toString" -> return show(t)
            }
            if (n.startsWith("component")) n.drop(9).toIntOrNull()?.let { return component(t, it - 1) }
        }
        if (t is ClassV) {
            if (t.decl.kind == "enum") when (n) {
                "values" -> return entries(t)
                "valueOf" -> return entries(t).firstOrNull { it.toString() == a[0].value } ?: throw UserThrow(exc("Valor inexistente: ${a[0].value}"))
            }
            t.nested[n]?.let { return instantiate(it, a) }
            companion(t)?.let { c -> method(c.cls, n)?.let { (f, k) -> return callFun(f, a, c, Env(k.env, c)) } }
            err("${t.name} não tem a função '$n'", e)
        }
        if (n == "invoke" && t is Fn) return t.call(a.map { it.value })
        val r = scope(t, n, a)
        if (r !== NotFound) return r
        val x = native(t, n, a, e)
        if (x === NotFound) err("Função não suportada na pré-visualização: ${kind(t)}.$n()", e)
        return x
    }

    private fun scope(t: Any?, n: String, a: List<ArgV>): Any? {
        val f = a.lastOrNull()?.value as? Fn
        return when (n) {
            "let" -> f!!.call(listOf(t)); "also" -> { f!!.call(listOf(t)); t }
            "run" -> f!!.call(listOf(t), t); "apply" -> { f!!.call(listOf(t), t); t }
            "takeIf" -> if (f!!.call(listOf(t)) == true) t else null
            "takeUnless" -> if (f!!.call(listOf(t)) == true) null else t
            "toString" -> if (a.isEmpty()) show(t) else NotFound
            "hashCode" -> t.hashCode()
            "equals" -> same(t, a[0].value)
            "isNullOrEmpty" -> t == null || (t as? String)?.isEmpty() ?: (t as? Collection<*>)?.isEmpty() ?: false
            "isNullOrBlank" -> t == null || (t as String).isBlank()
            "orEmpty" -> t ?: ""
            else -> NotFound
        }
    }

    private fun native(t: Any?, n: String, a: List<ArgV>, e: Expr): Any? {
        val v = a.map { it.value }
        val f = v.lastOrNull() as? Fn
        return when (t) {
            is ModV -> if (n == "then") ModV(t.ops + ((v[0] as? ModV)?.ops ?: emptyList())) else ModV(t.ops + Rec(n, a.map { it.name to it.value }))
            is StateV -> when (n) {
                "update" -> { t.value = f!!.call(listOf(t.value)); Unit }
                "updateAndGet" -> { t.value = f!!.call(listOf(t.value)); t.value }
                "asStateFlow", "asSharedFlow", "collectAsState", "collectAsStateWithLifecycle", "observeAsState", "asIntState" -> t
                "emit", "tryEmit", "postValue", "setValue" -> { t.value = v[0]; Unit }
                "getValue" -> t.value
                "component1" -> t.value
                else -> NotFound
            }
            is ColorV -> if (n == "copy") {
                fun g(k: String, d: Float) = (a.firstOrNull { it.name == k }?.value as? Number)?.toFloat() ?: d
                ColorV.of(g("red", t.r), g("green", t.g), g("blue", t.b), if (a.firstOrNull()?.name == null) (v[0] as Number).toFloat() else g("alpha", t.a))
            } else if (n == "luminance") 0.2126f * t.r + 0.7152f * t.g + 0.0722f * t.b else NotFound
            is Sym -> when {
                n == "showSnackbar" || t.path == "Toast" -> Rec(t.path + "." + n, a.map { it.name to it.value })
                n in setOf("launch", "async") -> { f!!.call(emptyList()); Sym("Job") }
                n in setOf("cancel", "join", "startActivity", "clearFocus", "performHapticFeedback") -> { if (n == "startActivity") onMessage("startActivity"); Unit }
                n == "getString" -> resource(v[0], v.drop(1))
                n == "animateFloat" || n == "animateColor" -> StateV(a.firstOrNull { it.name == "targetValue" }?.value ?: v.getOrNull(1))
                t.path == "Log" -> { onMessage("${v.getOrNull(0)}: ${show(v.getOrNull(1))}"); 0 }
                t.path == "String" && n == "format" -> if (v[0] is String) (v[0] as String).format(*v.drop(1).toTypedArray()) else (v[1] as String).format(*v.drop(2).toTypedArray())
                t.path == "System" && n == "currentTimeMillis" -> System.currentTimeMillis()
                t.path == "Random" && n == "nextInt" -> if (v.size == 2) (v[0] as Int until v[1] as Int).random() else (0 until v[0] as Int).random()
                t.path == "Random" && n == "nextFloat" -> Math.random().toFloat()
                t.path == "Random" && n == "nextBoolean" -> Math.random() < 0.5
                n == "toDp" || n == "toPx" -> v.firstOrNull()
                t.path == "UUID" -> Rec("UUID", emptyList())
                t.path == "Math" -> builtin(n, a, e)
                else -> Rec(t.path + "." + n, a.map { it.name to it.value })
            }
            is Rec -> when {
                n == "copy" -> Rec(t.name, t.args.filter { x -> a.none { it.name == x.first } } + a.map { it.name to it.value })
                t.name.startsWith("Toast.") && n == "show" -> { onMessage(show(t.pos(1))); Unit }
                n in setOf("animateFloat", "animateColor") -> StateV(a.firstOrNull { it.name == "targetValue" }?.value ?: v.getOrNull(1))
                n.startsWith("animateScroll") || n.startsWith("scrollTo") || n in setOf("hide", "show", "expand", "requestFocus") -> Unit
                t.name == "UUID" -> java.util.UUID.randomUUID().toString()
                else -> Sym(t.name + "()." + n)
            }
            is NavV -> when (n) {
                "navigate" -> { if (f != null && v.size > 1) navOptions(t, a, e); t.stack.add(v[0] as String); Unit }
                "popBackStack", "navigateUp" -> if (t.stack.size > 1) { t.stack.removeAt(t.stack.size - 1); true } else false
                "currentBackStackEntryAsState" -> StateV(entryOf(t))
                else -> NotFound
            }
            is Bundle -> when (n) {
                "getString" -> t.map[v[0]]; "getInt" -> t.map[v[0]]?.toIntOrNull() ?: 0; "getBoolean" -> t.map[v[0]] == "true"
                "getLong" -> t.map[v[0]]?.toLongOrNull() ?: 0L; "getFloat" -> t.map[v[0]]?.toFloatOrNull() ?: 0f; else -> NotFound
            }
            is PagerV -> { if (n.contains("ScrollToPage")) t.page = (v[0] as Int).coerceIn(0, maxOf(0, t.count - 1)); Unit }
            is SnackV -> { if (n == "showSnackbar") onMessage(show(a.firstOrNull { it.name == "message" }?.value ?: v[0])); Sym("SnackbarResult.Dismissed") }
            is DrawV -> when {
                n.startsWith("draw") -> { t.cmds.add(Rec(n, a.map { it.name to it.value })); Unit }
                n == "toPx" -> 0f
                n in setOf("rotate", "scale", "translate", "clipRect", "inset") -> { warnings.add("$n dentro de Canvas é ignorado na pré-visualização"); f?.call(emptyList(), t) }
                else -> NotFound
            }
            is Dp -> when (n) { "toPx" -> t.v * DENSITY; "roundToPx" -> (t.v * DENSITY).toInt(); "coerceAtLeast" -> Dp(maxOf(t.v, (v[0] as Dp).v)); "coerceAtMost" -> Dp(minOf(t.v, (v[0] as Dp).v)); "compareTo" -> compare(t, v[0], e); else -> NotFound }
            is StringBuilder -> when (n) { "append" -> t.append(show(v[0])); "appendLine" -> t.append(show(v.firstOrNull() ?: "")).append('\n'); "clear" -> t.clear(); else -> NotFound }
            is Boolean -> if (n == "not") !t else NotFound
            is Number -> number(t, n, v, e)
            is Char -> when (n) { "isDigit" -> t.isDigit(); "isLetter" -> t.isLetter(); "isLetterOrDigit" -> t.isLetterOrDigit(); "isWhitespace" -> t.isWhitespace(); "isUpperCase" -> t.isUpperCase(); "uppercaseChar" -> t.uppercaseChar(); "uppercase" -> t.uppercase(); "lowercaseChar" -> t.lowercaseChar(); "digitToInt" -> t.digitToInt(); else -> NotFound }
            is String -> string(t, n, a, v, f, e)
            is Map<*, *> -> map(t, n, v, f, e)
            is Iterable<*> -> list(t, n, a, v, f, e)
            is Pair<*, *> -> if (n == "copy") Pair(a.firstOrNull { it.name == "first" }?.value ?: t.first, a.firstOrNull { it.name == "second" }?.value ?: t.second) else NotFound
            else -> NotFound
        }
    }

    private fun navOptions(t: NavV, a: List<ArgV>, e: Expr) {
        // popUpTo(...) { inclusive = true }: limpa a pilha até à rota indicada
        val l = (a.last().value as? Closure)?.l ?: return
        l.body.stmts.filterIsInstance<Call>().firstOrNull { (it.callee as? Name)?.name == "popUpTo" }?.let { c ->
            val route = (c.args.firstOrNull()?.value as? Lit)?.value as? String ?: t.start ?: return
            val inc = ((c.args.lastOrNull()?.value as? Lambda)?.body?.stmts?.firstOrNull() as? Assign)?.let { (it.value as? Lit)?.value == true } ?: false
            val i = t.stack.lastIndexOf(route)
            if (i >= 0) while (t.stack.size > i + if (inc) 0 else 1) t.stack.removeAt(t.stack.size - 1)
        }
    }

    private fun number(t: Number, n: String, v: List<Any?>, e: Expr): Any? = when (n) {
        "toInt" -> t.toInt(); "toLong" -> t.toLong(); "toFloat" -> t.toFloat(); "toDouble" -> t.toDouble()
        "roundToInt" -> Math.round(t.toDouble()).toInt()
        "coerceIn" -> { val lo: Any?; val hi: Any?; if (v.size == 2) { lo = v[0]; hi = v[1] } else { lo = nativeField(v[0]!!, "start").let { if (it === NotFound) (v[0] as IntRange).first else it }; hi = nativeField(v[0]!!, "endInclusive") }
            if (compare(t, lo, e) < 0) lo else if (compare(t, hi, e) > 0) hi else t }
        "coerceAtLeast" -> if (compare(t, v[0], e) < 0) v[0] else t
        "coerceAtMost" -> if (compare(t, v[0], e) > 0) v[0] else t
        "plus" -> Num.op("+", t, v[0] as Number); "minus" -> Num.op("-", t, v[0] as Number); "times" -> Num.op("*", t, v[0] as Number); "div" -> Num.op("/", t, v[0] as Number)
        "rem", "mod" -> if (n == "mod" && t is Int && v[0] is Int) Math.floorMod(t, v[0] as Int) else Num.op("%", t, v[0] as Number)
        "inc" -> Num.op("+", t, 1); "dec" -> Num.op("-", t, 1); "compareTo" -> compare(t, v[0], e)
        "pow" -> Math.pow(t.toDouble(), (v[0] as Number).toDouble()).let { if (t is Float) it.toFloat() else it }
        else -> NotFound
    }

    private fun string(t: String, n: String, a: List<ArgV>, v: List<Any?>, f: Fn?, e: Expr): Any? {
        fun s(i: Int) = show(v[i])
        val ic = a.any { it.name == "ignoreCase" && it.value == true }
        return when (n) {
            "uppercase", "toUpperCase" -> t.uppercase(); "lowercase", "toLowerCase" -> t.lowercase(); "trim" -> t.trim(); "isEmpty" -> t.isEmpty(); "isNotEmpty" -> t.isNotEmpty()
            "isBlank" -> t.isBlank(); "isNotBlank" -> t.isNotBlank(); "length" -> t.length
            "contains" -> if (v[0] is Rec) false else t.contains(s(0), ic || v.getOrNull(1) == true); "startsWith" -> t.startsWith(s(0), ic); "endsWith" -> t.endsWith(s(0), ic)
            "replace" -> t.replace(s(0), s(1)); "split" -> t.split(*v.filter { it is String || it is Char }.map { it.toString() }.toTypedArray()); "lines" -> t.lines()
            "substring" -> if (v.size == 2) t.substring(v[0] as Int, v[1] as Int) else t.substring(v[0] as Int)
            "substringBefore" -> t.substringBefore(s(0)); "substringAfter" -> t.substringAfter(s(0)); "substringAfterLast" -> t.substringAfterLast(s(0)); "substringBeforeLast" -> t.substringBeforeLast(s(0))
            "removePrefix" -> t.removePrefix(s(0)); "removeSuffix" -> t.removeSuffix(s(0)); "indexOf" -> t.indexOf(s(0))
            "toInt" -> t.toIntOrNull() ?: throw UserThrow(exc("Número inválido: \"$t\"")); "toIntOrNull" -> t.toIntOrNull(); "toLongOrNull" -> t.toLongOrNull(); "toLong" -> t.toLongOrNull() ?: throw UserThrow(exc("Número inválido: \"$t\""))
            "toFloatOrNull" -> t.toFloatOrNull(); "toDoubleOrNull" -> t.toDoubleOrNull(); "toFloat" -> t.toFloatOrNull() ?: throw UserThrow(exc("Número inválido: \"$t\"")); "toDouble" -> t.toDoubleOrNull() ?: throw UserThrow(exc("Número inválido: \"$t\""))
            "take" -> t.take(v[0] as Int); "takeLast" -> t.takeLast(v[0] as Int); "drop" -> t.drop(v[0] as Int); "dropLast" -> t.dropLast(v[0] as Int); "repeat" -> t.repeat((v[0] as Int).coerceIn(0, 10000))
            "padStart" -> t.padStart(v[0] as Int, v.getOrNull(1) as? Char ?: ' '); "padEnd" -> t.padEnd(v[0] as Int, v.getOrNull(1) as? Char ?: ' '); "reversed" -> t.reversed()
            "format" -> t.format(*v.toTypedArray()); "trimIndent" -> t.trimIndent(); "trimMargin" -> t.trimMargin(); "plus" -> t + s(0); "equals" -> t.equals(v[0] as? String, ic || v.getOrNull(1) == true)
            "compareTo" -> t.compareTo(s(0)); "toRegex" -> Rec("Regex", listOf(null to t)); "capitalize" -> t.replaceFirstChar { it.uppercase() }
            "replaceFirstChar" -> if (t.isEmpty()) t else show(f!!.call(listOf(t[0]))) + t.drop(1)
            "ifEmpty" -> if (t.isEmpty()) f!!.call(emptyList()) else t; "ifBlank" -> if (t.isBlank()) f!!.call(emptyList()) else t
            "filter" -> t.filter { f!!.call(listOf(it)) == true }; "toList" -> t.toList(); "get" -> t[v[0] as Int]
            else -> list(t.toList(), n, a, v, f, e)
        }
    }

    private fun map(t: Map<*, *>, n: String, v: List<Any?>, f: Fn?, e: Expr): Any? {
        @Suppress("UNCHECKED_CAST") val m = t as? MutableMap<Any?, Any?>
        return when (n) {
            "get" -> t[v[0]]; "getOrDefault" -> t[v[0]] ?: v[1]; "getOrElse" -> t[v[0]] ?: f!!.call(emptyList()); "getValue" -> t[v[0]] ?: err("Chave inexistente", e)
            "containsKey", "contains" -> t.containsKey(v[0]); "containsValue" -> t.containsValue(v[0]); "isEmpty" -> t.isEmpty(); "isNotEmpty" -> t.isNotEmpty()
            "put", "set" -> m!!.put(v[0], v[1]); "remove" -> m!!.remove(v[0]); "clear" -> { m!!.clear(); Unit }; "putAll" -> { m!!.putAll(v[0] as Map<*, *>); Unit }
            "getOrPut" -> m!![v[0]] ?: f!!.call(emptyList()).also { m[v[0]] = it }
            "toMap", "toMutableMap" -> LinkedHashMap(t); "toList" -> t.entries.map { Pair(it.key, it.value) }
            "mapValues" -> LinkedHashMap<Any?, Any?>().also { r -> t.entries.forEach { x -> r[x.key] = f!!.call(listOf(x)) } }
            "filterKeys" -> t.filterKeys { f!!.call(listOf(it)) == true }; "filterValues" -> t.filterValues { f!!.call(listOf(it)) == true }
            "filter" -> t.entries.filter { f!!.call(listOf(it)) == true }.associate { it.key to it.value }
            else -> list(t.entries, n, v.map { ArgV(null, it) }, v, f, e)
        }
    }

    private fun list(t: Iterable<*>, n: String, a: List<ArgV>, v: List<Any?>, f: Fn?, e: Expr): Any? {
        fun c(x: Any?): Any? = f!!.call(listOf(x))
        fun ok(x: Any?): Boolean = c(x) == true
        val l: Collection<*> = t as? Collection<*> ?: t.toList()
        @Suppress("UNCHECKED_CAST") val m = t as? MutableCollection<Any?>
        @Suppress("UNCHECKED_CAST") val ml = t as? MutableList<Any?>
        val cmp = Comparator<Any?> { x, y -> compare(x, y, e) }
        return when (n) {
            "forEach" -> { for (x in l.toList()) c(x); Unit }
            "forEachIndexed" -> { l.toList().forEachIndexed { i, x -> f!!.call(listOf(i, x)) }; Unit }
            "map" -> l.map { c(it) }; "mapIndexed" -> l.mapIndexed { i, x -> f!!.call(listOf(i, x)) }; "mapNotNull" -> l.mapNotNull { c(it) }
            "flatMap" -> l.flatMap { iter(c(it), e) }; "flatten" -> l.flatMap { iter(it, e) }
            "filter" -> l.filter { ok(it) }; "filterNot" -> l.filterNot { ok(it) }; "filterNotNull" -> l.filterNotNull()
            "filterIndexed" -> l.filterIndexed { i, x -> f!!.call(listOf(i, x)) == true }
            "any" -> if (f == null) l.isNotEmpty() else l.any { ok(it) }; "all" -> l.all { ok(it) }; "none" -> if (f == null) l.isEmpty() else l.none { ok(it) }
            "count" -> if (f == null) l.size else l.count { ok(it) }
            "find", "firstOrNull" -> if (f == null) l.firstOrNull() else l.firstOrNull { ok(it) }
            "first" -> if (f == null) l.first() else l.first { ok(it) }
            "last" -> if (f == null) l.last() else l.last { ok(it) }; "lastOrNull" -> if (f == null) l.lastOrNull() else l.lastOrNull { ok(it) }
            "single" -> if (f == null) l.single() else l.single { ok(it) }
            "indexOf" -> l.indexOf(v[0]); "indexOfFirst" -> l.indexOfFirst { ok(it) }; "contains" -> l.contains(v[0]); "containsAll" -> l.containsAll(v[0] as Collection<*>)
            "isEmpty" -> l.isEmpty(); "isNotEmpty" -> l.isNotEmpty(); "getOrNull" -> l.toList().getOrNull(v[0] as Int); "get", "elementAt" -> l.toList()[v[0] as Int]
            "getOrElse" -> l.toList().let { x -> val i = v[0] as Int; if (i in x.indices) x[i] else c(i) }
            "take" -> l.take(v[0] as Int); "drop" -> l.drop(v[0] as Int); "takeLast" -> l.toList().takeLast(v[0] as Int); "dropLast" -> l.toList().dropLast(v[0] as Int)
            "takeWhile" -> l.takeWhile { ok(it) }; "dropWhile" -> l.dropWhile { ok(it) }
            "reversed", "asReversed" -> l.reversed(); "shuffled" -> l.shuffled(); "distinct" -> l.distinct(); "distinctBy" -> l.distinctBy { c(it) }; "random" -> l.random()
            "sorted" -> l.sortedWith(cmp); "sortedDescending" -> l.sortedWith(cmp.reversed())
            "sortedBy" -> l.sortedWith { x, y -> compare(c(x), c(y), e) }; "sortedByDescending" -> l.sortedWith { x, y -> compare(c(y), c(x), e) }
            "sum" -> l.fold(0 as Any) { s, x -> Num.op("+", s as Number, x as Number) }
            "sumOf" -> l.fold(0 as Any) { s, x -> Num.op("+", s as Number, c(x) as Number) }
            "average" -> l.map { (it as Number).toDouble() }.average()
            "max", "maxOrNull" -> l.maxWithOrNull(cmp); "min", "minOrNull" -> l.minWithOrNull(cmp)
            "maxBy", "maxByOrNull" -> l.maxWithOrNull { x, y -> compare(c(x), c(y), e) }; "minBy", "minByOrNull" -> l.minWithOrNull { x, y -> compare(c(x), c(y), e) }
            "maxOf" -> l.map { c(it) }.maxWith(cmp); "minOf" -> l.map { c(it) }.minWith(cmp)
            "groupBy" -> LinkedHashMap<Any?, MutableList<Any?>>().also { g -> l.forEach { x -> g.getOrPut(c(x)) { ArrayList() }.add(x) } }
            "associateWith" -> LinkedHashMap<Any?, Any?>().also { g -> l.forEach { g[it] = c(it) } }; "associateBy" -> LinkedHashMap<Any?, Any?>().also { g -> l.forEach { g[c(it)] = it } }
            "associate" -> LinkedHashMap<Any?, Any?>().also { g -> l.forEach { val p = c(it) as Pair<*, *>; g[p.first] = p.second } }
            "partition" -> l.partition { ok(it) }; "zip" -> l.zip(iter(v[0], e)); "chunked" -> l.chunked(v[0] as Int); "windowed" -> l.windowed(v[0] as Int)
            "withIndex" -> l.withIndex().toList(); "fold" -> l.fold(v[0]) { s, x -> f!!.call(listOf(s, x)) }; "reduce" -> l.reduce { s, x -> f!!.call(listOf(s, x)) }
            "joinToString" -> {
                fun s(k: String, i: Int, d: String) = (a.firstOrNull { it.name == k }?.value ?: a.filter { it.name == null && it.value !is Fn }.getOrNull(i)?.value) as? String ?: d
                l.joinToString(s("separator", 0, ", "), s("prefix", 1, ""), s("postfix", 2, "")) { if (f != null) show(c(it)) else show(it) }
            }
            "toList", "toMutableList", "toMutableStateList", "asSequence", "toTypedArray", "asList", "toImmutableList" -> ArrayList(l); "toSet", "toMutableSet" -> LinkedHashSet(l)
            "toMap" -> LinkedHashMap<Any?, Any?>().also { g -> l.forEach { val p = it as Pair<*, *>; g[p.first] = p.second } }
            "subList", "slice" -> if (v.size == 2) l.toList().subList(v[0] as Int, v[1] as Int) else l.toList().slice(v[0] as IntRange)
            "plus" -> arith("+", t, v[0], e); "minus" -> arith("-", t, v[0], e); "ifEmpty" -> if (l.isEmpty()) f!!.call(emptyList()) else t; "onEach" -> { l.forEach { c(it) }; t }
            "add" -> if (v.size == 2) { ml!!.add(v[0] as Int, v[1]); Unit } else m!!.add(v[0])
            "addAll" -> if (v.size == 2) ml!!.addAll(v[0] as Int, v[1] as Collection<*>) else m!!.addAll(v[0] as Collection<*>)
            "remove" -> m!!.remove(v[0]); "removeAt" -> ml!!.removeAt(v[0] as Int); "removeAll" -> if (f != null) m!!.removeAll { ok(it) } else m!!.removeAll((v[0] as Collection<*>).toSet())
            "removeIf" -> m!!.removeAll { ok(it) }; "clear" -> { m!!.clear(); Unit }; "set" -> ml!!.set(v[0] as Int, v[1]); "removeLast", "removeLastOrNull" -> if (ml!!.isEmpty()) null else ml.removeAt(ml.size - 1); "removeFirst" -> ml!!.removeAt(0)
            "sortBy" -> { ml!!.sortWith { x, y -> compare(c(x), c(y), e) }; Unit }; "shuffle" -> { ml!!.shuffle(); Unit }
            else -> NotFound
        }
    }

    companion object {
        const val MAX_STEPS = 1_500_000
        const val MAX_ITEMS = 100
        const val DENSITY = 2.75f
        private val PKG_ROOTS = setOf("androidx", "android", "kotlin", "java")
        private val RAW = setOf("indicator", "divider", "transitionSpec", "contentKey", "properties", "confirmValueChange", "snackbar", "dragHandle")
        private val MODIFIER_NAMES = Library.MODIFIERS.map { it.substringBefore('(').substringBefore(' ') }.toSet()
        private val VALUE_FN = setOf("progress")
        private val SCROLLS = setOf("rememberScrollState", "rememberLazyListState", "rememberLazyGridState")
    }
}
