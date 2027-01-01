package pt.forja.core

/**
 * A árvore de ficheiros, nas duas vistas do Android Studio: **Android** agrupa por função (manifests, kotlin+java, res, Gradle Scripts)
 * e **Projeto** mostra as pastas tal como estão no disco. Só calcula: quem desenha é a app.
 */
object ProjectTree {
    enum class View(val label: String, val about: String) {
        ANDROID("Android", "Agrupado por função"), PROJECT("Projeto", "As pastas como estão no disco")
    }
    enum class Kind { MODULE, MANIFESTS, CODE, PACKAGE, RES, RES_TYPE, SOURCES, GRADLE, OTHERS, FOLDER, VARIANTS, FILE }

    /**
     * [key] é única na árvore. [path] é o ficheiro ou a pasta que se pode apagar ou mudar de nome, null quando o nó só existe na vista.
     * [folder] é a pasta do "+", e [also] outras pastas representadas pelo mesmo nó, como `values-en` em `values` ou `ui` em `ui.theme`.
     */
    class Node internal constructor(
        val key: String, val name: String, val kind: Kind, val note: String? = null, val path: String? = null,
        val folder: String? = null, val also: List<String> = emptyList(), val children: List<Node> = emptyList()
    ) { val dir get() = kind != Kind.FILE }
    class Row(val node: Node, val depth: Int)

    const val GRADLE = "//gradle"
    const val OTHERS = "//outros"
    private const val MANIFEST = "AndroidManifest.xml"
    private val BUILD = setOf("build.gradle.kts", "build.gradle")
    private val SETTINGS = setOf("settings.gradle.kts", "settings.gradle")
    /** Pastas de um conjunto de fontes com grupo próprio, além do código e dos recursos. */
    private val SOURCES = listOf("aidl", "assets", "cpp", "jniLibs")
    private val SOURCE = Regex("src/([^/]+)/(java|kotlin|res|${SOURCES.joinToString("|")})(?:/(.+))?")
    private val MANIFEST_AT = Regex("src/([^/]+)/$MANIFEST")

    private fun last(p: String) = p.substringAfterLast('/')
    private fun parent(p: String) = p.substringBeforeLast('/', "")
    private fun join(a: String, b: String) = if (a.isEmpty()) b else "$a/$b"
    private val ORDER = compareBy<String>({ it.lowercase() }, { it })
    private val SETS = compareBy<String>({ it != "main" }, { it })

    /** As pastas e os ficheiros diretos de cada pasta. */
    private class Index(files: Collection<String>, folders: Collection<String>) {
        val dirs = HashMap<String, java.util.TreeSet<String>>()
        val files = HashMap<String, MutableList<String>>()
        init {
            fun put(d: String) { var c = d; while (c.isNotEmpty() && dirs.getOrPut(parent(c)) { java.util.TreeSet(ORDER) }.add(c)) c = parent(c) }
            folders.forEach { put(it) }
            files.forEach { this.files.getOrPut(parent(it)) { ArrayList() }.add(it); put(parent(it)) }
            this.files.values.forEach { it.sortWith(ORDER) }
        }
    }

    /** O conteúdo de uma pasta. Com [sep], as pastas que só têm outra pasta juntam-se numa linha: `com.exemplo.app`. */
    private fun list(ix: Index, dir: String, sep: Char?, kind: Kind, note: String? = null, prefix: String = "", nested: Boolean = false, owns: (String) -> Boolean = { true }): List<Node> {
        val dirs = ix.dirs[dir].orEmpty().map { first ->
            var d = first; val through = ArrayList<String>()
            if (sep != null) while (ix.files[d].isNullOrEmpty() && ix.dirs[d]?.size == 1) { through.add(d); d = ix.dirs[d]!!.first() }
            val name = d.substring(if (dir.isEmpty()) 0 else dir.length + 1).let { if (sep != null) it.replace('/', sep) else it }
            // com/exemplo não é sítio para criar nada; já ui, em ui.theme, é onde ficam os ecrãs
            Node(prefix + d, name, kind, note, d.takeIf(owns), d, if (nested) through else emptyList(), list(ix, d, sep, kind, null, prefix, true, owns))
        }
        return dirs + ix.files[dir].orEmpty().map { Node(it, last(it), Kind.FILE, note, it) }
    }

    /** As pastas dos módulos: as que têm um `build.gradle`. A raiz só conta se tiver código dela. */
    private fun modules(files: List<String>) = files.filter { last(it) in BUILD }.map { parent(it) }.distinct().filter { m -> m.isNotEmpty() || files.any { it.startsWith("src/") } }.sortedWith(ORDER)

    /** Sem módulos não há nada para agrupar e usa-se a vista Projeto. */
    fun groups(files: List<String>) = modules(files).isNotEmpty()

    fun nodes(view: View, project: String, files: List<String>, folders: List<String>): List<Node> =
        if (view == View.ANDROID && groups(files)) android(project, files, folders) else list(Index(files, folders), "", null, Kind.FOLDER)

    private class Source(val set: String, val type: String, val root: String, val rest: String)

    private fun android(project: String, files: List<String>, folders: List<String>): List<Node> {
        val modules = modules(files)
        val deepest = modules.sortedByDescending { it.length }
        fun moduleOf(p: String) = deepest.firstOrNull { it.isEmpty() || p.startsWith("$it/") }
        fun source(m: String, p: String): Source? = SOURCE.matchEntire(if (m.isEmpty()) p else p.substring(m.length + 1))?.groupValues?.let { (_, s, t, r) -> Source(s, t, join(m, "src/$s/$t"), r) }

        val claimed = HashSet<String>()
        val all = Index(files, folders)
        val filesOf = files.groupBy { moduleOf(it) }; val foldersOf = folders.groupBy { moduleOf(it) }
        val out = ArrayList<Node>()
        for (m in modules) {
            val mine = filesOf[m].orEmpty(); val dirs = foldersOf[m].orEmpty(); val key = "$m//"
            val kids = ArrayList<Node>()
            val manifests = mine.mapNotNull { p -> MANIFEST_AT.matchEntire(if (m.isEmpty()) p else p.substring(m.length + 1))?.let { it.groupValues[1] to p } }.sortedWith(compareBy(SETS) { it.first })
            claimed.addAll(manifests.map { it.second })
            if (manifests.isNotEmpty()) kids.add(Node(key + "manifests", "manifests", Kind.MANIFESTS, children = manifests.map { (s, p) -> Node(p, MANIFEST, Kind.FILE, note(s), p) }))

            val fileSources = mine.mapNotNull { p -> source(m, p)?.takeIf { it.rest.isNotEmpty() }?.let { p to it } }
            val dirSources = dirs.mapNotNull { p -> source(m, p)?.let { p to it } }
            val main = join(m, "src/main")
            fun roots(vararg types: String) = (fileSources + dirSources).map { it.second }.filter { it.type in types }.distinctBy { it.root }.sortedWith(compareBy<Source, String>(SETS) { it.set }.thenBy { it.type })

            val code = roots("java", "kotlin")
            if (code.isNotEmpty() || manifests.isNotEmpty()) {
                val twice = code.groupBy { it.set }.filterValues { l -> l.count { r -> fileSources.any { it.second.root == r.root } } > 1 }.keys
                val at = code.filter { it.set == "main" }.maxByOrNull { r -> fileSources.count { it.second.root == r.root } }?.root ?: "$main/java"
                kids.add(Node(key + "code", "kotlin+java", Kind.CODE, folder = at, also = code.filter { it.set != "main" }.map { it.root }, children = code.flatMap { r -> list(all, r.root, '.', Kind.PACKAGE, note(r.set, if (r.set in twice) r.type else "")) }))
                fileSources.filter { it.second.type == "java" || it.second.type == "kotlin" }.forEach { claimed.add(it.first) }
            }
            for (t in SOURCES) roots(t).takeIf { it.isNotEmpty() }?.let { l ->
                kids.add(Node(key + t, t, Kind.SOURCES, path = l.singleOrNull()?.root, folder = l[0].root, also = l.drop(1).map { it.root }, children = l.flatMap { r -> list(all, r.root, '/', Kind.FOLDER, note(r.set)) }))
                fileSources.filter { it.second.type == t }.forEach { claimed.add(it.first) }
            }
            val resRoots = roots("res")
            if (resRoots.isNotEmpty() || manifests.isNotEmpty()) kids.add(Node(key + "res", "res", Kind.RES, folder = "$main/res", also = resRoots.map { it.root } - "$main/res", children = resources(key + "res", main, fileSources, dirSources, claimed)))
            // um módulo só com o build.gradle fica em Gradle Scripts
            if (kids.isNotEmpty()) out.add(Node(key, if (m.isEmpty()) project else m.replace('/', ':'), Kind.MODULE, folder = m, children = kids))
        }

        val scripts = files.filter { it !in claimed }.mapNotNull { p -> script(project, modules, p)?.let { (rank, note) -> Triple(rank, p, note) } }.sortedWith(compareBy({ it.first }, { it.second }))
        claimed.addAll(scripts.map { it.second })
        if (scripts.isNotEmpty()) out.add(Node(GRADLE, "Gradle Scripts", Kind.GRADLE, children = scripts.map { (_, p, n) -> Node(p, last(p), Kind.FILE, n, p) }))

        // o Android Studio esconde o resto; aqui um README acabado de criar tem de aparecer em algum lado
        val rest = files.filter { it !in claimed }
        val empty = folders.filter { d -> moduleOf(d)?.let { source(it, d) } == null && all.dirs[d].isNullOrEmpty() && all.files[d].isNullOrEmpty() }
        if (rest.isNotEmpty() || empty.isNotEmpty()) {
            // `app` aparece aqui por causa de um ficheiro solto: apagá-la levava o módulo inteiro
            val shared = HashSet<String>()
            fun share(p: String) { var d = p; while (d.isNotEmpty() && shared.add(d)) d = parent(d) }
            claimed.forEach { share(parent(it)) }; folders.filter { d -> moduleOf(d)?.let { source(it, d) } != null }.forEach { share(it) }
            out.add(Node(OTHERS, "Outros ficheiros", Kind.OTHERS, children = list(Index(rest, empty), "", '/', Kind.FOLDER, prefix = "//") { it !in shared }))
        }
        return out
    }

    private fun note(set: String, vararg more: String) = (listOf(set.takeIf { it != "main" }.orEmpty()) + more).filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }

    /** `values` junta `values-en` e `values-night`; o mesmo recurso em várias versões fica num só nó. */
    private fun resources(key: String, main: String, files: List<Pair<String, Source>>, dirs: List<Pair<String, Source>>, claimed: MutableSet<String>): List<Node> {
        class Item(val path: String, val dir: String, val set: String) { val qualifier get() = last(dir).substringAfter('-', "") }
        // um ficheiro solto em res, ou numa subpasta a mais, não é um recurso e vai para os outros
        val items = files.filter { (_, s) -> s.type == "res" && s.rest.count { it == '/' } == 1 }.map { (p, s) -> Item(p, parent(p), s.set) }
        claimed.addAll(items.map { it.path })
        val places = (items.map { it.dir to it.set } + dirs.filter { (_, s) -> s.type == "res" && s.rest.isNotEmpty() && '/' !in s.rest }.map { (p, s) -> p to s.set }).distinct()
        return places.groupBy { last(it.first).substringBefore('-') }.toSortedMap().map { (type, l) ->
            val all = l.map { it.first }.sortedWith(compareBy({ it != "$main/res/$type" }, { !it.startsWith("$main/") }, { it }))
            fun file(i: Item) = Node(i.path, last(i.path), Kind.FILE, note(i.set, i.qualifier), i.path)
            val here = items.filter { last(it.dir).substringBefore('-') == type }
            val nodes = here.groupBy { last(it.path).let { n -> if (type == "values") n else n.substringBefore('.') } }.toSortedMap(ORDER).map { (n, v) ->
                val s = v.sortedWith(compareBy<Item, String>(SETS) { it.set }.thenBy { it.qualifier }.thenBy { it.path })
                if (s.size == 1) file(s[0]) else Node("$key/$type/$n", s.map { last(it.path) }.distinct().singleOrNull() ?: n, Kind.VARIANTS, "${s.size}", children = s.map { file(it) })
            }
            val empty = l.filter { (d, _) -> '-' in last(d) && here.none { it.dir == d } }.sortedBy { it.first }.map { (d, s) -> Node(d, last(d), Kind.FOLDER, note(s), d, d) }
            Node("$key/$type", type, Kind.RES_TYPE, path = all.singleOrNull(), folder = all[0], also = all.drop(1), children = empty + nodes)
        }
    }

    /** A ordem e a descrição em Gradle Scripts, ou null se o ficheiro não for do Gradle. */
    private fun script(project: String, modules: List<String>, p: String): Pair<Int, String?>? {
        val n = last(p); val d = parent(p); val module = ":" + d.replace('/', ':')
        return when {
            n in BUILD -> if (d.isEmpty()) 0 to "Projeto: $project" else 1 to "Módulo $module"
            n in SETTINGS -> 9 to "Definições do projeto"
            n.endsWith(".gradle.kts") || n.endsWith(".gradle") -> 2 to d.ifEmpty { null }
            n.endsWith(".pro") && (d.isEmpty() || d in modules) -> 3 to if (d.isEmpty()) "Regras do R8" else "Regras do R8 para $module"
            n == "gradle.properties" -> 4 to if (d.isEmpty()) "Propriedades do projeto" else "Propriedades de $module"
            p == "gradle/wrapper/gradle-wrapper.properties" -> 5 to "Versão do Gradle"
            d == "gradle" && n.endsWith(".toml") -> 6 to "Catálogo de versões"
            p == "local.properties" -> 7 to "Localização do SDK"
            else -> null
        }
    }

    /** As linhas à vista, com as pastas de [open] abertas. */
    fun rows(nodes: List<Node>, open: Set<String>): List<Row> {
        val out = ArrayList<Row>()
        fun add(l: List<Node>, depth: Int) { for (n in l) { out.add(Row(n, depth)); if (n.dir && n.key in open) add(n.children, depth + 1) } }
        add(nodes, 0); return out
    }

    /** As pastas a abrir para [path], ficheiro ou pasta, ficar à vista. Null se ele não estiver na árvore. */
    fun reveal(nodes: List<Node>, path: String): List<String>? {
        fun find(l: List<Node>, hit: (Node) -> Boolean): List<String>? {
            for (n in l) { if (hit(n)) return if (n.dir) listOf(n.key) else emptyList(); find(n.children, hit)?.let { return listOf(n.key) + it } }
            return null
        }
        return find(nodes) { it.path == path } ?: find(nodes) { it.folder == path } ?: find(nodes) { path in it.also }
    }

    /** O que vem aberto num projeto acabado de abrir. */
    fun initial(nodes: List<Node>): List<String> = nodes.filter { it.kind == Kind.MODULE && it.name == "app" }.ifEmpty { nodes.filter { it.kind == Kind.MODULE }.take(1) }.map { it.key } + listOf("app", "app/src", "app/src/main")
}
