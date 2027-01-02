package pt.forja.ide

import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import pt.forja.core.Apk
import pt.forja.core.AppConfig
import pt.forja.core.Bookmark
import pt.forja.core.ColorCode
import pt.forja.core.Edit
import pt.forja.core.Editing
import pt.forja.core.Hit
import pt.forja.core.Inspections
import pt.forja.core.Library
import pt.forja.core.Problem
import pt.forja.core.Resources
import pt.forja.core.replaceAll
import java.io.File
import java.util.Locale

/** Ferramentas em ecrã inteiro, equivalentes às janelas do Android Studio. */
enum class Tool(private val short: Int, private val long: Int) {
    HOME(R.string.tools, 0),
    SEARCH(R.string.search_everywhere, R.string.files_symbols_and_actions_by_name_or),
    REPLACE(R.string.replace_in_project, R.string.changes_a_text_in_every_file),
    INSPECT(R.string.inspect_code, R.string.compose_errors_missing_or_unused_resources_p),
    TODO(R.string.todo, R.string.todo_fixme_and_hack_comments),
    BOOKMARKS(R.string.bookmarks, R.string.bookmarked_lines_in_this_project),
    RESOURCES(R.string.resources, R.string.texts_colors_and_images_of_the_app),
    VECTOR(R.string.vector_icons, R.string.thousands_of_material_icons_to_use_in),
    COLOR(R.string.color_picker, R.string.reads_and_changes_the_color_at_the),
    CONFIG(R.string.project_structure, R.string.identifier_android_versions_and_permissions),
    APK(R.string.apk_analyzer, R.string.size_by_category_methods_and_permissions),
    NEW(R.string.new_from_template, R.string.screen_viewmodel_list_form_activity_and_othe),
    JSON(R.string.json_to_kotlin, R.string.paste_an_api_response_and_get_the),
    THEME(R.string.theme_editor, R.string.light_and_dark_material_3_scheme_from),
    TRANSLATE(R.string.translations, R.string.the_apps_texts_in_other_languages_with),
    CRASH(R.string.analyze_error, R.string.explains_a_stack_trace_and_opens_the),
    LIBRARIES(R.string.libraries, R.string.room_hilt_retrofit_and_any_other_from),
    TESTS(R.string.tests, R.string.runs_the_unit_tests_and_opens_the),
    GIT(R.string.git, R.string.commits_history_branches_conflicts_and_githu),
    ASSISTANT(R.string.assistant, R.string.ask_a_claude_model_about_this_project),
    SIGN(R.string.sign_apk_or_aab, R.string.your_own_key_and_a_release_version);

    val label: String get() = tr(short)
    val about: String get() = if (long == 0) "" else tr(long)
}

class ApkReport(val title: String, val apk: Apk, val pkg: String, val version: String, val sdk: String, val permissions: List<String>)

/** Estado das ferramentas. Só altera ficheiros através de [IdeViewModel.rewrite], para tudo poder ser anulado ou reposto. */
class Studio(private val vm: IdeViewModel, private val app: Application, private val scope: CoroutineScope) {
    var tool by mutableStateOf<Tool?>(null); private set
    private var from: Tool? = null
    var busy by mutableStateOf(false); private set
    var problems by mutableStateOf<List<Problem>?>(null); private set
    var todos by mutableStateOf<List<Hit>>(emptyList()); private set
    var marks by mutableStateOf<List<Bookmark>>(emptyList()); private set
    var report by mutableStateOf<ApkReport?>(null); private set
    /** Pedido para extrair o texto onde está o cursor: nome sugerido e texto. */
    var extracting by mutableStateOf<Pair<String, String>?>(null)
    val recent = ArrayList<String>()
    val extras = Extras(vm, app, scope)
    val work = Workbench(vm, app, scope)

    fun show(t: Tool) {
        from = if (tool == Tool.HOME && t != Tool.HOME) Tool.HOME else null
        tool = t
        when (t) { Tool.INSPECT -> inspect(); Tool.TODO -> go { todos = withContext(Dispatchers.Default) { Inspections.todos(vm.allTexts) } }; Tool.APK -> lastApk()?.let { analyze(it, tr(R.string.latest_build)) }; Tool.SIGN -> extras.loadTarget(); Tool.GIT -> work.peek(); Tool.LIBRARIES -> work.check(); else -> {} }
    }
    fun back() { tool = from; from = null }
    fun hide() { tool = null; from = null }

    fun opened() {
        hide(); extras.opened(); work.opened(); problems = null; todos = emptyList(); report = null; extracting = null; recent.clear()
        marks = try { Bookmark.read(marksFile()!!.readText()) } catch (_: Exception) { emptyList() }
    }
    fun visited(path: String) { recent.remove(path); recent.add(0, path); if (recent.size > 20) recent.removeAt(20) }

    private fun go(block: suspend () -> Unit) = scope.launch {
        try { vm.editing.withLock { block() } } catch (e: CancellationException) { throw e } catch (e: Exception) { vm.message = e.message ?: e.javaClass.simpleName } finally { busy = false }
    }

    // ---- inspeção ----

    fun inspect() = go {
        busy = true
        val t = vm.allTexts; val p = vm.tree
        problems = withContext(Dispatchers.Default) { Inspections.run(t, p) }
    }

    // ---- marcadores ----

    private fun marksFile() = vm.project?.let { File(it.root, ".forja/marcadores.json") }
    private fun saveMarks(l: List<Bookmark>) {
        marks = l
        try { marksFile()?.let { it.parentFile?.mkdirs(); it.writeText(Bookmark.write(l)) } } catch (e: java.io.IOException) { vm.message = tr(R.string.could_not_save_the_bookmarks, e.message) }
    }
    fun toggleMark() {
        val f = vm.current ?: return
        val s = f.value.text; val n = Editing.lineOf(s, f.value.selection.start)
        val text = s.substring(Editing.lineStart(s, f.value.selection.start), Editing.lineEnd(s, f.value.selection.start)).trim()
        if (text.isEmpty()) { vm.message = tr(R.string.an_empty_line_cannot_be_bookmarked); return }
        val old = marks.firstOrNull { it.file == f.path && it.locate(s) == n }
        if (old != null) { saveMarks(marks - old); vm.message = tr(R.string.bookmark_removed_from_line, n) } else { saveMarks(marks + Bookmark(f.path, n, text)); vm.message = tr(R.string.line_bookmarked_x, n) }
    }
    fun removeMark(b: Bookmark) = saveMarks(marks - b)
    fun openMark(b: Bookmark) {
        val s = vm.allTexts[b.file] ?: run { vm.message = tr(R.string.the_file_no_longer_exists); return }
        val n = b.locate(s)
        hide(); vm.openFile(b.file, n ?: b.line.coerceAtMost(s.count { it == '\n' } + 1))
        if (n == null) vm.message = tr(R.string.the_bookmarked_line_changed_this_is_where)
    }

    // ---- substituir ----

    suspend fun countReplace(q: String, regex: Boolean, case: Boolean, with: String): Map<String, String> = withContext(Dispatchers.Default) { vm.index.replaceAll(vm.allTexts, q, regex, case, with) }
    fun replace(q: String, regex: Boolean, case: Boolean, with: String) = go {
        // recalcula com o texto de agora: desde a contagem pode ter mudado
        val r = countReplace(q, regex, case, with)
        vm.rewrite(r)
        vm.message = if (r.size == 1) tr(R.string.one_file_changed) else tr(R.string.files_changed_x, r.size)
    }

    // ---- recursos ----

    fun put(type: String, name: String, raw: String, old: Resources.Item? = null) = go {
        val path = old?.file ?: if (type == "string") Resources.STRINGS else Resources.COLORS
        if (old == null) require(Resources.list(vm.allTexts, type).none { it.name == name }) { tr(R.string.already_exists_x, name) }
        vm.rewrite(mapOf(path to Resources.put(vm.allTexts[path], type, name, raw)))
    }
    fun remove(i: Resources.Item) = go { vm.rewrite(mapOf(i.file to Resources.remove(vm.allTexts[i.file] ?: return@go, i.type, i.name))) }

    fun askExtract() {
        val f = vm.current ?: return
        val t = if (f.path.endsWith(".kt")) Resources.textAt(f.value.text, f.value.selection.start) else null
        if (t == null) { vm.message = tr(R.string.put_the_cursor_inside_a_quoted_text); return }
        val l = Resources.list(vm.allTexts, "string")
        extracting = (l.firstOrNull { it.value == Resources.escape(t) }?.name ?: Resources.suggestName(t, l.map { it.name }.toSet())) to t
    }
    fun extract(name: String) = go {
        val f = vm.current ?: return@go
        val r = Resources.extract(f.value.text, f.value.selection.start, name, AppConfig.namespace(vm.allTexts))
        val old = Resources.list(vm.allTexts, "string").firstOrNull { it.name == name }
        require(old == null || old.value == r.value) { tr(R.string.already_exists_with_another_text, name) }
        if (old == null) vm.rewrite(mapOf(Resources.STRINGS to Resources.put(vm.allTexts[Resources.STRINGS], "string", name, r.value)))
        // ao gravar pode ter passado tempo: volta a partir do texto de agora
        vm.apply(f) { e -> Resources.extract(e.text, e.start, name, AppConfig.namespace(vm.allTexts)).let { Edit(it.code, it.cursor) } }
        vm.message = tr(R.string.text_saved_in_r_string, name)
    }

    // ---- ícones ----

    /** Nomes de todos os ícones incluídos na Forja, lidos do próprio APK. */
    val iconNames: List<String> by lazy {
        val pre = "androidx.compose.material.icons.filled."
        try {
            @Suppress("DEPRECATION") val d = dalvik.system.DexFile(app.packageCodePath)
            try { d.entries().asSequence().filter { it.startsWith(pre) && it.endsWith("Kt") }.map { it.removePrefix(pre).removeSuffix("Kt").trimStart('_') }.filter { it.isNotEmpty() && it[0].isLetterOrDigit() }.distinct().sorted().toList() } finally { d.close() }
        } catch (_: Exception) { emptyList() }.ifEmpty { Library.ICONS }
    }
    fun insertIcon(name: String, style: String) {
        val f = vm.current?.takeIf { it.path.endsWith(".kt") } ?: run { vm.message = tr(R.string.open_a_kotlin_file_first); return }
        val n = member(name)
        hide()
        vm.apply(f) { e ->
            val a = minOf(e.start, e.end); val x = "Icons.$style.$n"
            val t = e.text.replaceRange(a, maxOf(e.start, e.end), x)
            val u = Editing.addImport(Editing.addImport(t, "androidx.compose.material.icons.Icons"), "androidx.compose.material.icons.${style.lowercase()}.$n")
            Edit(u, a + x.length + u.length - t.length)
        }
    }
    fun drawable(name: String, v: ImageVector) = go {
        val n = "ic_" + name.replace(Regex("(?<=[a-z0-9])(?=[A-Z])"), "_").lowercase(Locale.ROOT)
        vm.rewrite(mapOf("app/src/main/res/drawable/$n.xml" to vectorXml(v)))
        vm.message = tr(R.string.created_r_drawable, n)
    }
    fun launcher(v: ImageVector, back: Long, front: Long) = go {
        val path = "app/src/main/res/drawable/ic_launcher.xml"
        vm.rewrite(mapOf(path to launcherXml(v, back, front)))
        val m = vm.allTexts[AppConfig.MANIFEST]
        vm.message = if (m != null && "@drawable/ic_launcher\"" !in m) tr(R.string.icon_created_but_the_manifest_uses_another) else tr(R.string.app_icon_changed_it_appears_in_the)
    }

    // ---- cor e configuração ----

    fun colorAtCursor(): Long? = vm.current?.let { ColorCode.at(it.value.text, it.value.selection.start)?.argb }
    fun applyColor(c: Long) {
        val f = vm.current ?: return
        if (!f.path.endsWith(".kt") && !f.path.endsWith(".xml")) { vm.message = tr(R.string.colors_can_only_be_used_in_kotlin); return }
        hide(); vm.apply(f) { ColorCode.set(it, c, f.path.endsWith(".kt")) }
    }
    fun configure(c: AppConfig) = go { vm.rewrite(mapOf(AppConfig.GRADLE to AppConfig.write(vm.allTexts[AppConfig.GRADLE] ?: error(tr(R.string.is_missing_x, AppConfig.GRADLE)), c))); vm.message = tr(R.string.configuration_saved) }
    fun permission(name: String, on: Boolean) = go { vm.rewrite(mapOf(AppConfig.MANIFEST to AppConfig.setPermission(vm.allTexts[AppConfig.MANIFEST] ?: error(tr(R.string.is_missing_x, AppConfig.MANIFEST)), name, on))) }

    // ---- APK ----

    private fun lastApk() = vm.result?.apk?.takeIf { it.exists() } ?: vm.project?.let { it.file(vm.variant?.trial ?: pt.forja.core.Variants.APK) }?.takeIf { it.exists() }
    fun analyzeUri(u: Uri) = go {
        busy = true
        val f = File(app.cacheDir, "analisar.apk")
        withContext(Dispatchers.IO) { app.contentResolver.openInputStream(u)?.use { i -> f.outputStream().use { i.copyTo(it) } } ?: error(tr(R.string.could_not_open_the_file)) }
        try { read(f, tr(R.string.apk_chosen)) } finally { f.delete() }
    }
    private fun analyze(f: File, title: String) = go { busy = true; read(f, title) }
    private suspend fun read(f: File, title: String) {
        report = withContext(Dispatchers.IO) {
            val a = try { Apk.read(f) } catch (e: java.io.IOException) { throw IllegalArgumentException(tr(R.string.the_file_is_not_a_valid_apk)) }
            @Suppress("DEPRECATION") val i = app.packageManager.getPackageArchiveInfo(f.path, PackageManager.GET_PERMISSIONS)
            @Suppress("DEPRECATION") ApkReport(title, a, i?.packageName ?: "?", i?.let { "${it.versionName} (${it.versionCode})" } ?: "?", i?.applicationInfo?.let { tr(R.string.android_api_to, it.minSdkVersion, it.targetSdkVersion) } ?: "?", i?.requestedPermissions?.toList().orEmpty())
        }
    }
}

// ---- ícones Material ----

private val vectors = java.util.concurrent.ConcurrentHashMap<String, ImageVector>()
/** No código, um ícone começado por algarismo leva `_` antes. */
private fun member(name: String) = if (name[0].isDigit()) "_$name" else name

fun materialIcon(name: String, style: String): ImageVector? = vectors["$style.$name"] ?: try {
    val holder = Class.forName("androidx.compose.material.icons.Icons$$style")
    val n = member(name)
    (Class.forName("androidx.compose.material.icons.${style.lowercase()}.${n}Kt").getMethod("get$n", holder).invoke(null, holder.getField("INSTANCE").get(null)) as? ImageVector)?.also { vectors["$style.$name"] = it }
} catch (_: ReflectiveOperationException) { null }

private fun num(f: Float): String = String.format(Locale.ROOT, "%.3f", f).trimEnd('0').trimEnd('.').let { if (it == "-0") "0" else it }
private fun flag(b: Boolean) = if (b) "1" else "0"

internal fun pathData(l: List<PathNode>): String = l.joinToString("") { n ->
    fun c(k: String, vararg f: Float) = k + f.joinToString(",") { num(it) }
    when (n) {
        is PathNode.Close -> "z"
        is PathNode.MoveTo -> c("M", n.x, n.y); is PathNode.RelativeMoveTo -> c("m", n.dx, n.dy)
        is PathNode.LineTo -> c("L", n.x, n.y); is PathNode.RelativeLineTo -> c("l", n.dx, n.dy)
        is PathNode.HorizontalTo -> c("H", n.x); is PathNode.RelativeHorizontalTo -> c("h", n.dx)
        is PathNode.VerticalTo -> c("V", n.y); is PathNode.RelativeVerticalTo -> c("v", n.dy)
        is PathNode.CurveTo -> c("C", n.x1, n.y1, n.x2, n.y2, n.x3, n.y3); is PathNode.RelativeCurveTo -> c("c", n.dx1, n.dy1, n.dx2, n.dy2, n.dx3, n.dy3)
        is PathNode.ReflectiveCurveTo -> c("S", n.x1, n.y1, n.x2, n.y2); is PathNode.RelativeReflectiveCurveTo -> c("s", n.dx1, n.dy1, n.dx2, n.dy2)
        is PathNode.QuadTo -> c("Q", n.x1, n.y1, n.x2, n.y2); is PathNode.RelativeQuadTo -> c("q", n.dx1, n.dy1, n.dx2, n.dy2)
        is PathNode.ReflectiveQuadTo -> c("T", n.x, n.y); is PathNode.RelativeReflectiveQuadTo -> c("t", n.dx, n.dy)
        is PathNode.ArcTo -> c("A", n.horizontalEllipseRadius, n.verticalEllipseRadius, n.theta) + ",${flag(n.isMoreThanHalf)},${flag(n.isPositiveArc)}," + num(n.arcStartX) + "," + num(n.arcStartY)
        is PathNode.RelativeArcTo -> c("a", n.horizontalEllipseRadius, n.verticalEllipseRadius, n.theta) + ",${flag(n.isMoreThanHalf)},${flag(n.isPositiveArc)}," + num(n.arcStartDx) + "," + num(n.arcStartDy)
    }
}

private fun paths(g: VectorGroup, color: String, pad: String): String = g.joinToString("") { n ->
    when (n) {
        is VectorPath -> "$pad<path\n$pad    android:fillColor=\"$color\"\n" + (if (n.fillAlpha < 1f) "$pad    android:fillAlpha=\"${num(n.fillAlpha)}\"\n" else "") + (if (n.pathFillType == PathFillType.EvenOdd) "$pad    android:fillType=\"evenOdd\"\n" else "") + "$pad    android:pathData=\"${pathData(n.pathData)}\" />\n"
        is VectorGroup -> paths(n, color, pad)
    }
}
private const val HEAD = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<vector xmlns:android=\"http://schemas.android.com/apk/res/android\"\n"

internal fun vectorXml(v: ImageVector): String {
    val w = num(v.viewportWidth); val h = num(v.viewportHeight)
    return HEAD + "    android:width=\"${num(v.defaultWidth.value)}dp\"\n    android:height=\"${num(v.defaultHeight.value)}dp\"\n    android:viewportWidth=\"$w\"\n    android:viewportHeight=\"$h\">\n" + paths(v.root, "#FF000000", "    ") + "</vector>\n"
}
/** Ícone de 108 dp com o desenho dentro da zona que nenhum recorte do Android corta. */
internal fun launcherXml(v: ImageVector, back: Long, front: Long): String {
    val k = 54f / v.viewportWidth
    return HEAD + "    android:width=\"108dp\"\n    android:height=\"108dp\"\n    android:viewportWidth=\"108\"\n    android:viewportHeight=\"108\">\n" +
        "    <path\n        android:fillColor=\"${ColorCode.hex(back)}\"\n        android:pathData=\"M0,0h108v108h-108z\" />\n" +
        "    <group\n        android:scaleX=\"${num(k)}\"\n        android:scaleY=\"${num(k)}\"\n        android:translateX=\"27\"\n        android:translateY=\"27\">\n" + paths(v.root, ColorCode.hex(front), "        ") + "    </group>\n</vector>\n"
}
