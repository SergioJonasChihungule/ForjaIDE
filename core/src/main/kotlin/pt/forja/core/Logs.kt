package pt.forja.core

/** Uma mensagem dos registos, com as linhas que lhe pertencem já juntas. [count] conta as repetições seguidas. */
data class LogEntry(val time: String, val level: Char, val tag: String, val lines: List<String>, val pid: Int = 0, val tid: Int = 0, val count: Int = 1, val kind: Kind = Kind.MESSAGE) {
    /** START marca o arranque da app; CRASH é a falha que ela enviou antes de fechar. */
    enum class Kind { MESSAGE, START, CRASH }

    val text get() = lines.joinToString("\n")
    val isTrace get() = lines.any { it.trimStart().startsWith("at ") }
    /** Identifica a mensagem mesmo depois de as linhas mais antigas serem deitadas fora. */
    val id get() = "$time|$tid|$tag|${lines.first()}"
    fun matches(q: String) = q.isBlank() || tag.contains(q, true) || lines.any { it.contains(q, true) }
    fun export() = if (kind == Kind.START) text else listOf(time, level.toString(), if (tag.isEmpty()) "" else "$tag:", text).filter { it.isNotEmpty() }.joinToString(" ") + if (count > 1) " (×$count)" else ""
}

/** O que o painel mostra e o que ficou de fora. */
class LogView(val shown: List<LogEntry>, val noise: Int, val muted: Int, val warnings: Int, val errors: Int)

object Logs {
    private const val ORDER = "VDIWEF"
    // logcat -v threadtime: 01-01 12:20:00.123  4321  4355 D Etiqueta: mensagem
    private val HEADER = Regex("^\\d\\d-\\d\\d (\\d\\d:\\d\\d:\\d\\d\\.\\d\\d\\d)\\d*\\s+(\\d+)\\s+(\\d+) ([VDIWEF]) (.*?)\\s*:(?: (.*))?$")
    private val EXCEPTION = Regex("^(?:[a-z_][A-Za-z0-9_]*\\.)+[A-Z][A-Za-z0-9_$]*(?::.*)?$")
    private val MORE = Regex("^\\s*\\.\\.\\. \\d+ more.*")

    private fun isTrace(s: String): Boolean { val t = s.trimStart(); return t.startsWith("at ") || t.startsWith("Caused by:") || t.startsWith("Suppressed:") || MORE.matches(s) }

    /** Junta as linhas de cada mensagem: pilhas de erros, texto indentado e linhas sem cabeçalho. Repetições seguidas ficam numa só. */
    fun group(raw: List<String>): List<LogEntry> {
        val out = ArrayList<LogEntry>()
        var cur: LogEntry? = null; var body = ArrayList<String>()
        fun close() {
            val e = cur ?: return; cur = null
            while (body.size > 1 && body.last().isBlank()) body.removeAt(body.size - 1)
            val done = e.copy(lines = body); val last = out.lastOrNull()
            if (last != null && done.kind == LogEntry.Kind.MESSAGE && last.kind == done.kind && last.tag == done.tag && last.level == done.level && last.pid == done.pid && last.lines == done.lines) out[out.size - 1] = last.copy(count = last.count + 1)
            else out.add(done)
        }
        fun open(e: LogEntry, first: String) { close(); cur = e; body = arrayListOf(first) }
        for (l in raw) {
            val c = cur
            val m = HEADER.find(l)
            if (m != null) {
                val time = m.groupValues[1]; val pid = m.groupValues[2].toInt(); val tid = m.groupValues[3].toInt()
                val level = m.groupValues[4][0]; val tag = m.groupValues[5]; val msg = m.groupValues[6]
                val same = c != null && c.kind == LogEntry.Kind.MESSAGE && c.pid == pid && c.tid == tid && c.tag == tag && c.level == level
                // o logcat repete o cabeçalho em cada linha de uma mensagem. Duas mensagens curtas no mesmo instante continuam separadas
                val joins = same && (isTrace(msg) || c!!.time == time && (tag == "AndroidRuntime" || msg.isBlank() || msg[0].isWhitespace() || msg[0] in "}])" || EXCEPTION.matches(msg)))
                if (joins) body.add(msg) else open(LogEntry(time, level, tag, emptyList(), pid, tid), msg)
            } else if (l.startsWith("E ") || l == "E") {
                val t = l.drop(2)
                if (c?.kind == LogEntry.Kind.CRASH) body.add(t) else open(LogEntry("", 'E', "", emptyList(), kind = LogEntry.Kind.CRASH), t)
            } else if (l.startsWith("——")) open(LogEntry("", 'I', "", emptyList(), kind = LogEntry.Kind.START), l.trim('—', ' '))
            else if (l.startsWith("--------- ") || c == null && l.isBlank()) continue
            else if (c?.kind == LogEntry.Kind.MESSAGE) body.add(l)
            else open(LogEntry("", 'I', "", emptyList()), l)
        }
        close()
        return out
    }

    // Etiquetas que o Android e os fabricantes escrevem dentro do processo de qualquer app
    private val NOISE = setOf(
        "InsetsController", "InsetsSourceConsumer", "InsetsSourceProvider", "ViewRootImpl", "VRI", "WindowOnBackDispatcher", "WindowManager", "WindowManagerGlobal", "WindowLayoutComponentImpl", "WindowExtensionsImpl", "ImeTracker", "ImeFocusController",
        "InputMethodManager", "InputMethodManagerUtils", "InputTransport", "InputEventReceiver", "IInputConnectionWrapper", "RemoteInputConnectionImpl", "SurfaceView", "SurfaceControl", "SurfaceComposerClient", "BLASTBufferQueue", "BLASTBufferQueue_Java", "BufferQueueProducer", "BufferQueueConsumer", "BufferQueueDebug",
        "Surface", "SurfaceFlinger", "HWUI", "OpenGLRenderer", "RenderThread", "EGL_emulation", "libEGL", "vulkan", "Adreno", "AdrenoGLES-0", "AdrenoVK-0", "AdrenoUtils", "mali", "mali_winsys", "MaliEGL", "Gralloc4", "gralloc4", "GraphicBuffer", "GraphicBufferAllocator", "GraphicsEnvironment", "HardwareRenderer", "HostConnection", "goldfish-address-space", "eglCodecCommon",
        "ActivityThread", "LoadedApk", "ApplicationLoaders", "nativeloader", "NetworkSecurityConfig", "CompatibilityChangeReporter", "CompatChangeReporter", "ProfileInstaller", "AppCompatDelegate", "ResourcesManager", "ResourcesCompat", "AssetManager2", "DecorView", "DesktopModeFlags", "DesktopExperienceFlags", "DisplayManager", "BufferPoolAccessor",
        "Zygote", "zygote", "zygote64", "libc", "linker", "ziparchive", "studio.deploy", "ashmem", "cutils-trace", "perfetto", "FrameTracker", "ScrollerOptimizationManager", "OverScroller", "AutofillManager", "ContentCaptureHelper", "AccessibilityManager", "AudioManager", "QualityInfo", "MSYNC3-VariableRefreshRate", "FeatureFlagsImplExport", "FeatureConfig",
        "MSHandlerLifeCycle", "SecWifiDisplayUtil", "SemDesktopModeManager", "SamsungAlarmManager", "IDS_TAG", "InjectionManager", "NativeCustomFrequencyManager", "FirebaseInitProvider", "Typeface", "TextView_SEM", "PreRenderHelper", "HandWritingStubImpl", "MiuiMultiWindowUtils", "DynamicFramerate", "FramePredict", "SchedAssist", "ForceDarkHelper", "BoostFwk"
    )
    private val RUNTIME = listOf("hiddenapi:", "Accessing hidden", "Late-enabling", "Using CollectorType", "Compiler allocated", "Background ", "Explicit concurrent", "NativeAlloc", "Alloc concurrent", "ClassLoaderContext", "Verification of", "Unable to open", "Redefining intrinsic", "AssetManager2(", "Waiting for", "Method ", "Reducing the number", "Starting a blocking GC", "Clamp target GC", "Turning on", "ApkAssets:")

    /** Conversa interna do Android. Um erro nunca é ruído, seja de quem for. [pkg] é o identificador da app. */
    fun isNoise(e: LogEntry, pkg: String? = null): Boolean {
        if (e.kind != LogEntry.Kind.MESSAGE || e.level == 'E' || e.level == 'F' || e.tag.isEmpty()) return false
        // "ViewRootImpl@6c1[MainActivity]" e "VRI[MainActivity]@6c1" são a mesma etiqueta
        val t = e.tag.takeWhile { it != '@' && it != '[' && it != '(' && it != ' ' }
        if (t in NOISE) return true
        // o ART usa o nome do processo como etiqueta, às vezes cortado
        return pkg != null && e.tag.length >= 8 && pkg.endsWith(e.tag) && RUNTIME.any { e.lines.first().startsWith(it) }
    }

    fun view(all: List<LogEntry>, min: Char = 'V', query: String = "", noise: Boolean = false, muted: Set<String> = emptySet(), pkg: String? = null): LogView {
        val shown = ArrayList<LogEntry>(); var n = 0; var h = 0; var w = 0; var x = 0
        for (e in all) {
            if (!e.matches(query) && e.kind != LogEntry.Kind.START) continue
            if (e.tag.isNotEmpty() && e.tag in muted) { h++; continue }
            if (!noise && isNoise(e, pkg)) { n++; continue }
            if (e.level == 'W') w++ else if (e.level == 'E' || e.level == 'F') x++
            if (e.kind == LogEntry.Kind.START || ORDER.indexOf(e.level) >= ORDER.indexOf(min)) shown.add(e)
        }
        return LogView(shown, n, h, w, x)
    }
}
