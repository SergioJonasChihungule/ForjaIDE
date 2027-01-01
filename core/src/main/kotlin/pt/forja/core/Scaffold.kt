package pt.forja.core

/** O equivalente a New > … no Android Studio: ficheiros prontos a compilar, só com as bibliotecas que a Forja já traz. */
object Scaffold {
    /** [suffix] é o que se acrescenta ao nome escrito, tanto no ficheiro como na classe. */
    enum class Kind(val title: String, val about: String, val suggestion: String, val suffix: String = "") {
        SCREEN("Ecrã", "Scaffold com barra de título e @Preview", "Perfil", "Screen"),
        SCREEN_VM("Ecrã com ViewModel", "Estado, ViewModel e ecrã em dois ficheiros", "Perfil", "Screen"),
        LIST("Lista com pesquisa", "LazyColumn com filtro e aviso de lista vazia", "Contactos", "Screen"),
        FORM("Formulário", "Campos com validação e botão de enviar", "Registo", "Screen"),
        COMPONENT("Componente", "Um @Composable reutilizável com modifier", "Cartao"),
        DIALOG("Diálogo", "AlertDialog de confirmação", "Apagar", "Dialog"),
        ACTIVITY("Activity", "Nova Activity com Compose, já declarada no manifesto", "Detalhe", "Activity"),
        VIEWMODEL("ViewModel", "StateFlow privado e público", "Perfil", "ViewModel"),
        RESULT("Resultado de carregamento", "A carregar, pronto ou erro, e o ecrã de cada caso", "Estado"),
        DATA("Classe de dados", "data class com id", "Produto"),
        CLASS("Classe", "class vazia", "Exemplo"),
        INTERFACE("Interface", "interface vazia", "Exemplo"),
        OBJECT("Object", "Uma só instância, para constantes e funções de apoio", "Formatos"),
        ENUM("Enum", "Lista fechada de valores com etiqueta", "Categoria"),
        SEALED("Sealed interface", "Casos fechados, cada um com os seus dados", "Evento"),
        REPOSITORY("Repositório", "Interface e versão em memória, com Flow", "Produto", "Repository"),
        EXTENSIONS("Funções de extensão", "Funções que se juntam a um tipo existente", "Texto", "Extensions"),
        NAVIGATION("Navegação", "NavHost com dois destinos e passagem de argumento", "App", "Navigation"),
        COLORS("Cores", "Paleta com nomes, para usar no tema", "Marca", "Colors"),
        TYPOGRAPHY("Tipografia", "Tamanhos e pesos da letra para o MaterialTheme", "App", "Typography"),
        SHAPES("Formas", "Cantos arredondados para o MaterialTheme", "App", "Shapes"),
        SERVICE("Serviço", "Service já declarado no manifesto", "Sincronizar", "Service"),
        RECEIVER("Recetor de avisos", "BroadcastReceiver já declarado no manifesto", "Alarme", "Receiver")
    }
    class Made(val files: Map<String, String>, val open: String)

    /** Pasta do pacote principal, tirada do `namespace` ou, à falta dele, de um ficheiro Kotlin. */
    fun folder(files: Map<String, String>): String? {
        val ns = AppConfig.namespace(files)?.replace('.', '/')
        val dirs = files.keys.filter { it.endsWith(".kt") && "src/main/" in it }.map { it.substringBeforeLast('/') }
        return dirs.filter { ns != null && ("$it/").contains("/$ns/") }.minByOrNull { it.length } ?: dirs.minByOrNull { it.length }
    }
    fun packageOf(folder: String): String = Regex("src/\\w+/(?:java|kotlin)/(.+)").find(folder)?.groupValues?.get(1)?.replace('/', '.') ?: ""

    /** Nome e pacote do tema do projeto, para as pré-visualizações saírem com as cores certas. */
    private fun theme(files: Map<String, String>): Pair<String, String>? = files.entries.filter { it.key.endsWith(".kt") && "src/main/" in it.key }.firstNotNullOfOrNull { (_, s) ->
        Regex("(?m)^fun\\s+(\\w*Theme)\\s*\\(").find(s)?.let { it.groupValues[1] to (Regex("(?m)^package\\s+([\\w.]+)").find(s)?.groupValues?.get(1) ?: "") }
    }

    /** [sub] é um subpacote opcional, como `ui.perfil`. */
    fun make(files: Map<String, String>, kind: Kind, name: String, sub: String): Made {
        require(sub.isEmpty() || Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*").matches(sub) && sub.split('.').none { it in Lexer.KEYWORDS }) { "Subpacote inválido. Usa minúsculas, como ui.perfil" }
        return makeIn(files, kind, name, requireNotNull(folder(files)) { "Não encontrei código Kotlin em app/src/main" } + if (sub.isEmpty()) "" else "/" + sub.replace('.', '/'))
    }

    /** O `data class` com este nome, para um repositório guardar o tipo certo: nome e import (nulo se for do mesmo pacote). */
    private fun entity(files: Map<String, String>, name: String, pkg: String): Pair<String, String?>? = files.entries.filter { it.key.endsWith(".kt") && "src/main/" in it.key }.firstNotNullOfOrNull { (_, s) ->
        if (!Regex("(?m)^data class ${Regex.escape(name)}\\b").containsMatchIn(s)) null
        else (Regex("(?m)^package\\s+([\\w.]+)").find(s)?.groupValues?.get(1) ?: "").let { name to if (it == pkg || it.isEmpty()) null else "$it.$name" }
    }

    /** O mesmo que [make], numa pasta escolhida. */
    fun makeIn(files: Map<String, String>, kind: Kind, name: String, dir: String): Made {
        require(Regex("[A-Z][A-Za-z0-9]*").matches(name)) { "O nome começa por maiúscula e só tem letras sem acentos e números" }
        require(name + kind.suffix !in KNOWN) { "$name${kind.suffix} já é um nome do Android ou do Compose. Escolhe outro" }
        val pkg = packageOf(dir)
        val (th, thPkg) = theme(files) ?: ("MaterialTheme" to "androidx.compose.material3")
        val item = if (kind == Kind.REPOSITORY) entity(files, name, pkg) else null
        val out = LinkedHashMap<String, String>()
        fun kt(file: String, body: String) {
            val path = "$dir/$file.kt"
            require(path !in files) { "Já existe $file.kt nesta pasta" }
            val code = body.trimIndent().replace("@N@", name).replace("@n@", name.replaceFirstChar { it.lowercase() }).replace("@T@", th).replace("@E@", item?.first ?: "String").replace("@TITLE@", name.replace(Regex("(?<=[a-z])(?=[A-Z])"), " "))
            out[path] = (if (pkg.isEmpty()) "" else "package $pkg\n\n") + imports(code, listOfNotNull(if (pkg == thPkg || thPkg.isEmpty()) null else "$thPkg.$th", item?.second)) + code + "\n"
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
            Kind.CLASS -> kt(name, "class @N@ {\n}")
            Kind.INTERFACE -> kt(name, "interface @N@ {\n}")
            Kind.OBJECT -> kt(name, "object @N@ {\n}")
            Kind.ENUM -> kt(name, ENUM)
            Kind.SEALED -> kt(name, SEALED)
            Kind.REPOSITORY -> kt("${name}Repository", REPOSITORY)
            Kind.EXTENSIONS -> kt("${name}Extensions", EXTENSIONS)
            Kind.NAVIGATION -> { require(hasNavigation(files)) { "Falta a biblioteca androidx.navigation:navigation-compose em app/build.gradle.kts" }; kt("${name}Navigation", NAVIGATION) }
            Kind.COLORS -> kt("${name}Colors", COLORS)
            Kind.TYPOGRAPHY -> kt("${name}Typography", TYPOGRAPHY)
            Kind.SHAPES -> kt("${name}Shapes", SHAPES)
            Kind.ACTIVITY, Kind.SERVICE, Kind.RECEIVER -> {
                val tag = when (kind) { Kind.ACTIVITY -> "activity"; Kind.SERVICE -> "service"; else -> "receiver" }
                kt(name + kind.suffix, when (kind) { Kind.ACTIVITY -> if (usesCompose(files)) ACTIVITY else PLAIN_ACTIVITY; Kind.SERVICE -> SERVICE; else -> RECEIVER })
                val path = if ("src/main/" in dir) dir.substringBefore("src/main/") + "src/main/AndroidManifest.xml" else AppConfig.MANIFEST
                val m = requireNotNull(files[path]) { "Falta $path" }
                val end = m.lastIndexOf("</application>")
                require(end >= 0) { "O manifesto não tem </application>" }
                val at = Editing.lineStart(m, end).let { if (m.substring(it, end).isBlank()) it else end }
                // sem pacote, o ponto inicial faria o Android procurar a classe no pacote principal
                out[path] = m.substring(0, at) + "        <$tag\n            android:name=\"${if (pkg.isEmpty()) "" else "$pkg."}$name${kind.suffix}\"\n            android:exported=\"false\" />\n" + m.substring(at)
            }
        }
        return Made(out, out.keys.last { it.endsWith(".kt") })
    }

    /** Um projeto de Kotlin puro não tem as bibliotecas que estes modelos usam. Sem o ficheiro do Gradle não se sabe, e propõe-se tudo. */
    private val NEEDS_COMPOSE = setOf(Kind.SCREEN, Kind.SCREEN_VM, Kind.LIST, Kind.FORM, Kind.COMPONENT, Kind.DIALOG, Kind.VIEWMODEL, Kind.RESULT, Kind.REPOSITORY, Kind.NAVIGATION, Kind.COLORS, Kind.TYPOGRAPHY, Kind.SHAPES)
    fun usesCompose(files: Map<String, String>) = files[AppConfig.GRADLE]?.let { Regex("(?m)^(?!\\s*//).*(plugin\\.compose|androidx\\.compose|compose\\s*=\\s*true)").containsMatchIn(it) } != false
    /** Os tipos que se podem criar neste projeto e ficam a compilar. */
    fun able(files: Map<String, String>): List<Kind> { val c = usesCompose(files); val android = !Console.isConsole(files); return Kind.entries.filter { (android || it != Kind.ACTIVITY && it != Kind.SERVICE && it != Kind.RECEIVER) && (c || it !in NEEDS_COMPOSE) && (it != Kind.NAVIGATION || hasNavigation(files)) } }

    fun hasNavigation(files: Map<String, String>) = files[AppConfig.GRADLE]?.contains("navigation-compose") == true

    private val KNOWN: Map<String, String> = (
        "android.os.Bundle android.os.IBinder android.app.Activity android.widget.TextView android.app.Service android.util.Log android.content.BroadcastReceiver android.content.Context android.content.Intent androidx.activity.ComponentActivity androidx.activity.compose.setContent androidx.activity.enableEdgeToEdge androidx.lifecycle.ViewModel androidx.lifecycle.viewModelScope androidx.lifecycle.viewmodel.compose.viewModel " +
            "kotlinx.coroutines.flow.Flow kotlinx.coroutines.flow.MutableStateFlow kotlinx.coroutines.flow.StateFlow kotlinx.coroutines.flow.asStateFlow kotlinx.coroutines.flow.update kotlinx.coroutines.launch " +
            "Arrangement Box Column Row Spacer PaddingValues fillMaxSize fillMaxWidth padding".split(' ').joinToString(" ") { if ('.' in it) it else "androidx.compose.foundation.layout.$it" } +
            " androidx.compose.foundation.lazy.LazyColumn androidx.compose.foundation.lazy.items androidx.compose.foundation.text.KeyboardOptions androidx.compose.ui.text.input.KeyboardType androidx.compose.material.icons.Icons androidx.compose.material.icons.filled.Search " +
            "AlertDialog Button Card CircularProgressIndicator ExperimentalMaterial3Api HorizontalDivider Icon ListItem MaterialTheme OutlinedTextField Scaffold Shapes Text TextButton TopAppBar Typography".split(' ').joinToString(" ") { "androidx.compose.material3.$it" } +
            " Composable getValue setValue mutableStateOf remember collectAsState".split(' ').filter { it.isNotEmpty() }.joinToString("") { " androidx.compose.runtime.$it" } +
            " androidx.compose.runtime.saveable.rememberSaveable androidx.compose.ui.Alignment androidx.compose.ui.Modifier androidx.compose.ui.tooling.preview.Preview androidx.compose.ui.unit.dp androidx.compose.ui.unit.sp androidx.compose.ui.graphics.Color androidx.compose.ui.text.TextStyle androidx.compose.ui.text.font.FontWeight androidx.compose.foundation.shape.RoundedCornerShape " +
            "androidx.navigation.NavHostController androidx.navigation.compose.NavHost androidx.navigation.compose.composable androidx.navigation.compose.rememberNavController"
        ).split(' ').filter { it.isNotEmpty() }.associateBy { it.substringAfterLast('.') }

    private fun imports(code: String, own: List<String>): String {
        val k = Lexer.lex(code)
        val used = k.mapNotNull { if (it.type == T.IDENT) it.text else if (it.type == T.ANNOTATION) it.text.drop(1) else null }.toMutableSet()
        if ("by" in used) { used.add("getValue"); if (k.any { it.text == "var" }) used.add("setValue") }
        val l = used.mapNotNull { KNOWN[it] }.toMutableSet()
        l += own.filter { it.substringAfterLast('.') in used }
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
    private const val ENUM = """
        enum class @N@(val label: String) {
            FIRST("Primeiro"),
            SECOND("Segundo")
        }
    """
    private const val SEALED = """
        sealed interface @N@ {
            data object Empty : @N@
            data class Selected(val id: Long) : @N@
        }
    """
    private const val REPOSITORY = """
        interface @N@Repository {
            val items: Flow<List<@E@>>
            suspend fun add(item: @E@)
            suspend fun remove(item: @E@)
        }

        /** Guarda só em memória: troca por uma base de dados ou pela rede sem mexer nos ecrãs. */
        class InMemory@N@Repository : @N@Repository {
            private val _items = MutableStateFlow(emptyList<@E@>())
            override val items: Flow<List<@E@>> = _items.asStateFlow()

            override suspend fun add(item: @E@) {
                _items.update { it + item }
            }

            override suspend fun remove(item: @E@) {
                _items.update { it - item }
            }
        }
    """
    private const val EXTENSIONS = """
        /** Exemplo: "  olá  ".to@N@() */
        fun String.to@N@(): String = trim().replaceFirstChar { it.uppercase() }
    """
    private const val NAVIGATION = """
        @Composable
        fun @N@Navigation(modifier: Modifier = Modifier, navController: NavHostController = rememberNavController()) {
            NavHost(navController = navController, startDestination = "inicio", modifier = modifier) {
                composable("inicio") {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Início", style = MaterialTheme.typography.headlineSmall)
                        Button(onClick = { navController.navigate("detalhe/1") }) { Text("Abrir detalhe") }
                    }
                }
                composable("detalhe/{id}") { entry ->
                    val id = entry.arguments?.getString("id").orEmpty()
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Detalhe $D{id}", style = MaterialTheme.typography.headlineSmall)
                        TextButton(onClick = { navController.popBackStack() }) { Text("Voltar") }
                    }
                }
            }
        }
    """
    private const val COLORS = """
        object @N@Colors {
            val Primary = Color(0xFF474FB8)
            val OnPrimary = Color(0xFFFFFFFF)
            val Background = Color(0xFFFBF8FF)
            val OnBackground = Color(0xFF1B1B21)
        }
    """
    private const val TYPOGRAPHY = """
        /** Passa-a ao tema: MaterialTheme(typography = @N@Typography). */
        val @N@Typography = Typography(
            headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
            titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
            bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp)
        )
    """
    private const val SHAPES = """
        /** Passa-as ao tema: MaterialTheme(shapes = @N@Shapes). */
        val @N@Shapes = Shapes(
            small = RoundedCornerShape(8.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(28.dp)
        )
    """
    private const val SERVICE = """
        class @N@Service : Service() {
            /** Corre no fio principal: passa o trabalho demorado para uma corrotina. */
            override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
                Log.d("@N@Service", "Arrancou")
                stopSelf(startId)
                return START_NOT_STICKY
            }

            override fun onBind(intent: Intent?): IBinder? = null
        }
    """
    private const val RECEIVER = """
        class @N@Receiver : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                Log.d("@N@Receiver", "Recebido: $D{intent.action}")
            }
        }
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
    private const val PLAIN_ACTIVITY = """
        class @N@Activity : Activity() {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                val id = intent.getStringExtra(EXTRA_ID).orEmpty()
                val label = TextView(this)
                label.text = "@TITLE@ $D{id}"
                label.textSize = 20f
                // Para não ficar por baixo da barra de estado
                label.fitsSystemWindows = true
                setContentView(label)
            }

            companion object {
                private const val EXTRA_ID = "id"

                /** Abre com context.startActivity(@N@Activity.intent(context, "1")). */
                fun intent(context: Context, id: String): Intent = Intent(context, @N@Activity::class.java).putExtra(EXTRA_ID, id)
            }
        }
    """
}
