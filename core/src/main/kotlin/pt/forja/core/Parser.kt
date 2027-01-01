package pt.forja.core

class ParseError(message: String, val pos: Int) : Exception(message)

sealed class Expr { var pos = 0; var id = 0 }
class Lit(val value: Any?) : Expr()
class Template(val parts: List<Expr>) : Expr()
class Name(val name: String) : Expr()
class Member(val target: Expr, val name: String, val safe: Boolean) : Expr()
class Arg(val name: String?, val value: Expr, val trailing: Boolean = false, val spread: Boolean = false)
class Call(val callee: Expr, val args: List<Arg>, val typeArgs: List<String>) : Expr()
class Index(val target: Expr, val args: List<Expr>) : Expr()
class Unary(val op: String, val e: Expr) : Expr()
class Postfix(val op: String, val e: Expr) : Expr()
class Binary(val op: String, val l: Expr, val r: Expr) : Expr()
class Infix(val name: String, val l: Expr, val r: Expr) : Expr()
class Assign(val target: Expr, val op: String, val value: Expr) : Expr()
class TypeCheck(val e: Expr, val type: String, val neg: Boolean) : Expr()
class Cast(val e: Expr, val type: String, val safe: Boolean) : Expr()
class Lambda(val params: List<List<String>>, val explicit: Boolean, val body: Block) : Expr()
class Block(val stmts: List<Expr>) : Expr()
class If(val cond: Expr, val then: Expr, val els: Expr?) : Expr()
class Branch(val conds: List<Cond>, val body: Expr)
class Cond(val kind: String, val e: Expr?, val type: String?, val neg: Boolean)
class When(val subject: Expr?, val bind: String?, val branches: List<Branch>) : Expr()
class For(val names: List<String>, val iter: Expr, val body: Expr) : Expr()
class While(val cond: Expr, val body: Expr, val doWhile: Boolean) : Expr()
class Return(val e: Expr?, val label: String?) : Expr()
class Jump(val isBreak: Boolean) : Expr()
class Throw(val e: Expr) : Expr()
class Try(val body: Block, val catchName: String?, val catch: Block?, val fin: Block?) : Expr()
class FunRef(val target: Expr?, val name: String) : Expr()
class DeclStmt(val decl: Decl) : Expr()
class ObjectLit(val decl: ClassDecl) : Expr()

class Param(val name: String, val type: String, val default: Expr?, val prop: Boolean, val vararg: Boolean)
class Annotation(val name: String, val args: List<Arg>)

sealed class Decl {
    abstract val name: String
    var pos = 0
    var end = 0
    var file = ""
    var annotations: List<Annotation> = emptyList()
    fun has(a: String) = annotations.any { it.name.substringAfterLast('.') == a }
}
class FunDecl(
    override val name: String, val receiver: String?, val params: List<Param>, val ret: String?, val body: Expr?
) : Decl()
class PropDecl(
    override val name: String, val names: List<String>, val isVar: Boolean, val type: String?, val receiver: String?,
    val init: Expr?, val delegate: Expr?, val getter: Expr?
) : Decl()
class ClassDecl(
    override val name: String, val kind: String, val data: Boolean, val ctor: List<Param>, val supers: List<Pair<String, List<Arg>>>,
    val members: List<Decl>, val entries: List<Pair<String, List<Arg>>>, val inits: List<Expr>
) : Decl()

class KtFile(val path: String, val pkg: String, val imports: List<String>, val decls: List<Decl>, val errors: List<ParseError>)

/** Parser de um subconjunto alargado de Kotlin, suficiente para código Compose habitual. */
class Parser(private val src: String, private val path: String = "", private val base: Int = 0) {
    private val toks = Lexer.lex(src).filter { it.type != T.COMMENT }
    private var p = 0
    private var paren = 0
    private val t get() = toks[p]
    private fun at(o: Int) = toks[minOf(p + o, toks.size - 1)]
    private fun isT(s: String) = t.text == s && t.type != T.STRING && t.type != T.CHAR
    private fun eat(s: String): Boolean = if (isT(s)) { p++; true } else false
    private fun fail(m: String, at: Token = t): Nothing = throw ParseError(m, base + at.start)
    private fun expect(s: String) {
        if (!eat(s)) fail("Esperava '$s' mas encontrei ${if (t.type == T.EOF) "o fim do ficheiro" else "'${t.text}'"}")
    }
    private fun ident(): String {
        if (t.type != T.IDENT) fail("Esperava um nome mas encontrei ${if (t.type == T.EOF) "o fim do ficheiro" else "'${t.text}'"}")
        return toks[p++].text.trim('`')
    }
    private fun <E : Expr> E.at(pos: Int): E { this.pos = base + pos; id = nextId(); return this }

    fun parseFile(): KtFile {
        val imports = ArrayList<String>()
        val decls = ArrayList<Decl>()
        val errors = ArrayList<ParseError>()
        var pkg = ""
        while (t.type != T.EOF) {
            val start = p
            try {
                when {
                    isT("package") -> { p++; pkg = dotted() }
                    isT("import") && t.nl || isT("import") && p == 0 -> {
                        p++
                        var n = dotted()
                        if (isT("as")) { p++; n += " as " + ident() }
                        imports.add(n)
                    }
                    isT("@") || t.type == T.ANNOTATION && t.text.startsWith("@file:") -> {
                        p++; if (isT("(")) args()
                    }
                    else -> decls.add(decl())
                }
            } catch (e: ParseError) {
                errors.add(e)
                paren = 0
                if (p == start) p++
                sync(start)
            }
        }
        decls.forEach { it.file = path }
        return KtFile(path, pkg, imports, decls, errors)
    }

    /** Avança para a próxima declaração no nível exterior depois de um erro. */
    private fun sync(from: Int) {
        var d = 0
        for (i in from until p) if (toks[i].text == "{") d++ else if (toks[i].text == "}") d--
        while (t.type != T.EOF) {
            if (d <= 0 && t.nl && (t.type == T.ANNOTATION || t.text in DECL_START)) return
            if (t.text == "{") d++ else if (t.text == "}") d--
            p++
        }
    }

    private fun dotted(): String {
        val sb = StringBuilder(toks[p++].text)
        while (isT(".") ) { p++; sb.append('.').append(toks[p++].text) }
        return sb.toString()
    }

    fun parseExpressionOnly(): Expr {
        val e = expr()
        if (t.type != T.EOF) fail("Expressão inválida perto de '${t.text}'")
        return e
    }

    // ---- declarações ----

    private fun annotations(): List<Annotation> {
        val out = ArrayList<Annotation>()
        while (t.type == T.ANNOTATION) {
            val n = toks[p++].text.drop(1).substringAfter(':')
            if (isT("<")) typeArgs()
            out.add(Annotation(n, if (isT("(") && t.start == toks[p - 1].end) args() else emptyList()))
        }
        return out
    }

    private fun isModifier(): Boolean {
        if (t.type != T.IDENT || t.text !in MODIFIERS) return false
        val n = at(1)
        return n.type == T.ANNOTATION || n.text in MODIFIERS || n.text in DECL_KW || n.text == "init"
    }

    private fun startsDecl(): Boolean = t.type == T.ANNOTATION || isModifier() || t.type == T.KEYWORD && (
        t.text == "val" || t.text == "var" || t.text == "fun" && at(1).text != "(" || t.text == "class" || t.text == "interface" ||
            t.text == "typealias" || t.text == "object" && at(1).type == T.IDENT)

    private fun decl(): Decl {
        val s = t
        val ann = ArrayList(annotations())
        val mods = HashSet<String>()
        while (isModifier() || t.type == T.ANNOTATION) {
            if (t.type == T.ANNOTATION) ann.addAll(annotations()) else mods.add(toks[p++].text)
        }
        val d = when {
            isT("fun") -> funDecl()
            isT("val") || isT("var") -> propDecl()
            isT("class") || isT("interface") || isT("object") -> classDecl(mods)
            isT("typealias") -> {
                p++; val n = ident(); if (isT("<")) typeArgs(); expect("="); type()
                PropDecl(n, listOf(n), false, null, null, null, null, null)
            }
            else -> fail("Declaração inesperada: '${t.text}'")
        }
        d.annotations = ann
        d.pos = base + s.start
        d.end = base + toks[p - 1].end
        d.file = path
        return d
    }

    /** Lê `Recetor.nome` ou `nome`, com genéricos no recetor. */
    private fun receiverAndName(): Pair<String?, String> {
        val parts = arrayListOf(ident())
        while (true) {
            if (isT("<")) typeArgs()
            eat("?")
            if (isT(".") || isT("?.")) { p++; parts.add(ident()) } else break
        }
        return (if (parts.size > 1) parts[parts.size - 2] else null) to parts.last()
    }

    private fun funDecl(): FunDecl {
        expect("fun")
        if (isT("<")) typeArgs()
        val (recv, name) = receiverAndName()
        val ps = params()
        val ret = if (eat(":")) type() else null
        if (isT("where")) while (!isT("{") && !isT("=") && t.type != T.EOF) p++
        val body = when {
            eat("=") -> expr()
            isT("{") -> block()
            else -> null
        }
        return FunDecl(name, recv, ps, ret, body)
    }

    private fun params(): List<Param> {
        expect("(")
        val out = ArrayList<Param>()
        val save = paren; paren = 1
        while (!isT(")")) {
            annotations()
            var prop = false
            var va = false
            while (t.text in PARAM_MODS && (at(1).type == T.IDENT || at(1).type == T.KEYWORD)) { if (t.text == "vararg") va = true; p++ }
            if (isT("val") || isT("var")) { prop = true; p++ }
            val n = ident()
            expect(":")
            val ty = type()
            val def = if (eat("=")) expr() else null
            out.add(Param(n, ty, def, prop, va))
            if (!eat(",")) break
        }
        paren = save
        expect(")")
        return out
    }

    private fun propDecl(): PropDecl {
        val isVar = toks[p++].text == "var"
        if (isT("<")) typeArgs()
        val names: List<String>
        var recv: String? = null
        if (eat("(")) {
            val l = ArrayList<String>()
            while (!isT(")")) { l.add(ident()); if (eat(":")) type(); if (!eat(",")) break }
            expect(")")
            names = l
        } else {
            val (r, n) = receiverAndName()
            recv = r; names = listOf(n)
        }
        val ty = if (eat(":")) type() else null
        var init: Expr? = null
        var del: Expr? = null
        if (eat("=")) init = expr() else if (isT("by")) { p++; del = expr() }
        var getter: Expr? = null
        while (true) {
            val save = p
            eat(";")
            while (t.text in setOf("private", "internal", "protected", "public") && at(1).text in setOf("get", "set")) p++
            if (isT("get") && at(1).text == "(") {
                p += 2; expect(")"); if (eat(":")) type()
                getter = if (eat("=")) expr() else block()
            } else if (isT("set") && (t.nl || p > save)) {
                p++
                if (eat("(")) { ident(); if (eat(":")) type(); expect(")"); if (eat("=")) expr() else block() }
            } else { p = save; break }
        }
        return PropDecl(names[0], names, isVar, ty, recv, init, del, getter)
    }

    private fun classDecl(mods: Set<String>): ClassDecl {
        val kw = toks[p++].text
        val kind = when { "enum" in mods -> "enum"; "companion" in mods -> "companion"; else -> kw }
        val name = if (t.type == T.IDENT && !(kind == "companion" && isT("{"))) ident() else "Companion"
        if (isT("<")) typeArgs()
        return classRest(name, kind, "data" in mods)
    }

    private fun classRest(name: String, kind: String, data: Boolean): ClassDecl {
        while (t.text in MODIFIERS && at(1).text == "constructor" || t.type == T.ANNOTATION && !t.nl) p++
        if (isT("constructor")) p++
        val ctor = if (isT("(")) params() else emptyList()
        val supers = ArrayList<Pair<String, List<Arg>>>()
        if (eat(":")) do {
            val n = type()
            supers.add(n to if (isT("(")) args() else emptyList())
            if (isT("by")) { p++; expr() }
        } while (eat(","))
        val members = ArrayList<Decl>()
        val entries = ArrayList<Pair<String, List<Arg>>>()
        val inits = ArrayList<Expr>()
        if (isT("{")) {
            p++
            val save = paren; paren = 0
            if (kind == "enum") {
                while (t.type == T.IDENT || t.type == T.ANNOTATION) {
                    annotations()
                    val n = ident()
                    entries.add(n to if (isT("(")) args() else emptyList())
                    if (isT("{")) skipBraces()
                    if (!eat(",")) break
                }
                eat(";")
            }
            while (!isT("}")) {
                if (t.type == T.EOF) fail("Falta fechar '}' de $name")
                if (eat(";")) continue
                if (isT("init") && at(1).text == "{") { p++; inits.add(block()); continue }
                if (isT("constructor")) fail("Construtores secundários não são suportados na pré-visualização")
                members.add(decl())
            }
            expect("}")
            paren = save
        }
        return ClassDecl(name, kind, data, ctor, supers, members, entries, inits)
    }

    private fun skipBraces() {
        var d = 0
        do { if (isT("{")) d++; if (isT("}")) d--; p++ } while (d > 0 && t.type != T.EOF)
    }

    // ---- tipos ----

    private fun type(): String {
        while (t.type == T.ANNOTATION) annotations()
        if (isT("suspend")) p++
        if (isT("in") || isT("out") && at(1).type == T.IDENT) p++
        if (eat("*")) return "*"
        val sb = StringBuilder()
        if (eat("(")) {
            val save = paren; paren = 1
            while (!isT(")")) {
                if (t.type == T.IDENT && at(1).text == ":") p += 2
                type(); if (!eat(",")) break
            }
            paren = save
            expect(")")
            sb.append("()")
        } else {
            sb.append(ident())
            if (isT("<")) sb.append("<").append(typeArgs().joinToString(",")).append(">")
            while (isT(".") ) {
                if (at(1).text == "(") { p++; return type() }
                p++; sb.append('.').append(ident())
                if (isT("<")) sb.append("<").append(typeArgs().joinToString(",")).append(">")
            }
        }
        if (sb.startsWith("()") && isT("->")) { p++; type(); sb.append("->") }
        while (isT("?")) { p++; sb.append("?") }
        if (isT("&") ) { p++; type() }
        return sb.toString()
    }

    private fun typeArgs(): List<String> {
        expect("<")
        val out = ArrayList<String>()
        while (!isT(">")) {
            if (isT("reified")) p++
            out.add(type())
            if (eat(":")) type()
            if (!eat(",")) break
        }
        expect(">")
        return out
    }

    // ---- instruções ----

    fun block(): Block {
        val s = t
        expect("{")
        val save = paren; paren = 0
        val b = stmts(s)
        paren = save
        return b
    }

    private fun stmts(open: Token): Block {
        val l = ArrayList<Expr>()
        while (!isT("}")) {
            if (t.type == T.EOF) fail("Falta fechar '}'", open)
            if (eat(";")) continue
            l.add(stmt())
            if (!isT("}") && !isT(";") && !t.nl) fail("Inesperado: '${t.text}'")
        }
        expect("}")
        return Block(l).at(open.start)
    }

    private fun stmt(): Expr {
        val s = t
        if (t.type == T.ANNOTATION) {
            // a anotação tanto pode ser de uma declaração como de uma expressão
            val save = p
            annotations()
            if (startsDecl()) p = save else return stmt()
        }
        if (startsDecl()) return DeclStmt(decl()).at(s.start)
        if (isT("for")) {
            p++; expect("(")
            val save = paren; paren = 1
            val names = ArrayList<String>()
            if (eat("(")) { while (!isT(")")) { names.add(ident()); if (!eat(",")) break }; expect(")") } else names.add(ident())
            if (eat(":")) type()
            expect("in")
            val it = expr()
            paren = save
            expect(")")
            return For(names, it, body()).at(s.start)
        }
        if (isT("while")) { p++; val c = condition(); return While(c, body(), false).at(s.start) }
        if (isT("do")) { p++; val b = block(); expect("while"); return While(condition(), b, true).at(s.start) }
        val e = expr()
        if (t.type == T.OP && t.text in ASSIGN && !t.nl) {
            val op = toks[p++].text
            return Assign(e, op, expr()).at(s.start)
        }
        return e
    }

    private fun condition(): Expr {
        expect("(")
        val save = paren; paren = 1
        val e = expr()
        paren = save
        expect(")")
        return e
    }

    private fun body(): Expr = if (isT("{")) block() else stmt()

    // ---- expressões ----

    fun expr(): Expr = binary(0)

    private fun cont() = !t.nl || paren > 0

    private fun binary(min: Int): Expr {
        var l = unary()
        while (true) {
            val s = t
            val op = s.text
            if (s.type == T.STRING || s.type == T.CHAR || s.type == T.NUMBER || s.type == T.EOF) return l
            if (op == "as" && cont()) {
                p++
                val safe = isT("?") && at(1).start == t.end || isT("?")
                if (safe) p++
                l = Cast(l, type(), safe).at(s.start); continue
            }
            val neg = op == "!" && !s.nl && at(1).start == s.end && (at(1).text == "is" || at(1).text == "in")
            if (op == "is" || neg && at(1).text == "is") {
                if (min > 6 || !cont()) return l
                p += if (neg) 2 else 1
                l = TypeCheck(l, type(), neg).at(s.start); continue
            }
            if (op == "in" || neg) {
                if (min > 6 || !cont()) return l
                p += if (neg) 2 else 1
                val b = Binary("in", l, binary(7)).at(s.start)
                l = if (neg) Unary("!", b).at(s.start) else b; continue
            }
            val prec = PREC[op]
            if (prec != null && s.type == T.OP) {
                if (prec < min) return l
                if (!cont() && op !in CONT_OPS) return l
                p++
                l = Binary(op, l, binary(prec + 1)).at(s.start); continue
            }
            if (s.type == T.IDENT && cont() && !s.nl && min <= 8 && op !in NOT_INFIX && at(1).type != T.EOF && canStart(at(1))) {
                p++
                l = Infix(op, l, binary(9)).at(s.start); continue
            }
            return l
        }
    }

    private fun canStart(k: Token) = k.type == T.IDENT || k.type == T.NUMBER || k.type == T.STRING || k.type == T.CHAR ||
        k.text in setOf("(", "{", "-", "this", "if", "true", "false", "null", "when")

    private fun unary(): Expr {
        val s = t
        if (s.type == T.OP && s.text in setOf("-", "+", "!", "++", "--")) {
            p++
            val e = unary()
            if (e is Lit && s.text == "-" && e.value is Number) return Lit(Num.neg(e.value)).at(s.start)
            return Unary(s.text, e).at(s.start)
        }
        if (s.type == T.ANNOTATION) { annotations(); return unary() }
        return postfix(primary())
    }

    private fun postfix(e0: Expr): Expr {
        var e = e0
        while (true) {
            val s = t
            when {
                isT(".") || isT("?.") -> {
                    p++
                    val n = if (t.type == T.KEYWORD && t.text == "class") toks[p++].text else ident()
                    e = Member(e, n, s.text == "?.").at(at(-1).start)
                }
                isT("::") -> { p++; e = FunRef(e, if (isT("class")) { p++; "class" } else ident()).at(s.start) }
                isT("!!") -> { p++; e = Postfix("!!", e).at(s.start) }
                (isT("++") || isT("--")) && !s.nl -> { p++; e = Postfix(s.text, e).at(s.start) }
                isT("[") && cont() -> {
                    p++
                    val save = paren; paren = 1
                    val l = ArrayList<Expr>()
                    while (!isT("]")) { l.add(expr()); if (!eat(",")) break }
                    paren = save
                    expect("]")
                    e = Index(e, l).at(s.start)
                }
                isT("<") && (e is Name || e is Member) && !s.nl -> {
                    val save = p
                    val ta = try { typeArgs() } catch (x: ParseError) { null }
                    if (ta == null || !(isT("(") || isT("{"))) { p = save; return e }
                    e = call(e, ta)
                }
                (isT("(") && cont()) || isT("{") && !s.nl && noLambda == 0 && (e is Name || e is Member || e is Call) -> e = call(e, emptyList())
                else -> return e
            }
        }
    }

    private var noLambda = 0

    private fun call(callee: Expr, ta: List<String>): Expr {
        val l = ArrayList<Arg>()
        if (isT("(")) l.addAll(args())
        // `nome@{` e lambda final
        if (t.type == T.IDENT && !t.nl && at(1).text == "@" && at(2).text == "{") p += 2
        if (isT("{") && !t.nl && noLambda == 0) l.add(Arg(null, lambda(), trailing = true))
        return Call(callee, l, ta).at(callee.pos - base)
    }

    private fun args(): List<Arg> {
        expect("(")
        val save = paren; paren = 1
        val saveNl = noLambda; noLambda = 0
        val out = ArrayList<Arg>()
        while (!isT(")")) {
            if (t.type == T.EOF) fail("Falta fechar ')'")
            val n = if (t.type == T.IDENT && at(1).text == "=" && at(1).type == T.OP) { val x = ident(); p++; x } else null
            val spread = eat("*")
            out.add(Arg(n, expr(), spread = spread))
            if (!eat(",")) break
        }
        paren = save; noLambda = saveNl
        expect(")")
        return out
    }

    private fun lambda(): Lambda {
        val s = t
        expect("{")
        val save = paren; paren = 0
        val saveNl = noLambda; noLambda = 0
        val start = p
        val ps = ArrayList<List<String>>()
        var ok = false
        try {
            while (true) {
                if (eat("(")) {
                    val l = ArrayList<String>()
                    while (!isT(")")) { l.add(ident()); if (eat(":")) type(); if (!eat(",")) break }
                    expect(")"); ps.add(l)
                } else if (t.type == T.IDENT) { ps.add(listOf(ident())) } else break
                if (eat(":")) type()
                if (!eat(",")) break
            }
            ok = eat("->")
        } catch (_: ParseError) { }
        if (!ok) { p = start; ps.clear() }
        val b = stmts(s)
        paren = save; noLambda = saveNl
        return Lambda(ps, ok, b).at(s.start)
    }

    private fun primary(): Expr {
        val s = t
        when (s.type) {
            T.NUMBER -> { p++; return Lit(Num.parse(s.text) ?: fail("Número inválido: ${s.text}", s)).at(s.start) }
            T.STRING -> { if (s.bad) fail("String por fechar", s); p++; return string(s) }
            T.CHAR -> {
                if (s.bad) fail("Caráter por fechar", s)
                p++
                val v = unescape(s.text.substring(1, s.text.length - 1))
                if (v.length != 1) fail("Um Char tem de ter exatamente um caráter", s)
                return Lit(v[0]).at(s.start)
            }
            T.IDENT -> {
                // etiqueta: nome@ { ... } ou nome@ for
                if (at(1).text == "@" && at(1).start == s.end) { p += 2; return if (isT("{")) lambda() else stmt() }
                p++
                return Name(s.text.trim('`')).at(s.start)
            }
            T.KEYWORD -> when (s.text) {
                "true" -> { p++; return Lit(true).at(s.start) }
                "false" -> { p++; return Lit(false).at(s.start) }
                "null" -> { p++; return Lit(null).at(s.start) }
                "this", "super" -> { p++; label(); return Name(s.text).at(s.start) }
                "if" -> {
                    p++
                    val c = condition()
                    val a = if (isT(";") ) Block(emptyList()).at(s.start) else body()
                    val mark = p
                    eat(";")
                    // num when, o `else ->` da linha seguinte é outro caso e não a alternativa deste if
                    if (isT("else") && at(1).text != "->" && eat("else")) return If(c, a, body()).at(s.start)
                    p = mark
                    return If(c, a, null).at(s.start)
                }
                "when" -> return whenExpr()
                "return" -> {
                    p++
                    val l = label()
                    val e = if (t.nl || isT("}") || isT(")") || isT(",") || isT(";") || isT("else") || t.type == T.EOF) null else expr()
                    return Return(e, l).at(s.start)
                }
                "break", "continue" -> { p++; label(); return Jump(s.text == "break").at(s.start) }
                "throw" -> { p++; return Throw(expr()).at(s.start) }
                "try" -> {
                    p++
                    val b = block()
                    var n: String? = null
                    var c: Block? = null
                    while (isT("catch")) {
                        p++; expect("("); val x = ident(); expect(":"); type(); expect(")")
                        val cb = block()
                        if (c == null) { n = x; c = cb }
                    }
                    val f = if (isT("finally")) { p++; block() } else null
                    return Try(b, n, c, f).at(s.start)
                }
                "object" -> { p++; return ObjectLit(classRest("objeto", "object", false)).at(s.start) }
                "fun" -> {
                    p++
                    val ps = params()
                    if (eat(":")) type()
                    val b = if (eat("=")) expr().let { Block(listOf(it)).at(s.start) } else block()
                    return Lambda(ps.map { listOf(it.name) }, true, b).at(s.start)
                }
                else -> fail("Expressão inesperada: '${s.text}'")
            }
            T.OP -> {
                if (s.text == "(") {
                    p++
                    val save = paren; paren = 1
                    val saveNl = noLambda; noLambda = 0
                    val e = expr()
                    paren = save; noLambda = saveNl
                    expect(")")
                    return e
                }
                if (s.text == "{") return lambda()
                if (s.text == "::") { p++; return FunRef(null, ident()).at(s.start) }
                fail("Expressão inesperada: '${s.text}'")
            }
            else -> fail(if (s.type == T.EOF) "O código terminou a meio de uma expressão" else "Expressão inesperada: '${s.text}'")
        }
    }

    private fun label(): String? {
        if (t.type == T.ANNOTATION && t.start == toks[p - 1].end) return toks[p++].text.drop(1)
        return null
    }

    private fun whenExpr(): Expr {
        val s = t
        p++
        var bind: String? = null
        var subj: Expr? = null
        if (eat("(")) {
            val save = paren; paren = 1
            if (eat("val")) { bind = ident(); if (eat(":")) type(); expect("=") }
            subj = expr()
            paren = save
            expect(")")
        }
        expect("{")
        val save = paren; paren = 0
        val bs = ArrayList<Branch>()
        while (!isT("}")) {
            if (t.type == T.EOF) fail("Falta fechar '}' do when", s)
            if (eat(";")) continue
            val cs = ArrayList<Cond>()
            if (eat("else")) cs.add(Cond("else", null, null, false)) else do {
                if (isT("->")) break
                val neg = isT("!") && (at(1).text == "is" || at(1).text == "in")
                if (neg) p++
                when {
                    eat("is") -> cs.add(Cond("is", null, type(), neg))
                    eat("in") -> cs.add(Cond("in", expr(), null, neg))
                    else -> cs.add(Cond("eq", expr(), null, false))
                }
            } while (eat(","))
            expect("->")
            bs.add(Branch(cs, body()))
        }
        expect("}")
        paren = save
        return When(subj, bind, bs).at(s.start)
    }

    private fun string(tok: Token): Expr {
        val raw = tok.text.startsWith("\"\"\"")
        val q = if (raw) 3 else 1
        val s = tok.text
        val end = s.length - q
        val parts = ArrayList<Expr>()
        val sb = StringBuilder()
        fun flush() { if (sb.isNotEmpty()) { parts.add(Lit(sb.toString()).at(tok.start)); sb.clear() } }
        var i = q
        while (i < end) {
            val c = s[i]
            if (c == '\\' && !raw) {
                val len = if (i + 1 < end && s[i + 1] == 'u') 6 else 2
                sb.append(unescape(s.substring(i, minOf(i + len, end)))); i += len
            } else if (c == '$' && i + 1 < end && s[i + 1] == '{') {
                val e = Lexer.templateEnd(s, i)
                flush()
                parts.add(Parser(s.substring(i + 2, e - 1), path, base + tok.start + i + 2).parseExpressionOnly())
                i = e
            } else if (c == '$' && i + 1 < end && (s[i + 1].isLetter() || s[i + 1] == '_')) {
                var j = i + 1
                while (j < end && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                flush()
                parts.add(Name(s.substring(i + 1, j)).at(tok.start + i + 1))
                i = j
            } else { sb.append(c); i++ }
        }
        flush()
        if (parts.isEmpty()) return Lit("").at(tok.start)
        if (parts.size == 1 && parts[0] is Lit) return parts[0]
        return Template(parts).at(tok.start)
    }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] != '\\' || i + 1 >= s.length) { sb.append(s[i++]); continue }
            when (val c = s[i + 1]) {
                'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); 'b' -> sb.append('\b')
                'u' -> {
                    val code = s.substring(minOf(i + 2, s.length), minOf(i + 6, s.length)).toIntOrNull(16)
                    if (code != null) sb.append(code.toChar())
                    i += 4
                }
                else -> sb.append(c)
            }
            i += 2
        }
        return sb.toString()
    }

    companion object {
        private val counter = java.util.concurrent.atomic.AtomicInteger()
        private fun nextId() = counter.incrementAndGet()
        private val DECL_KW = setOf("fun", "val", "var", "class", "interface", "object")
        private val MODIFIERS = setOf(
            "private", "public", "internal", "protected", "override", "open", "abstract", "sealed", "data", "enum",
            "companion", "inline", "suspend", "lateinit", "const", "operator", "infix", "tailrec", "annotation",
            "inner", "final", "external", "value"
        )
        private val PARAM_MODS = setOf("vararg", "noinline", "crossinline", "private", "public", "internal", "protected", "override", "open")
        private val DECL_START = DECL_KW + MODIFIERS + setOf("import", "typealias")
        private val ASSIGN = setOf("=", "+=", "-=", "*=", "/=", "%=")
        private val CONT_OPS = setOf("&&", "||", "?:")
        private val NOT_INFIX = setOf("by", "else", "where", "get", "set")
        private val PREC = mapOf(
            "||" to 1, "&&" to 2, "==" to 3, "!=" to 3, "===" to 3, "!==" to 3, "<" to 4, ">" to 4, "<=" to 4, ">=" to 4,
            "?:" to 7, ".." to 9, "..<" to 9, "+" to 10, "-" to 10, "*" to 11, "/" to 11, "%" to 11
        )
    }
}

object Num {
    fun parse(t0: String): Any? {
        val t = t0.replace("_", "")
        if (t.startsWith("0x", true) || t.startsWith("0b", true)) {
            val radix = if (t[1] in "xX") 16 else 2
            val body = t.drop(2).trimEnd('L', 'u', 'U')
            val v = body.toULongOrNull(radix)?.toLong() ?: return null
            return if (t.endsWith("L") || v > Int.MAX_VALUE || v < 0) v else v.toInt()
        }
        val l = t.last()
        return when {
            l == 'f' || l == 'F' -> t.dropLast(1).toFloatOrNull()
            l == 'L' -> t.trimEnd('L', 'u', 'U').toLongOrNull()
            '.' in t || 'e' in t || 'E' in t -> t.toDoubleOrNull()
            else -> t.trimEnd('u', 'U').let { it.toIntOrNull() ?: it.toLongOrNull() }
        }
    }

    fun neg(n: Any?): Any = when (n) {
        is Int -> -n; is Long -> -n; is Float -> -n; is Double -> -n
        else -> throw IllegalArgumentException("Não é um número: $n")
    }

    fun op(op: String, a: Number, b: Number): Any = when {
        a is Double || b is Double -> { val x = a.toDouble(); val y = b.toDouble(); when (op) { "+" -> x + y; "-" -> x - y; "*" -> x * y; "/" -> x / y; else -> x % y } }
        a is Float || b is Float -> { val x = a.toFloat(); val y = b.toFloat(); when (op) { "+" -> x + y; "-" -> x - y; "*" -> x * y; "/" -> x / y; else -> x % y } }
        a is Long || b is Long -> { val x = a.toLong(); val y = b.toLong(); when (op) { "+" -> x + y; "-" -> x - y; "*" -> x * y; "/" -> x / y; else -> x % y } }
        else -> { val x = a.toInt(); val y = b.toInt(); when (op) { "+" -> x + y; "-" -> x - y; "*" -> x * y; "/" -> x / y; else -> x % y } }
    }

    fun compare(a: Number, b: Number): Int =
        if (a is Double || a is Float || b is Double || b is Float) a.toDouble().compareTo(b.toDouble()) else a.toLong().compareTo(b.toLong())
}
