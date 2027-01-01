package pt.forja.core

import org.w3c.dom.Element
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/** Um atributo e o que aceita. [flags] diz que os valores se juntam com `|`. */
class XmlAttr(val name: String, val formats: Set<String>, val values: List<String>, val flags: Boolean, val old: Boolean = false)
/** Uma vista que se pode usar num layout, com a classe de que herda. */
class XmlView(val name: String, val parent: String, val abstract: Boolean) { val simple = name.substringAfterLast('.').substringAfterLast('$') }

/**
 * O que existe em XML: atributos, a que elementos pertencem, vistas e recursos públicos.
 * O do Android é gerado a partir do SDK quando a app é compilada; o de cada biblioteca sai do próprio .aar.
 */
class XmlCatalog(val attrs: Map<String, XmlAttr>, val groups: Map<String, List<String>>, val views: Map<String, XmlView>, val lists: Map<String, List<String>>,
    /** Descrições: `attr`, `Grupo/attr` quando nesse elemento quer dizer outra coisa, e `attr=valor`. */
    val docs: Map<String, String> = emptyMap()
) {
    val simple: Map<String, XmlView> by lazy { views.values.associateBy { it.simple } }

    fun write(): String = buildString {
        attrs.values.sortedBy { it.name }.forEach { a -> append("a\t${a.name}\t${a.formats.joinToString(",")}\t${a.values.joinToString(",")}\t${if (a.flags) "f" else ""}${if (a.old) "o" else ""}\n") }
        groups.toSortedMap().forEach { (n, l) -> append("g\t$n\t${l.joinToString(",")}\n") }
        views.toSortedMap().forEach { (n, v) -> append("v\t$n\t${v.parent}\t${if (v.abstract) "a" else ""}\n") }
        lists.toSortedMap().forEach { (n, l) -> append("l\t$n\t${l.joinToString(",")}\n") }
        docs.toSortedMap().forEach { (n, t) -> append("d\t$n\t$t\n") }
    }

    companion object {
        val EMPTY = XmlCatalog(emptyMap(), emptyMap(), emptyMap(), emptyMap())

        fun parse(s: String): XmlCatalog {
            val a = HashMap<String, XmlAttr>(); val g = HashMap<String, List<String>>(); val v = HashMap<String, XmlView>(); val l = HashMap<String, List<String>>(); val d = HashMap<String, String>()
            fun split(x: String) = if (x.isEmpty()) emptyList() else x.split(',')
            for (r in s.lineSequence()) {
                val p = r.split('\t'); if (p.size < 3) continue
                when (p[0]) {
                    "a" -> if (p.size >= 5) a[p[1]] = XmlAttr(p[1], split(p[2]).toSet(), split(p[3]), 'f' in p[4], 'o' in p[4])
                    "g" -> g[p[1]] = split(p[2])
                    "v" -> v[p[1]] = XmlView(p[1], p[2], p.getOrNull(3) == "a")
                    "l" -> l[p[1]] = split(p[2])
                    "d" -> d[p[1]] = p[2]
                }
            }
            return XmlCatalog(a, g, v, l, d)
        }

        /** Junta vários: um atributo repetido fica com tudo o que as várias declarações aceitam. */
        fun merge(all: List<XmlCatalog>): XmlCatalog {
            if (all.size == 1) return all[0]
            val a = HashMap<String, XmlAttr>(); val g = HashMap<String, List<String>>(); val l = HashMap<String, List<String>>()
            all.forEach { c ->
                c.attrs.values.forEach { x -> a.merge(x.name, x, ::join) }
                c.groups.forEach { (k, x) -> g.merge(k, x) { p, q -> (p + q).distinct() } }
                c.lists.forEach { (k, x) -> l.merge(k, x) { p, q -> (p + q).distinct() } }
            }
            return XmlCatalog(a, g, all.fold(HashMap()) { m, c -> m.apply { putAll(c.views) } }, l, all.fold(HashMap()) { m, c -> m.apply { c.docs.forEach { (k, t) -> putIfAbsent(k, t) } } })
        }
        private fun join(p: XmlAttr, q: XmlAttr) = XmlAttr(p.name, p.formats + q.formats, (p.values + q.values).distinct(), p.flags || q.flags, p.old && q.old)

        /** Lê `attr` e `declare-styleable` de ficheiros de valores. Um ficheiro a meio de ser escrito é ignorado. */
        fun declared(files: List<String>): XmlCatalog {
            val a = HashMap<String, XmlAttr>(); val g = HashMap<String, List<String>>(); val docs = HashMap<String, String>()
            fun attr(e: Element, group: String? = null): String {
                val n = e.getAttribute("name")
                val kids = kids(e)
                note(e, 3)?.let { t -> docs.putIfAbsent(n, t); if (group != null && docs[n] != t) docs.putIfAbsent("$group/$n", t) }
                kids.forEach { k -> if (k.tagName == "enum" || k.tagName == "flag") note(k, 1)?.let { docs.putIfAbsent(n + "=" + k.getAttribute("name"), it) } }
                val f = e.getAttribute("format").split('|').map { it.trim() }.filter { it.isNotEmpty() && it != "enum" && it != "flags" }.toSet()
                // um atributo do Android usado por uma biblioteca já vem descrito no catálogo do Android
                if (!n.startsWith("android:") && (f.isNotEmpty() || kids.isNotEmpty() || n !in a)) a.merge(n, XmlAttr(n, f, kids.filter { it.tagName == "enum" || it.tagName == "flag" }.map { it.getAttribute("name") }, kids.any { it.tagName == "flag" }), ::join)
                return n
            }
            for (s in files) {
                val root = try { dom(s) } catch (_: Exception) { continue }
                for (e in kids(root)) when (e.tagName) {
                    "attr" -> attr(e)
                    "declare-styleable" -> g.merge(e.getAttribute("name"), kids(e).filter { it.tagName == "attr" }.map { attr(it, e.getAttribute("name")) }) { p, q -> (p + q).distinct() }
                }
            }
            return XmlCatalog(a, g, emptyMap(), emptyMap(), docs)
        }

        /** O comentário logo antes do elemento, sem a marcação do Javadoc. */
        private fun note(e: Element, words: Int): String? {
            var p = e.previousSibling
            while (p is org.w3c.dom.Text && p.data.isBlank()) p = p.previousSibling
            val s = (p as? org.w3c.dom.Comment)?.data ?: return null
            // `=====` e `*****` são títulos de secções do ficheiro, não descrições
            if ("@hide" in s || RULER.containsMatchIn(s)) return null
            val t = s.replace(LINK) { m -> m.groupValues[1].trim().let { x -> if (' ' in x) x.substringAfter(' ').trim() else x.trimStart('#').substringAfterLast('#') } }
                .replace(Regex("</?\\w+[^>]*>"), " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").replace(Regex("\\s+"), " ").substringBefore(" @see ").substringBefore(" @attr ").trim()
            return t.takeIf { it.isNotEmpty() && it.count { c -> c == ' ' } >= words - 1 }?.let { if (it.length > 700) it.take(700).substringBeforeLast(' ') + "…" else it }
        }
        private val RULER = Regex("[=*~-]{4,}"); private val LINK = Regex("\\{@\\w+\\s+([^}]*)\\}")

        private fun dom(s: String): Element = DocumentBuilderFactory.newInstance().apply { try { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (_: Exception) { } }
            .newDocumentBuilder().apply { setErrorHandler(null) }.parse(s.trim().removePrefix("\uFEFF").byteInputStream()).documentElement
        private fun kids(e: Element) = (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? Element }

        /** O conteúdo de um .aar já extraído. Fica guardado ao lado dele: só se lê uma vez. */
        fun library(dir: File): XmlCatalog {
            val done = File(dir, "forja-xml-$FORMAT.txt")
            if (done.isFile) return parse(done.readText())
            val values = File(dir, "res").listFiles().orEmpty().filter { it.name == "values" }.flatMap { it.listFiles().orEmpty().toList() }.filter { it.extension == "xml" }.map { it.readText() }
            val d = declared(values)
            val styles = values.flatMap { s -> STYLE.findAll(s).map { it.groupValues[1] }.toList() }.distinct().sorted()
            val views = HashMap<String, XmlView>()
            File(dir, "classes.jar").takeIf { it.isFile }?.let { j -> scan(j) { it.startsWith("androidx/") || it.startsWith("com/") || it.startsWith("org/") || it.startsWith("io/") || it.startsWith("de/") || it.startsWith("me/") }.forEach { c -> if (c.inflatable) views[c.name] = XmlView(c.name, c.parent, c.abstract) } }
            val c = XmlCatalog(d.attrs, d.groups, views, if (styles.isEmpty()) emptyMap() else mapOf("style" to styles), d.docs)
            val tmp = File(dir, "forja-xml.tmp")
            try { tmp.writeText(c.write()); tmp.renameTo(done) } catch (_: java.io.IOException) { }
            return c
        }
        private const val FORMAT = 2
        private val STYLE = Regex("<style\\s[^>]*?name=\"([\\w.]+)\"")

        /** O Android completo, a partir da pasta `platforms/android-NN` do SDK. */
        fun platform(sdk: File): XmlCatalog {
            val res = File(sdk, "data/res/values")
            val files = res.listFiles().orEmpty().filter { it.extension == "xml" }.sortedBy { it.name }
            val d = declared(files.filter { it.name.startsWith("attrs") }.map { it.readText() })
            val jar = File(sdk, "android.jar")
            val all = scan(jar) { it.startsWith("android/") }
            val by = all.associateBy { it.name }
            fun fields(c: String) = by[c]?.fields.orEmpty()
            // só o que é público: os ficheiros do SDK trazem também o que o Android guarda para si
            val open = fields("android.R\$attr").associateBy { it.name }
            val attrs = d.attrs.filterKeys { it in open }.mapValues { (_, a) -> XmlAttr(a.name, a.formats, a.values, a.flags, open[a.name]!!.old) }
            val groups = d.groups.mapValues { (_, l) -> l.map { it.removePrefix("android:") }.filter { it in open } }.filterValues { it.isNotEmpty() }
            val views = HashMap<String, XmlView>()
            fun isView(c: ClassFile?): Boolean = c != null && (c.name == "android.view.View" || isView(by[c.parent]))
            all.forEach { c -> if (c.public && isView(c) && (c.inflatable || c.abstract)) views[c.name] = XmlView(c.name, c.parent, c.abstract) }
            val lists = HashMap<String, List<String>>()
            for (t in RES) lists[t] = fields("android.R\$$t").filter { !it.old }.map { it.name }.sorted()
            // em Java, `Theme.Material` chama-se Theme_Material
            val dotted = files.flatMap { f -> STYLE.findAll(f.readText()).map { it.groupValues[1] }.toList() }.associateBy { it.replace('.', '_') }
            lists["style"] = fields("android.R\$style").mapNotNull { dotted[it.name] }.sorted()
            fun constants(from: List<ClassFile>, start: String) = from.flatMap { it.fields }.filter { it.name.startsWith(start) && !it.old }.mapNotNull { it.value }.filter { VALUE.matches(it) }.distinct().sorted()
            lists["permission"] = constants(listOfNotNull(by["android.Manifest\$permission"]), "")
            lists["action"] = constants(all, "ACTION_")
            lists["category"] = constants(listOfNotNull(by["android.content.Intent"]), "CATEGORY_")
            lists["feature"] = constants(listOfNotNull(by["android.content.pm.PackageManager"]), "FEATURE_")
            val docs = d.docs.filterKeys { k -> k.substringAfter('/').substringBefore('=').removePrefix("android:") in attrs && ('/' !in k || k.substringBefore('/') in groups) }
            return XmlCatalog(attrs, groups, views, lists.filterValues { it.isNotEmpty() }, docs)
        }
        private val VALUE = Regex("(?:android|com\\.android)\\.[\\w.]+")
        private val RES = listOf("anim", "animator", "array", "bool", "color", "dimen", "drawable", "fraction", "id", "integer", "interpolator", "layout", "menu", "mipmap", "string", "transition")

        private fun scan(jar: File, take: (String) -> Boolean): List<ClassFile> = ZipFile(jar).use { z ->
            z.entries().asSequence().filter { it.name.endsWith(".class") && take(it.name) }.mapNotNull { e -> try { z.getInputStream(e).buffered().use { ClassFile.read(it) } } catch (_: java.io.IOException) { null } }.toList()
        }

        /** Uso: platforms/android-35 ficheiro-de-saída. Chamado pelo Gradle. */
        @JvmStatic fun main(args: Array<String>) {
            val c = platform(File(args[0]))
            fun need(ok: Boolean, m: String) = check(ok) { "$m: o formato de ${args[0]} mudou?" }
            need(c.attrs["visibility"]?.values == listOf("visible", "invisible", "gone"), "visibility está errado")
            need(c.attrs["layout_gravity"]?.flags == true, "layout_gravity devia juntar valores")
            need("text" in c.groups["TextView"].orEmpty() && "layout_weight" in c.groups["LinearLayout_Layout"].orEmpty(), "Faltam atributos de vistas")
            need("exported" in c.groups["AndroidManifestActivity"].orEmpty(), "Faltam atributos do manifesto")
            need(c.views["android.widget.Button"]?.parent == "android.widget.TextView", "Faltam vistas")
            need("android.permission.INTERNET" in c.lists["permission"].orEmpty() && "android.intent.action.MAIN" in c.lists["action"].orEmpty(), "Faltam permissões ou ações")
            need("Theme.Material.Light" in c.lists["style"].orEmpty(), "Faltam estilos")
            need(c.docs.size > 500, "Faltam descrições")
            File(args[1]).apply { parentFile!!.mkdirs(); writeText(c.write()) }
            println("Catálogo de XML: ${c.attrs.size} atributos, ${c.groups.size} elementos, ${c.views.size} vistas, ${c.lists.values.sumOf { it.size }} nomes, ${c.docs.size} descrições")
        }
    }
}

/** O cabeçalho de uma classe compilada: o bastante para saber de quem herda e que constantes tem. */
internal class ClassFile(val name: String, val parent: String, private val access: Int, val fields: List<Field>, val inflatable: Boolean) {
    class Field(val name: String, val value: String?, val old: Boolean)
    val public get() = access and 1 != 0
    val abstract get() = access and 0x400 != 0

    companion object {
        fun read(raw: InputStream): ClassFile? {
            val d = DataInputStream(raw)
            if (d.readInt() != 0xCAFEBABE.toInt()) return null
            d.readInt()
            val n = d.readUnsignedShort()
            val text = arrayOfNulls<String>(n); val ref = IntArray(n)
            var i = 1
            while (i < n) {
                when (val t = d.readUnsignedByte()) {
                    1 -> text[i] = d.readUTF()
                    3, 4 -> d.readInt()
                    5, 6 -> { d.readLong(); i++ }
                    7, 8, 16, 19, 20 -> ref[i] = d.readUnsignedShort()
                    9, 10, 11, 12, 17, 18 -> d.readInt()
                    15 -> { d.readUnsignedByte(); d.readUnsignedShort() }
                    else -> throw java.io.IOException("Classe desconhecida ($t)")
                }
                i++
            }
            fun type(k: Int) = text[ref[k]]?.replace('/', '.') ?: ""
            val access = d.readUnsignedShort()
            val name = type(d.readUnsignedShort()); val parent = type(d.readUnsignedShort())
            repeat(d.readUnsignedShort()) { d.readUnsignedShort() }
            val fields = ArrayList<Field>()
            var inflatable = false
            fun skip(k: Int) { var left = k; while (left > 0) { val s = d.skipBytes(left); if (s <= 0) throw java.io.EOFException(); left -= s } }
            fun members(each: (Int, String, String, String?, Boolean) -> Unit) = repeat(d.readUnsignedShort()) {
                val a = d.readUnsignedShort(); val m = text[d.readUnsignedShort()] ?: ""; val sig = text[d.readUnsignedShort()] ?: ""
                var value: String? = null; var old = false
                repeat(d.readUnsignedShort()) {
                    val what = text[d.readUnsignedShort()]; val size = d.readInt()
                    if (what == "ConstantValue" && sig == "Ljava/lang/String;") value = text[ref[d.readUnsignedShort()]] else { if (what == "Deprecated") old = true; skip(size) }
                }
                each(a, m, sig, value, old)
            }
            members { a, m, _, v, old -> if (a and 1 != 0) fields.add(Field(m, v, old)) }
            members { a, m, sig, _, _ -> if (a and 1 != 0 && m == "<init>" && sig.startsWith("(Landroid/content/Context;Landroid/util/AttributeSet;")) inflatable = true }
            return ClassFile(name, parent, access, fields, inflatable && access and 1 != 0)
        }
    }
}
