package pt.forja.core

data class Dp(val v: Float) { override fun toString() = "$v.dp" }
data class Sp(val v: Float, val em: Boolean = false) { override fun toString() = if (em) "$v.em" else "$v.sp" }
data class ColorV(val argb: Long) {
    override fun toString() = "Color(0x%08X)".format(argb)
    companion object {
        val NAMED = mapOf(
            "Black" to 0xFF000000, "White" to 0xFFFFFFFF, "Red" to 0xFFFF0000, "Green" to 0xFF00FF00, "Blue" to 0xFF0000FF,
            "Yellow" to 0xFFFFFF00, "Cyan" to 0xFF00FFFF, "Magenta" to 0xFFFF00FF, "Gray" to 0xFF888888,
            "DarkGray" to 0xFF444444, "LightGray" to 0xFFCCCCCC, "Transparent" to 0x00000000L
        ).mapValues { ColorV(it.value) }
        fun of(r: Float, g: Float, b: Float, a: Float): ColorV {
            fun c(x: Float) = (x.coerceIn(0f, 1f) * 255f + 0.5f).toLong()
            return ColorV((c(a) shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b))
        }
    }
    val a get() = ((argb shr 24) and 255) / 255f
    val r get() = ((argb shr 16) and 255) / 255f
    val g get() = ((argb shr 8) and 255) / 255f
    val b get() = (argb and 255) / 255f
}

/** Constante de biblioteca que só o desenhador sabe resolver, como `Alignment.Center`. */
data class Sym(val path: String) { override fun toString() = path }

/** Chamada de biblioteca guardada tal como foi escrita, como `RoundedCornerShape(8.dp)`. */
data class Rec(val name: String, val args: List<Pair<String?, Any?>>) {
    operator fun get(n: String): Any? = args.firstOrNull { it.first == n }?.second
    fun pos(i: Int): Any? = args.filter { it.first == null }.getOrNull(i)?.second
    fun arg(n: String, i: Int): Any? = args.firstOrNull { it.first == n }?.second ?: pos(i)
    override fun toString() = name + args.joinToString(", ", "(", ")") { (it.first?.let { n -> "$n=" } ?: "") + it.second }
}
data class ModV(val ops: List<Rec>)

interface Fn { fun call(args: List<Any?>, self: Any? = null): Any? }
class Native(val f: (List<Any?>) -> Any?) : Fn { override fun call(args: List<Any?>, self: Any?) = f(args) }

open class StateV(v: Any?) {
    open var value: Any? = v
    override fun toString() = "MutableState(value=$value)"
}
/** Resultado de `derivedStateOf`: recalcula sempre que é lido. */
class DerivedV(private val f: Fn) : StateV(null) {
    override var value: Any?
        get() = f.call(emptyList())
        set(_) {}
}
class Cell(var v: Any?, val delegated: Boolean = false)

class ClassV(val decl: ClassDecl, val env: Env) {
    val nested = HashMap<String, ClassV>()
    var entries: List<Obj> = emptyList()
    var companion: Obj? = null
    var instance: Obj? = null
    val name get() = decl.name
}

class Obj(val cls: ClassV) {
    val fields = LinkedHashMap<String, Cell>()
    var ordinal = -1
    private fun key() = cls.decl.ctor.map { p -> fields[p.name]?.v }
    override fun equals(other: Any?) = this === other || other is Obj && cls.decl.data && other.cls === cls && key() == other.key()
    override fun hashCode() = if (cls.decl.data) key().hashCode() else System.identityHashCode(this)
    override fun toString() = when {
        ordinal >= 0 -> fields["name"]?.v.toString()
        cls.decl.data && cls.decl.ctor.isNotEmpty() -> cls.name + cls.decl.ctor.joinToString(", ", "(", ")") { it.name + "=" + fields[it.name]?.v }
        cls.decl.data || cls.decl.kind == "object" -> cls.name
        else -> cls.name + "@" + Integer.toHexString(System.identityHashCode(this))
    }
}

class NavV(var start: String? = null) {
    val stack = ArrayList<String>()
}
class PagerV(val count: Int, var page: Int)
class SnackV
class Bundle(val map: Map<String, String>)

class Env(val parent: Env?, val self: Any? = null) {
    val vars = HashMap<String, Cell>()
    fun set(n: String, v: Any?, delegated: Boolean = false) { vars[n] = Cell(v, delegated) }
}

/** Elemento da árvore de pré-visualização. */
class UiNode(
    val name: String, val args: Map<String, Any?>, val slots: Map<String, List<UiNode>>, val file: String, val pos: Int, val key: Long
) {
    val children: List<UiNode> get() = slots["content"] ?: emptyList()
    fun walk(depth: Int = 0, f: (UiNode, Int) -> Unit) { f(this, depth); slots.values.forEach { l -> l.forEach { it.walk(depth + 1, f) } } }
    fun dump(ind: String = ""): String = buildString {
        append(ind).append(name)
        if (args.isNotEmpty()) append(args.entries.joinToString(", ", "(", ")") { it.key + "=" + (if (it.value is Fn) "fn" else it.value) })
        append('\n')
        slots.forEach { (k, v) -> if (k != "content") append(ind).append(" [").append(k).append("]\n"); v.forEach { append(it.dump("$ind  ")) } }
    }
}

class InterpError(message: String, val file: String, val pos: Int) : RuntimeException(message)
class UserThrow(val value: Any?) : RuntimeException(value.toString(), null, false, false)
