package pt.forja.core

import java.util.concurrent.ConcurrentHashMap

/**
 * Sugestões em XML: elementos, atributos, valores e recursos, conforme o ficheiro e o sítio onde está o cursor.
 * [android] é o catálogo do sistema; o das bibliotecas do projeto entra em [libraries].
 */
class XmlAssist(private val android: XmlCatalog) {
    @Volatile private var lib = XmlCatalog.EMPTY
    fun libraries(all: List<XmlCatalog>) { lib = if (all.isEmpty()) XmlCatalog.EMPTY else XmlCatalog.merge(all) }

    // ---- o que o projeto tem ----

    private class Res(val type: String, val name: String, val value: String)
    private class Source(val name: String, val parent: String, val abstract: Boolean, val handlers: List<String>) { val simple = name.substringAfterLast('.') }
    private class Cached<T>(val text: String, val value: T)
    private val resources = ConcurrentHashMap<String, Cached<List<Res>>>()
    private val sources = ConcurrentHashMap<String, Cached<List<Source>>>()
    @Volatile private var declared: Pair<List<String>, XmlCatalog> = emptyList<String>() to XmlCatalog.EMPTY

    /** Tudo o que depende do projeto, lido uma vez por pedido. */
    private inner class World(val path: String, val files: Map<String, String>, val paths: Collection<String>, val open: String) {
        val kind = XmlKind.of(path)
        val res: Map<String, List<Res>> by lazy {
            val l = ArrayList<Res>()
            for (p in (paths + files.keys).toSet()) {
                val d = p.split('/'); val n = d.size
                if (n < 3 || d[n - 3] != "res" || "/build/" in "/$p") continue
                val type = d[n - 2].substringBefore('-')
                if (type != "values") l.add(Res(type, d[n - 1].substringBefore('.'), ""))
                val t = if (p == path) open else files[p]
                if (t != null && p.endsWith(".xml")) l.addAll(read(resources, p, t) { if (type == "values") values(it) else IDS.findAll(it).map { m -> Res("id", m.groupValues[1], "") }.toList() })
            }
            resources.keys.retainAll(files.keys + path)
            l.groupBy { it.type }.mapValues { (_, x) -> x.sortedBy { it.value.isEmpty() }.distinctBy { it.name } }
        }
        val own: XmlCatalog by lazy {
            val t = files.filterKeys { "/res/values" in it && it.endsWith(".xml") && it != path }.values.filter { "<attr" in it }
            declared.takeIf { it.first == t }?.second ?: (if (t.isEmpty()) XmlCatalog.EMPTY else XmlCatalog.declared(t)).also { declared = t to it }
        }
        val classes: List<Source> by lazy { sources.keys.retainAll(files.keys); files.filterKeys { (it.endsWith(".kt") || it.endsWith(".java")) && "/test/" !in it && "/androidTest/" !in it }.flatMap { (p, t) -> read(sources, p, t, ::classes) } }
        val namespace: String? by lazy {
            val module = path.substringBefore("/src/", "app")
            (files["$module/build.gradle.kts"] ?: files["$module/build.gradle"])?.let { Regex("namespace\\s*=?\\s*[\"']([^\"']+)[\"']").find(it)?.groupValues?.get(1) }
        }
        fun lib(name: String): XmlAttr? = own.attrs[name]?.let { o -> lib.attrs[name]?.takeIf { o.formats.isEmpty() && o.values.isEmpty() } ?: o } ?: lib.attrs[name]
        fun group(name: String): List<String> = (lib.groups[name].orEmpty() + own.groups[name].orEmpty())

        /** As classes da tag, da própria até View. */
        fun chain(tag: String): List<XmlView> {
            val out = ArrayList<XmlView>()
            var v: XmlView? = find(tag)
            while (v != null && out.size < 30 && out.none { it.name == v!!.name }) { out.add(v); v = find(v.parent) }
            return out
        }
        private fun find(n: String): XmlView? = android.views[n] ?: lib.views[n] ?: (if ('.' !in n) INFLATED.firstNotNullOfOrNull { android.views[it + n] } else null)
            ?: classes.firstOrNull { it.name == n || it.name.substringAfterLast('.') == n && '.' !in n }?.let { XmlView(it.name, it.parent, it.abstract) } ?: if ('.' in n) null else lib.simple[n] ?: android.simple[n]
        fun isGroup(tag: String) = chain(tag).any { it.name == "android.view.ViewGroup" }
        fun extends(c: Source, base: String): Boolean {
            var x: Source? = c; var left = 20
            while (x != null && left-- > 0) { val p = x.parent.substringAfterLast('.'); if (p.endsWith(base)) return true; x = classes.firstOrNull { it.simple == p } }
            return false
        }
        /** `.ui.MainActivity`, como o Android Studio escreve quando a classe está dentro do pacote da app. */
        fun short(c: Source) = namespace?.takeIf { c.name.startsWith("$it.") }?.let { c.name.removePrefix(it) } ?: c.name
    }
    private fun <T> read(m: ConcurrentHashMap<String, Cached<T>>, p: String, t: String, f: (String) -> T): T = m[p]?.takeIf { it.text == t }?.value ?: f(t).also { m[p] = Cached(t, it) }

    private fun values(s: String): List<Res> = ENTRY.findAll(s).mapNotNull { m ->
        val tag = m.groupValues[1]
        val type = when (tag) { "string-array", "integer-array", "array" -> "array"; "item" -> TYPE.find(m.value)?.groupValues?.get(1) ?: return@mapNotNull null; else -> tag }
        val value = if (tag in PLAIN_VALUES && !m.value.endsWith("/>")) s.substring(m.range.last + 1, s.indexOf('<', m.range.last).let { if (it < 0) s.length else it }).trim() else if (tag == "style") PARENT.find(m.value)?.groupValues?.get(1) ?: "" else ""
        Res(type, m.groupValues[2], value.replace('\n', ' ').take(60))
    }.toList()

    private fun classes(s: String): List<Source> {
        val pkg = Regex("(?m)^\\s*package\\s+([\\w.]+)").find(s)?.groupValues?.get(1)?.plus(".") ?: ""
        val imports = Regex("(?m)^\\s*import\\s+([\\w.]+)").findAll(s).map { it.groupValues[1] }.associateBy { it.substringAfterLast('.') }
        val handlers = HANDLER.findAll(s).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()
        return CLASS.findAll(s).mapNotNull { m ->
            if (Regex("\\b(?:private|annotation|enum|data|sealed)\\b").containsMatchIn(m.groupValues[1])) return@mapNotNull null
            var i = m.range.last + 1; var d = 0; var colon = -1
            // salta o construtor e os genéricos até aos dois pontos ou ao `extends`
            while (i < s.length) {
                val c = s[i]
                if (c == '(' || c == '<') d++ else if (c == ')' || c == '>') d-- else if (d == 0 && (c == '{' || c == ';')) break else if (d == 0 && c == ':') { colon = i + 1; break } else if (d == 0 && s.startsWith("extends ", i)) { colon = i + 8; break }
                i++
            }
            val p = if (colon < 0) "" else Regex("\\s*([\\w.]+)").find(s, colon)?.takeIf { it.range.first == colon }?.groupValues?.get(1) ?: ""
            Source(pkg + m.groupValues[2], imports[p] ?: p, "abstract" in m.groupValues[1], handlers)
        }.toList()
    }

    // ---- sugestões ----

    fun complete(path: String, s: String, at: Int, files: Map<String, String> = emptyMap(), paths: Collection<String> = files.keys): List<Completion> {
        val w = World(path, files, paths, s)
        if (w.kind == XmlKind.OTHER || at !in 0..s.length) return emptyList()
        val p = XmlText.at(s, at)
        return when (p.spot) {
            XmlSpot.TAG -> tags(w, p, s, at)
            XmlSpot.CLOSING -> p.stack.lastOrNull()?.let { listOf(Completion(it.name, "", it.name + if (s.getOrNull(p.end) == '>') "" else ">|", kind = "tag", start = p.start, tail = p.end - at)) }.orEmpty().filter { it.label.startsWith(s.substring(p.start, at)) }
            XmlSpot.ATTR -> attributes(w, p, s, at)
            XmlSpot.VALUE -> value(w, p, s, at)
            XmlSpot.TEXT -> text(w, p, s, at)
            XmlSpot.NONE -> emptyList()
        }
    }

    private class Item(val label: String, val insert: String = label, val detail: String = "", val kind: String = "value", val type: String = "", val rank: Int = 500, val also: List<Change> = emptyList(), val match: String = label)
    /** [whole] guarda a ordem dada quando ainda não se escreveu nada. */
    private fun pick(l: List<Item>, q: String, start: Int, tail: Int): List<Completion> = l.asSequence().mapNotNull { x -> score(x.match, q)?.let { it to x } }.sortedWith(compareBy({ it.first }, { it.second.rank }, { it.second.label })).map { it.second }
        .filter { tail > 0 || it.insert != q }.distinctBy { it.insert }.take(LIMIT).map { Completion(it.label, it.detail, it.insert, null, it.kind, it.type, start, tail, it.also) }.toList()

    private fun score(label: String, q: String): Int? {
        if (q.isEmpty()) return 0
        if (label.startsWith(q, true)) return 0
        val local = label.substring(label.lastIndexOfAny(charArrayOf(':', '/')) + 1)
        val word = q.trimStart('@', '?', '+')
        if (word.isEmpty()) return null
        if (local.startsWith(word, true)) return 1
        if (label.substringAfterLast('.').startsWith(word, true)) return 1
        if (local.substringAfter("layout_", "").startsWith(word, true)) return 2
        // `lw` ou `lWidth` chegam a layout_width, `cTT` a layout_constraintTop_toTopOf
        if (word.length > 1 && initials(local).contains(word, true)) return 3
        if (word.length > 1 && local.split('_', '.', '-').any { it.startsWith(word, true) }) return 4
        return if (word.length > 2 && label.contains(word, true)) 5 else null
    }
    private fun initials(n: String) = n.filterIndexed { i, c -> i == 0 || c.isUpperCase() || n[i - 1] in "_.-" && c.isLetterOrDigit() }

    private fun tags(w: World, p: XmlPlace, s: String, at: Int): List<Completion> {
        val parent = p.stack.lastOrNull()?.name
        // só se escrevem os atributos numa tag nova; numa que já tem conteúdo muda-se apenas o nome
        val rest = s.substring(p.end).trimStart()
        val fresh = p.node!!.attrs.isEmpty() && (rest.isEmpty() || rest[0] == '<')
        val base = s.substring(Editing.lineStart(s, p.node.start)).takeWhile { it == ' ' }
        fun body(tag: String): String {
            if (!fresh) return "$tag|"
            val attrs = ArrayList<String>()
            if (parent == null && w.kind != XmlKind.VALUES && (w.kind != XmlKind.XML || XmlSchema.groups(w.kind, tag, null).isNotEmpty())) attrs.add("xmlns:android=\"${XmlSchema.ANDROID}\"")
            val need = XmlSchema.required(w.kind, tag, parent)
            need.forEachIndexed { i, a -> attrs.add("$a=\"${if (i == 0) "|" else ""}\"") }
            if (attrs.isEmpty()) return if (w.kind == XmlKind.VALUES && tag == "resources") "$tag>\n$base    |\n$base</$tag>" else "$tag|"
            val end = if (w.kind == XmlKind.VALUES && tag in VALUE_TAGS) "></$tag>" else ""
            val t = if (attrs.size == 1) "$tag ${attrs[0]}$end" else tag + attrs.mapIndexed { i, x -> if (i == 0 && x.startsWith("xmlns:")) " $x" else "\n$base    $x" }.joinToString("") + end
            return if ('|' in t) t else "$t|"
        }
        val q = s.substring(p.start, at)
        val out = ArrayList<Item>()
        if (q.isEmpty() && parent != null) out.add(Item("/$parent", "/$parent>|", kind = "tag", rank = 900))
        if (w.kind == XmlKind.LAYOUT) {
            if (parent != null && parent != "layout" && parent != "data" && w.chain(parent).isNotEmpty() && !w.isGroup(parent)) return pick(if (parent == "fragment") emptyList() else listOf(Item("requestFocus", body("requestFocus"), kind = "tag"), Item("tag", body("tag"), kind = "tag")), q, p.start, p.end - at)
            if (parent == "data") return pick(listOf("variable", "import").map { Item(it, body(it), kind = "tag") }, q, p.start, p.end - at)
            val order = XmlSchema.COMMON_VIEWS.withIndex().associate { it.value to it.index }
            for (v in android.views.values + lib.views.values) {
                if (v.abstract || '$' in v.name) continue
                val tag = INFLATED.firstOrNull { v.name == it + v.simple }?.let { v.simple } ?: v.name
                if (tag == v.name && v.name.startsWith("android.") && !v.name.startsWith("android.app.") && !v.name.startsWith("android.media.") && !v.name.startsWith("android.gesture.") && !v.name.startsWith("android.inputmethodservice.") && !v.name.startsWith("android.opengl.")) continue
                if (v.name.startsWith("androidx.appcompat.") && (".internal." in v.name || v.simple.startsWith("AppCompat")) || ".internal." in v.name) continue
                if (w.chain(v.name).none { it.name == "android.view.View" }) continue
                out.add(Item(v.simple, body(tag), if (tag == v.name) "  " + tag.substringBeforeLast('.') else "", "tag", rank = order[tag] ?: 500))
            }
            w.classes.filter { !it.abstract && w.chain(it.name).any { v -> v.name == "android.view.View" } }.forEach { out.add(Item(it.simple, body(it.name), "  do projeto", "tag", rank = 40)) }
            if (w.files.any { (k, t) -> (k.endsWith(".kts") || k.endsWith(".gradle")) && "compose" in t }) out.add(Item("ComposeView", body("androidx.compose.ui.platform.ComposeView"), "  androidx.compose.ui.platform", "tag", rank = 41))
            (if (parent == null) listOf("merge", "layout") else if (parent == "layout") listOf("data", "merge") else listOf("include", "fragment", "view", "requestFocus")).forEach { out.add(Item(it, body(it), kind = "tag", rank = order[it] ?: 300)) }
        } else {
            val grand = p.stack.getOrNull(p.stack.size - 2)?.name
            val l = if (w.kind == XmlKind.DRAWABLE && parent == "item" && grand == "transition" ) emptyList() else XmlSchema.children(w.kind, parent)
            l.forEachIndexed { i, t -> out.add(Item(t, body(t), kind = "tag", rank = i)) }
        }
        return pick(out, q, p.start, p.end - at)
    }

    /** Atributos que o elemento aceita, com prefixo, do mais próprio para o mais geral. */
    private fun accepted(w: World, node: XmlNode, stack: List<XmlNode>): LinkedHashSet<String> {
        val out = LinkedHashSet<String>()
        val parent = stack.lastOrNull()?.name
        fun lib(l: List<String>) = l.forEach { out.add(if (it.startsWith("android:")) it else "app:$it") }
        fun android(g: String) { android.groups[g]?.forEach { out.add("android:$it") } }
        if (w.kind != XmlKind.LAYOUT) { XmlSchema.groups(w.kind, node.name, parent).forEach { android(it); lib(w.group(it)) }; return out }
        if (node.name in setOf("data", "layout", "variable", "import")) return out
        fun layoutOf(tag: String?) {
            for (v in tag?.let { w.chain(it) }.orEmpty()) for (x in listOf("_Layout", "_LayoutParams", "_Cell")) { android(v.simple + x); lib(w.group(v.simple + x)) }
            android("ViewGroup_Layout"); android("ViewGroup_MarginLayout")
        }
        when (node.name) {
            "merge" -> { android("ViewGroup"); android("View"); return out }
            "requestFocus" -> return out
            "tag" -> { out.add("android:id"); out.add("android:value"); return out }
            "include" -> { out.add("android:id"); out.add("android:visibility") }
            "fragment" -> { android("Fragment"); lib(w.group("NavHostFragment")); lib(w.group("NavHost")) }
            else -> {
                val l = w.chain(if (node.name == "view") node.attrs["class"] ?: "View" else node.name)
                for (v in l) {
                    if (v.name.startsWith("android.")) { android(v.simple); lib(w.group("AppCompat" + v.simple)) }
                    lib(w.group(v.simple))
                }
                if (l.isEmpty()) android("View")
                if (l.any { it.simple == "FragmentContainerView" }) { lib(w.group("NavHostFragment")); lib(w.group("NavHost")); out.add("android:name") }
            }
        }
        layoutOf(if (parent == "merge" || parent == "layout" || parent == null) stack.lastOrNull()?.attrs?.get("tools:parentTag") else parent)
        return out
    }

    private fun prefixOf(stack: List<XmlNode>, node: XmlNode, uri: String): String? = (stack + node).firstNotNullOfOrNull { n -> n.attrs.entries.firstOrNull { it.key.startsWith("xmlns:") && it.value == uri }?.key?.substringAfter(':') }

    private fun attributes(w: World, p: XmlPlace, s: String, at: Int): List<Completion> {
        val node = p.node!!; val root = p.stack.firstOrNull() ?: node
        val has = node.attrs.keys - s.substring(p.start, p.end)
        val q = s.substring(p.start, at)
        // se o nome já tem `=`, só se troca o nome
        val named = s.substring(p.end).trimStart().startsWith("=")
        val common = XmlSchema.COMMON_ATTRS.withIndex().associate { it.value to it.index }
        val need = XmlSchema.required(w.kind, node.name, p.stack.lastOrNull()?.name)
        val spaces = XmlSchema.SPACES.mapValues { (_, uri) -> prefixOf(p.stack, node, uri) }
        fun declare(k: String) = if (spaces[k] != null) emptyList() else { val e = root.start + 1 + root.name.length; listOf(Change(e, e, " xmlns:$k=\"${XmlSchema.SPACES[k]}\"" + if (s.getOrNull(e) == ' ') "\n" + s.substring(Editing.lineStart(s, root.start)).takeWhile { it == ' ' } + "   " else "")) }
        val out = ArrayList<Item>()
        fun add(space: String, n: String, a: XmlAttr?, rank: Int) {
            val full = (spaces[space] ?: space) + ":" + n
            if (full in has) return
            out.add(Item(full, if (named) "$full|" else "$full=\"|\"", kind = "attr", type = if (a?.old == true) "obsoleto" else a?.let { describe(it) } ?: "", rank = rank + if (a?.old == true || n in XmlSchema.OLD_ATTRS) 2000 else 0, also = declare(space)))
        }
        val l = accepted(w, node, p.stack)
        for (n in l) {
            val k = n.substringBefore(':'); val b = n.substringAfter(':')
            add(k, b, if (k == "android") android.attrs[b] else w.lib(b), if (n in need) need.indexOf(n) - 10 else (common[b] ?: 500) + if (k == "app" && b in common && "android:$b" in l) 200 else 0)
        }
        XmlSchema.plain(w.kind, node.name, p.stack.lastOrNull()?.name).keys.forEachIndexed { i, n -> if (n !in has) out.add(Item(n, if (named) "$n|" else "$n=\"|\"", kind = "attr", rank = i - 20)) }
        if (p.stack.isEmpty()) XmlSchema.SPACES.forEach { (k, uri) -> if (spaces[k] == null && (k != "app" || w.kind != XmlKind.VALUES)) out.add(Item("xmlns:$k", if (named) "xmlns:$k|" else "xmlns:$k=\"$uri\"|", kind = "attr", rank = if (q.startsWith("x")) 0 else 700)) }
        (if (w.kind == XmlKind.MANIFEST) XmlSchema.TOOLS_MANIFEST else XmlSchema.TOOLS).keys.forEach { n ->
            val tag = node.name.substringAfterLast('.')
            val fits = when (n) {
                "ignore", "targetApi" -> true
                "shrinkMode", "keep", "discard" -> w.kind == XmlKind.XML && p.stack.isEmpty()
                "node", "replace", "remove", "strict", "overrideLibrary", "selector" -> true
                "context", "menu", "showIn", "viewBindingIgnore" -> w.kind == XmlKind.LAYOUT && p.stack.isEmpty()
                "locale" -> p.stack.isEmpty() && node.name == "resources"
                "listitem", "itemCount", "listheader", "listfooter" -> w.chain(node.name).any { it.simple in setOf("AdapterView", "RecyclerView", "ViewPager2") }
                "parentTag" -> node.name == "merge"; "openDrawer" -> tag == "DrawerLayout"; "layout" -> tag == "fragment" || tag == "FragmentContainerView"; "composableName" -> tag == "ComposeView"
                "viewBindingType" -> w.kind == XmlKind.LAYOUT && "android:id" in node.attrs
                else -> false
            }
            if (!fits) return@forEach
            add("tools", n, null, 600)
        }
        // `tools:` aceita também qualquer atributo da vista, só para a pré-visualização
        if (w.kind == XmlKind.LAYOUT && q.startsWith((spaces["tools"] ?: "tools") + ":")) l.forEach { add("tools", it.substringAfter(':'), android.attrs[it.substringAfter(':')], 800) }
        return pick(out, q, p.start, p.end - at)
    }
    private fun describe(a: XmlAttr) = when { a.flags -> "opções"; a.values.isNotEmpty() && a.formats.isEmpty() -> "escolha"; else -> a.formats.joinToString(" ") { NAMES[it] ?: it } }

    private fun value(w: World, p: XmlPlace, s: String, at: Int): List<Completion> {
        val node = p.node!!; val name = p.attr
        if (name.startsWith("xmlns:")) return pick(XmlSchema.SPACES.values.map { Item(it) }, s.substring(p.start, at), p.start, p.end - at)
        val parent = p.stack.lastOrNull()?.name
        XmlSchema.plain(w.kind, node.name, parent)[name]?.let { l -> if (l.isNotEmpty()) return choose(l, '|'.takeIf { name == "format" }, p.start, p.end, s, at) }
        if (w.kind == XmlKind.VALUES && name == "parent") return pick(styles(w), s.substring(p.start, at), p.start, p.end - at)
        // dentro de um estilo, `name` é um atributo
        if (w.kind == XmlKind.VALUES && name == "name" && node.name == "item" && parent == "style") return pick(
            android.attrs.values.map { Item("android:" + it.name, kind = "attr", type = describe(it), rank = (XmlSchema.COMMON_ATTRS.indexOf(it.name).takeIf { i -> i >= 0 } ?: 500) + if (it.old) 2000 else 0) } + (lib.attrs.values + w.own.attrs.values).filter { ':' !in it.name }.map { Item(it.name, kind = "attr", type = describe(it), rank = if (it.name.startsWith("color")) 20 else 400) },
            s.substring(p.start, at), p.start, p.end - at)
        if (w.kind == XmlKind.VALUES) return emptyList()
        val prefix = name.substringBefore(':', ""); val local = name.substringAfter(':')
        val uri = (p.stack + node).firstNotNullOfOrNull { it.attrs["xmlns:$prefix"] } ?: XmlSchema.SPACES[prefix]
        val tools = uri == XmlSchema.SPACES["tools"]
        special(w, node, p, local, tools)?.let { l -> return pick(l, s.substring(p.start, at), p.start, p.end - at) }
        if (tools) (if (w.kind == XmlKind.MANIFEST) XmlSchema.TOOLS_MANIFEST else XmlSchema.TOOLS)[local]?.let { if (it.isNotEmpty()) return choose(it, ','.takeIf { local == "ignore" }, p.start, p.end, s, at) }
        val a = when { prefix.isEmpty() && name == "layout" -> XmlAttr("layout", setOf("reference"), emptyList(), false); uri == XmlSchema.ANDROID -> android.attrs[local]; tools -> android.attrs[local] ?: w.lib(local); else -> w.lib(local) ?: android.attrs[local] } ?: return emptyList()
        return values(w, a, p, s, at, p.start, p.end, tools)
    }

    private fun choose(l: List<String>, join: Char?, start: Int, end: Int, s: String, at: Int): List<Completion> {
        if (join == null) return pick(l.mapIndexed { i, x -> Item(x, rank = i) }, s.substring(start, at), start, end - at)
        // com várias opções, só conta a que se está a escrever
        val a = s.lastIndexOf(join, at - 1).let { if (it < start) start else it + 1 }
        val z = s.indexOf(join, at).let { if (it < 0 || it > end) end else it }
        val used = (s.substring(start, a) + join + s.substring(z, end)).split(join).map { it.trim() }.toSet()
        return pick(l.filter { it !in used }.mapIndexed { i, x -> Item(x, rank = i) }, s.substring(a, at), a, z - at)
    }

    /** Valores que não se deduzem do formato: classes do projeto, permissões, identificadores. */
    private fun special(w: World, node: XmlNode, p: XmlPlace, name: String, tools: Boolean): List<Item>? {
        fun classes(base: String) = w.classes.filter { !it.abstract && w.extends(it, base) }.map { c -> Item(w.short(c), kind = "class", type = c.parent.substringAfterLast('.'), match = c.simple + " " + w.short(c)) }.sortedBy { it.label }
        fun names(l: String) = android.lists[l].orEmpty().map { Item(it, kind = "value", rank = COMMON_NAMES.indexOf(it).let { i -> if (i < 0) 500 else i }, match = it) }
        val navigation = { lib.views.keys.filter { it.endsWith("NavHostFragment") }.ifEmpty { if (lib.groups.containsKey("NavHostFragment")) listOf("androidx.navigation.fragment.NavHostFragment") else emptyList() }.map { Item(it, kind = "class") } }
        if (w.kind == XmlKind.MANIFEST && !tools) when (name) {
            "name" -> return when (node.name) {
                in XmlSchema.MANIFEST_SUPER -> classes(XmlSchema.MANIFEST_SUPER[node.name]!!)
                "uses-permission", "uses-permission-sdk-23" -> names("permission"); "uses-feature" -> names("feature")
                "action" -> names("action"); "category" -> names("category"); else -> emptyList()
            }
            "parentActivityName", "targetActivity", "manageSpaceActivity" -> return classes("Activity")
            "permission", "readPermission", "writePermission" -> return names("permission")
        }
        if (name == "id" && !tools && w.kind != XmlKind.VALUES) {
            // primeiro o que outros atributos já usam e ainda ninguém criou, depois um nome tirado do elemento
            val made = w.res["id"].orEmpty().map { it.name }.toSet()
            val wanted = USED.findAll(w.open).map { it.groupValues[1] }.filter { it !in made }.distinct().map { Item("@+id/$it", kind = "res", type = "em falta") }.toList()
            val plain = node.name.substringAfterLast('.').replaceFirstChar { it.lowercase() }
            val fresh = generateSequence(1) { it + 1 }.map { if (it == 1) plain else "$plain$it" }.first { it !in made }
            val system = android.lists["id"].orEmpty().map { Item("@android:id/$it", kind = "res", rank = 800) }
            return wanted + Item("@+id/", kind = "res", rank = 600) + Item("@+id/$fresh", kind = "res", rank = 601) + w.res["id"].orEmpty().map { Item("@+id/${it.name}", kind = "res", rank = 700) } + system
        }
        if (name == "context" && tools) return classes("Activity") + classes("Fragment")
        if (name == "name" && (node.name == "fragment" || node.name == "dialog" || node.name.endsWith("FragmentContainerView"))) return classes("Fragment") + navigation()
        if (name == "name" && w.kind == XmlKind.NAVIGATION && node.name == "activity") return classes("Activity")
        if (name == "onClick") return w.classes.filter { w.extends(it, "Activity") }.flatMap { c -> c.handlers.map { Item(it, kind = "fun", type = c.simple) } }
        if (name == "parentTag") return android.views.values.plus(lib.views.values).filter { !it.abstract && w.isGroup(it.name) }.map { Item(if (it.name.startsWith("android.widget.")) it.simple else it.name, kind = "class") }
        if (name == "autofillHints") return HINTS.mapIndexed { i, x -> Item(x, rank = i) }
        if (name == "targetApi") return (21..37).reversed().map { Item(it.toString(), rank = -it) }
        XmlSchema.LIBRARY_CLASSES[name]?.let { l -> if (w.lib(name) != null) return l.map { Item(it, kind = "class") } + if (name == "layout_behavior") classes("Behavior") else classes("LayoutManager") }
        return null
    }

    /** Valores de um atributo: as escolhas dele, as unidades e os recursos do tipo certo. */
    private fun values(w: World, a: XmlAttr, p: XmlPlace?, s: String, at: Int, start: Int, end: Int, tools: Boolean): List<Completion> {
        if (a.flags && a.formats.none { it == "reference" } || a.flags && s.lastIndexOf('|', at - 1) >= start) return choose(a.values, '|', start, end, s, at)
        val q = s.substring(start, at)
        val out = ArrayList<Item>()
        // o catálogo traz os nomes antigos: match_parent é o que se usa
        val choices = a.values.filter { it != "fill_parent" }.sortedBy { if (a.name == "layout_width" || a.name == "layout_height") listOf("match_parent", "wrap_content").indexOf(it) else 0 }
        choices.forEachIndexed { i, x -> out.add(Item(x, rank = i)) }
        if ("boolean" in a.formats) { out.add(Item("true", rank = 10)); out.add(Item("false", rank = 11)) }
        if ("dimension" in a.formats || "fraction" in a.formats) Regex("-?\\d+(\\.\\d+)?").find(q)?.takeIf { it.range.first == 0 }?.let { n ->
            val u = if ("dimension" in a.formats) XmlSchema.UNITS.sortedBy { if (a.name.contains("textsize", true) && it == "sp") 0 else 1 } else emptyList()
            (u + if ("fraction" in a.formats) listOf("%", "%p") else emptyList()).forEachIndexed { i, x -> out.add(Item(n.value + x, rank = i)) }
        }
        if (a.name == "fontFamily") XmlSchema.FONTS.forEachIndexed { i, x -> out.add(Item(x, rank = 50 + i)) }
        if (a.name == "layout_constraintDimensionRatio") listOf("1:1", "16:9", "4:3", "H,16:9", "W,1:1").forEachIndexed { i, x -> out.add(Item(x, rank = i)) }
        if (tools && ("string" in a.formats || a.name == "src" || a.name == "srcCompat")) XmlSchema.SAMPLES.forEachIndexed { i, x -> out.add(Item(x, kind = "res", rank = 900 + i)) }

        val types = LinkedHashSet<String>()
        val wants = XmlSchema.references(a.name)
        if ("reference" in a.formats) types.addAll(wants ?: if (a.formats.size == 1 && a.values.isEmpty()) ALL_TYPES else emptyList())
        for (f in a.formats) FORMAT_TYPES[f]?.let { types.add(it) }
        if ("reference" in a.formats && "string" in types && a.formats.size == 2 && wants == null) types.remove("string")
        // `layout_width="@id/…"` não existe: os ids só interessam a quem os pede
        val ids = types.remove("id")
        if (ids) {
            val me = p?.node?.attrs?.entries?.firstOrNull { it.key.endsWith(":id") }?.value?.substringAfter('/')
            if (w.kind == XmlKind.LAYOUT) { val here = IDS.findAll(w.open).map { it.groupValues[1] }.distinct().filter { it != me }.toList(); here.forEachIndexed { i, n -> out.add(Item("@id/$n", kind = "res", rank = 60 + i)) } }
            else w.res["id"].orEmpty().forEach { out.add(Item("@id/${it.name}", kind = "res", rank = 60)) }
        }
        types.forEachIndexed { i, t ->
            w.res[t].orEmpty().forEach { r -> out.add(Item("@$t/${r.name}", kind = if (t == "color" && r.value.startsWith("#")) "color" else "res", type = r.value, rank = 100 + i)) }
            if (t == "style") lib.lists["style"].orEmpty().forEach { out.add(Item("@style/$it", kind = "res", rank = 400)) }
            // os do sistema são muitos: só quando se procura por eles
            if (q.isNotEmpty() && !q.startsWith("?")) android.lists[t].orEmpty().forEach { out.add(Item("@android:$t/$it", kind = "res", type = "Android", rank = 800)) }
        }
        if (types.isNotEmpty() && q.startsWith("?")) {
            // quase todos aceitam `reference`: o que decide é o tipo de recurso que cada um guarda
            fun fits(x: XmlAttr) = XmlSchema.references(x.name)?.let { it.first() in types } ?: x.formats.any { FORMAT_TYPES[it] in types }
            (lib.attrs.values + w.own.attrs.values).filter { fits(it) && ':' !in it.name && (it.name in themed || w.own.attrs.containsKey(it.name)) }.forEach { out.add(Item("?attr/${it.name}", kind = "res", rank = 200)) }
            android.groups["Theme"].orEmpty().mapNotNull { android.attrs[it] }.filter { fits(it) && !it.old }.forEach { out.add(Item("?android:attr/${it.name}", kind = "res", rank = 300)) }
        }
        if ("reference" in a.formats && !ids) out.add(Item("@null", kind = "res", rank = 950))
        return pick(out, q, start, end - at)
    }
    private val themed: Set<String> get() = lib.groups.filterKeys { it.endsWith("Theme") }.values.flatten().toSet() + lib.attrs.keys.filter { it.startsWith("color") || it.startsWith("textAppearance") || it.startsWith("shapeAppearance") }

    private fun styles(w: World) = w.res["style"].orEmpty().map { Item("@style/${it.name}", kind = "res", type = it.value, rank = 10) } + lib.lists["style"].orEmpty().map { Item(it, kind = "res", rank = if (it.startsWith("Theme.")) 50 else 60) } +
        android.lists["style"].orEmpty().map { Item("android:$it", kind = "res", rank = if (it.startsWith("Theme.Material")) 70 else 80) }

    /** Conteúdo de um elemento de `values`: `<color name="x">#…` ou `<item name="android:textColor">…`. */
    private fun text(w: World, p: XmlPlace, s: String, at: Int): List<Completion> {
        val top = p.stack.lastOrNull() ?: return emptyList()
        var a = p.start; while (a < at && s[a].isWhitespace()) a++
        val q = s.substring(a, at)
        if (w.kind != XmlKind.VALUES || q.isEmpty() || q.any { it == '\n' }) return emptyList()
        var z = at; while (z < p.end && !s[z].isWhitespace()) z++
        val parent = p.stack.getOrNull(p.stack.size - 2)?.name
        val attr = when (top.name) {
            "item" -> if (parent == "style") top.attrs["name"]?.let { n -> if (n.startsWith("android:")) android.attrs[n.removePrefix("android:")] else w.lib(n) } ?: return emptyList() else XmlAttr("", setOf("reference", "string"), emptyList(), false)
            "string" -> if (q.startsWith("@")) XmlAttr("", setOf("string"), emptyList(), false) else return emptyList()
            "color" -> XmlAttr("", setOf("color"), emptyList(), false); "dimen" -> XmlAttr(top.attrs["name"] ?: "", setOf("dimension"), emptyList(), false)
            "bool" -> XmlAttr("", setOf("boolean"), emptyList(), false); "integer" -> XmlAttr("", setOf("integer"), emptyList(), false); "drawable" -> XmlAttr("drawable", setOf("reference"), emptyList(), false)
            else -> return emptyList()
        }
        return values(w, attr, null, s, at, a, z, false)
    }

    // ---- documentação ----

    /** O espaço de nomes, o nome sem prefixo e o que se sabe do atributo. */
    private class Found(val uri: String?, val local: String, val attr: XmlAttr?)
    private fun find(w: World, node: XmlNode, stack: List<XmlNode>, name: String): Found {
        val prefix = name.substringBefore(':', ""); val local = name.substringAfter(':')
        val uri = if (prefix.isEmpty()) null else (stack + node).firstNotNullOfOrNull { it.attrs["xmlns:$prefix"] } ?: XmlSchema.SPACES[prefix]
        return Found(uri, local, when (uri) { null -> null; XmlSchema.ANDROID -> android.attrs[local]; XmlSchema.SPACES["tools"] -> android.attrs[local] ?: w.lib(local); else -> w.lib(local) })
    }
    private fun doc(w: World, node: XmlNode?, parent: String?, f: Found): String? {
        if (f.uri == XmlSchema.ANDROID || f.attr === android.attrs[f.local]) {
            val groups = if (node == null) emptyList() else if (w.kind == XmlKind.LAYOUT) w.chain(node.name).map { it.simple } else XmlSchema.groups(w.kind, node.name, parent)
            return XmlDocs.get(f.local) ?: groups.firstNotNullOfOrNull { android.docs["$it/${f.local}"] } ?: android.docs[f.local]
        }
        return w.own.docs[f.local] ?: lib.docs[f.local] ?: XmlDocs.get(f.local).takeIf { f.local in android.attrs }
    }

    /** O que é o elemento, o atributo ou o valor onde está o cursor. Null se não houver nada a dizer. */
    fun describe(path: String, s: String, at: Int, files: Map<String, String> = emptyMap(), paths: Collection<String> = files.keys): String? {
        val w = World(path, files, paths, s)
        if (w.kind == XmlKind.OTHER || at !in 0..s.length) return null
        val p = XmlText.at(s, at); val node = p.node ?: return null
        val parent = p.stack.lastOrNull()?.name
        if (p.spot == XmlSpot.TAG) {
            val l = if (w.kind == XmlKind.LAYOUT) w.chain(node.name) else emptyList()
            if (l.isEmpty()) return null
            return l[0].name + (if (l.size > 1) "\n\nHerda de " + l.drop(1).joinToString(", ") { it.simple } else "") + accepted(w, node, p.stack).let { a -> "\n\n${a.size} atributos" }
        }
        val value = if (p.spot == XmlSpot.VALUE) s.substring(p.start, p.end) else ""
        // dentro de um estilo, o nome do atributo é o valor de `name`
        val styled = w.kind == XmlKind.VALUES && p.spot == XmlSpot.VALUE && p.attr == "name" && node.name == "item" && parent == "style"
        val name = when (p.spot) { XmlSpot.ATTR -> s.substring(p.start, p.end); XmlSpot.VALUE -> if (styled) value else p.attr; else -> return null }
        val f = if (styled) Found(if (name.startsWith("android:")) XmlSchema.ANDROID else "", name.substringAfter(':'), if (name.startsWith("android:")) android.attrs[name.substringAfter(':')] else w.lib(name)) else find(w, node, p.stack, name)
        val a = f.attr
        val about = doc(w, node.takeIf { !styled }, parent, f)
        val res = Regex("@(?:\\+)?(\\w+)/([\\w.]+)").matchEntire(value)?.let { m -> w.res[m.groupValues[1]].orEmpty().firstOrNull { it.name == m.groupValues[2] } }?.value.orEmpty()
        if (a == null && about == null && res.isEmpty()) return null
        return buildString {
            append(name); if (a?.old == true || f.local in XmlSchema.OLD_ATTRS) append("  (obsoleto)")
            if (about != null) append("\n\n$about")
            if (res.isNotEmpty()) append("\n\n$value = $res")
            if (a != null && a.formats.isNotEmpty()) append("\n\nAceita: " + a.formats.joinToString(", ") { NAMES[it] ?: it })
            if (a != null && a.values.isNotEmpty()) append("\n\n" + (if (a.flags) "Opções, juntam-se com |:" else "Opções:") + a.values.filter { it != "fill_parent" }.joinToString("") { v -> "\n• $v" + ((w.own.docs["${f.local}=$v"] ?: lib.docs["${f.local}=$v"] ?: android.docs["${f.local}=$v"])?.let { ": $it" } ?: "") })
        }
    }

    // ---- verificação ----

    /**
     * Atributos que não existem, no sítio errado, repetidos, sem prefixo ou com um valor que não é opção, e vistas que não existem.
     * Só avisa quando tem a certeza: o que depende de uma biblioteca por descarregar fica calado. Para XML bem formado.
     */
    fun check(path: String, s: String, files: Map<String, String> = emptyMap(), paths: Collection<String> = files.keys): List<Problem> {
        val w = World(path, files, paths, s); val out = ArrayList<Problem>()
        if (w.kind == XmlKind.OTHER) return out
        fun add(a: Int, b: Int, m: String, error: Boolean, fix: Fix? = null) { out.add(Problem(path, a, b, Editing.lineOf(s, a), m, if (error) Severity.ERROR else Severity.WARNING, kind = Kind.ATTRIBUTE, fixes = listOfNotNull(fix))) }
        fun swap(a: Int, b: Int, to: String) = Fix("Mudar para $to", s, listOf(Change(a, b, to)))
        val loaded = lib.attrs.isNotEmpty(); val app = XmlSchema.SPACES["app"]
        val all = XmlText.elements(s); val root = all.firstOrNull()?.node
        for (e in all) {
            val node = e.node; val parent = e.stack.lastOrNull()?.name
            if (w.kind == XmlKind.LAYOUT && '.' !in node.name && ':' !in node.name && node.name.isNotEmpty() && node.name !in NOT_VIEWS && parent != "data" && w.chain(node.name).isEmpty()) {
                val to = near(node.name, android.views.values.filter { !it.abstract && INFLATED.any { i -> it.name == i + it.simple } }.map { it.simple })
                add(node.start + 1, node.start + 1 + node.name.length, "A vista ${node.name} não existe: a app fecha ao abrir este ecrã", false, to?.let { t -> val r = XmlText.paired(Edit(s, node.start + 1), Edit(s.replaceRange(node.start + 1, node.start + 1 + node.name.length, t), node.start + 1)); Fix("Mudar para $t", s, listOf(Change(0, s.length, r.text))) })
            }
            val seen = HashSet<String>(); val ok by lazy { accepted(w, node, e.stack) }
            for (x in e.attrs) {
                if (x.name == "xmlns" || x.name.startsWith("xmlns:")) continue
                if (!seen.add(x.name)) { var a = x.start; while (a > 0 && s[a - 1].isWhitespace()) a--; add(x.start, x.end, "${x.name} está repetido", true, Fix("Apagar o repetido", s, listOf(Change(a, x.to + 1, ""))))  ; continue }
                val prefix = x.name.substringBefore(':', "")
                if (prefix.isEmpty()) {
                    val full = "android:${x.name}"
                    if (w.kind != XmlKind.VALUES && x.name !in setOf("style", "class", "layout", "package") && x.name !in XmlSchema.plain(w.kind, node.name, parent) && full in ok) add(x.start, x.end, "Falta android: antes de ${x.name}: assim não faz nada", false, swap(x.start, x.end, full))
                    continue
                }
                if ((e.stack + node).none { "xmlns:$prefix" in it.attrs }) {
                    val uri = XmlSchema.SPACES[prefix]
                    if (prefix != "xml") add(x.start, x.end, "Falta declarar o prefixo $prefix", true, if (uri == null || root == null) null else { val k = root.start + 1 + root.name.length; Fix("Acrescentar xmlns:$prefix", s, listOf(Change(k, k, " xmlns:$prefix=\"$uri\""))) })
                    continue
                }
                val f = find(w, node, e.stack, x.name)
                if (f.uri == XmlSchema.SPACES["tools"] || x.value.startsWith("@{") || x.value.startsWith("@={")) continue
                if (f.attr == null) {
                    val own = ok.filter { it.startsWith(if (f.uri == XmlSchema.ANDROID) "android:" else "app:") }.map { it.substringAfter(':') }
                    if (f.uri == XmlSchema.ANDROID) { if (android.attrs.isNotEmpty()) add(x.start, x.end, "${x.name} não existe no Android", true, (near(f.local, own) ?: near(f.local, android.attrs.keys))?.let { swap(x.start, x.end, "$prefix:$it") }) }
                    else if (f.uri == app && loaded) add(x.start, x.end, "${x.name} não existe no projeto nem nas bibliotecas", false, near(f.local, own + lib.attrs.keys)?.let { swap(x.start, x.end, "$prefix:$it") })
                    continue
                }
                // só para os pais cujas regras se conhecem por inteiro: outros têm as suas, que o catálogo não diz
                if (w.kind == XmlKind.LAYOUT && f.uri == XmlSchema.ANDROID && f.local.startsWith("layout_") && parent != null && x.name.startsWith("android:") && x.name !in ok && w.chain(parent).any { it.name in STRICT } && w.chain(parent).none { "Toolbar" in it.simple || "ActionBar" in it.simple })
                    add(x.start, x.end, "${x.name} não faz nada dentro de ${parent.substringAfterLast('.')}", false, Fix("Apagar ${x.name}", s, listOf(Change(x.start.let { var a = it; while (a > 0 && s[a - 1].isWhitespace()) a--; a }, x.to + 1, ""))))
                val a = f.attr
                if (a.formats.isEmpty() && a.values.isNotEmpty() && x.value.isNotEmpty() && x.value[0] !in "@?" && "\${" !in x.value) {
                    var k = x.from
                    for (part in if (a.flags) x.value.split('|') else listOf(x.value)) {
                        val v = part.trim(); val b = k + part.indexOf(v)
                        if (v !in a.values && !NUMBER.matches(v)) add(b, maxOf(b + 1, b + v.length), (if (v.isEmpty()) "Falta uma opção" else "$v não é uma opção de ${f.local}") + if (a.values.size <= 8) ": " + a.values.filter { it != "fill_parent" }.joinToString(", ") else "", true, near(v, a.values)?.let { swap(b, b + v.length, it) })
                        k += part.length + 1
                    }
                }
            }
        }
        return out
    }
    /** O nome mais parecido, se só houver uma ou duas letras trocadas. */
    private fun near(n: String, l: Collection<String>): String? {
        if (n.length < 3) return null
        val max = if (n.length < 5) 1 else 2
        return l.filter { kotlin.math.abs(it.length - n.length) <= max }.map { it to distance(n, it) }.filter { it.second in 1..max || it.first.equals(n, true) }.minByOrNull { it.second }?.first
    }
    private fun distance(a: String, b: String): Int {
        var p = IntArray(b.length + 1) { it }; var before = p
        for (i in 1..a.length) {
            val c = IntArray(b.length + 1); c[0] = i
            for (j in 1..b.length) {
                c[j] = minOf(c[j - 1] + 1, p[j] + 1, p[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                // duas letras trocadas entre si contam como um engano só
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) c[j] = minOf(c[j], before[j - 2] + 1)
            }
            before = p; p = c
        }
        return p[b.length]
    }

    companion object {
        private val NOT_VIEWS = setOf("include", "merge", "fragment", "view", "requestFocus", "tag", "layout", "data", "variable", "import", "blink")
        private val STRICT = setOf("android.widget.LinearLayout", "android.widget.RelativeLayout", "android.widget.FrameLayout", "androidx.constraintlayout.widget.ConstraintLayout")
        private val NUMBER = Regex("-?(0[xX][0-9a-fA-F]+|\\d+)")
        private const val LIMIT = 400
        private val HINTS = "emailAddress username password name phone postalAddress postalCode creditCardNumber creditCardSecurityCode creditCardExpirationDate creditCardExpirationMonth creditCardExpirationYear creditCardExpirationDay".split(' ')
        private val INFLATED = listOf("android.widget.", "android.view.", "android.webkit.")
        private val IDS = Regex("@\\+id/(\\w+)")
        private val USED = Regex("@id/(\\w+)")
        private val ENTRY = Regex("<(string|color|dimen|style|bool|integer|plurals|string-array|integer-array|array|drawable|fraction|item)\\s[^>]*?name=\"([^\"]+)\"[^>]*>")
        private val TYPE = Regex("\\stype=\"(\\w+)\""); private val PARENT = Regex("\\sparent=\"([^\"]+)\"")
        private val PLAIN_VALUES = setOf("string", "color", "dimen", "bool", "integer", "drawable")
        private val VALUE_TAGS = setOf("string", "color", "dimen", "bool", "integer", "style", "string-array", "integer-array", "array", "plurals", "item", "declare-styleable", "drawable", "fraction")
        private val CLASS = Regex("(?m)^[ \\t]*((?:@\\w+(?:\\([^)\\n]*\\))?\\s+)*(?:\\w+\\s+)*)class\\s+(\\w+)")
        private val HANDLER = Regex("\\bfun\\s+(\\w+)\\s*\\(\\s*\\w+\\s*:\\s*View\\??\\s*\\)|\\bpublic\\s+void\\s+(\\w+)\\s*\\(\\s*View\\s+\\w+\\s*\\)")
        private val FORMAT_TYPES = mapOf("string" to "string", "color" to "color", "dimension" to "dimen", "boolean" to "bool", "integer" to "integer", "fraction" to "fraction")
        private val ALL_TYPES = listOf("drawable", "color", "layout", "string", "style", "id", "dimen", "array", "menu", "anim", "animator", "font", "xml", "raw", "navigation", "mipmap", "integer", "bool")
        private val NAMES = mapOf("string" to "texto", "color" to "cor", "dimension" to "medida", "boolean" to "sim/não", "integer" to "número", "float" to "número", "reference" to "recurso", "fraction" to "%")
        private val COMMON_NAMES = ("INTERNET ACCESS_NETWORK_STATE POST_NOTIFICATIONS CAMERA RECORD_AUDIO ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION READ_MEDIA_IMAGES READ_CONTACTS VIBRATE FOREGROUND_SERVICE WAKE_LOCK BLUETOOTH_CONNECT".split(' ').map { "android.permission.$it" }) +
            "MAIN VIEW SEND SENDTO EDIT PICK BOOT_COMPLETED".split(' ').map { "android.intent.action.$it" } + "LAUNCHER DEFAULT BROWSABLE HOME".split(' ').map { "android.intent.category.$it" }

        /** Escreve a sugestão no lugar do que já lá está, com o que ela traz para outros sítios. */
        fun apply(s: String, at: Int, c: Completion): Edit {
            val end = at + c.tail
            if (c.start > at || end > s.length) return Edit(s, at)
            val cur = c.insert.indexOf('|').let { if (it < 0) c.insert.length else it }
            val ins = if (cur < c.insert.length) c.insert.removeRange(cur, cur + 1) else c.insert
            var e = Edit(s.substring(0, c.start) + ins + s.substring(end), c.start + cur)
            if (c.kind == "tag" && ins.all { XmlText.nameChar(it) }) e = XmlText.paired(Edit(s, at), e)
            for (x in c.also.sortedByDescending { it.start }) if (x.end <= c.start) e = Edit(e.text.replaceRange(x.start, x.end, x.text), e.start + x.text.length - (x.end - x.start))
            return if (c.kind == "tag" || c.kind == "attr" && '"' in c.insert) e else leave(e, c)
        }
        /** Com o valor escolhido, segue para o próximo atributo por preencher ou sai das aspas. */
        private fun leave(e: Edit, c: Completion): Edit {
            val p = XmlText.at(e.text, e.start)
            if (p.spot != XmlSpot.VALUE || e.start != p.end || c.insert.endsWith("/") || e.text.getOrNull(p.end) != '"') return e
            val close = nextTag(e.text, p.end + 1)
            val empty = e.text.indexOf("=\"\"", p.end)
            return Edit(e.text, if (empty in 0 until close) empty + 2 else p.end + 1)
        }
        private fun nextTag(s: String, from: Int): Int { var i = from; var q = false; while (i < s.length && (q || s[i] != '>' && s[i] != '<')) { if (s[i] == '"') q = !q; i++ }; return i }

        /** Depois de aceitar uma sugestão, há logo outra a mostrar? */
        fun again(s: String, at: Int): Boolean = at > 0 && at < s.length && (s[at - 1] == '"' && s[at] == '"' && s.getOrNull(at - 2) == '=' || s[at - 1] == '/' && s[at] == '"')
        /** Depois de escrever [c], vale a pena mostrar sugestões? */
        fun triggers(c: Char) = c.isLetterOrDigit() || c in "<:\"=@?/+#|,._-% "
    }
}
