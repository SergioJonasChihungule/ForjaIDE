package pt.forja.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URI
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.tools.JavaFileObject
import javax.tools.SimpleJavaFileObject
import javax.tools.ToolProvider

class XmlTest {
    private val app = "app/src/main/res"
    private val layout = "$app/layout/a.xml"
    private val manifest = "app/src/main/AndroidManifest.xml"
    private val project = mapOf(
        "app/build.gradle.kts" to "android { namespace = \"com.exemplo\" }",
        "$app/values/strings.xml" to "<resources>\n    <string name=\"app_name\">Minha app</string>\n    <string name=\"ola\">Olá</string>\n</resources>",
        "$app/values/colors.xml" to "<resources>\n    <color name=\"marca\">#FF474FB8</color>\n</resources>",
        "$app/values/attrs.xml" to "<resources><declare-styleable name=\"Grafico\"><attr name=\"espessura\" format=\"dimension\"/><attr name=\"modo\"><enum name=\"linhas\" value=\"0\"/><enum name=\"barras\" value=\"1\"/></attr></declare-styleable></resources>",
        "app/src/main/java/com/exemplo/MainActivity.kt" to "package com.exemplo\n\nimport android.app.Activity\nimport android.view.View\n\n@Suppress(\"x\")\nclass MainActivity : Base() {\n    fun guardar(v: View) = Unit\n}\nabstract class Base(val a: Int = f(1)) : Activity()",
        "app/src/main/java/com/exemplo/ui/Grafico.kt" to "package com.exemplo.ui\n\nimport android.content.Context\nimport android.util.AttributeSet\nimport android.view.View\n\nclass Grafico @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : View(c, a)",
        "app/src/main/java/com/exemplo/ui/Musica.kt" to "package com.exemplo.ui\nclass Musica : android.app.Service()"
    )
    private val paths = project.keys + "$app/drawable/ic_casa.png" + "$app/mipmap-hdpi/ic_launcher.webp"

    /** `|` é o cursor. */
    private fun ask(s: String, path: String = layout, x: XmlAssist = assist): List<Completion> = x.complete(path, s.replaceFirst("|", ""), s.indexOf('|'), project, paths)
    private fun labels(s: String, path: String = layout) = ask(s, path).map { it.label }
    /** Escolhe uma sugestão e devolve o texto com o cursor. */
    private fun take(s: String, label: String, path: String = layout, x: XmlAssist = assist): String {
        val c = ask(s, path, x).firstOrNull { it.label == label } ?: throw AssertionError("Falta $label em ${ask(s, path, x).map { it.label }}")
        return show(ProjectIndex().apply(s.replaceFirst("|", ""), s.indexOf('|'), c))
    }
    private fun show(e: Edit) = e.text.substring(0, e.start) + "|" + e.text.substring(e.start)
    private fun type(s: String, c: String): String {
        var e = Edit(s.replaceFirst("|", ""), s.indexOf('|'))
        for (k in c) e = XmlText.onType(e, Edit(e.text.substring(0, e.start) + k + e.text.substring(e.start), e.start + 1))
        return show(e)
    }
    private fun inside(a: String, parent: String = "LinearLayout") = "<$parent xmlns:android=\"${XmlSchema.ANDROID}\">\n    $a\n</$parent>"

    // ---- elementos ----

    @Test fun elementos() {
        assertEquals("TextView", labels(inside("<Te|")).first())
        assertEquals("os mais usados primeiro", listOf("TextView", "Button"), labels(inside("<|")).take(2))
        assertFalse("ViewGroup é abstrata", "ViewGroup" in labels(inside("<V|")))
        assertEquals(inside("<TextView\n        android:layout_width=\"|\"\n        android:layout_height=\"\""), take(inside("<Te|"), "TextView"))
        assertEquals("numa tag que já existe só muda o nome", inside("<Button| android:id=\"@+id/a\" />"), take(inside("<Bu| android:id=\"@+id/a\" />"), "Button"))
        assertEquals("<LinearLayout xmlns:android=\"${XmlSchema.ANDROID}\"\n    android:layout_width=\"|\"\n    android:layout_height=\"\"", take("<Lin|", "LinearLayout"))
        assertTrue(take(inside("<Gra|"), "Grafico").contains("<com.exemplo.ui.Grafico\n"))
        assertEquals(listOf("LinearLayout"), labels("<LinearLayout>\n</L|"))
        assertFalse("dentro de um texto não há vistas", "Button" in labels(inside("<TextView><|</TextView>")))
        assertEquals(listOf("string", "string-array"), labels("<resources><str|</resources>", "$app/values/x.xml").take(2))
        assertEquals("<resources>\n    <string name=\"|\"></string>\n</resources>", take("<resources>\n    <str|\n</resources>", "string", "$app/values/x.xml"))
        assertEquals("solid", labels("<shape><so|</shape>", "$app/drawable/x.xml").first())
        assertTrue(labels("<manifest><|</manifest>", manifest).containsAll(listOf("application", "uses-permission")))
        assertEquals("o nome do outro lado acompanha", inside("<FrameLayout|></FrameLayout>"), take(inside("<Fra|></Fra>"), "FrameLayout"))
        assertEquals("<menu xmlns:android=\"${XmlSchema.ANDROID}\"|", take("<me|", "menu", "$app/menu/x.xml"))
        assertTrue(labels("<a><|", "app/src/main/res/raw/x.xml").isEmpty())
    }

    // ---- atributos ----

    @Test fun atributos() {
        val l = labels(inside("<TextView |/>"))
        assertEquals(listOf("android:layout_width", "android:layout_height", "android:id"), l.take(3))
        assertTrue(l.toString(), l.containsAll(listOf("android:text", "android:background", "android:layout_weight", "android:layout_marginTop")))
        assertFalse("só o que é público", "android:privado" in l)
        assertFalse("é de ImageView", "android:src" in l)
        assertFalse("é de RelativeLayout", "android:layout_below" in l)
        assertTrue("android:layout_below" in labels(inside("<TextView |/>", "RelativeLayout")))
        assertEquals("android:text", labels(inside("<TextView te|/>")).first())
        assertEquals("android:layout_width", labels(inside("<TextView lw|/>")).first())
        assertEquals("android:layout_width", labels(inside("<TextView width|/>")).first())
        assertFalse("já lá está, depois do cursor", "android:text" in labels(inside("<TextView | android:text=\"x\"/>")))
        assertEquals(inside("<TextView android:text=\"|\"/>"), take(inside("<TextView android:te|/>"), "android:text"))
        assertEquals("só troca o nome", inside("<TextView android:textSize|=\"2sp\"/>"), take(inside("<TextView android:tex|=\"2sp\"/>"), "android:textSize"))
        assertEquals("obsoleto", ask(inside("<TextView android:paddingL|/>")).first().type)
        assertTrue("encostado às aspas ainda não há atributo", labels(inside("<TextView a=\"x\"|/>")).isEmpty())
        assertEquals("sem ruído de tools", listOf("android:shape", "tools:ignore", "tools:targetApi"), labels("<shape |>", "$app/drawable/x.xml").filter { "xmlns" !in it })
        assertTrue(labels("<LinearLayout |/>").contains("tools:context"))
        assertFalse(labels(inside("<TextView |/>")).contains("tools:context"))
        assertTrue(labels("<selector><item |/></selector>", "$app/drawable/x.xml").containsAll(listOf("android:state_pressed", "android:drawable")))
        assertTrue(labels("<manifest><application><activity |/></application></manifest>", manifest).containsAll(listOf("android:exported", "tools:node")))
        assertEquals(listOf("name", "translatable", "formatted"), labels("<resources><string |></string></resources>", "$app/values/x.xml").take(3))
        assertEquals("zero", labels("<resources><plurals name=\"a\"><item quantity=\"|\"></item></plurals></resources>", "$app/values/x.xml").first())
    }

    @Test fun espacosDeNomes() {
        val x = take("<LinearLayout xmlns:android=\"${XmlSchema.ANDROID}\">\n    <com.exemplo.ui.Grafico esp|/>\n</LinearLayout>", "app:espessura")
        assertEquals("<LinearLayout xmlns:app=\"http://schemas.android.com/apk/res-auto\"\n    xmlns:android=\"${XmlSchema.ANDROID}\">\n    <com.exemplo.ui.Grafico app:espessura=\"|\"/>\n</LinearLayout>", x)
        assertEquals("usa o prefixo do ficheiro", "a:text", labels("<TextView xmlns:a=\"${XmlSchema.ANDROID}\" tex|/>").first())
        assertEquals("<shape xmlns:android=\"${XmlSchema.ANDROID}\"|>", take("<shape xm|>", "xmlns:android", "$app/drawable/x.xml"))
        assertEquals(listOf("linhas", "barras"), labels("<com.exemplo.ui.Grafico app:modo=\"|\"/>"))
    }

    // ---- valores ----

    private fun v(attr: String, x: String = "|", tag: String = "TextView") = inside("<$tag $attr=\"$x\" />")
    @Test fun valores() {
        assertEquals(listOf("match_parent", "wrap_content"), labels(v("android:layout_width")).take(2))
        assertFalse("fill_parent" in labels(v("android:layout_width")))
        assertEquals(listOf("16dp", "16sp"), labels(v("android:layout_margin", "16|")).take(2))
        assertEquals("16sp", labels(v("android:textSize", "16|")).first())
        assertEquals(listOf("visible", "invisible", "gone"), labels(v("android:visibility")))
        assertEquals(listOf("true", "false"), labels(v("android:clickable")))
        // aqui o `|` faz parte do valor
        val g = inside("<TextView android:gravity=\"top|ce\" />"); val at = g.indexOf("ce\"") + 2
        val l = assist.complete(layout, g, at, project, paths)
        assertEquals("não repete o que já lá está", listOf("center"), l.map { it.label })
        assertEquals(g.replace("|ce", "|center"), ProjectIndex().apply(g, at, l[0]).text)
        assertEquals("vai para o próximo por preencher", inside("<TextView android:layout_width=\"match_parent\" android:layout_height=\"|\" />"), take(inside("<TextView android:layout_width=\"ma|\" android:layout_height=\"\" />"), "match_parent"))
        assertEquals("sai das aspas", inside("<TextView android:visibility=\"gone\"| />"), take(v("android:visibility", "go|"), "gone"))
    }

    @Test fun recursos() {
        val t = ask(v("android:text", "@|"))
        assertEquals(listOf("@string/app_name", "@string/ola"), t.map { it.label }.filter { "android" !in it })
        assertEquals("Minha app", t.first().type)
        assertEquals("@string/app_name", labels(v("android:text", "@app|")).first())
        val c = ask(v("android:textColor", "@col|")).first()
        assertEquals("@color/marca color #FF474FB8", "${c.label} ${c.kind} ${c.type}")
        assertEquals("@drawable/ic_casa", labels(v("android:src", "|", "ImageView")).first())
        assertTrue(labels(v("android:textColor", "@android:|")).contains("@android:color/black"))
        assertEquals("só os que guardam cores", listOf("?android:attr/colorPrimary"), labels(v("android:textColor", "?|")))
        assertEquals(listOf("?android:attr/selectableItemBackground"), labels(v("android:background", "?sel|")))
        val s = "<RelativeLayout xmlns:android=\"${XmlSchema.ANDROID}\"><Button android:id=\"@+id/ok\"/><TextView android:id=\"@+id/eu\" android:layout_below=\"|\" android:background=\"@id/falta\"/></RelativeLayout>"
        assertEquals(listOf("@id/ok"), labels(s))
        assertEquals(listOf("@+id/falta", "@+id/"), labels(s.replace("|", "").replace("@+id/eu", "|")).take(2))
        assertEquals(listOf("guardar"), labels(v("android:onClick")))
        assertEquals(listOf(".MainActivity"), labels("<LinearLayout xmlns:tools=\"${XmlSchema.SPACES["tools"]}\" tools:context=\"|\"/>"))
    }

    @Test fun manifestoEValores() {
        fun m(a: String) = "<manifest xmlns:android=\"${XmlSchema.ANDROID}\"><application>$a</application></manifest>"
        assertEquals(listOf(".MainActivity"), labels(m("<activity android:name=\"|\"/>"), manifest))
        assertEquals(listOf(".ui.Musica"), labels(m("<service android:name=\"Mus|\"/>"), manifest))
        assertEquals("android.permission.INTERNET", labels("<manifest><uses-permission android:name=\"|\"/></manifest>", manifest).first())
        assertEquals(listOf("android.permission.CAMERA"), labels("<manifest><uses-permission android:name=\"cam|\"/></manifest>", manifest))
        assertEquals(listOf("android.intent.action.MAIN"), labels(m("<activity><intent-filter><action android:name=\"MA|\"/></intent-filter></activity>"), manifest))
        val x = "$app/values/themes.xml"
        assertEquals("android:Theme.Material.Light", labels("<resources><style name=\"A\" parent=\"mat|\"/></resources>", x).first())
        assertEquals("android:textColor", labels("<resources><style name=\"A\"><item name=\"textC|\"></item></style></resources>", x).first())
        assertEquals("<resources><style name=\"A\"><item name=\"android:textColor\">@color/marca|</item></style></resources>", take("<resources><style name=\"A\"><item name=\"android:textColor\">@co|</item></style></resources>", "@color/marca", x))
        assertEquals(listOf("true", "false"), labels("<resources><style name=\"A\"><item name=\"android:clickable\">t|</item></style></resources>", x).plus("false"))
        assertTrue("texto normal não sugere", labels("<resources><string name=\"a\">ola|</string></resources>", x).isEmpty())
    }

    @Test fun bibliotecas() {
        val d = tmp(); File(d, "res/values").mkdirs()
        File(d, "res/values/values.xml").writeText("<resources><attr name=\"layout_constraintTop_toTopOf\" format=\"reference\"><enum name=\"parent\" value=\"0\"/></attr><declare-styleable name=\"ConstraintLayout_Layout\"><attr name=\"android:orientation\"/><attr name=\"layout_constraintTop_toTopOf\"/></declare-styleable><style name=\"Theme.Material3.Light\" parent=\"\"/></resources>")
        jar(File(d, "classes.jar"), mapOf("androidx.constraintlayout.widget.ConstraintLayout" to "package androidx.constraintlayout.widget; public class ConstraintLayout extends android.view.ViewGroup { public ConstraintLayout(android.content.Context c, android.util.AttributeSet a) { super(c, a); } }") + STUBS) { it.startsWith("androidx") }
        val x = XmlAssist(XmlCatalog.parse(catalog.write()))
        repeat(2) { x.libraries(listOf(XmlCatalog.library(d))) } // a segunda vez vem do que ficou guardado
        val cl = "androidx.constraintlayout.widget.ConstraintLayout"
        assertTrue(take(inside("<Cons|"), "ConstraintLayout", x = x).contains("<$cl\n"))
        val s = inside("<TextView android:id=\"@+id/a\"/><Button cTT|/>", cl)
        assertEquals("app:layout_constraintTop_toTopOf", ask(s, x = x).first().label)
        assertEquals(listOf("parent", "@id/a"), ask(inside("<TextView android:id=\"@+id/a\"/><Button app:layout_constraintTop_toTopOf=\"|\"/>", cl), x = x).map { it.label })
        assertTrue(ask("<resources><style name=\"A\" parent=\"Mat|\"/></resources>", "$app/values/t.xml", x).any { it.label == "Theme.Material3.Light" })
        val n = "xmlns:app=\"${XmlSchema.SPACES["app"]}\""
        assertEquals(inside("<Button $n app:layout_constraintTop_toTopOf=\"parent\"/>", cl), fixed(inside("<Button $n app:layout_constraintTop_toTopof=\"parent\"/>", cl), x = x))
        assertEquals(listOf("app:inventado não existe no projeto nem nas bibliotecas"), said(inside("<Button $n app:inventado=\"1\"/>"), x = x))
    }

    // ---- documentação e verificação ----

    private fun say(s: String, path: String = layout, x: XmlAssist = assist) = x.describe(path, s.replaceFirst("|", ""), s.indexOf('|'), project, paths)
    @Test fun explicar() {
        val c = say(v("android:cli|ckable", "true"))!!
        assertTrue(c, c.startsWith("android:clickable\n\nSe a vista reage ao toque."))
        assertEquals("Defines whether this view reacts to click events. See the method and true .", catalog.docs["clickable"])
        assertEquals("um título de secção não é uma descrição", null, catalog.docs["padding"])
        val g = say(v("android:visibility", "go|ne"))!!; assertTrue(g, "• gone: Completely hidden." in g)
        assertTrue(say(v("android:textColor", "@color/mar|ca"))!!.contains("@color/marca = #FF474FB8"))
        assertTrue(say(inside("<But|ton/>"))!!.startsWith("android.widget.Button\n\nHerda de TextView, View"))
        assertTrue(say("<resources><style name=\"A\"><item name=\"android:textCo|lor\">x</item></style></resources>", "$app/values/x.xml")!!.contains("A cor do texto."))
        assertEquals(null, say(inside("  |  "))); assertEquals(null, say(v("android:naoExiste|")))
        assertTrue("nomes que já não existem", XmlDocs.names.all { XmlDocs.get(it)!!.length > 5 })
    }

    private fun check(s: String, path: String = layout, x: XmlAssist = assist) = x.check(path, s, project, paths)
    private fun fixed(s: String, path: String = layout, x: XmlAssist = assist): String { val p = check(s, path, x).single(); return p.fixes.single().apply(Edit(s, 0)).text }
    private fun said(s: String, path: String = layout, x: XmlAssist = assist) = check(s, path, x).map { it.message }
    @Test fun verificar() {
        assertEquals(inside("<TextView android:text=\"a\"/>"), fixed(inside("<TextView android:txet=\"a\"/>")))
        assertEquals(inside("<TextView android:text=\"a\"/>"), fixed(inside("<TextView text=\"a\"/>")))
        assertEquals(inside("<TextView android:text=\"a\"/>"), fixed(inside("<TextView android:text=\"a\" android:text=\"b\"/>")))
        assertEquals(inside("<TextView android:visibility=\"gone\"/>"), fixed(inside("<TextView android:visibility=\"gon\"/>")))
        assertEquals(inside("<TextView android:gravity=\"top|center\"/>"), fixed(inside("<TextView android:gravity=\"top|centre\"/>")))
        assertEquals(inside("<Button></Button>"), fixed(inside("<Buton></Buton>")))
        assertEquals("<LinearLayout xmlns:android=\"${XmlSchema.ANDROID}\"><Button android:id=\"@+id/a\"/></LinearLayout>", fixed("<LinearLayout><Button android:id=\"@+id/a\"/></LinearLayout>").also { assertTrue(check(it).isEmpty()) })
        assertEquals(listOf("android:layout_weight não faz nada dentro de RelativeLayout"), said(inside("<TextView android:layout_weight=\"1\"/>", "RelativeLayout")))
        // o que não se sabe, não se diz
        val quiet = listOf("<TextView android:layout_weight=\"1\" app:naoSei=\"1\" xmlns:app=\"${XmlSchema.SPACES["app"]}\"/>", "<a.b.Desconhecida android:layout_below=\"@id/x\" tamanho=\"2\"/>".replace("android:layout_below=\"@id/x\" ", ""), "<TextView android:visibility=\"@{x ? 1 : 2}\" style=\"@style/A\"/>", "<include layout=\"@layout/a\" android:layout_width=\"1dp\"/>", "<TextView android:gravity=\"0x30\"/>")
        for (x in quiet) assertEquals(x, emptyList<String>(), said(inside(x)))
        assertEquals(emptyList<String>(), said("<manifest xmlns:android=\"${XmlSchema.ANDROID}\" package=\"a.b\"/>", manifest))
        assertEquals(emptyList<String>(), said("<a b=\"1\"/>", "$app/raw/x.xml"))
    }

    // ---- escrita ----

    @Test fun escrever() {
        assertEquals("<a b=\"|\"", type("<a b|", "="))
        assertEquals("aspas escritas à mão", "<a b=\"x\"|", type("<a b|", "=\"x\""))
        assertEquals("<a>|</a>", type("<a|", ">"))
        assertEquals("<a />|", type("<a |", "/>"))
        assertEquals("<a />|", type("<a |></a>", "/"))
        assertEquals("<a><b></b>|</a>", type("<a><b>|</a>", "</"))
        assertEquals("já estava fechado", "<a>|</a>", type("<a|</a>", ">"))
        assertEquals("o fecho é do pai", "<a><a>|</a></a>", type("<a><a|</a>", ">"))
        assertEquals("<a>\n    |\n</a>", type("<a>|</a>", "\n"))
        assertEquals("  <a\n      |", type("  <a|", "\n"))
        assertEquals("<a>\n    <b\n        c=\"1\" />\n    |\n</a>", type("<a>\n    <b\n        c=\"1\" />|\n</a>", "\n"))
        assertEquals("<ab|></ab>", type("<a|></a>", "b"))
        assertEquals("<ab></ab|>", type("<a></a|>", "b"))
        assertEquals("no texto nada muda", "<a>b=|</a>", type("<a>b|</a>", "="))
        assertEquals("<a b=\"1/2>|\"", type("<a b=\"1|\"", "/2>"))
        assertEquals("<?xml version=\"1.0\"?>\n|", type("<?xml version=\"1.0\"?>|", "\n"))
        assertEquals("<a b=|", show(XmlText.onType(Edit("<a b=\"\"", 6), Edit("<a b=\"", 5))))
    }

    // ---- formatar e comentar ----

    private fun f(s: String, p: String = layout) = XmlFormat.format(p, s)
    @Test fun formatar() {
        val r = "<?xml version=\"1.0\"?>\n<LinearLayout xmlns:android=\"u\"\n    android:id=\"@+id/a\">\n\n    <!-- nota -->\n    <Button\n        android:text=\"a > b\"\n        android:id=\"@+id/b\" /> <!-- ao lado -->\n    <View android:id=\"@+id/c\" />\n    <FrameLayout></FrameLayout>\n</LinearLayout>\n"
        assertEquals(r, f("<?xml version=\"1.0\"?><LinearLayout xmlns:android=\"u\" android:id=\"@+id/a\">\n\n<!-- nota -->\n  <Button android:text = \"a > b\"   android:id=\"@+id/b\"/> <!-- ao lado -->\n<View\n  android:id=\"@+id/c\"></View><FrameLayout></FrameLayout></LinearLayout>".replace("></View>", "/>")))
        assertEquals(r, f(r))
        val v = "<resources>\n    <string name=\"a\" translatable=\"false\">  Olá <b>tu</b>\n e eu </string>\n    <string name=\"v\"> </string>\n    <style name=\"s\">\n        <item name=\"x\">1</item>\n    </style>\n    <string name=\"c\"><![CDATA[ <a>  ]]></string>\n</resources>\n"
        assertEquals("o texto fica tal e qual", v, f(v.replace("    <", "<").replace("a\" t", "a\"\n t"), "$app/values/x.xml"))
        for (x in listOf("<a><b></a>", "<a b=\"1></a>", "<a b></a>", "<a>", "</a>", "", "<a><!-- x</a>")) assertEquals(x, null, f(x))
        val e = XmlFormat.format(layout, Edit("<a  x=\"1\"   y=\"2\"/>", 13))!!
        assertEquals("o cursor fica na mesma letra", "<a\n    x=\"1\"\n    y|=\"2\" />\n", show(e))
    }

    @Test fun comentar() {
        fun c(s: String): String { val n = s.count { it == '|' }; val a = s.indexOf('|'); val t = s.replace("|", ""); return XmlFormat.toggleComment(Edit(t, a, if (n > 1) s.lastIndexOf('|') - 1 else a))?.let { show(it) } ?: "nada" }
        assertEquals("<a>\n    <!-- <b />| -->\n</a>", c("<a>\n    <b />|\n</a>"))
        assertEquals("<a>\n    <b />|\n</a>", c("<a>\n    <!-- <b />| -->\n</a>"))
        assertEquals("um atributo leva o elemento todo", "<a>\n    <!-- <b\n        x|=\"1\"\n        y=\"2\" /> -->\n</a>", c("<a>\n    <b\n        x|=\"1\"\n        y=\"2\" />\n</a>"))
        assertEquals("e a tag que abre leva o que tem dentro", "<a>\n    <!-- <b>|\n        <c />\n    </b> -->\n</a>", c("<a>\n    <b>|\n        <c />\n    </b>\n</a>"))
        val n = c("<a>\n    |<b>\n        <!-- x -->\n    </b>|\n</a>")
        assertEquals("<a>\n    |<!-- <b>\n        &lt;!&ndash; x &ndash;&gt;\n    </b> -->\n</a>", n)
        assertEquals("<a>\n    |<b>\n        <!-- x -->\n    </b>\n</a>", c(n))
        assertEquals("nada", c("<a>|\n</a>")); assertEquals("nada", c("<a>\n|\n</a>")); assertEquals("nada", c("<?xml version=\"1.0\"?>|\n<a/>"))
    }

    /** Nos modelos, a partir de qualquer linha: formatar não muda nada à segunda, comentar deixa o XML válido e volta atrás. */
    @Test fun formatarEComentarOsModelos() {
        val d = tmp()
        val all = Templates.ALL.flatMap { t -> Templates.create(d, t.id, "a.b", t.id).texts().filterKeys { it.endsWith(".xml") }.toList() }
        assertTrue(all.size > 20)
        fun valid(s: String) { javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(s.byteInputStream()) }
        for ((p, s) in all) {
            val r = f(s, p) ?: throw AssertionError("$p não se formatou"); assertEquals(p, r, f(r, p)); valid(r)
            for (i in 0..s.length) XmlFormat.toggleComment(Edit(s, i))?.let { e -> valid(e.text); assertEquals("$p $i", s, XmlFormat.toggleComment(e)?.text) }
        }
    }

    /** Em nenhuma posição de um ficheiro normal, nem com ele cortado a meio, há erros; e o que se aceita fica onde devia. */
    @Test fun todasAsPosicoes() {
        val all = listOf(
            layout to Templates::class.java.getResource("/forja/modelos/xml.layout.txt")!!.readText(),
            "$app/drawable/x.xml" to "<?xml version=\"1.0\"?>\n<selector xmlns:android=\"${XmlSchema.ANDROID}\">\n    <!-- <nota> -->\n    <item android:state_pressed='true'>\n        <shape><solid android:color=\"#FF343B96\" /></shape>\n    </item>\n</selector>",
            manifest to "<manifest xmlns:android=\"${XmlSchema.ANDROID}\">\n    <uses-permission android:name=\"android.permission.INTERNET\" />\n    <application android:label=\"@string/app_name\"><activity android:name=\".MainActivity\" android:exported = \"true\"/></application>\n</manifest>"
        )
        for ((p, s) in all + project.filterKeys { it.endsWith(".xml") }.toList()) for (i in 0..s.length) for (t in listOf(s, s.substring(0, i))) {
            for (c in assist.complete(p, t, i, project, paths)) { val e = ProjectIndex().apply(t, i, c); assertTrue("$p $i ${c.label}", e.start in 0..e.text.length) }
            for (k in "\n\"=/><a") { val e = XmlText.onType(Edit(t, i), Edit(t.substring(0, i) + k + t.substring(i), i + 1)); assertTrue(e.start in 0..e.text.length) }
        }
    }

    /** Escrever sempre o primeiro que aparece tem de dar um ficheiro bem formado. */
    @Test fun umLayoutSoComSugestoes() {
        var s = take("<Lin|", "LinearLayout"); s = take(s, "match_parent"); s = take(s, "match_parent")
        s = type(s, " "); s = take(s, "android:orientation"); s = take(s, "vertical"); s = type(s, ">"); s = type(s, "\n")
        s = take(s.replace("|", "<Te|"), "TextView"); s = take(s, "wrap_content"); s = take(s, "wrap_content"); s = type(s, "\n"); s = take(s, "android:text"); s = take(s, "@string/ola"); s = type(s, " /")
        assertEquals("<LinearLayout xmlns:android=\"${XmlSchema.ANDROID}\"\n    android:layout_width=\"match_parent\"\n    android:layout_height=\"match_parent\" android:orientation=\"vertical\">\n    <TextView\n        android:layout_width=\"wrap_content\"\n        android:layout_height=\"wrap_content\"\n        android:text=\"@string/ola\" />|\n</LinearLayout>", s)
        assertTrue(ProjectIndex().syntax(layout, s.replace("|", "")).isEmpty())
    }

    /** Com o SDK verdadeiro, quando existe (é o caso no GitHub). */
    @Test fun sdkVerdadeiro() {
        val sdk = File(System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT") ?: "/sem-sdk", "platforms/android-35")
        assumeTrue(File(sdk, "data/res/values/attrs.xml").isFile)
        val out = File(tmp(), "android.txt"); XmlCatalog.main(arrayOf(sdk.path, out.path))
        val c = XmlCatalog.parse(out.readText()); val x = XmlAssist(c)
        val lost = XmlSchema.allGroups().filter { it !in c.groups }.sorted()
        println("XML> sem grupo no Android (podem ser de bibliotecas): $lost; ${out.length() / 1000} kB")
        report(c, x)
        for (n in listOf("text", "layout_weight", "exported", "pathData", "scaleType", "foregroundServiceType", "fadeDuration")) println("XML> $n: ${c.docs[n]}")
        val sem = XmlDocs.names.filter { it !in c.attrs && it != "style" }; assertTrue("Descritos mas não existem: $sem", sem.isEmpty())
        // um projeto acabado de criar não pode ter avisos
        for (t in Templates.ALL) { val m = Templates.create(tmp(), t.id, "a.b", t.id).texts(); for ((p, s) in m) if (p.endsWith(".xml")) assertEquals("${t.id} $p", emptyList<String>(), x.check(p, s, m).map { "${it.line}: ${it.message}" }) }
        assertTrue("Grupos com o nome errado: $lost", lost.none { it.startsWith("AndroidManifest") || it.startsWith("Gradient") || it.startsWith("Vector") || it.startsWith("Layer") || it == "MenuItem" })
        fun l(s: String, p: String = layout) = x.complete(p, s.replaceFirst("|", ""), s.indexOf('|'), project, paths).map { it.label }
        assertEquals("TextView", l(inside("<Te|")).first())
        assertTrue(l(inside("<|")).containsAll(listOf("Button", "ImageView", "ScrollView", "WebView", "Spinner", "SeekBar")))
        assertTrue(l(inside("<EditText |/>")).containsAll(listOf("android:text", "android:hint", "android:inputType", "android:layout_weight", "android:background")))
        assertTrue(l(inside("<EditText elev|/>")).contains("android:elevation"))
        assertTrue(l(inside("<EditText android:inputType=\"number|\"/>")).contains("numberDecimal"))
        assertTrue(l("<manifest><uses-permission android:name=\"CAM|\"/></manifest>", manifest).contains("android.permission.CAMERA"))
        assertTrue(l("<vector><path |/></vector>", "$app/drawable/x.xml").containsAll(listOf("android:pathData", "android:fillColor")))
    }

    /** O que aparece em cada sítio, para se ver nos registos do GitHub depois de mudar as regras ou o SDK. */
    private fun report(c: XmlCatalog, x: XmlAssist) {
        println("XML> vistas: " + c.views.values.filter { !it.abstract }.joinToString(" ") { it.simple })
        println("XML> listas: " + c.lists.mapValues { it.value.size })
        fun q(p: String, vararg l: String) = l.forEach { s -> println("XML> $s → " + x.complete("app/src/main/$p", s.replaceFirst("|", ""), s.indexOf('|')).let { r -> "${r.size}: " + r.take(24).joinToString(" ") { it.label.removePrefix("android:") + if (it.type == "obsoleto") "!" else "" } }) }
        q("res/layout/a.xml", "<LinearLayout><|</LinearLayout>", "<LinearLayout><TextView |/></LinearLayout>", "<RelativeLayout><Button layout_|/></RelativeLayout>", "<GridLayout><Button row|/></GridLayout>", "<LinearLayout><ImageView s|/></LinearLayout>")
        q("res/layout/a.xml", *"layout_width gravity inputType textStyle textAppearance background ellipsize fontFamily src autofillHints foreground imeOptions theme layout_weight textColorHint importantForAutofill visibility scaleType".split(' ').map { "<EditText android:$it=\"|\"/>" }.toTypedArray())
        q("res/layout/a.xml", "<View android:textColor=\"?|\"/>", "<View android:textColor=\"@android:|\"/>", "<View android:textAppearance=\"?|\"/>", "<View android:textAppearance=\"@android|\"/>")
        q("AndroidManifest.xml", "<manifest><application |/></manifest>", "<manifest><application><activity |/></application></manifest>", "<manifest><application><activity android:configChanges=\"|\"/></application></manifest>", "<manifest><application><activity android:launchMode=\"|\"/></application></manifest>", "<manifest><application><service android:foregroundServiceType=\"|\"/></application></manifest>",
            "<manifest><uses-permission android:name=\"|\"/></manifest>", "<manifest><uses-feature android:name=\"cam|\"/></manifest>", "<intent-filter><action android:name=\"|\"/></intent-filter>", "<intent-filter><category android:name=\"|\"/></intent-filter>", "<intent-filter><data |/></intent-filter>")
        q("res/drawable/a.xml", "<shape><|</shape>", "<shape |>", "<shape><gradient |/></shape>", "<selector><item |/></selector>", "<vector |>", "<vector><path |/></vector>", "<animated-vector><target |/></animated-vector>", "<ripple |>", "<layer-list><item |/></layer-list>", "<adaptive-icon><background |/></adaptive-icon>", "<bitmap |>")
        q("res/menu/a.xml", "<menu><item |/></menu>"); q("res/anim/a.xml", "<set><translate |/></set>"); q("res/animator/a.xml", "<objectAnimator |/>"); q("res/color/a.xml", "<selector><item |/></selector>"); q("res/font/a.xml", "<font-family><font |/></font-family>"); q("res/xml/a.xml", "<appwidget-provider |/>", "<accessibility-service |/>"); q("res/transition/a.xml", "<transitionSet><fade |/></transitionSet>")
        q("res/values/a.xml", "<resources><style parent=\"|\"/></resources>", "<resources><style><item name=\"|\"></item></style></resources>", "<resources><style><item name=\"android:windowBackground\">@|</item></style></resources>", "<resources><style><item name=\"android:windowL|\"></item></style></resources>")
    }

    private fun tmp() = java.nio.file.Files.createTempDirectory("xml").toFile().apply { deleteOnExit() }

    companion object {
        private fun view(n: String, sup: String, abstract: Boolean = false) = n to "package ${n.substringBeforeLast('.')}; public ${if (abstract) "abstract " else ""}class ${n.substringAfterLast('.')} extends $sup { public ${n.substringAfterLast('.')}(android.content.Context c, android.util.AttributeSet a) { ${if (sup == "Object") "" else "super(c, a);"} } }"
        private val ATTRS = Regex("<attr name=\"(\\w+)\"")
        private fun read(n: String) = XmlTest::class.java.getResource("/xml/$n")!!.readText()
        private val STUBS = mapOf(
            "android.content.Context" to "package android.content; public class Context { }", "android.util.AttributeSet" to "package android.util; public interface AttributeSet { }",
            "android.content.Intent" to "package android.content; public class Intent { public static final String ACTION_MAIN = \"android.intent.action.MAIN\"; public static final long X = 5L; public static final String CATEGORY_LAUNCHER = \"android.intent.category.LAUNCHER\"; }",
            "android.Manifest" to "package android; public final class Manifest { public static final class permission { public static final String INTERNET = \"android.permission.INTERNET\"; public static final String CAMERA = \"android.permission.CAMERA\"; } }",
            "android.R" to "package android; public final class R { public static final class attr { ${(ATTRS.findAll(read("attrs.xml")) + ATTRS.findAll(read("attrs_manifest.xml"))).map { it.groupValues[1] }.distinct().filter { it != "privado" }.joinToString("") { (if (it == "paddingLeft") "@Deprecated " else "") + "public static final int $it = 1; " }} } public static final class color { public static final int black = 1; } public static final class style { public static final int Theme_Material_Light = 1; } }",
            view("android.view.View", "Object"), view("android.view.ViewGroup", "android.view.View", true), view("android.widget.TextView", "android.view.View"), view("android.widget.Button", "android.widget.TextView"), view("android.widget.ImageView", "android.view.View"),
            view("android.widget.LinearLayout", "android.view.ViewGroup"), view("android.widget.RelativeLayout", "android.view.ViewGroup"), view("android.widget.FrameLayout", "android.view.ViewGroup")
        )
        private fun jar(out: File, src: Map<String, String>, keep: (String) -> Boolean = { true }) {
            val dir = java.nio.file.Files.createTempDirectory("cls").toFile()
            val l = src.map { (n, s) -> object : SimpleJavaFileObject(URI("string:///" + n.replace('.', '/') + ".java"), JavaFileObject.Kind.SOURCE) { override fun getCharContent(ignore: Boolean) = s } }
            check(ToolProvider.getSystemJavaCompiler().getTask(null, null, null, listOf("-d", dir.path, "-proc:none", "-nowarn", "--release", "11"), null, l).call())
            ZipOutputStream(out.outputStream()).use { z -> dir.walkTopDown().filter { it.extension == "class" }.forEach { f -> val n = f.relativeTo(dir).path; if (keep(n)) { z.putNextEntry(ZipEntry(n)); z.write(f.readBytes()); z.closeEntry() } } }
            dir.deleteRecursively()
        }
        private val catalog by lazy {
            val sdk = java.nio.file.Files.createTempDirectory("sdk").toFile(); val v = File(sdk, "data/res/values").apply { mkdirs() }
            listOf("attrs.xml", "attrs_manifest.xml").forEach { File(v, it).writeText(read(it)) }
            File(v, "themes_material.xml").writeText("<resources><style name=\"Theme.Material.Light\" parent=\"Theme.Light\"/><style name=\"Theme.Interno\"/></resources>")
            jar(File(sdk, "android.jar"), STUBS)
            XmlCatalog.platform(sdk)
        }
        private val assist by lazy { XmlAssist(XmlCatalog.parse(catalog.write())) }
    }
}
