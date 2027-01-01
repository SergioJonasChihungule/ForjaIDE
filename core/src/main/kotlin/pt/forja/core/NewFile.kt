package pt.forja.core

/**
 * O que o "+" de cada pasta propõe. A pasta decide os tipos de ficheiro, o nome sugerido e a estrutura com que o ficheiro nasce.
 * Não escreve nada: [plan] devolve os textos, para se poderem mostrar antes de criar.
 */
object NewFile {
    /** [fixed] é o nome dos ficheiros que só podem chamar-se de uma maneira, como `strings.xml`. */
    class Option internal constructor(val id: String, val title: String, val about: String, val fixed: String? = null, val kind: Scaffold.Kind? = null, internal val suggestion: String = "", internal val ext: String = "", internal val body: String = "", internal val sub: String? = null) {
        /** A mesma opção, criada numa subpasta. */
        internal fun into(s: String) = Option("$s/$id", title, "$about, em $s", fixed, kind, suggestion, ext, body, s)
    }
    class Place(val best: List<Option>, val more: List<Option>) { val all get() = best + more }
    class Folder(val name: String, val about: String)

    /** Nome completo à escolha; a estrutura é tirada do nome e da pasta. */
    val FREE = Option("livre", "Outro ficheiro", "Escreve o nome com extensão: a estrutura é escolhida por ele")
    private val TEST = Option("teste", "Teste", "Classe de testes JUnit com um exemplo", suggestion = "Exemplo")

    private val SOURCE = Regex("(.*?)src/(\\w+)/(java|kotlin)(?:/(.*))?")
    private val RES = Regex("(?:.*/)?src/\\w+/res(?:/([^/]+))?")
    private val TEST_SETS = setOf("test", "androidTest")

    private fun isCode(folder: String) = SOURCE.matches(folder)
    private fun isTest(folder: String) = SOURCE.matchEntire(folder)?.groupValues?.get(2) in TEST_SETS
    /** O tipo de recurso de uma pasta: `values-en` dá `values`, a própria `res` dá texto vazio e o resto dá null. */
    private fun resType(folder: String): String? = RES.matchEntire(folder)?.groupValues?.get(1)?.substringBefore('-')
    private fun last(path: String) = path.substringAfterLast('/')
    private fun join(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"

    // ---- papel de cada pacote ----

    private class Role(val names: String, vararg val kinds: Scaffold.Kind)
    private val ROLES = run {
        listOf(
            Role("components component componentes componente widgets widget", Scaffold.Kind.COMPONENT, Scaffold.Kind.DIALOG),
            Role("dialogs dialog dialogos", Scaffold.Kind.DIALOG, Scaffold.Kind.COMPONENT),
            Role("theme tema", Scaffold.Kind.COLORS, Scaffold.Kind.TYPOGRAPHY, Scaffold.Kind.SHAPES),
            Role("model models modelo modelos entity entities dto domain dominio", Scaffold.Kind.DATA, Scaffold.Kind.ENUM, Scaffold.Kind.SEALED),
            Role("repository repositories repositorio repositorios", Scaffold.Kind.REPOSITORY, Scaffold.Kind.INTERFACE),
            Role("data dados", Scaffold.Kind.DATA, Scaffold.Kind.REPOSITORY, Scaffold.Kind.RESULT),
            Role("viewmodel viewmodels vm presentation", Scaffold.Kind.VIEWMODEL, Scaffold.Kind.RESULT),
            Role("util utils utilities helpers common ext extensions", Scaffold.Kind.EXTENSIONS, Scaffold.Kind.OBJECT, Scaffold.Kind.CLASS),
            Role("navigation navegacao nav", Scaffold.Kind.NAVIGATION, Scaffold.Kind.SEALED),
            Role("service services servicos", Scaffold.Kind.SERVICE, Scaffold.Kind.CLASS),
            Role("receiver receivers recetores", Scaffold.Kind.RECEIVER),
            Role("ui screen screens ecras telas feature features", Scaffold.Kind.SCREEN, Scaffold.Kind.SCREEN_VM, Scaffold.Kind.COMPONENT, Scaffold.Kind.LIST, Scaffold.Kind.FORM)
        ).flatMap { r -> r.names.split(' ').map { it to r.kinds.toList() } }.toMap()
    }
    private val MAIN_KINDS = listOf(Scaffold.Kind.SCREEN, Scaffold.Kind.SCREEN_VM, Scaffold.Kind.ACTIVITY, Scaffold.Kind.VIEWMODEL, Scaffold.Kind.DATA)

    /** Os pacotes abaixo do principal: o `data` de `com.data.loja` não diz nada sobre o que lá vai dentro. */
    private fun inner(files: Map<String, String>, folder: String): List<String> {
        val main = Scaffold.folder(files)
        val rel = if (main != null && (folder == main || folder.startsWith("$main/"))) folder.removePrefix(main) else if (main != null && main.startsWith("$folder/")) "" else SOURCE.matchEntire(folder)?.groupValues?.get(4).orEmpty()
        return rel.split('/').filter { it.isNotEmpty() }
    }
    private fun role(files: Map<String, String>, folder: String): List<Scaffold.Kind>? = inner(files, folder).asReversed().firstNotNullOfOrNull { ROLES[it.lowercase()] }

    /** A pasta `java` não é um pacote: o que se cria nela vai para o pacote principal. */
    private fun target(files: Map<String, String>, folder: String): String {
        val m = SOURCE.matchEntire(folder) ?: return folder
        if (m.groupValues[4].isNotEmpty()) return folder
        val pkg = Scaffold.folder(files)?.let { Scaffold.packageOf(it) }.orEmpty()
        return if (pkg.isEmpty()) folder else folder + "/" + pkg.replace('.', '/')
    }

    // ---- o que se pode criar ----

    /** [tree] são todos os ficheiros do projeto, incluindo os que não são texto. */
    fun place(files: Map<String, String>, tree: List<String>, folder: String): Place {
        if (isTest(folder)) return Place(listOf(TEST), listOf(Scaffold.Kind.CLASS, Scaffold.Kind.OBJECT).map { option(it) } + FREE)
        if (isCode(folder)) {
            val able = Scaffold.Kind.entries.filter { it != Scaffold.Kind.NAVIGATION || Scaffold.hasNavigation(files) }
            var best = (role(files, folder) ?: MAIN_KINDS).filter { it in able }
            // com o ecrã já feito, o que falta nesta pasta é o ViewModel dele
            if (Scaffold.Kind.SCREEN in best && orphanScreen(tree, folder) != null) best = listOf(Scaffold.Kind.VIEWMODEL) + (best - Scaffold.Kind.VIEWMODEL)
            return Place(best.map { option(it) }, (able - best.toSet()).map { option(it) } + FREE)
        }
        val type = resType(folder)
        // em `res` não podem ficar ficheiros soltos: cada opção vai para a subpasta certa
        if (type == "") return Place(AT_RES.flatMap { (d, ids) -> RESOURCES[d]!!.filter { it.id in ids }.map { it.into(d) } }.filter { it.fixed == null || !exists(tree, "$folder/${it.sub}/${it.fixed}") }, emptyList())
        val best = when {
            type != null -> RESOURCES[type].orEmpty()
            else -> OTHERS.filter { (k, _) -> k.matches(folder) }.flatMap { it.second }
        }.filter { it.fixed == null || !exists(tree, join(folder, it.fixed)) }
        return Place(best, (if (type != null) emptyList() else GENERAL.filter { g -> best.none { it.ext == g.ext && it.fixed == null } }) + FREE)
    }
    private fun option(k: Scaffold.Kind) = Option(k.name, k.title, k.about, kind = k)

    private fun exists(tree: List<String>, path: String) = tree.any { it.equals(path, ignoreCase = true) }
    private fun here(tree: List<String>, folder: String) = tree.filter { it.startsWith("$folder/") && '/' !in it.removePrefix("$folder/") }.map { last(it).substringBeforeLast('.') }
    private fun orphanScreen(tree: List<String>, folder: String): String? = here(tree, folder).let { l -> l.filter { it.endsWith("Screen") && it != "Screen" }.map { it.removeSuffix("Screen") }.firstOrNull { it + "ViewModel" !in l } }

    /** Nome a propor: primeiro o que a pasta pede, e sempre um que ainda não exista. */
    fun suggest(files: Map<String, String>, tree: List<String>, folder: String, o: Option): String {
        o.fixed?.let { return it }
        if (o == FREE) return ""
        val dir = target(files, folder)
        val first = ArrayList<String>()
        if (o.kind == Scaffold.Kind.VIEWMODEL) orphanScreen(tree, dir)?.let { first.add(it) }
        if (o.kind == Scaffold.Kind.REPOSITORY) files.filterKeys { it.endsWith(".kt") && "src/main/" in it }.values.flatMap { s -> Regex("(?m)^data class (\\w+)").findAll(s).map { it.groupValues[1] }.toList() }
            .filterTo(first) { n -> !n.endsWith("State") && tree.none { it.endsWith("/${n}Repository.kt") } }
        // `ui/perfil` é o sítio do ecrã Perfil
        if (o.kind != null) inner(files, dir).lastOrNull()?.takeIf { it.lowercase() !in ROLES && inner(files, dir).size > 1 }?.let { first.add(className(it)) }
        val base = o.kind?.suggestion ?: o.suggestion
        return (first.asSequence() + generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base$it" }.take(50)).firstOrNull { n ->
            try { plan(files, tree, folder, o, n); true } catch (_: IllegalArgumentException) { false }
        } ?: base
    }

    // ---- nomes ----

    private fun ascii(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
    /** "cartão de crédito" dá CartaoDeCredito. */
    fun className(s: String) = ascii(s).split(Regex("[^A-Za-z0-9]+")).joinToString("") { w -> w.replaceFirstChar { it.uppercase() } }
    /** "Ícone Novo" dá icone_novo, a única forma que o Android aceita em `res`. */
    fun resourceName(s: String) = ascii(s).replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.joinToString("_")
    private fun trimSuffix(n: String, suffix: String) = if (suffix.isNotEmpty() && n.length > suffix.length) n.removeSuffix(suffix) else n

    private fun fileName(s: String): String {
        val n = s.trim()
        require(n.isNotEmpty()) { "Escreve um nome" }
        require(n != "." && n != ".." && n.none { it in "/\\:*?\"<>|" || it < ' ' }) { "O nome tem caracteres que não podem ser usados" }
        return n
    }

    // ---- criar ----

    /** Os ficheiros que [o] cria ou altera com o nome [typed]. Lança [IllegalArgumentException] com a razão quando não dá. */
    fun plan(files: Map<String, String>, tree: List<String>, folder: String, o: Option, typed: String): Scaffold.Made {
        val dir = if (o.sub != null) "$folder/${o.sub}" else target(files, folder)
        val made = when {
            o == FREE -> free(files, dir, fileName(typed))
            o == TEST -> test(files, dir, trimSuffix(className(typed.trim().removeSuffix(".kt")), "Test"))
            o.kind != null -> {
                require(typed.isNotBlank()) { "Escreve um nome" }
                Scaffold.makeIn(files, o.kind, trimSuffix(className(typed.trim().removeSuffix(".kt")), o.kind.suffix), dir)
            }
            else -> {
                val n = o.fixed ?: fileName(typed).removeSuffix("." + o.ext).let { if (resType(dir) != null) checkedResource(it) else it } + "." + o.ext
                one(join(dir, n), fill(files, o, dir, n.substringBeforeLast('.')))
            }
        }
        // a memória partilhada não distingue maiúsculas: Perfil.kt e perfil.kt seriam o mesmo ficheiro
        for (p in made.files.keys) if (p !in files) require(!exists(tree, p)) { "Já existe ${last(p)} nesta pasta" }
        require(made.open !in files) { "Já existe ${last(made.open)} nesta pasta" }
        return made
    }
    private fun one(path: String, text: String) = Scaffold.Made(mapOf(path to text), path)
    private fun checkedResource(s: String) = resourceName(s).also { require(Resources.validName(it)) { "Em res os nomes começam por letra e não podem ser palavras do Kotlin" } }

    private fun fill(files: Map<String, String>, o: Option, dir: String, name: String): String {
        val night = last(dir).split('-').contains("night")
        val main = files[dir.substringBeforeLast('/') + "/values/" + o.fixed]
        // de noite partem-se dos mesmos nomes: é preciso ter cada um para o poder mudar
        if (night && main != null && o.fixed in setOf("colors.xml", "themes.xml")) return main.replace("android:Theme.Material.Light.NoActionBar", "android:Theme.Material.NoActionBar").replace("android:Theme.Material.Light", "android:Theme.Material")
        if (o.fixed != null && o.fixed.endsWith(".xml") && resType(dir) == "values") {
            val n = Regex("<(\\w+) name=\"([^\"]+)\"").find(o.body)
            // repetir um nome que já existe noutro ficheiro de values impede a compilação; noutra língua ou modo só se põe o que se traduz
            if (n == null || last(dir) != "values" || files.any { (p, s) -> p.startsWith("$dir/") && Regex("<${n.groupValues[1]}\\s+name=\"${Regex.escape(n.groupValues[2])}\"").containsMatchIn(s) }) return EMPTY_VALUES
        }
        return o.body.trimIndent().trim('\n').replace("@N@", name).replace("@TITLE@", title(name)) + "\n"
    }
    private fun title(n: String) = n.replace(Regex("[_-]+"), " ").replace(Regex("([a-z])([A-Z])"), "$1 $2").trim().replaceFirstChar { it.uppercase() }

    private fun test(files: Map<String, String>, dir: String, name: String): Scaffold.Made {
        require(Regex("[A-Z][A-Za-z0-9]*").matches(name)) { "O nome começa por uma letra e só tem letras e números" }
        val set = SOURCE.matchEntire(dir)!!.groupValues
        val pkg = Scaffold.packageOf(dir)
        val path = "$dir/${name}Test.kt"
        val out = linkedMapOf(path to (if (pkg.isEmpty()) "" else "package $pkg\n\n") + "import org.junit.Assert.assertEquals\nimport org.junit.Test\n\nclass ${name}Test {\n    @Test\n    fun soma() {\n        assertEquals(4, 2 + 2)\n    }\n}\n")
        val gradle = set[1] + "build.gradle.kts"
        // sem o JUnit declarado o teste não compila
        val libs = if (set[2] == "test") listOf("testImplementation(\"junit:junit:4.13.2\")") else listOf("androidTestImplementation(\"androidx.test.ext:junit:1.2.1\")", "androidTestImplementation(\"androidx.test:runner:1.6.2\")")
        files[gradle]?.let { g ->
            fun put(block: String, text: String, s: String): String { val at = Regex("(?m)^ *$block\\s*\\{[ \\t]*\\n").find(s)?.range?.last ?: return s; return s.substring(0, at + 1) + text + s.substring(at + 1) }
            val miss = libs.filter { it.substringAfter('"').substringBeforeLast(':') !in g && !(set[2] == "test" && "libs.junit" in g) }
            var n = put("dependencies", miss.joinToString("") { "    $it\n" }, g)
            if (set[2] != "test" && "testInstrumentationRunner" !in g) n = put("defaultConfig", "        testInstrumentationRunner = \"androidx.test.runner.AndroidJUnitRunner\"\n", n)
            if (n != g) out[gradle] = n
        }
        return Scaffold.Made(out, path)
    }

    /** O nome escrito à mão diz o tipo: `PerfilViewModel.kt` nasce ViewModel, `dados.json` nasce objeto. */
    private fun free(files: Map<String, String>, dir: String, typed: String): Scaffold.Made {
        val res = resType(dir)
        require(res != "") { "Em res os ficheiros ficam dentro de uma subpasta, como drawable ou values" }
        val dot = typed.lastIndexOf('.')
        val name = when {
            dot >= 0 && res == null -> typed
            res != null -> checkedResource(if (dot > 0) typed.substring(0, dot) else typed) + (if (dot > 0) typed.substring(dot).lowercase() else ".xml")
            isCode(dir) -> "$typed.kt"
            else -> typed
        }
        require('.' in name) { "Falta a extensão, como .kt ou .json" }
        require(Project.isText(name)) { "Um ficheiro .${name.substringAfterLast('.')} não é texto: não se pode criar aqui" }
        val base = name.substringBeforeLast('.'); val path = join(dir, name)
        val pkg = Scaffold.packageOf(dir)
        val text = when (name.substringAfterLast('.', "").lowercase()) {
            "kt" -> return kotlin(files, dir, base) ?: one(path, if (pkg.isEmpty()) "" else "package $pkg\n\n")
            "java" -> (if (pkg.isEmpty()) "" else "package $pkg;\n\n") + if (Regex("[A-Z]\\w*").matches(base)) "public class $base {\n}\n" else ""
            "xml" -> {
                val o = RESOURCES[res]?.let { l -> l.firstOrNull { it.fixed == name } ?: l.firstOrNull { it.fixed == null && it.ext == "xml" } }
                if (o != null) fill(files, o, dir, base) else "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
            }
            "kts" -> if (name == "build.gradle.kts") "plugins {\n}\n\ndependencies {\n}\n" else ""
            "sh" -> "#!/bin/sh\nset -e\n"
            "gitignore" -> if (name == ".gitignore") Templates.IGNORE else ""
            "svg" -> "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"24\" height=\"24\" viewBox=\"0 0 24 24\">\n    <path d=\"M12 2L22 20H2Z\" />\n</svg>\n"
            "toml" -> CATALOG
            "yaml", "yml" -> if (dir == ".github/workflows") Templates.WORKFLOW.trimStart('\n') else ""
            "markdown" -> "# ${title(base)}\n"
            else -> GENERAL.firstOrNull { name.endsWith("." + it.ext) }?.let { fill(files, it, dir, base) } ?: ""
        }
        return one(path, text)
    }
    private fun kotlin(files: Map<String, String>, dir: String, base: String): Scaffold.Made? {
        if (!isCode(dir) || !Regex("[A-Z][A-Za-z0-9]*").matches(base)) return null
        if (isTest(dir) && base.endsWith("Test") && base != "Test") return test(files, dir, base.removeSuffix("Test"))
        val role = role(files, dir).orEmpty()
        val by = Scaffold.Kind.entries.filter { it.suffix.isNotEmpty() && base.endsWith(it.suffix) && base != it.suffix }
            // um ApiService é quase sempre uma interface de rede, não um Service do Android
            .firstOrNull { (it != Scaffold.Kind.SERVICE || it in role) && (it != Scaffold.Kind.NAVIGATION || Scaffold.hasNavigation(files)) }
        val kind = by ?: role.firstOrNull { it.suffix.isEmpty() && (it == Scaffold.Kind.COMPONENT || it == Scaffold.Kind.DATA) } ?: if (base.endsWith("Service")) Scaffold.Kind.INTERFACE else Scaffold.Kind.CLASS
        return Scaffold.makeIn(files, kind, base.removeSuffix(kind.suffix), dir)
    }

    // ---- pastas ----

    /** A razão por que não se podem criar subpastas em [folder], ou null se se puder. */
    fun noFolders(folder: String): String? = if (resType(folder).isNullOrEmpty()) null else "O Android não lê subpastas dentro de ${last(folder)}"

    fun folders(files: Map<String, String>, existing: List<String>, folder: String): List<Folder> {
        val pkg = Scaffold.folder(files)?.let { Scaffold.packageOf(it) }.orEmpty().replace('.', '/')
        fun l(vararg x: Pair<String, String>) = x.map { Folder(it.first, it.second) }
        val inner = inner(files, folder)
        val all = when {
            noFolders(folder) != null -> emptyList()
            resType(folder) == "" -> l("drawable" to "Ícones e formas", "values-night" to "Cores e tema do modo escuro", "values-en" to "Textos em inglês", "font" to "Tipos de letra", "raw" to "Sons e dados", "xml" to "Configurações", "layout" to "Ecrãs em XML", "menu" to "Menus", "anim" to "Animações")
            isCode(folder) && !isTest(folder) -> when (inner.lastOrNull()) {
                null -> l("ui" to "Ecrãs", "data" to "Dados", "model" to "Classes de dados", "viewmodel" to "Estado dos ecrãs", "navigation" to "Navegação", "util" to "Funções de apoio")
                "ui" -> l("screens" to "Ecrãs", "components" to "Peças reutilizáveis", "theme" to "Cores e letra")
                "data" -> l("model" to "Classes de dados", "repository" to "Repositórios")
                else -> emptyList()
            }
            folder.endsWith("src/main") -> l("java" to "Código", "res" to "Recursos", "assets" to "Ficheiros lidos tal como estão")
            last(folder) == "src" -> if (pkg.isEmpty()) emptyList() else l("test/java/$pkg" to "Testes no computador", "androidTest/java/$pkg" to "Testes no telemóvel")
            folder == "app" -> l("libs" to "Bibliotecas .jar")
            folder == ".github" -> l("workflows" to "GitHub Actions")
            folder.isEmpty() -> l("docs" to "Documentação", ".github/workflows" to "GitHub Actions")
            else -> emptyList()
        }
        val base = target(files, folder)
        return all.filter { f -> existing.none { it.equals(join(base, f.name), ignoreCase = true) } }
    }

    private val RES_TYPES = setOf("anim", "animator", "color", "drawable", "font", "layout", "menu", "mipmap", "navigation", "raw", "transition", "values", "xml")

    /** Caminho completo da pasta nova. Num pacote, `ui.perfil` cria as duas de uma vez. */
    fun folderPath(files: Map<String, String>, existing: List<String>, folder: String, typed: String): String {
        noFolders(folder)?.let { throw IllegalArgumentException(it) }
        val t = typed.trim().trim('/')
        require(t.isNotEmpty()) { "Escreve um nome" }
        val code = isCode(folder)
        val parts = if (code) ascii(t).lowercase().split('.', '/') else t.split('/')
        for (p in parts) {
            if (code) require(Regex("[a-z][a-z0-9_]*").matches(p) && p !in Lexer.KEYWORDS) { "Num pacote usam-se só minúsculas, números e _, como ui.perfil" } else fileName(p)
            require(p !in Project.SKIP) { "$p é um nome reservado e não apareceria na árvore" }
        }
        if (resType(folder) == "") require(parts.size == 1 && t.substringBefore('-') in RES_TYPES && Regex("[a-z]+(-[A-Za-z0-9+]+)*").matches(t)) { "O Android só aceita pastas como drawable, values-en, raw ou font" }
        val path = join(target(files, folder), parts.joinToString("/"))
        require(existing.none { it.equals(path, ignoreCase = true) }) { "Já existe ${last(path)} nesta pasta" }
        return path
    }

    // ---- estruturas ----

    private fun xml(id: String, title: String, about: String, suggestion: String, body: String) = Option(id, title, about, suggestion = suggestion, ext = "xml", body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" + body.trimIndent().trim('\n'))
    private fun values(file: String, title: String, about: String, line: String) = Option(file, title, about, fixed = file, ext = "xml", body = "<resources>\n    $line\n</resources>")
    private const val EMPTY_VALUES = "<resources>\n</resources>\n"
    private const val A = "xmlns:android=\"http://schemas.android.com/apk/res/android\""
    private const val CATALOG = "[versions]\n\n[libraries]\n\n[plugins]\n"

    private val GENERAL = listOf(
        Option("json", "JSON", "Objeto vazio", suggestion = "dados", ext = "json", body = "{\n}"),
        Option("md", "Markdown", "Texto formatado, com título", suggestion = "notas", ext = "md", body = "# @TITLE@"),
        Option("html", "HTML", "Página completa, pronta para telemóvel", suggestion = "pagina", ext = "html", body = "<!DOCTYPE html>\n<html lang=\"pt\">\n<head>\n    <meta charset=\"utf-8\">\n    <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n    <title>@TITLE@</title>\n</head>\n<body>\n    <h1>@TITLE@</h1>\n</body>\n</html>")
    )
    private val MARKDOWN = GENERAL.filter { it.ext == "md" }

    private val RESOURCES: Map<String, List<Option>> = mapOf(
        "values" to listOf(
            values("strings.xml", "Textos", "strings.xml, lido com stringResource", "<string name=\"exemplo\">Exemplo</string>"),
            values("colors.xml", "Cores", "colors.xml, lido com colorResource", "<color name=\"marca\">#FF474FB8</color>"),
            values("dimens.xml", "Dimensões", "dimens.xml, lido com dimensionResource", "<dimen name=\"margem\">16dp</dimen>"),
            values("themes.xml", "Temas", "themes.xml, o tema da janela", "<style name=\"Theme.App\" parent=\"android:Theme.Material.Light.NoActionBar\" />"),
            Option("valores", "Outros valores", "Ficheiro de recursos vazio", suggestion = "valores", ext = "xml", body = "<resources>\n</resources>")
        ),
        "drawable" to listOf(
            xml("vetor", "Ícone vetorial", "24 × 24, desenhado com um caminho", "ic_novo", """
                <vector $A
                    android:width="24dp"
                    android:height="24dp"
                    android:viewportWidth="24"
                    android:viewportHeight="24">
                    <path
                        android:fillColor="#FF000000"
                        android:pathData="M12,2L22,20H2Z" />
                </vector>"""),
            xml("forma", "Forma", "Retângulo com cantos redondos e contorno", "fundo", """
                <shape $A
                    android:shape="rectangle">
                    <solid android:color="#FFE0E0FF" />
                    <corners android:radius="16dp" />
                    <stroke
                        android:width="1dp"
                        android:color="#FF474FB8" />
                </shape>"""),
            xml("gradiente", "Gradiente", "Duas cores em diagonal", "gradiente", """
                <shape $A
                    android:shape="rectangle">
                    <gradient
                        android:angle="45"
                        android:endColor="#FF8E96FF"
                        android:startColor="#FF474FB8" />
                </shape>"""),
            xml("estados", "Por estado", "Muda quando se carrega", "botao", """
                <selector $A>
                    <item android:state_pressed="true">
                        <shape><solid android:color="#FF343B96" /></shape>
                    </item>
                    <item>
                        <shape><solid android:color="#FF474FB8" /></shape>
                    </item>
                </selector>""")
        ),
        "layout" to listOf(
            xml("ecra_xml", "Ecrã em XML", "LinearLayout vertical com um texto", "ecra", """
                <LinearLayout $A
                    android:layout_width="match_parent"
                    android:layout_height="match_parent"
                    android:orientation="vertical"
                    android:padding="16dp">

                    <TextView
                        android:layout_width="wrap_content"
                        android:layout_height="wrap_content"
                        android:text="@TITLE@" />
                </LinearLayout>""")
        ),
        "menu" to listOf(xml("menu", "Menu", "Uma ação com título", "menu_principal", """
                <menu $A>
                    <item
                        android:id="@+id/definicoes"
                        android:title="Definições" />
                </menu>""")),
        "anim" to listOf(xml("animacao", "Animação", "Aparecer a subir", "aparecer", """
                <set $A
                    android:duration="250">
                    <alpha
                        android:fromAlpha="0"
                        android:toAlpha="1" />
                    <translate
                        android:fromYDelta="10%"
                        android:toYDelta="0" />
                </set>""")),
        "animator" to listOf(xml("animador", "Animador", "Muda a transparência", "aparecer", """
                <objectAnimator $A
                    android:duration="250"
                    android:propertyName="alpha"
                    android:valueFrom="0"
                    android:valueTo="1"
                    android:valueType="floatType" />""")),
        "color" to listOf(xml("cor_estados", "Cor por estado", "Uma cor para ativo e outra para inativo", "texto_botao", """
                <selector $A>
                    <item
                        android:color="#61000000"
                        android:state_enabled="false" />
                    <item android:color="#FF474FB8" />
                </selector>""")),
        "xml" to listOf(
            xml("rede", "Segurança de rede", "Só HTTPS, exceto no próprio telemóvel", "network_security_config", """
                <network-security-config>
                    <base-config cleartextTrafficPermitted="false" />
                    <domain-config cleartextTrafficPermitted="true">
                        <domain includeSubdomains="false">localhost</domain>
                    </domain-config>
                </network-security-config>"""),
            xml("partilha", "Partilha de ficheiros", "Pastas que o FileProvider pode partilhar", "file_paths", """
                <paths>
                    <cache-path
                        name="partilhados"
                        path="partilhados/" />
                </paths>""")
        ),
        "raw" to GENERAL.filter { it.ext == "json" }
    )

    private val AT_RES = listOf("drawable" to setOf("vetor", "forma"), "values" to setOf("strings.xml", "colors.xml", "dimens.xml", "themes.xml"), "xml" to setOf("rede", "partilha"))

    private val MANIFEST = Option("manifesto", "Manifesto", "Falta nesta pasta e é obrigatório", fixed = "AndroidManifest.xml", ext = "xml", body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<manifest $A>\n\n    <application>\n    </application>\n</manifest>")
    private val OTHERS: List<Pair<Regex, List<Option>>> = listOf(
        Regex("") to listOf(Option("leiame", "README", "Apresentação do projeto", fixed = "README.md", ext = "md", body = "# O meu projeto\n\nO que faz e como se usa."), Option("ignorar", "Ficheiros a ignorar", "O que o Git não deve guardar", fixed = ".gitignore", body = Templates.IGNORE)) + MARKDOWN,
        Regex("docs(/.*)?") to MARKDOWN,
        Regex("app") to listOf(Option("r8", "Regras do R8", "O que não pode ser removido na versão final", fixed = "proguard-rules.pro", body = "# Regras do R8 para a versão release")),
        Regex("gradle") to listOf(Option("catalogo", "Catálogo de versões", "Bibliotecas e versões num só sítio", fixed = "libs.versions.toml", body = CATALOG)),
        Regex("\\.github/workflows") to listOf(Option("fluxo", "Compilar no GitHub", "Gera o APK a cada envio", suggestion = "compilar", ext = "yml", body = Templates.WORKFLOW)),
        Regex("(?:.*/)?src/main") to listOf(MANIFEST),
        Regex("(?:.*/)?assets(/.*)?") to GENERAL.filter { it.ext != "md" }
    )
}
