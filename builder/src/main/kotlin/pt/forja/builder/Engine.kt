@file:Suppress("DEPRECATION", "DEPRECATION_ERROR")
@file:OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)

package pt.forja.builder

import org.jetbrains.kotlin.cli.common.CLIConfigurationKeys
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.jvm.compiler.CliBindingTrace
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.cli.jvm.compiler.TopDownAnalyzerFacadeForJVM
import org.jetbrains.kotlin.cli.jvm.config.addJavaSourceRoot
import org.jetbrains.kotlin.cli.jvm.config.addJvmClasspathRoots
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
import org.jetbrains.kotlin.com.intellij.psi.PsiFile
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ComponentRegistrar
import org.jetbrains.kotlin.config.AnalysisFlags
import org.jetbrains.kotlin.config.ApiVersion
import org.jetbrains.kotlin.config.CommonConfigurationKeys
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.JVMConfigurationKeys
import org.jetbrains.kotlin.config.JvmTarget
import org.jetbrains.kotlin.config.LanguageVersion
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.jetbrains.kotlin.container.ComponentProvider
import org.jetbrains.kotlin.container.get
import org.jetbrains.kotlin.descriptors.*
import org.jetbrains.kotlin.diagnostics.Diagnostic
import org.jetbrains.kotlin.diagnostics.Severity
import org.jetbrains.kotlin.diagnostics.rendering.DefaultErrorMessages
import org.jetbrains.kotlin.incremental.components.NoLookupLocation
import org.jetbrains.kotlin.load.kotlin.computeJvmDescriptor
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.progress.CompilationCanceledException
import org.jetbrains.kotlin.progress.CompilationCanceledStatus
import org.jetbrains.kotlin.progress.ProgressIndicatorAndCompilationCanceledStatus
import org.jetbrains.kotlin.psi.*
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.endOffset
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType
import org.jetbrains.kotlin.psi.psiUtil.getStrictParentOfType
import org.jetbrains.kotlin.psi.psiUtil.parents
import org.jetbrains.kotlin.psi.psiUtil.startOffset
import org.jetbrains.kotlin.renderer.ClassifierNamePolicy
import org.jetbrains.kotlin.renderer.DescriptorRenderer
import org.jetbrains.kotlin.renderer.ParameterNameRenderingPolicy
import org.jetbrains.kotlin.resolve.BindingContext
import org.jetbrains.kotlin.resolve.DescriptorToSourceUtils
import org.jetbrains.kotlin.resolve.LazyTopDownAnalyzer
import org.jetbrains.kotlin.resolve.TopDownAnalysisMode
import org.jetbrains.kotlin.resolve.calls.util.getResolvedCall
import org.jetbrains.kotlin.resolve.descriptorUtil.fqNameSafe
import org.jetbrains.kotlin.resolve.lazy.declarations.FileBasedDeclarationProviderFactory
import org.jetbrains.kotlin.resolve.scopes.DescriptorKindFilter
import org.jetbrains.kotlin.resolve.scopes.LexicalScope
import org.jetbrains.kotlin.resolve.scopes.MemberScope
import org.jetbrains.kotlin.resolve.scopes.receivers.ClassQualifier
import org.jetbrains.kotlin.resolve.scopes.receivers.PackageQualifier
import org.jetbrains.kotlin.resolve.scopes.utils.collectDescriptorsFiltered
import org.jetbrains.kotlin.resolve.scopes.utils.getImplicitReceiversHierarchy
import org.jetbrains.kotlin.types.KotlinType
import org.jetbrains.kotlin.types.TypeUtils
import org.jetbrains.kotlin.types.error.ErrorUtils
import org.jetbrains.kotlin.types.typeUtil.isUnit
import org.jetbrains.kotlin.types.typeUtil.supertypes
import pt.forja.core.CallSite
import pt.forja.core.Docs
import pt.forja.core.Prepared
import pt.forja.core.Signatures
import java.io.File
import java.util.zip.ZipFile

private const val DUMMY = "forjaCursor"
/** Os nomes dos parâmetros vêm primeiro, como na lista rápida: a ordem não muda quando o compilador responde. */
private const val NAMED = -3

/** Função ou propriedade de biblioteca que pode ser importada. */
class Callable(val name: String, val pkg: String, val receiver: String, val params: String, val type: String, val fn: Boolean, val insert: String) {
    fun row() = listOf(name, pkg, receiver, params, type, if (fn) "f" else "p", insert.replace("\n", "\\n")).joinToString("\t")
    companion object { fun of(r: String): Callable? = r.split('\t').takeIf { it.size == 7 }?.let { Callable(it[0], it[1], it[2], it[3], it[4], it[5] == "f", it[6].replace("\\n", "\n")) } }
}

class TextEdit(val start: Int, val end: Int, val text: String)
class Fix(val title: String, val edits: List<TextEdit>)

/**
 * Análise de código com o compilador de Kotlin: erros com tipos, sugestões, assinaturas e definições.
 * O ambiente (bibliotecas abertas) é criado uma vez; cada pedido volta a resolver só o que é preciso.
 */
class Engine(jars: List<File>, javaRoots: List<File>, optIns: List<String>, private val indexFile: File?, private val added: List<Prepared> = emptyList()) {
    private val disposable = Disposer.newDisposable()
    private val classpath = jars.filter { it.exists() }
    private val config = CompilerConfiguration().apply {
        put(CommonConfigurationKeys.MODULE_NAME, "app")
        put(CLIConfigurationKeys.MESSAGE_COLLECTOR_KEY, MessageCollector.NONE)
        put(JVMConfigurationKeys.NO_JDK, true)
        put(JVMConfigurationKeys.JVM_TARGET, JvmTarget.JVM_17)
        put(
            CommonConfigurationKeys.LANGUAGE_VERSION_SETTINGS,
            LanguageVersionSettingsImpl(LanguageVersion.KOTLIN_1_9, ApiVersion.KOTLIN_1_9, mapOf(AnalysisFlags.optIn to optIns, AnalysisFlags.skipMetadataVersionCheck to true))
        )
        addJvmClasspathRoots(classpath)
        javaRoots.filter { it.isDirectory }.forEach { addJavaSourceRoot(it) }
        // verificações próprias do Compose, quando o plugin está no classpath
        try {
            val r = Class.forName("androidx.compose.compiler.plugins.kotlin.ComposePluginRegistrar").getDeclaredConstructor().newInstance()
            if (r is CompilerPluginRegistrar) add(CompilerPluginRegistrar.COMPILER_PLUGIN_REGISTRARS, r) else add(ComponentRegistrar.PLUGIN_COMPONENT_REGISTRARS, r as ComponentRegistrar)
        } catch (e: Throwable) { System.err.println("Sem as regras do Compose: $e") }
    }
    private val env = KotlinCoreEnvironment.createForProduction(disposable, config, EnvironmentConfigFiles.JVM_CONFIG_FILES)
    private val psi = KtPsiFactory(env.project, false)
    private val files = LinkedHashMap<String, KtFile>()
    private val paths = HashMap<KtFile, String>()

    private val short = DescriptorRenderer.SHORT_NAMES_IN_TYPES
    private val signature = DescriptorRenderer.withOptions {
        classifierNamePolicy = ClassifierNamePolicy.SHORT; withDefinedIn = false; modifiers = emptySet(); parameterNameRenderingPolicy = ParameterNameRenderingPolicy.ALL
        defaultParameterValueRenderer = { "…" }
    }
    private fun t(x: KotlinType?): String = x?.let { short.renderType(it).replace("@Composable ", "").replace(ALIAS, "").replace("!", "") } ?: ""

    // ---- nomes dos parâmetros ----

    /** Os nomes do código-fonte. Onde a biblioteca não os traz (p0, p1…), os do índice do Android ou, em último caso, um tirado do tipo. */
    private fun names(d: CallableDescriptor): List<String> {
        val own = d.valueParameters.map { it.name.asString() }
        if (own.none { INVENTED.matches(it) }) return own
        origins(d).forEach { o ->
            val l = o.valueParameters.map { it.name.asString() }
            if (l.size == own.size && l.none { INVENTED.matches(it) }) return l
            indexed(o)?.takeIf { it.size == own.size }?.let { return it }
        }
        val used = HashSet<String>()
        return d.valueParameters.mapIndexed { i, p ->
            val n = if (INVENTED.matches(own[i])) guess(p.type) else own[i]
            generateSequence(1) { it + 1 }.map { if (it == 1) n else "$n$it" }.first { used.add(it) }
        }
    }
    private fun name(p: ValueParameterDescriptor): String = names(p.containingDeclaration).getOrNull(p.index) ?: p.name.asString()
    /** A própria função e as que ela substitui, da mais próxima para a mais distante. */
    private fun origins(d: CallableDescriptor): List<CallableDescriptor> {
        val out = LinkedHashSet<CallableDescriptor>()
        var todo = listOf(d)
        while (todo.isNotEmpty()) todo = todo.map { it.original }.filter { out.add(it) }.flatMap { it.overriddenDescriptors }
        return out.toList()
    }
    private fun indexed(d: CallableDescriptor): List<String>? {
        val c = d.containingDeclaration as? ClassDescriptor ?: return null
        val fn = d as? FunctionDescriptor ?: return null
        val pkg = c.parentsWithSelf().filterIsInstance<PackageFragmentDescriptor>().firstOrNull()?.fqName?.asString() ?: return null
        val type = c.fqNameSafe.asString().removePrefix("$pkg.")
        val types = try { jvmTypes(fn.computeJvmDescriptor(withReturnType = false, withName = false)) } catch (_: Exception) { return null }
        return Names.of(pkg, type, if (d is ConstructorDescriptor) "<init>" else d.name.asString(), types)
    }
    private fun DeclarationDescriptor.parentsWithSelf() = generateSequence(this) { it.containingDeclaration }
    /** `(Ljava/lang/String;[I)` -> String, int[] */
    private fun jvmTypes(s: String): List<String> = Regex("(\\[*)(?:L([^;]+);|([BCDFIJSZ]))").findAll(s).map { m ->
        val (dims, cls, prim) = m.destructured
        (if (cls.isNotEmpty()) cls.substringAfterLast('/').substringAfterLast('$') else PRIMITIVES.getValue(prim)) + "[]".repeat(dims.length)
    }.toList()
    private fun guess(ty: KotlinType): String {
        if (isFunction(ty)) return "action"
        val n = ty.constructor.declarationDescriptor?.takeIf { it !is TypeParameterDescriptor }?.name?.asString() ?: return "value"
        return when (n) {
            "String", "CharSequence" -> "text"; "Boolean" -> "enabled"
            "Int", "Long", "Short", "Byte", "Float", "Double", "Char", "Any" -> "value"
            // URLStreamHandler -> urlStreamHandler, View -> view
            else -> { val k = n.takeWhile { it.isUpperCase() }.length; if (k <= 1) n.replaceFirstChar { it.lowercase() } else if (k == n.length) n.lowercase() else n.take(k - 1).lowercase() + n.drop(k - 1) }
        }.let { if (it in RESERVED) "${it}Value" else it }
    }

    /** Consultado pelo compilador a cada expressão: se devolver true, o pedido em curso para com [CompilationCanceledException]. */
    @Volatile var stale: () -> Boolean = { false }
    init {
        ProgressIndicatorAndCompilationCanceledStatus.setCompilationCanceledStatus(object : CompilationCanceledStatus { override fun checkCanceled() { if (stale()) throw CompilationCanceledException() } })
    }

    fun set(path: String, text: String?) {
        // as análises guardadas viram os outros ficheiros como estavam
        if (files[path]?.text != text) ready.removeAll { it.get()?.path != path }
        files.remove(path)?.let { paths.remove(it) }
        if (text != null) parse(path, text).let { files[path] = it; paths[it] = path }
    }
    fun clear() { files.clear(); paths.clear(); ready.clear() }
    private fun parse(path: String, text: String) = psi.createPhysicalFile(path.substringAfterLast('/'), text.replace("\r\n", "\n"))

    private class Result(val context: BindingContext, val container: ComponentProvider)

    private fun analyze(all: Collection<KtFile>, targets: Collection<PsiElement>): Result {
        val trace = CliBindingTrace(env.project)
        val c = TopDownAnalyzerFacadeForJVM.createContainer(env.project, all, trace, config, env::createPackagePartProvider, ::FileBasedDeclarationProviderFactory)
        c.get<LazyTopDownAnalyzer>().analyzeDeclarations(TopDownAnalysisMode.TopLevelDeclarations, targets)
        return Result(trace.bindingContext, c)
    }

    /** O ficheiro analisado com um nome inventado no lugar da palavra onde está o cursor: serve para todas as letras dela. */
    private class Ready(val path: String, val before: String, val after: String, val file: KtFile, val leaf: PsiElement?, val result: Result)
    /** As últimas análises. São largadas se faltar memória. */
    private val ready = ArrayList<java.lang.ref.SoftReference<Ready>>()

    /** O início da palavra onde está o cursor. */
    private fun wordStart(s: String, at: Int): Int { var a = at; while (a > 0 && (s[a - 1].isLetterOrDigit() || s[a - 1] == '_')) a--; return a }
    /** Igual em dois pedidos quando a mesma análise serve aos dois. */
    fun key(path: String, text0: String, at: Int): Any { val s = text0.replace("\r\n", "\n"); return Triple(path, s.substring(0, wordStart(s, at)), s.substring(at)) }

    private fun prepare(path: String, text: String, at: Int): Ready {
        val a = wordStart(text, at)
        val before = text.substring(0, a); val after = text.substring(at)
        ready.firstNotNullOfOrNull { x -> x.get()?.takeIf { it.path == path && it.before == before && it.after == after } }?.let { return it }
        val f = parse(path, before + DUMMY + after)
        return Ready(path, before, after, f, f.findElementAt(a), around(path, f, a)).also {
            ready.add(0, java.lang.ref.SoftReference(it))
            while (ready.size > 2) ready.removeAt(ready.size - 1) // a segunda é a de `Color.` sem import
        }
    }
    /** Depois de um pedido interrompido a meio, não se confia no que ficou por resolver. */
    fun forget() = ready.clear()

    /** Resolve só a função ou classe onde está o cursor; o resto do ficheiro fica para quando for preciso. */
    private fun around(path: String, f: KtFile, at: Int): Result {
        val near = f.declarations.firstOrNull { at in it.startOffset..it.endOffset }
        return analyze(files.filterKeys { it != path }.values + f, listOf(near ?: f))
    }

    // ---- erros e correções ----

    fun check(): List<Map<String, Any?>> {
        val r = analyze(files.values, files.values)
        val out = ArrayList<Map<String, Any?>>()
        fun add(f: PsiFile, a: Int, b: Int, m: String, error: Boolean, code: String, fixes: List<Fix>) {
            val path = paths[f] ?: return
            if (path.startsWith("@")) return
            out.add(mapOf("file" to path, "start" to a, "end" to b, "message" to m, "error" to error, "code" to code, "fixes" to fixes.map { x -> mapOf("title" to x.title, "edits" to x.edits.map { listOf(it.start, it.end, it.text) }) }))
        }
        for (f in files.values) f.collectDescendantsOfType<PsiErrorElement>().forEach { e ->
            // o erro é marcado a seguir ao último texto válido, como no Android Studio
            var a = e.startOffset
            if (e.textLength == 0) while (a > 0 && f.text[a - 1].isWhitespace()) a--
            add(f, maxOf(0, if (e.textLength == 0) a - 1 else a), maxOf(a, e.endOffset.coerceAtMost(a + 200)), syntax(e.errorDescription), true, "SYNTAX", syntaxFix(e, a))
        }
        for (d in r.context.diagnostics.all()) {
            if (d.severity == Severity.INFO || d.factory.name in QUIET) continue
            val range = d.textRanges.firstOrNull() ?: continue
            val fixes = try { Fixes(r.context).of(d) } catch (_: Exception) { emptyList() }
            add(d.psiFile, range.startOffset, range.endOffset, message(d), d.severity == Severity.ERROR, d.factory.name, fixes)
        }
        return out.distinctBy { listOf(it["file"], it["start"], it["message"]) }
    }

    private fun syntax(m: String): String = when {
        m.startsWith("Expecting a top level declaration") -> "Esperava uma declaração (fun, val, class…)"
        m.startsWith("Expecting member declaration") -> "Esperava uma declaração dentro da classe"
        m.startsWith("Expecting an expression") || m == "Expecting an element" -> "Falta uma expressão"
        m.startsWith("Missing '}") -> "Falta fechar '}'"
        m.startsWith("Unexpected tokens") -> "Falta uma nova linha ou ';' entre instruções"
        m.startsWith("Type expected") -> "Falta o tipo"
        m.startsWith("Expecting property name") || m.startsWith("Property getter") -> "Falta o nome da propriedade"
        m.startsWith("Expecting ") -> "Falta " + m.removePrefix("Expecting ").replace(" or ", " ou ")
        else -> m
    }
    private fun syntaxFix(e: PsiErrorElement, at: Int): List<Fix> {
        val m = e.errorDescription
        val c = Regex("(?:Expecting|Missing) '(.)'?").find(m)?.groupValues?.get(1)
        return when {
            c != null && c in setOf(")", "}", "]", ">", "\"", ":", ",", "(", "{") -> listOf(Fix("Inserir $c", listOf(TextEdit(at, at, if (c == "}") "\n}" else c))))
            m.startsWith("Expecting '\"'") -> listOf(Fix("Fechar a string", listOf(TextEdit(at, at, "\""))))
            m.startsWith("Unexpected tokens") -> listOf(Fix("Passar para uma nova linha", listOf(TextEdit(e.startOffset, e.startOffset, "\n"))))
            m.startsWith("Expecting a top level") || e.textLength > 0 && m.startsWith("Expecting member") -> listOf(Fix("Apagar '${e.text.take(20)}'", listOf(TextEdit(e.startOffset, e.endOffset, ""))))
            else -> emptyList()
        }
    }

    private fun param(d: Diagnostic, n: String): Any? = try { d.javaClass.getMethod("get" + n.uppercase()).invoke(d) } catch (_: Exception) { null }
    private fun show(x: Any?): String = when (x) { is KotlinType -> t(x); is ValueParameterDescriptor -> name(x); is DeclarationDescriptor -> x.name.asString(); is KtNamedDeclaration -> x.name ?: ""; is PsiElement -> x.text; else -> x.toString() }

    private fun message(d: Diagnostic): String {
        val a by lazy { show(param(d, "a")) }
        val b by lazy { show(param(d, "b")) }
        val name = d.psiElement.text.take(40)
        return when (d.factory.name) {
            "UNRESOLVED_REFERENCE", "UNRESOLVED_REFERENCE_WRONG_RECEIVER" -> "Referência desconhecida: $name"
            "TYPE_MISMATCH", "TYPE_MISMATCH_WARNING" -> "Tipo incompatível: esperava $a e recebeu $b"
            "CONSTANT_EXPECTED_TYPE_MISMATCH" -> "Tipo incompatível: esperava $b"
            "NULL_FOR_NONNULL_TYPE" -> "null não é aceite: o tipo $a não pode ser nulo"
            "VAL_REASSIGNMENT" -> "'$a' é val e não pode receber outro valor"
            "UNSAFE_CALL" -> "O valor pode ser nulo ($a): usa ?. ou !!."
            "NO_VALUE_FOR_PARAMETER" -> "Falta o argumento '$a'"
            "TOO_MANY_ARGUMENTS" -> "Argumentos a mais para $a"
            "NAMED_PARAMETER_NOT_FOUND" -> "Não existe o parâmetro '$name'"
            "NONE_APPLICABLE" -> "Nenhuma versão desta função aceita estes argumentos"
            "NO_ELSE_IN_WHEN" -> "O when não cobre todos os casos"
            "UNUSED_VARIABLE" -> "A variável '$a' nunca é usada"
            "VARIABLE_WITH_REDUNDANT_INITIALIZER" -> "O valor inicial de '$a' nunca é usado"
            "ASSIGNED_BUT_NEVER_ACCESSED_VARIABLE" -> "'$a' recebe um valor que nunca é lido"
            "UNUSED_VALUE" -> "Este valor nunca é usado"
            "UNINITIALIZED_VARIABLE" -> "'$a' ainda não tem valor"
            "MUST_BE_INITIALIZED" -> "A propriedade tem de ter um valor inicial"
            "MUST_BE_INITIALIZED_OR_BE_ABSTRACT" -> "A propriedade tem de ter um valor inicial ou ser abstrata"
            "ABSTRACT_MEMBER_NOT_IMPLEMENTED", "ABSTRACT_CLASS_MEMBER_NOT_IMPLEMENTED" -> "Falta implementar os membros abstratos de '$a'"
            "NO_RETURN_IN_FUNCTION_WITH_BLOCK_BODY" -> "A função tem de devolver um valor"
            "RETURN_TYPE_MISMATCH" -> "Tipo devolvido incompatível"
            "REDECLARATION", "CONFLICTING_OVERLOADS", "CONFLICTING_JVM_DECLARATIONS" -> "Já existe uma declaração com este nome"
            "INVISIBLE_MEMBER", "INVISIBLE_REFERENCE" -> "'$a' não é visível aqui"
            "FUNCTION_CALL_EXPECTED" -> "Falta chamar a função com ()"
            "OPT_IN_USAGE", "OPT_IN_USAGE_ERROR" -> "API experimental: precisa de @OptIn"
            "UNNECESSARY_SAFE_CALL" -> "?. desnecessário: o valor nunca é nulo"
            "UNNECESSARY_NOT_NULL_ASSERTION" -> "!! desnecessário: o valor nunca é nulo"
            "USELESS_ELVIS" -> "?: desnecessário: o valor nunca é nulo"
            "UNREACHABLE_CODE" -> "Este código nunca é executado"
            "UNUSED_EXPRESSION" -> "Esta expressão não tem efeito"
            "DELEGATE_SPECIAL_FUNCTION_MISSING", "DELEGATE_SPECIAL_FUNCTION_NONE_APPLICABLE" -> "'by' precisa de importar getValue${if (d.psiElement.getParentOfType<KtProperty>(false)?.isVar == true) " e setValue" else ""}"
            "COMPOSABLE_INVOCATION" -> "Uma função @Composable só pode ser chamada dentro de outra @Composable"
            "COMPOSABLE_EXPECTED" -> "Esta função tem de ser @Composable"
            "NOTHING_TO_OVERRIDE" -> "Não há nada para substituir com override"
            "VIRTUAL_MEMBER_HIDDEN" -> "Falta 'override'"
            "MISSING_DEPENDENCY_CLASS" -> "Falta uma biblioteca: $a"
            "EXPRESSION_EXPECTED" -> "Aqui é preciso uma expressão"
            "DEPRECATION" -> "'$a' está obsoleto"
            else -> DefaultErrorMessages.render(d)
        }
    }

    private inner class Fixes(val bc: BindingContext) {
        private fun e(a: Int, b: Int, s: String) = TextEdit(a, b, s)
        private fun importEdit(f: KtFile, fq: String): TextEdit? {
            if (f.importDirectives.any { it.importedFqName?.asString() == fq }) return null
            val next = f.importDirectives.firstOrNull { (it.importedFqName?.asString() ?: "") > fq }
            if (next != null) return e(next.startOffset, next.startOffset, "import $fq\n")
            val last = f.importDirectives.lastOrNull()
            if (last != null) return e(last.endOffset, last.endOffset, "\nimport $fq")
            val p = f.packageDirective?.takeIf { it.textLength > 0 } ?: return e(0, 0, "import $fq\n\n")
            return e(p.endOffset, p.endOffset, "\n\nimport $fq")
        }
        private fun imports(f: KtFile, fqs: List<String>): List<Fix> = fqs.mapNotNull { fq -> importEdit(f, fq)?.let { Fix("Importar $fq", listOf(it)) } }

        fun of(d: Diagnostic): List<Fix> {
            val el = d.psiElement
            val f = d.psiFile as KtFile
            val out = ArrayList<Fix>()
            when (d.factory.name) {
                "UNRESOLVED_REFERENCE", "UNRESOLVED_REFERENCE_WRONG_RECEIVER", "DELEGATE_SPECIAL_FUNCTION_MISSING", "DELEGATE_SPECIAL_FUNCTION_NONE_APPLICABLE" -> unresolved(el, f, d, out)
                "VAL_REASSIGNMENT" -> (param(d, "a") as? DeclarationDescriptor)?.let { DescriptorToSourceUtils.descriptorToDeclaration(it) }?.let { it as? KtValVarKeywordOwner }?.valOrVarKeyword?.takeIf { it.containingFile == f && it.text == "val" }?.let { out += Fix("Mudar para var", listOf(e(it.startOffset, it.endOffset, "var"))) }
                "UNSAFE_CALL" -> {
                    val dot = if (el.text == ".") el else el.getParentOfType<KtDotQualifiedExpression>(false)?.operationTokenNode?.psi
                    if (dot != null) { out += Fix("Usar ?.", listOf(e(dot.startOffset, dot.endOffset, "?."))); out += Fix("Usar !!.", listOf(e(dot.startOffset, dot.endOffset, "!!."))) }
                }
                "TYPE_MISMATCH", "CONSTANT_EXPECTED_TYPE_MISMATCH", "NULL_FOR_NONNULL_TYPE", "TYPE_MISMATCH_WARNING" -> mismatch(el, d, f, out)
                "UNNECESSARY_SAFE_CALL" -> out += Fix("Usar .", listOf(e(d.textRanges[0].startOffset, d.textRanges[0].endOffset, ".")))
                "UNNECESSARY_NOT_NULL_ASSERTION" -> out += Fix("Retirar !!", listOf(e(d.textRanges[0].startOffset, d.textRanges[0].endOffset, "")))
                "USELESS_ELVIS" -> (el as? KtBinaryExpression)?.left?.let { out += Fix("Retirar ?:", listOf(e(it.endOffset, el.endOffset, ""))) }
                "UNUSED_VARIABLE", "ASSIGNED_BUT_NEVER_ACCESSED_VARIABLE" -> el.getParentOfType<KtProperty>(false)?.let { p ->
                    val t = f.text; var a = p.startOffset; while (a > 0 && t[a - 1] in " \t") a--
                    val b = if (p.endOffset < t.length && t[p.endOffset] == '\n') p.endOffset + 1 else p.endOffset
                    out += Fix("Apagar a variável", listOf(e(a, b, "")))
                }
                "NO_ELSE_IN_WHEN" -> {
                    val w = el.getParentOfType<KtWhenExpression>(false) ?: return out
                    val end = w.closeBrace?.startOffset ?: return out
                    val ind = indent(f.text, w.startOffset)
                    val missing = (param(d, "a") as? List<*>)?.mapNotNull { it?.toString() }?.filter { it != "else" && it != "unknown" } ?: emptyList()
                    val inner = w.subjectExpression?.let { bc.getType(it)?.constructor?.declarationDescriptor as? ClassDescriptor }
                    val nested = inner?.let { it.unsubstitutedInnerClassesScope.getContributedDescriptors() + it.staticScope.getContributedDescriptors() }?.map { it.name.asString() }?.toSet() ?: emptySet()
                    fun full(c: String): String { val k = c.removePrefix("is "); return (if (c != k) "is " else "") + if (k in nested) inner!!.name.asString() + "." + k else k }
                    val trim = f.text.substring(0, end).trimEnd().length
                    if (missing.isNotEmpty()) out += Fix("Juntar os casos em falta", listOf(e(trim, end, missing.joinToString("") { "\n$ind    ${full(it)} -> TODO()" } + "\n$ind")))
                    out += Fix("Juntar else", listOf(e(trim, end, "\n$ind    else -> TODO()\n$ind")))
                }
                "ABSTRACT_MEMBER_NOT_IMPLEMENTED", "ABSTRACT_CLASS_MEMBER_NOT_IMPLEMENTED" -> {
                    val k = el.getParentOfType<KtClassOrObject>(false) ?: return out
                    val cd = bc[BindingContext.CLASS, k] ?: return out
                    val ind = indent(f.text, k.startOffset) + "    "
                    val miss = cd.unsubstitutedMemberScope.getContributedDescriptors().filterIsInstance<CallableMemberDescriptor>().filter { it.modality == Modality.ABSTRACT && it.kind != CallableMemberDescriptor.Kind.DECLARATION }
                    val body = miss.joinToString("") { "\n$ind" + override(it, ind).replace("|", "") + "\n" }
                    if (body.isNotEmpty()) { val r = k.body?.rBrace; out += Fix("Implementar membros", listOf(if (r != null) e(r.startOffset, r.startOffset, body + ind.dropLast(4)) else e(k.endOffset, k.endOffset, " {$body${ind.dropLast(4)}}"))) }
                }
                "MUST_BE_INITIALIZED", "MUST_BE_INITIALIZED_OR_BE_ABSTRACT" -> el.getParentOfType<KtProperty>(false)?.let { p ->
                    out += Fix("Dar um valor inicial", listOf(e(p.endOffset, p.endOffset, " = " + default(bc[BindingContext.VARIABLE, p]?.type))))
                    if (p.isVar && !p.isLocal) out += Fix("Usar lateinit", listOf(e(p.valOrVarKeyword.startOffset, p.valOrVarKeyword.startOffset, "lateinit ")))
                }
                "NO_VALUE_FOR_PARAMETER" -> {
                    val p = param(d, "a") as? ValueParameterDescriptor ?: return out
                    val call = el.getParentOfType<KtCallElement>(false) ?: return out
                    val l = call.valueArgumentList
                    val n = name(p)
                    // as funções de Java não aceitam argumentos com nome
                    val v = (if (p.containingDeclaration.hasStableParameterNames()) "$n = " else "") + default(p.type)
                    if (l?.rightParenthesis != null) l.rightParenthesis!!.startOffset.let { out += Fix("Juntar o argumento $n", listOf(e(it, it, if (l.arguments.isEmpty()) v else ", $v"))) }
                    else call.calleeExpression?.let { out += Fix("Juntar o argumento $n", listOf(e(it.endOffset, it.endOffset, "($v)"))) }
                }
                "FUNCTION_CALL_EXPECTED" -> out += Fix("Juntar ()", listOf(e(el.endOffset, el.endOffset, "()")))
                "VIRTUAL_MEMBER_HIDDEN" -> el.getParentOfType<KtNamedDeclaration>(false)?.let { x -> val k = (x as? KtNamedFunction)?.funKeyword ?: (x as? KtProperty)?.valOrVarKeyword; if (k != null) out += Fix("Juntar override", listOf(e(k.startOffset, k.startOffset, "override "))) }
                "NOTHING_TO_OVERRIDE" -> Regex("\\boverride\\s+").find(el.getParentOfType<KtNamedDeclaration>(false)?.text ?: "")?.let { m -> val s = el.getParentOfType<KtNamedDeclaration>(false)!!.startOffset; out += Fix("Retirar override", listOf(e(s + m.range.first, s + m.range.last + 1, ""))) }
                "NO_RETURN_IN_FUNCTION_WITH_BLOCK_BODY" -> el.getParentOfType<KtNamedFunction>(false)?.let { x -> val r = x.bodyBlockExpression?.rBrace ?: return out; val ind = indent(f.text, x.startOffset); out += Fix("Juntar return", listOf(e(r.startOffset, r.startOffset, "    return " + default(bc[BindingContext.FUNCTION, x]?.returnType) + "\n$ind"))) }
                "OPT_IN_USAGE", "OPT_IN_USAGE_ERROR" -> {
                    val fq = (param(d, "a") as? FqName)?.asString() ?: return out
                    val x = el.parents.filterIsInstance<KtNamedFunction>().lastOrNull() ?: el.getParentOfType<KtClassOrObject>(false) ?: return out
                    val ind = indent(f.text, x.startOffset)
                    out += Fix("Juntar @OptIn(${fq.substringAfterLast('.')}::class)", listOfNotNull(importEdit(f, fq), e(x.startOffset, x.startOffset, "@OptIn(${fq.substringAfterLast('.')}::class)\n$ind")))
                }
                "COMPOSABLE_EXPECTED", "COMPOSABLE_INVOCATION" -> el.getParentOfType<KtNamedFunction>(false)?.let { x -> out += Fix("Juntar @Composable a ${x.name}", listOfNotNull(importEdit(f, "androidx.compose.runtime.Composable"), e(x.startOffset, x.startOffset, "@Composable\n" + indent(f.text, x.startOffset)))) }
            }
            return out
        }

        private fun unresolved(el: PsiElement, f: KtFile, d: Diagnostic, out: MutableList<Fix>) {
            if (d.factory.name.startsWith("DELEGATE")) {
                val v = el.getParentOfType<KtProperty>(false)?.isVar == true
                val es = listOfNotNull(importEdit(f, "androidx.compose.runtime.getValue"), if (v) importEdit(f, "androidx.compose.runtime.setValue") else null)
                if (es.isNotEmpty()) out += Fix("Importar getValue" + if (v) " e setValue" else "", es)
                return
            }
            val ref = el.getParentOfType<KtSimpleNameExpression>(false) ?: return
            val n = ref.getReferencedName()
            if (ref.getParentOfType<KtImportDirective>(false) != null) { val i = ref.getParentOfType<KtImportDirective>(false)!!; out += Fix("Apagar este import", listOf(e(i.startOffset, minOf(f.textLength, i.endOffset + 1), ""))); return }
            val recv = receiver(ref)
            if (recv != null) {
                val ty = bc.getType(recv) ?: (bc[BindingContext.QUALIFIER, recv] as? ClassQualifier)?.descriptor?.let { if (it.kind == ClassKind.OBJECT) it.defaultType else it.companionObjectDescriptor?.defaultType }
                val sup = supers(ty)
                out += imports(f, index.filter { it.name == n && it.receiver.isNotEmpty() && (it.receiver == "*" || it.receiver in sup) }.map { it.pkg + "." + n }.distinct().take(4))
                members(ty).map { it.name.asString() }.distinct().filter { near(it, n) }.take(3).forEach { s -> out += Fix("Mudar para $s", listOf(e(ref.startOffset, ref.endOffset, s))) }
                return
            }
            val call = (ref.parent as? KtCallExpression)?.takeIf { it.calleeExpression == ref }
            val callables = index.filter { it.name == n && it.receiver.isEmpty() && it.fn == (call != null) }.map { it.pkg + "." + n }
            val types = classes[n] ?: emptyList()
            out += imports(f, (if (n[0].isLowerCase() || call != null && callables.isNotEmpty()) callables + types else types + callables).distinct().sortedBy { rank(it) }.take(6))
            val sc = scope(ref)
            if (sc != null) sc.collectDescriptorsFiltered().map { it.name.asString() }.distinct().filter { near(it, n) }.take(3).forEach { s -> out += Fix("Mudar para $s", listOf(e(ref.startOffset, ref.endOffset, s))) }
            if (out.isEmpty() && ref.getParentOfType<KtTypeReference>(false) == null) {
                val fn = ref.parents.filterIsInstance<KtNamedFunction>().lastOrNull()
                if (call != null) {
                    val args = call.valueArguments.mapIndexed { i, a -> (a.getArgumentName()?.asName?.asString() ?: "p${i + 1}") + ": " + (bc.getType(a.getArgumentExpression() ?: return@mapIndexed "p: Any")?.let { t(it) }?.ifEmpty { "Any" } ?: "Any") }.joinToString(", ")
                    val comp = n[0].isUpperCase()
                    val at = (fn ?: ref.parents.filterIsInstance<KtDeclaration>().lastOrNull())?.endOffset ?: f.textLength
                    out += Fix(if (comp) "Criar @Composable $n" else "Criar função $n", listOf(e(at, at, "\n\n" + (if (comp) "@Composable\n" else "") + "fun $n($args) {\n}")))
                } else if (n[0].isLowerCase()) {
                    val st = ref.parents.firstOrNull { it.parent is KtBlockExpression }
                    if (st != null) out += Fix("Criar variável $n", listOf(e(st.startOffset, st.startOffset, "val $n = " + default(bc[BindingContext.EXPECTED_EXPRESSION_TYPE, ref]) + "\n" + indent(f.text, st.startOffset))))
                }
            }
        }

        private fun mismatch(el: PsiElement, d: Diagnostic, f: KtFile, out: MutableList<Fix>) {
            val x = el.getParentOfType<KtExpression>(false) ?: return
            val want = (param(d, "a") as? KotlinType) ?: (param(d, "b") as? KotlinType) ?: return
            val have = (param(d, "b") as? KotlinType)?.takeIf { d.factory.name.startsWith("TYPE_MISMATCH") } ?: bc.getType(x)
            val w = t(want).removeSuffix("?"); val h = t(have)
            val safe = x is KtConstantExpression || x is KtSimpleNameExpression || x is KtCallExpression || x is KtDotQualifiedExpression || x is KtStringTemplateExpression
            fun suffix(s: String) = listOf(if (safe) e(x.endOffset, x.endOffset, s) else e(x.startOffset, x.endOffset, "(${x.text})$s"))
            val num = setOf("Int", "Long", "Float", "Double", "Short", "Byte")
            when {
                x is KtConstantExpression && w == "Float" && h in setOf("Double", "Int") -> out += Fix("Usar ${x.text}f", suffix("f"))
                x is KtConstantExpression && w == "Double" && h == "Int" -> out += Fix("Usar ${x.text}.0", suffix(".0"))
                x is KtConstantExpression && w == "Long" && h == "Int" -> out += Fix("Usar ${x.text}L", suffix("L"))
                w == "String" && h.isNotEmpty() && !h.startsWith("String") -> out += Fix("Converter com toString()", suffix(".toString()"))
                w in num && h in num -> out += Fix("Converter com to$w()", suffix(".to$w()"))
                w in num && h == "String" -> { out += Fix("Converter com to$w()", suffix(".to$w()")); out += Fix("Converter com to${w}OrNull()", suffix(".to${w}OrNull() ?: 0" + when (w) { "Long" -> "L"; "Float" -> "f"; "Double" -> ".0"; else -> "" })) }
                w == "Dp" && h in num -> out += Fix("Usar .dp", suffix(".dp") + listOfNotNull(importEdit(f, "androidx.compose.ui.unit.dp")))
                w == "TextUnit" && h in num -> out += Fix("Usar .sp", suffix(".sp") + listOfNotNull(importEdit(f, "androidx.compose.ui.unit.sp")))
                h.endsWith("?") && h.removeSuffix("?") == w -> { out += Fix("Dar um valor alternativo com ?:", suffix(" ?: " + default(want))); out += Fix("Usar !!", suffix("!!")) }
            }
            val fn = (x.parent as? KtReturnExpression)?.getParentOfType<KtNamedFunction>(true) ?: (x.parent as? KtNamedFunction)
            val ref = fn?.typeReference ?: (x.parent as? KtProperty)?.typeReference
            if (ref != null && h.isNotEmpty() && ref.containingFile == f) out += Fix("Mudar o tipo declarado para $h", listOf(e(ref.startOffset, ref.endOffset, h)))
        }
        private fun default(ty: KotlinType?): String = when (val n = t(ty)) {
            "Int", "Short", "Byte" -> "0"; "Long" -> "0L"; "Float" -> "0f"; "Double" -> "0.0"; "Boolean" -> "false"; "String" -> "\"\""; "Modifier" -> "Modifier"; "Dp" -> "0.dp"
            else -> when { n.endsWith("?") -> "null"; n.startsWith("List<") -> "emptyList()"; n.startsWith("Map<") -> "emptyMap()"; n.startsWith("Set<") -> "emptySet()"; n.contains("->") && !n.startsWith("((") -> "{ }"; else -> "TODO()" }
        }
        private fun scope(x: PsiElement): LexicalScope? = this@Engine.scope(bc, x)
    }

    private fun indent(s: String, at: Int): String { val a = s.lastIndexOf('\n', at - 1) + 1; return s.substring(a, at).takeWhile { it == ' ' || it == '\t' } }
    /** Nomes parecidos: no máximo duas letras de diferença. */
    private fun near(a: String, b: String): Boolean {
        if (a == b || b.length < 3 || Math.abs(a.length - b.length) > 2) return false
        if (a.equals(b, true)) return true
        var p = IntArray(b.length + 1) { it }
        for (i in 1..a.length) { val c = IntArray(b.length + 1); c[0] = i; for (j in 1..b.length) c[j] = minOf(c[j - 1] + 1, p[j] + 1, p[j - 1] + if (a[i - 1].lowercaseChar() == b[j - 1].lowercaseChar()) 0 else 1); p = c }
        return p[b.length] <= if (b.length < 6) 1 else 2
    }
    private fun rank(fq: String) = PREFERRED.indexOfFirst { fq.startsWith(it) }.let { if (it < 0) PREFERRED.size else it } * 1000 + fq.length

    // ---- tipos e scopes ----

    private fun receiver(ref: KtSimpleNameExpression): KtExpression? {
        val x: KtExpression = (ref.parent as? KtCallExpression)?.takeIf { it.calleeExpression == ref } ?: ref
        val q = x.parent as? KtQualifiedExpression ?: return null
        return if (q.selectorExpression == x) q.receiverExpression else null
    }
    private fun scope(bc: BindingContext, x: PsiElement): LexicalScope? {
        var p: PsiElement? = x
        while (p != null && p !is KtFile) { if (p is KtElement) bc[BindingContext.LEXICAL_SCOPE, p]?.let { return it }; p = p.parent }
        return null
    }
    private fun fq(ty: KotlinType): String = ty.constructor.declarationDescriptor?.let { if (it is TypeParameterDescriptor) it.upperBounds.firstOrNull()?.let { b -> if (b.constructor.declarationDescriptor is TypeParameterDescriptor) "*" else fq(b) } ?: "*" else it.fqNameSafe.asString() }?.let { if (it == "kotlin.Any") "*" else it } ?: "*"
    private fun supers(ty: KotlinType?): Set<String> = if (ty == null || ErrorUtils.containsErrorType(ty) && ty.constructor.declarationDescriptor == null) emptySet() else (listOf(ty) + TypeUtils.getAllSupertypes(ty)).map { fq(it) }.toSet()
    private fun members(ty: KotlinType?): List<DeclarationDescriptor> = ty?.memberScope?.getContributedDescriptors(DescriptorKindFilter.ALL, MemberScope.ALL_NAME_FILTER)?.filter { visible(it) } ?: emptyList()
    private fun reachable(d: DeclarationDescriptor) = DescriptorToSourceUtils.descriptorToDeclaration(d) != null || visible(d)
    private fun visible(d: DeclarationDescriptor): Boolean {
        val v = (d as? DeclarationDescriptorWithVisibility)?.visibility ?: return true
        if (d is CallableMemberDescriptor && d.kind == CallableMemberDescriptor.Kind.SYNTHESIZED && d.name.asString().startsWith("component")) return false
        return v != DescriptorVisibilities.PRIVATE && v != DescriptorVisibilities.PRIVATE_TO_THIS && v != DescriptorVisibilities.INVISIBLE_FAKE && v != DescriptorVisibilities.PROTECTED && (v != DescriptorVisibilities.INTERNAL || DescriptorToSourceUtils.descriptorToDeclaration(d) != null)
    }

    // ---- índice das bibliotecas ----

    val classes: Map<String, List<String>> by lazy {
        val m = HashMap<String, MutableList<String>>()
        for (j in classpath) if (j.isFile) ZipFile(j).use { z ->
            for (e in z.entries()) {
                val n = e.name
                if (!n.endsWith(".class") || '$' in n || '-' in n || n.startsWith("META-INF") || n.startsWith("com/android/internal") || ".internal." in n.replace('/', '.')) continue
                val s = n.substringAfterLast('/').removeSuffix(".class")
                if (s.endsWith("Kt") && n.startsWith("androidx") || '_' in s || s == "R" || s.endsWith("Kt") && s != "Kt" || n.startsWith("kotlin/jvm/internal")) continue
                m.getOrPut(s) { ArrayList() }.add(n.removeSuffix(".class").replace('/', '.'))
            }
        }
        for (b in listOf("Int", "String", "Boolean", "Float", "Double", "Long", "Char", "Unit", "Any", "Nothing", "Array")) m[b] = arrayListOf("kotlin.$b")
        for (b in listOf("List", "Map", "Set", "MutableList", "MutableMap", "MutableSet", "Collection", "Iterable")) m.getOrPut(b) { ArrayList() }.add(0, "kotlin.collections.$b")
        m
    }

    val index: List<Callable> by lazy {
        val saved = indexFile?.takeIf { it.exists() }?.readLines()?.mapNotNull { Callable.of(it) }
        if (!saved.isNullOrEmpty()) return@lazy saved
        val dirs = HashSet<String>()
        for (j in classpath) if (j.isFile) ZipFile(j).use { z -> for (e in z.entries()) if (e.name.endsWith("Kt.class") && !e.name.contains("/internal/")) dirs.add(e.name.substringBeforeLast('/', "").replace('/', '.')) }
        val module = analyze(listOf(psi.createFile("vazio.kt", "")), emptyList()).container.get<ModuleDescriptor>()
        val out = ArrayList<Callable>()
        for (p in dirs.sorted()) {
            if (p.startsWith("kotlin.reflect") || p.startsWith("kotlin.coroutines.intrinsics")) continue
            val s = module.getPackage(FqName(p)).memberScope
            for (d in s.getContributedDescriptors(DescriptorKindFilter.CALLABLES, MemberScope.ALL_NAME_FILTER)) {
                if (d !is CallableMemberDescriptor || d.visibility != DescriptorVisibilities.PUBLIC || d.annotations.hasAnnotation(FqName("kotlin.Deprecated"))) continue
                try { out.add(Callable(d.name.asString(), p, d.extensionReceiverParameter?.let { fq(it.type) } ?: "", tail(d), t(d.returnType), d is FunctionDescriptor, insert(d))) } catch (_: Exception) { }
            }
        }
        val l = out.distinctBy { listOf(it.name, it.pkg, it.receiver, it.params) }
        try { indexFile?.writeText(l.joinToString("\n") { it.row() }) } catch (_: java.io.IOException) { }
        l
    }

    // ---- sugestões ----

    private fun tail(d: DeclarationDescriptor): String = (d as? FunctionDescriptor)?.let { params(it) }?.joinToString(", ", "(", ")") ?: ""
    private fun params(d: CallableDescriptor): List<String> = names(d).zip(d.valueParameters) { n, p -> n + ": " + t(p.type) + if (p.declaresDefaultValue()) " = …" else "" }
    private fun isFunction(ty: KotlinType) = ty.constructor.declarationDescriptor?.fqNameSafe?.asString()?.let { it.startsWith("kotlin.Function") || it.startsWith("kotlin.coroutines.SuspendFunction") } == true

    private fun insert(d: DeclarationDescriptor): String {
        val n = d.name.asString()
        if (d !is FunctionDescriptor) return "$n|"
        val name = if (d is ConstructorDescriptor) d.constructedClass.name.asString() else n
        val ps = d.valueParameters
        val last = ps.lastOrNull()
        if (ps.isEmpty()) return "$name()|"
        if (last != null && isFunction(last.type) && ps.dropLast(1).all { it.declaresDefaultValue() }) return if (d.returnType?.isUnit() == true && name[0].isUpperCase()) "$name {\n    |\n}" else "$name { | }"
        return "$name(|)"
    }

    private class Item(val label: String, val kind: String, val tail: String, val type: String, val insert: String, val import: String?, val rank: Int)

    private fun item(d: DeclarationDescriptor, rank: Int, import: String? = null): Item? {
        val n = d.name.asString()
        if (n.startsWith("<") || n == DUMMY || n.startsWith(DUMMY)) return null
        return when (d) {
            is FunctionDescriptor -> Item(n, if (d.annotations.hasAnnotation(FqName("androidx.compose.runtime.Composable"))) "composable" else if (d.extensionReceiverParameter != null) "ext" else "fun", tail(d), t(d.returnType), insert(d), import, rank)
            is ValueParameterDescriptor -> Item(n, "param", "", t(d.type), "$n|", import, rank)
            is VariableDescriptor -> Item(n, if (d.containingDeclaration is FunctionDescriptor) "var" else "prop", "", t(d.type), "$n|", import, rank)
            is ClassDescriptor -> {
                val k = d.unsubstitutedPrimaryConstructor ?: d.constructors.firstOrNull()
                val call = d.kind == ClassKind.CLASS && d.modality != Modality.ABSTRACT && d.modality != Modality.SEALED && k != null
                Item(n, when (d.kind) { ClassKind.INTERFACE -> "interface"; ClassKind.OBJECT -> "object"; ClassKind.ENUM_ENTRY -> "enum"; else -> "class" }, if (call) tail(k!!) else "", "", if (call) "$n(|)" else "$n|", import, rank)
            }
            is TypeAliasDescriptor -> Item(n, "class", "", "", "$n|", import, rank)
            else -> null
        }
    }

    fun complete(path: String, text0: String, at: Int): Map<String, Any?> {
        val first = completeIn(path, text0, at)
        if ((first["items"] as List<*>).isNotEmpty()) return first
        // `Color.` sem o import de Color: tenta com ele e junta-o à sugestão escolhida
        val name = Regex("(?:^|[^\\w.])([A-Z]\\w*)\\.\\w*$").find(text0.substring(maxOf(0, at - 200), at))?.groupValues?.get(1) ?: return first
        val fq = classes[name]?.minByOrNull { rank(it) } ?: return first
        val pk = Regex("(?m)^package [\\w.]+").find(text0)
        val ins = if (pk != null) "; import $fq" else "import $fq; "
        val where = pk?.range?.last?.plus(1) ?: 0
        val r = completeIn(path, text0.substring(0, where) + ins + text0.substring(where), at + ins.length)
        @Suppress("UNCHECKED_CAST")
        return mapOf("items" to (r["items"] as List<Map<String, Any?>>).map { if (it["import"] == null) it + ("import" to fq) else it })
    }

    private fun completeIn(path: String, text0: String, at: Int): Map<String, Any?> {
        val text = text0.replace("\r\n", "\n")
        val a = wordStart(text, at)
        val pre = text.substring(a, at)
        if (pre.firstOrNull()?.isDigit() == true) return mapOf("items" to emptyList<Any>())
        val p = prepare(path, text, at)
        val f = p.file; val r = p.result; val bc = r.context
        val leaf = p.leaf ?: return mapOf("items" to emptyList<Any>())
        val out = ArrayList<Item>()
        val over = Regex("\\boverride\\s+(?:(?:suspend\\s+)?(?:fun|val|var)\\s+)?$").find(text.substring(text.lastIndexOf('\n', a - 1) + 1, a))
        val ref = leaf.getParentOfType<KtSimpleNameExpression>(false)
        val recv = ref?.let { receiver(it) }
        val type = leaf.getParentOfType<KtUserType>(false)
        when {
            over != null -> overrides(bc, leaf, over.value.trim(), indent(text, a), out)
            leaf.getParentOfType<KtImportDirective>(false) != null -> importing(r, leaf.getParentOfType<KtImportDirective>(false)!!, out)
            type != null && type.qualifier == null -> {
                scope(bc, leaf)?.collectDescriptorsFiltered(DescriptorKindFilter.CLASSIFIERS)?.forEach { d -> item(d, 1)?.let { out.add(plain(it)) } }
                importable(pre, f, true, out)
            }
            recv != null || type?.qualifier != null -> {
                val q = recv?.let { bc[BindingContext.QUALIFIER, it] }
                val ty = recv?.let { smart(bc, it) ?: bc.getType(it) }
                when {
                    q is PackageQualifier -> q.descriptor.memberScope.getContributedDescriptors().forEach { d -> item(d, 2)?.let { out.add(it) } }
                    q is ClassQualifier -> {
                        val c = q.descriptor
                        (c.staticScope.getContributedDescriptors() + c.unsubstitutedInnerClassesScope.getContributedDescriptors()).filter { visible(it) }.forEach { d -> item(d, if (d is ClassDescriptor && d.kind == ClassKind.ENUM_ENTRY) 0 else 1)?.let { out.add(it) } }
                        c.companionObjectDescriptor?.let { dot(bc, leaf, it.defaultType, f, pre, out) }
                        if (c.kind == ClassKind.OBJECT) dot(bc, leaf, c.defaultType, f, pre, out)
                    }
                    ty != null -> dot(bc, leaf, ty, f, pre, out)
                }
            }
            ref != null || leaf.parent is PsiErrorElement || leaf.parent is KtFile || leaf.parent is KtClassBody -> {
                val sc = scope(bc, leaf)
                named(bc, leaf, out)
                if (sc != null) {
                    sc.collectDescriptorsFiltered().forEach { d ->
                        if (d is CallableDescriptor && d.extensionReceiverParameter != null || !reachable(d)) return@forEach
                        val local = d is VariableDescriptor && d.containingDeclaration is FunctionDescriptor
                        val mine = DescriptorToSourceUtils.descriptorToDeclaration(d) != null
                        item(d, if (old(d)) 9 else if (local) 0 else if (mine) 2 else 4)?.let { out.add(it) }
                    }
                    for (i in sc.getImplicitReceiversHierarchy()) {
                        members(i.type).forEach { d -> item(d, 2)?.let { out.add(it) } }
                        val s = supers(i.type)
                        sc.collectDescriptorsFiltered(DescriptorKindFilter.CALLABLES).forEach { d -> if (d is CallableDescriptor && d.extensionReceiverParameter?.let { x -> fq(x.type) in s } == true) item(d, 3)?.let { out.add(it) } }
                    }
                }
                importable(pre, f, false, out)
            }
        }
        val want = ref?.let { bc[BindingContext.EXPECTED_EXPRESSION_TYPE, it] }?.let { t(it).removeSuffix("?") }?.takeIf { it.isNotEmpty() && it != "Any" && it != "Unit" }
        val list = out.mapNotNull { i -> match(i.label, pre)?.let { m -> Triple(m, i.rank * 2 - if (want != null && i.type.removeSuffix("?") == want) 5 else 0, i) } }
            .sortedWith(compareBy({ it.first }, { it.second }, { it.third.import?.let { x -> rank(x) } ?: 0 }, { it.third.label.length }, { it.third.label })).map { it.third }
            .distinctBy { listOf(it.label, it.tail, it.import ?: "") }.take(60)
        return mapOf("items" to list.map { mapOf("label" to it.label, "kind" to it.kind, "tail" to it.tail, "type" to it.type, "insert" to it.insert, "import" to it.import) })
    }

    private fun plain(i: Item) = Item(i.label, i.kind, "", i.type, i.label + "|", i.import, i.rank)

    private fun match(l: String, p: String): Int? = when {
        p.isEmpty() || l.startsWith(p) -> 0
        l.startsWith(p, true) -> 1
        p.length > 1 && hump(l, p) -> 2
        p.length > 2 && l.contains(p, true) -> 3
        else -> null
    }
    private fun hump(l: String, p: String): Boolean { var i = 0; for ((k, c) in l.withIndex()) if (i < p.length && c.equals(p[i], true) && (k == 0 || c.isUpperCase() || i > 0 && l[k - 1].equals(p[i - 1], true))) i++; return i == p.length }

    private fun old(d: DeclarationDescriptor) = d.annotations.hasAnnotation(FqName("kotlin.Deprecated"))
    private fun smart(bc: BindingContext, x: KtExpression): KotlinType? = bc[BindingContext.SMARTCAST, x]?.defaultType

    private fun dot(bc: BindingContext, leaf: PsiElement, ty: KotlinType, f: KtFile, pre: String, out: MutableList<Item>) {
        members(ty).forEach { d -> item(d, if (d is CallableMemberDescriptor && d.kind != CallableMemberDescriptor.Kind.FAKE_OVERRIDE) 0 else if (d.name.asString() in OBJECT) 6 else 1)?.let { out.add(it) } }
        val s = supers(ty)
        scope(bc, leaf)?.collectDescriptorsFiltered(DescriptorKindFilter.CALLABLES)?.forEach { d -> if (d is CallableDescriptor && reachable(d) && d.extensionReceiverParameter?.let { x -> fq(x.type).let { it == "*" || it in s } } == true) item(d, if (old(d)) 9 else if (fq(d.extensionReceiverParameter!!.type) == "*") 4 else 2)?.let { out.add(it) } }
        val have = out.mapTo(HashSet()) { it.label + it.tail }
        for (c in index) if (c.receiver.isNotEmpty() && c.receiver != "*" && c.receiver in s && match(c.name, pre) != null && c.name + c.params !in have && !imported(f, c.pkg, c.name)) out.add(Item(c.name, "ext", c.params, c.type, c.insert, c.pkg + "." + c.name, 3))
    }
    private fun imported(f: KtFile, pkg: String, n: String) = f.packageFqName.asString() == pkg || pkg in DEFAULTS || f.importDirectives.any { it.importedFqName?.asString() == if (it.isAllUnder) pkg else "$pkg.$n" }

    private fun importable(pre: String, f: KtFile, typesOnly: Boolean, out: MutableList<Item>) {
        if (pre.isEmpty()) return
        for ((n, l) in classes) if (match(n, pre) != null) for (fq in l) {
            val p = fq.substringBeforeLast('.', "")
            if (imported(f, p, n)) continue
            out.add(Item(n, "class", "", p, if (typesOnly || n.endsWith("Defaults") || n in NOT_CALLED) "$n|" else "$n|", fq, 6))
        }
        if (!typesOnly) for (c in index) if (c.receiver.isEmpty() && match(c.name, pre) != null && !imported(f, c.pkg, c.name)) out.add(Item(c.name, if (c.name[0].isUpperCase() && c.type == "Unit") "composable" else if (c.fn) "fun" else "prop", c.params, c.type, c.insert, c.pkg + "." + c.name, 5))
    }

    private fun importing(r: Result, i: KtImportDirective, out: MutableList<Item>) {
        val p = i.importedFqName?.asString()?.substringBeforeLast('.', "") ?: ""
        val m = r.container.get<ModuleDescriptor>()
        m.getSubPackagesOf(FqName(p)) { true }.forEach { out.add(Item(it.shortName().asString(), "package", "", "", it.shortName().asString() + ".|", null, 2)) }
        if (p.isNotEmpty()) m.getPackage(FqName(p)).memberScope.getContributedDescriptors().filter { visible(it) }.forEach { d -> item(d, 1)?.let { x -> out.add(plain(x)) } }
    }

    /** `nome = ` para os parâmetros que ainda faltam na chamada. */
    private fun named(bc: BindingContext, leaf: PsiElement, out: MutableList<Item>) {
        val arg = leaf.getParentOfType<KtValueArgument>(false) ?: return
        if (arg.isNamed() || arg.getArgumentExpression()?.text != leaf.text) return
        val call = arg.getStrictParentOfType<KtCallElement>() ?: return
        val done = call.valueArguments.mapNotNull { it.getArgumentName()?.asName?.asString() }.toSet()
        val seen = HashSet<String>()
        val l = candidates(bc, call)
        // ainda por importar: os nomes vêm do índice, para não sumirem da lista
        if (l.isEmpty() && call.parent !is KtQualifiedExpression) (call.calleeExpression as? KtSimpleNameExpression)?.getReferencedName()?.let { n -> index.filter { it.name == n && it.fn && it.receiver.isEmpty() } }?.flatMap { Signatures.split(it.params) }
            ?.forEach { if (it.name !in done && seen.add(it.name)) out.add(Item(it.name + " =", "arg", "", it.type, it.name + " = |", null, NAMED)) }
        for (d in l) if (d.hasStableParameterNames()) for (p in d.valueParameters) if (p.name.asString() !in done && seen.add(p.name.asString())) out.add(Item(p.name.asString() + " =", "arg", "", t(p.type), p.name.asString() + " = |", null, NAMED))
    }
    private fun candidates(bc: BindingContext, call: KtCallElement): List<CallableDescriptor> {
        call.getResolvedCall(bc)?.resultingDescriptor?.takeIf { !ErrorUtils.isError(it) }?.let { return listOf(it) }
        val n = call.calleeExpression as? KtSimpleNameExpression ?: return emptyList()
        return bc[BindingContext.AMBIGUOUS_REFERENCE_TARGET, n]?.filterIsInstance<CallableDescriptor>() ?: emptyList()
    }

    private fun override(d: CallableMemberDescriptor, ind: String): String {
        val vis = if (d.visibility == DescriptorVisibilities.PROTECTED) "protected " else ""
        if (d is PropertyDescriptor) return "override ${if (d.isVar) "var" else "val"} ${d.name}: ${t(d.type)}" + (if (d.isVar) " = TODO()" else "\n$ind    get() = TODO()") + "|"
        d as FunctionDescriptor
        val ns = names(d).map { if (it in RESERVED) "`$it`" else it }
        val ps = ns.zip(d.valueParameters) { n, p -> n + ": " + t(p.type).replace("!", "") }.joinToString(", ")
        val rt = d.returnType?.takeIf { !it.isUnit() }?.let { ": " + t(it).replace("!", "") } ?: ""
        val call = "super.${d.name}(" + ns.joinToString(", ") + ")"
        val body = if (d.modality == Modality.ABSTRACT) "TODO()" else if (rt.isEmpty()) call else "return $call"
        return "${vis.replace("protected ", "")}override ${if (d.isSuspend) "suspend " else ""}fun ${d.name}($ps)$rt {\n$ind    $body|\n$ind}"
    }
    private fun overrides(bc: BindingContext, leaf: PsiElement, typed: String, ind: String, out: MutableList<Item>) {
        val k = leaf.getParentOfType<KtClassOrObject>(false) ?: return
        val c = bc[BindingContext.CLASS, k] ?: return
        val kw = typed.removePrefix("override").trim()
        for (d in c.unsubstitutedMemberScope.getContributedDescriptors()) {
            if (d !is CallableMemberDescriptor || d.kind == CallableMemberDescriptor.Kind.DECLARATION || d.modality == Modality.FINAL || d.visibility == DescriptorVisibilities.PRIVATE || d.visibility == DescriptorVisibilities.INVISIBLE_FAKE) continue
            if (kw.isNotEmpty() && (kw.endsWith("fun")) != (d is FunctionDescriptor)) continue
            val s = override(d, "").removePrefix("override ").let { x -> if (kw.isNotEmpty()) x.removePrefix("suspend ").removePrefix("fun ").removePrefix("val ").removePrefix("var ") else x }
            out.add(Item(d.name.asString(), if (d is FunctionDescriptor) "fun" else "prop", tail(d), t(d.returnType), s, null, if (d.modality == Modality.ABSTRACT) 0 else if (d.name.asString().startsWith("on")) 1 else 2))
        }
    }

    // ---- informação no cursor ----

    private fun wordAt(f: KtFile, at: Int): PsiElement? {
        val leaf = f.findElementAt(at.coerceAtMost(maxOf(0, f.textLength - 1))) ?: return null
        return if (at > 0 && !(leaf.text.firstOrNull()?.isJavaIdentifierStart() ?: false)) f.findElementAt(at - 1) ?: leaf else leaf
    }
    /** O que a palavra quer dizer: a função chamada, a classe ou a própria declaração. */
    private fun target(bc: BindingContext, word: PsiElement): DeclarationDescriptor? {
        word.getParentOfType<KtSimpleNameExpression>(false)?.let { r ->
            bc[BindingContext.REFERENCE_TARGET, r]?.let { return it }
            // uma chamada incompleta ou com erros: serve a primeira versão da função
            bc[BindingContext.AMBIGUOUS_REFERENCE_TARGET, r]?.firstOrNull()?.let { return it }
        }
        return word.getParentOfType<KtNamedDeclaration>(false)?.takeIf { it.nameIdentifier == word }?.let { bc[BindingContext.DECLARATION_TO_DESCRIPTOR, it] }
    }
    private fun source(x: DeclarationDescriptor): PsiElement? = DescriptorToSourceUtils.getEffectiveReferencedDescriptors(x).firstNotNullOfOrNull { DescriptorToSourceUtils.descriptorToDeclaration(it) }
    /** Onde está declarado e a que pertence. */
    private fun place(x: DeclarationDescriptor, f: KtFile, path: String, out: MutableMap<String, Any?>) {
        out["owner"] = x.containingDeclaration?.fqNameSafe?.asString()
        val src = source(x)
        val p = src?.containingFile?.let { if (it == f) path else paths[it] }
        if (p != null && !p.startsWith("@")) { out["file"] = p; out["pos"] = ((src as? KtNamedDeclaration)?.nameIdentifier ?: src).startOffset }
    }

    fun info(path: String, text0: String, at: Int): Map<String, Any?> {
        val text = text0.replace("\r\n", "\n")
        val f = parse(path, text)
        val bc = around(path, f, at).context
        val out = HashMap<String, Any?>()
        val word = wordAt(f, at) ?: return out
        var d = target(bc, word)
        if (d is ConstructorDescriptor && !d.isPrimary) d = d.constructedClass
        d?.let { x ->
            val ns = (x as? CallableDescriptor)?.let { names(it) }
            out["signature"] = signature.render(x).let { s -> if (ns == null) s else Regex("\\bp(\\d+)(?=: )").replace(s) { m -> ns.getOrNull(m.groupValues[1].toInt()) ?: m.value } }
            place(x, f, path, out)
        }
        if (d == null) word.getParentOfType<KtExpression>(false)?.let { x -> bc.getType(x)?.let { out["signature"] = x.text.take(40) + ": " + t(it) } }
        out += arguments(bc, f, at, null)
        return out
    }

    /**
     * Os parâmetros da chamada à volta do cursor. Onde vai começar um argumento, faz logo a análise de que as sugestões
     * precisam: quando chega a primeira letra, já está pronta.
     */
    fun params(path: String, text0: String, at: Int): Map<String, Any?> {
        val text = text0.replace("\r\n", "\n")
        val a = wordStart(text, at)
        val before = text.substring(0, a).trimEnd().lastOrNull()
        val after = text.substring(at).trimStart(' ').firstOrNull()
        if (before != null && before in "(,=" && (after == null || after in "),\n")) { val p = prepare(path, text, at); return arguments(p.result.context, p.file, a, text.substring(a, at)) }
        val f = parse(path, text)
        return arguments(around(path, f, at).context, f, at, null)
    }

    private fun arguments(bc: BindingContext, f: KtFile, at: Int, word: String?): Map<String, Any?> {
        var p: PsiElement? = f.findElementAt(maxOf(0, at - 1))
        while (p != null && p !is KtFile) {
            if (p is KtLambdaExpression) break
            if (p is KtValueArgumentList && at > p.startOffset && (p.rightParenthesis == null || at <= p.rightParenthesis!!.startOffset)) {
                val list = p
                val all = (p.parent as? KtCallElement)?.let { candidates(bc, it) } ?: break
                // entre várias, a primeira que ainda tem lugar para este argumento
                val n = list.arguments.count { it.endOffset < at }
                val c = all.firstOrNull { it.valueParameters.size > n } ?: all.firstOrNull() ?: break
                if (c.valueParameters.isEmpty()) break
                val named = list.arguments.firstOrNull { at in it.startOffset..it.endOffset }?.getArgumentName()?.asName?.asString()?.let { if (it == DUMMY) word else it }
                val i = if (named != null) c.valueParameters.indexOfFirst { it.name.asString() == named } else n
                // todas as versões que a chamada ainda pode ser, para mostrar os parâmetros em falta
                return mapOf("params" to params(c), "active" to i, "named" to c.hasStableParameterNames(), "versions" to all.filter { it.hasStableParameterNames() }.map { params(it) })
            }
            p = p.parent
        }
        return emptyMap()
    }

    // ---- documentação ----

    /** A documentação do que está em [at]: assinatura legível, comentário em Markdown e onde está declarado. */
    fun doc(path: String, text0: String, at: Int): Map<String, Any?> {
        val f = parse(path, text0.replace("\r\n", "\n"))
        val word = wordAt(f, at) ?: return emptyMap()
        val x = target(around(path, f, at).context, word)?.takeIf { !ErrorUtils.isError(it) } ?: return emptyMap()
        val out = HashMap<String, Any?>()
        out["name"] = word.text; out["head"] = head(x); out["function"] = x is FunctionDescriptor
        place(if (x is ConstructorDescriptor) x.constructedClass else x, f, path, out)
        val d = written(x)
        out["doc"] = d
        // a biblioteca veio sem código-fonte: a app pode ir buscá-lo
        if (d == null && "file" !in out) library(x)?.takeIf { !sources(it).exists() }?.let { out["fetch"] = it.at }
        return out
    }

    /** A declaração como se escreveria, um parâmetro por linha quando são muitos. */
    private fun head(x: DeclarationDescriptor): String {
        if (x !is FunctionDescriptor) return signature.render(x)
        val composable = x.annotations.hasAnnotation(FqName("androidx.compose.runtime.Composable"))
        val recv = x.extensionReceiverParameter?.let { t(it.type).let { r -> if ("->" in r) "($r)." else "$r." } } ?: ""
        val types = x.typeParameters.filter { x !is ConstructorDescriptor }.takeIf { it.isNotEmpty() }?.joinToString(", ", "<", "> ") { p -> p.name.asString() + (p.upperBounds.singleOrNull()?.let { b -> t(b) }?.takeIf { it != "Any?" }?.let { " : $it" } ?: "") } ?: ""
        val start = if (x is ConstructorDescriptor) "class " + x.constructedClass.name else (if (x.isSuspend) "suspend " else "") + (if (x.isInfix) "infix " else "") + "fun " + types + recv + x.name
        val end = if (x is ConstructorDescriptor || x.returnType?.isUnit() != false) "" else ": " + t(x.returnType)
        val ps = params(x)
        val one = start + ps.joinToString(", ", "(", ")") + end
        return (if (composable) "@Composable\n" else "") + if (ps.size < 2 || one.length <= 44) one else start + ps.joinToString(",\n    ", "(\n    ", "\n)") + end
    }

    /** O comentário da declaração ou, se não tiver, o da que ela substitui. */
    private fun written(x: DeclarationDescriptor): String? {
        if (x is ConstructorDescriptor) return comment(x) ?: written(x.constructedClass)
        if (x is org.jetbrains.kotlin.synthetic.SyntheticJavaPropertyDescriptor) return written(x.getMethod)
        if (x is CallableDescriptor) return origins(x).firstNotNullOfOrNull { comment(it) }
        return comment(x)
    }
    private fun comment(x: DeclarationDescriptor): String? {
        val src = source(x)
        if (src != null) {
            val own = ((src as? KtDeclaration)?.docComment ?: (src as? org.jetbrains.kotlin.com.intellij.psi.PsiJavaDocumentedElement)?.docComment)?.text?.let { Docs.clean(it) }?.let { if (src is KtDeclaration) it else Docs.fromJava(it) }?.takeIf { it.isNotEmpty() }
            // `class A(val nome: String)`: está no comentário da classe
            return own ?: if (x is VariableDescriptor) (x.containingDeclaration as? ClassDescriptor)?.let { comment(it) }?.let { Docs.property(it, x.name.asString()) } else null
        }
        val pkg = packageOf(x) ?: return null
        val lib = library(x)
        val rows = DocIndex.of(pkg).ifEmpty { lib?.let { l -> sources(l).takeIf { it.length() > 0 } }?.let { DocIndex.of(pkg, it, psi) } ?: return null }
        if (x is ClassifierDescriptor) return rows[within(x, pkg) + " "]?.maxByOrNull { it.doc.length }?.doc
        val owner = (x.containingDeclaration as? ClassDescriptor)?.let { within(it, pkg) } ?: ""
        val l = rows[owner + " " + if (x is ConstructorDescriptor) "<init>" else x.name.asString()].orEmpty()
        if (x !is FunctionDescriptor) return l.filter { it.kind == 'p' }.let { p -> p.firstOrNull { it.receiver == (x as? CallableDescriptor)?.let(::receiverBase) } ?: p.firstOrNull() }?.doc ?: rows["$owner "]?.firstNotNullOfOrNull { Docs.property(it.doc, x.name.asString()) }
        val want = names(x); val types = x.valueParameters.map { p -> DocRow.base(t(p.type)) }; val recv = receiverBase(x)
        return l.filter { it.kind == 'f' }.maxByOrNull { r ->
            val ns = r.params.map { it.substringBefore(':') }
            (if (ns == want) 100 else 0) + (if (ns.size == want.size) 30 else 0) + (if (r.receiver == recv) 50 else 0) + (if (ns.size == types.size) r.params.indices.count { same(r.params[it].substringAfter(':'), types[it]) } else 0)
        }?.doc
    }
    /** Os tipos simples de Java têm outro nome em Kotlin. */
    private fun same(java: String, kotlin: String) = java == kotlin || java.equals(kotlin, true) || java == "Object" && kotlin == "Any" || java == "Integer" && kotlin == "Int" || java.endsWith("[]") && kotlin.endsWith("Array")
    private fun receiverBase(x: CallableDescriptor) = x.extensionReceiverParameter?.let { DocRow.base(t(it.type)) } ?: ""
    private fun packageOf(x: DeclarationDescriptor) = x.parentsWithSelf().filterIsInstance<PackageFragmentDescriptor>().firstOrNull()?.fqName?.asString()
    private fun within(x: DeclarationDescriptor, pkg: String) = x.fqNameSafe.asString().let { if (pkg.isEmpty()) it else it.removePrefix("$pkg.") }

    /** As bibliotecas que o projeto acrescentou e as pastas que cada uma tem. */
    private val folders: List<Pair<Prepared, Set<String>>> by lazy { added.map { l -> l to l.jars.filter { it.isFile }.flatMapTo(HashSet()) { j -> ZipFile(j).use { z -> z.entries().asSequence().filter { it.name.endsWith(".class") }.map { it.name.substringBeforeLast('/', "") }.toList() } } } }
    private fun library(x: DeclarationDescriptor): Prepared? {
        val pkg = packageOf(x) ?: return null
        val here = folders.filter { pkg.replace('.', '/') in it.second }.map { it.first }
        if (here.size < 2) return here.firstOrNull()
        val top = x.parentsWithSelf().filterIsInstance<ClassDescriptor>().lastOrNull()?.name?.asString() ?: return here.first()
        return here.firstOrNull { l -> l.jars.any { j -> j.isFile && ZipFile(j).use { it.getEntry(pkg.replace('.', '/') + "/$top.class") != null } } } ?: here.first()
    }
    private fun sources(l: Prepared) = pt.forja.core.Libraries.sources(l)

    fun close() = Disposer.dispose(disposable)

    private companion object {
        val ALIAS = Regex(" /\\* = .*? \\*/")
        val INVENTED = Regex("p\\d+")
        val PRIMITIVES = mapOf("B" to "byte", "C" to "char", "D" to "double", "F" to "float", "I" to "int", "J" to "long", "S" to "short", "Z" to "boolean")
        val RESERVED = setOf("as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null", "object", "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while")
        val QUIET = setOf("UNUSED_PARAMETER", "UNUSED_ANONYMOUS_PARAMETER", "NEWER_VERSION_IN_SINCE_KOTLIN", "UNUSED_LAMBDA_EXPRESSION")
        val OBJECT = setOf("equals", "hashCode", "toString", "getClass", "notify", "notifyAll", "wait")
        val NOT_CALLED = setOf("Modifier", "Alignment", "Arrangement", "MaterialTheme", "Icons")
        val DEFAULTS = setOf("kotlin", "kotlin.annotation", "kotlin.collections", "kotlin.comparisons", "kotlin.io", "kotlin.ranges", "kotlin.sequences", "kotlin.text", "kotlin.jvm", "java.lang")
        val PREFERRED = listOf("androidx.compose.material3.", "androidx.compose.foundation.layout.", "androidx.compose.runtime.", "androidx.compose.ui.unit.", "androidx.compose.ui.graphics.Color", "androidx.compose.ui.Modifier", "androidx.compose.ui.", "androidx.compose.foundation.lazy.items", "androidx.compose.foundation.", "androidx.compose.", "androidx.", "android.", "kotlinx.", "kotlin.", "java.util.")
    }
}
