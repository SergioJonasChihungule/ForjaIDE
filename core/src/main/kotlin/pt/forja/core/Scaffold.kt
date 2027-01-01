package pt.forja.core

/** O equivalente a New > … no Android Studio: ficheiros prontos a compilar, só com as bibliotecas que a Forja já traz. */
object Scaffold {
    enum class Kind(val title: String, val about: String, val suggestion: String) {
        SCREEN("Ecrã", "Scaffold com barra de título e @Preview", "Perfil"),
        SCREEN_VM("Ecrã com ViewModel", "Estado, ViewModel e ecrã em dois ficheiros", "Perfil"),
        LIST("Lista com pesquisa", "LazyColumn com filtro e aviso de lista vazia", "Contactos"),
        FORM("Formulário", "Campos com validação e botão de enviar", "Registo"),
        COMPONENT("Componente", "Um @Composable reutilizável com modifier", "Cartao"),
        DIALOG("Diálogo", "AlertDialog de confirmação", "Apagar"),
        ACTIVITY("Activity", "Nova Activity com Compose, já declarada no manifesto", "Detalhe"),
        VIEWMODEL("ViewModel", "StateFlow privado e público", "Perfil"),
        RESULT("Resultado de carregamento", "A carregar, pronto ou erro, e o ecrã de cada caso", "Estado"),
        DATA("Classe de dados", "data class com id", "Produto")
    }
    class Made(val files: Map<String, String>, val open: String)

    /** Pasta do pacote principal, tirada do `namespace` ou, à falta dele, de um ficheiro Kotlin. */
    fun folder(files: Map<String, String>): String? {
        val ns = AppConfig.namespace(files)?.replace('.', '/')
        val dirs = files.keys.filter { it.endsWith(".kt") && "src/main/" in it }.map { it.substringBeforeLast('/') }
        return dirs.filter { ns != null && ("$it/").contains("/$ns/") }.minByOrNull { it.length } ?: dirs.minByOrNull { it.length }
    }
    fun packageOf(folder: String): String = Regex("src/main/(?:java|kotlin)/(.+)").find(folder)?.groupValues?.get(1)?.replace('/', '.') ?: ""

    /** Nome e pacote do tema do projeto, para as pré-visualizações saírem com as cores certas. */
    private fun theme(files: Map<String, String>): Pair<String, String>? = files.entries.filter { it.key.endsWith(".kt") && "src/main/" in it.key }.firstNotNullOfOrNull { (_, s) ->
        Regex("(?m)^fun\\s+(\\w*Theme)\\s*\\(").find(s)?.let { it.groupValues[1] to (Regex("(?m)^package\\s+([\\w.]+)").find(s)?.groupValues?.get(1) ?: "") }
    }

    /** [sub] é um subpacote opcional, como `ui.perfil`. */
    fun make(files: Map<String, String>, kind: Kind, name: String, sub: String): Made {
        require(Regex("[A-Z][A-Za-z0-9]*").matches(name)) { "O nome começa por maiúscula e só tem letras sem acentos e números" }
        require(sub.isEmpty() || Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*").matches(sub) && sub.split('.').none { it in Lexer.KEYWORDS }) { "Subpacote inválido. Usa minúsculas, como ui.perfil" }
        val dir = requireNotNull(folder(files)) { "Não encontrei código Kotlin em app/src/main" } + if (sub.isEmpty()) "" else "/" + sub.replace('.', '/')
        val pkg = packageOf(dir)
        val (th, thPkg) = theme(files) ?: ("MaterialTheme" to "androidx.compose.material3")
        val out = LinkedHashMap<String, String>()
        fun kt(file: String, body: String) {
            val path = "$dir/$file.kt"
            require(path !in files) { "Já existe $file.kt nesta pasta" }
            val code = body.trimIndent().replace("@N@", name).replace("@n@", name.replaceFirstChar { it.lowercase() }).replace("@T@", th).replace("@TITLE@", name.replace(Regex("(?<=[a-z])(?=[A-Z])"), " "))
            out[path] = (if (pkg.isEmpty()) "" else "package $pkg\n\n") + imports(code, if (pkg == thPkg) null else if (thPkg.isEmpty()) null else th to "$thPkg.$th") + code + "\n"
        }
        when (kind) {
            Kind.SCREEN -> kt("${name}Screen", SCREEN)
            Kind.SCREEN_VM -> { kt("${name}ViewModel", VM); kt("${name}Screen", SCREEN_VM) }
            Kind.LIST -> kt("${name}Screen", LIST)
            Kind.FORM -> kt("${name}Screen", FORM)
            Kind.COMPONENT -> kt(name, COMPONENT)
            Kind.DIALOG -> kt("${name}Dialog", DIALOG)
            Kind.VIEWMODEL -> kt("${name}ViewModel", VM)
            Kind.RESULT -> kt(name, RESULT)
            Kind.DATA -> kt(name, DATA)
            Kind.ACTIVITY -> {
                kt("${name}Activity", ACTIVITY)
                val m = requireNotNull(files[AppConfig.MANIFEST]) { "Falta ${AppConfig.MANIFEST}" }
                val end = m.lastIndexOf("</application>")
                require(end >= 0) { "O manifesto não tem </application>" }
                val at = Editing.lineStart(m, end).let { if (m.substring(it, end).isBlank()) it else end }
                out[AppConfig.MANIFEST] = m.substring(0, at) + "        <activity\n            android:name=\"$pkg.${name}Activity\"\n            android:exported=\"false\" />\n" + m.substring(at)
            }
        }
        return Made(out, out.keys.last { it.endsWith(".kt") })
    }

    private val KNOWN: Map<String, String> = (
        "android.os.Bundle android.content.Context android.content.Intent androidx.activity.ComponentActivity androidx.activity.compose.setContent androidx.activity.enableEdgeToEdge androidx.lifecycle.ViewModel androidx.lifecycle.viewModelScope androidx.lifecycle.viewmodel.compose.viewModel " +
            "kotlinx.coroutines.flow.MutableStateFlow kotlinx.coroutines.flow.StateFlow kotlinx.coroutines.flow.asStateFlow kotlinx.coroutines.flow.update kotlinx.coroutines.launch " +
            "Arrangement Box Column Row Spacer PaddingValues fillMaxSize fillMaxWidth padding".split(' ').joinToString(" ") { if ('.' in it) it else "androidx.compose.foundation.layout.$it" } +
            " androidx.compose.foundation.lazy.LazyColumn androidx.compose.foundation.lazy.items androidx.compose.foundation.text.KeyboardOptions androidx.compose.ui.text.input.KeyboardType androidx.compose.material.icons.Icons androidx.compose.material.icons.filled.Search " +
            "AlertDialog Button Card CircularProgressIndicator ExperimentalMaterial3Api HorizontalDivider Icon ListItem MaterialTheme OutlinedTextField Scaffold Text TextButton TopAppBar".split(' ').joinToString(" ") { "androidx.compose.material3.$it" } +
            " Composable getValue setValue mutableStateOf remember collectAsState".split(' ').filter { it.isNotEmpty() }.joinToString("") { " androidx.compose.runtime.$it" } +
            " androidx.compose.runtime.saveable.rememberSaveable androidx.compose.ui.Alignment androidx.compose.ui.Modifier androidx.compose.ui.tooling.preview.Preview androidx.compose.ui.unit.dp"
        ).split(' ').filter { it.isNotEmpty() }.associateBy { it.substringAfterLast('.') }

    private fun imports(code: String, theme: Pair<String, String>?): String {
        val k = Lexer.lex(code)
        val used = k.mapNotNull { if (it.type == T.IDENT) it.text else if (it.type == T.ANNOTATION) it.text.drop(1) else null }.toMutableSet()
        if ("by" in used) { used.add("getValue"); if (k.any { it.text == "var" }) used.add("setValue") }
        val l = used.mapNotNull { KNOWN[it] }.toMutableSet()
        if (theme != null && theme.first in used) l.add(theme.second)
        return if (l.isEmpty()) "" else l.sorted().joinToString("\n", postfix = "\n\n") { "import $it" }
    }

    private const val D = "\$"
    private const val PREVIEW = """
        @Preview(showBackground = true)
        @Composable
        private fun @N@Preview() {
            @T@ {
"""
    private const val SCREEN = """
        @OptIn(ExperimentalMaterial3Api::class)
        @Composable
        fun @N@Screen(modifier: Modifier = Modifier) {
            Scaffold(
                modifier = modifier,
                topBar = { TopAppBar(title = { Text("@TITLE@") }) }
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Conteúdo de @TITLE@", style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
$PREVIEW                @N@Screen()
            }
        }
    """
    private const val VM = """
        data class @N@UiState(
            val loading: Boolean = false,
            val items: List<String> = emptyList()
        )

        class @N@ViewModel : ViewModel() {
            private val _state = MutableStateFlow(@N@UiState())
            val state: StateFlow<@N@UiState> = _state.asStateFlow()

            fun add(item: String) {
                if (item.isNotBlank()) _state.update { it.copy(items = it.items + item.trim()) }
            }

            fun clear() {
                _state.update { it.copy(items = emptyList()) }
            }
        }
    """
    private const val SCREEN_VM = """
        @Composable
        fun @N@Screen(viewModel: @N@ViewModel = viewModel()) {
            val state by viewModel.state.collectAsState()
            @N@Content(state = state, onAdd = viewModel::add, onClear = viewModel::clear)
        }

        /** Sem ViewModel, para se poder pré-visualizar com qualquer estado. */
        @OptIn(ExperimentalMaterial3Api::class)
        @Composable
        private fun @N@Content(state: @N@UiState, onAdd: (String) -> Unit, onClear: () -> Unit) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text("@TITLE@") },
                        actions = { TextButton(onClick = onClear) { Text("Limpar") } }
                    )
                }
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(onClick = { onAdd("Elemento $D{state.items.size + 1}") }) { Text("Adicionar") }
                    if (state.loading) CircularProgressIndicator()
                    state.items.forEach { Text(it) }
                }
            }
        }
$PREVIEW                @N@Content(state = @N@UiState(items = listOf("Um", "Dois")), onAdd = {}, onClear = {})
            }
        }
    """
    private const val LIST = """
        @Composable
        fun @N@Screen(items: List<String>, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
            var query by rememberSaveable { mutableStateOf("") }
            val shown = remember(items, query) { items.filter { it.contains(query.trim(), ignoreCase = true) } }
            Column(modifier = modifier.fillMaxSize()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    singleLine = true,
                    placeholder = { Text("Procurar") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
                )
                if (shown.isEmpty()) {
                    Text("Nada encontrado", modifier = Modifier.padding(16.dp))
                }
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(shown, key = { it }) { item ->
                        Card(
                            onClick = { onOpen(item) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        ) {
                            Text(item, modifier = Modifier.padding(16.dp))
                        }
                    }
                }
            }
        }
$PREVIEW                @N@Screen(items = listOf("Ana", "Bruno", "Carla"), onOpen = {})
            }
        }
    """
    private const val FORM = """
        @Composable
        fun @N@Screen(onSubmit: (name: String, email: String) -> Unit, modifier: Modifier = Modifier) {
            var name by rememberSaveable { mutableStateOf("") }
            var email by rememberSaveable { mutableStateOf("") }
            var tried by rememberSaveable { mutableStateOf(false) }
            val nameOk = name.isNotBlank()
            val emailOk = Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+").matches(email.trim())
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("@TITLE@", style = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Nome") },
                    singleLine = true,
                    isError = tried && !nameOk,
                    supportingText = { if (tried && !nameOk) Text("Escreve o nome") }
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Email") },
                    singleLine = true,
                    isError = tried && !emailOk,
                    supportingText = { if (tried && !emailOk) Text("O email não está completo") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                )
                Button(
                    onClick = {
                        tried = true
                        if (nameOk && emailOk) onSubmit(name.trim(), email.trim())
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Enviar") }
            }
        }
$PREVIEW                @N@Screen(onSubmit = { _, _ -> })
            }
        }
    """
    private const val COMPONENT = """
        @Composable
        fun @N@(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit = {}) {
            Card(modifier = modifier) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    content()
                }
            }
        }
$PREVIEW                @N@(title = "@TITLE@") { Text("Conteúdo") }
            }
        }
    """
    private const val DIALOG = """
        @Composable
        fun @N@Dialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("@TITLE@") },
                text = { Text("Queres mesmo continuar?") },
                confirmButton = { TextButton(onClick = onConfirm) { Text("Continuar") } },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
            )
        }
$PREVIEW                @N@Dialog(onConfirm = {}, onDismiss = {})
            }
        }
    """
    private const val RESULT = """
        sealed interface @N@<out T> {
            data object Loading : @N@<Nothing>
            data class Ready<T>(val data: T) : @N@<T>
            data class Failed(val message: String) : @N@<Nothing>
        }

        /** Mostra o progresso, o erro com nova tentativa, ou o conteúdo. */
        @Composable
        fun <T> @N@View(state: @N@<T>, onRetry: () -> Unit, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
            when (state) {
                is @N@.Loading -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                is @N@.Ready -> content(state.data)
                is @N@.Failed -> Column(
                    modifier = modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(state.message, color = MaterialTheme.colorScheme.error)
                    Button(onClick = onRetry) { Text("Tentar de novo") }
                }
            }
        }
    """
    private const val DATA = """
        data class @N@(
            val id: Long,
            val name: String,
            val description: String = ""
        )
    """
    private const val ACTIVITY = """
        class @N@Activity : ComponentActivity() {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                enableEdgeToEdge()
                val id = intent.getStringExtra(EXTRA_ID).orEmpty()
                setContent {
                    @T@ {
                        Scaffold { padding ->
                            Text("@TITLE@ $D{id}", modifier = Modifier.padding(padding).padding(16.dp))
                        }
                    }
                }
            }

            companion object {
                private const val EXTRA_ID = "id"

                /** Abre com context.startActivity(@N@Activity.intent(context, "1")). */
                fun intent(context: Context, id: String): Intent = Intent(context, @N@Activity::class.java).putExtra(EXTRA_ID, id)
            }
        }
    """
}
