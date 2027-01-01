package pt.forja.core

/** Erro de uma app lido do logcat ou colado, com as linhas ligadas aos ficheiros do projeto. */
class StackTrace(val causes: List<Cause>) {
    class Frame(val text: String, val file: String?, val line: Int)
    class Cause(val type: String, val message: String, val frames: List<Frame>) { val simple get() = type.substringAfterLast('.').substringAfterLast('$') }

    /** A última causa é a que deu origem às outras. */
    val root get() = causes.last()
    /** O sítio mais provável do erro: a linha do projeto mais perto da origem. */
    val culprit: Frame? = causes.asReversed().firstNotNullOfOrNull { c -> c.frames.firstOrNull { it.file != null } }
    val hint: String? get() = causes.asReversed().firstNotNullOfOrNull { hintFor(it) }

    companion object {
        private val PREFIX = Regex("^(?:\\d\\d-\\d\\d\\s+[\\d:.]+\\s+\\d+\\s+\\d+\\s+[VDIWEF]\\s+[^:]*:\\s?|[VDIWEF]/[^(]*\\(\\s*\\d+\\):\\s?|E (?=\\s*(?:at |Caused by|[a-z]+\\.)))")
        private val FRAME = Regex("^\\s*at\\s+([\\w.$<>\\-]+)\\.([\\w$<>\\-]+)\\(([^:)]*)(?::(\\d+))?\\)")
        private val HEAD = Regex("^\\s*(?:Caused by:\\s+|Exception in thread \"[^\"]*\"\\s+)?((?:[a-z_][\\w]*\\.)+[A-Z][\\w$]*)(?::\\s?(.*))?$")

        /** Lê o último erro que houver em [text], ou nulo. */
        fun parse(text: String, files: Map<String, String>): StackTrace? {
            val byName = files.keys.filter { it.endsWith(".kt") || it.endsWith(".java") }.groupBy { it.substringAfterLast('/') }
            fun locate(cls: String, file: String): String? {
                val l = byName[file] ?: return null
                val pkg = cls.substringBeforeLast('.', "")
                return l.firstOrNull { p -> Regex("(?m)^package\\s+([\\w.]+)").find(files[p]!!)?.groupValues?.get(1).orEmpty() == pkg }
            }
            val all = ArrayList<ArrayList<Cause>>()
            var type = ""; var msg = StringBuilder(); var frames = ArrayList<Frame>(); var open = false; var suppressed = false
            fun close() { if (open && frames.isNotEmpty()) all.last().add(Cause(type, msg.toString().trim(), frames)); open = false }
            for (raw in text.lines()) {
                val l = raw.replace(PREFIX, "")
                val f = FRAME.find(l)
                if (f != null) {
                    if (!open || suppressed) continue
                    val (cls, method, file, line) = f.destructured
                    frames.add(Frame("${cls.substringAfterLast('.')}.$method($file${if (line.isEmpty()) "" else ":$line"})", locate(cls.replace(Regex("\\$.*"), ""), file), line.toIntOrNull() ?: 0)); continue
                }
                if (l.trimStart().startsWith("Suppressed:")) { suppressed = true; continue }
                val caused = l.trimStart().startsWith("Caused by:")
                val h = HEAD.find(l)
                if (h != null && (caused || !open || frames.isNotEmpty())) {
                    close(); suppressed = false
                    if (!caused || all.isEmpty()) all.add(ArrayList())
                    type = h.groupValues[1]; msg = StringBuilder(h.groupValues[2]); frames = ArrayList(); open = true
                } else if (open && frames.isEmpty() && !l.trimStart().startsWith("...")) msg.append('\n').append(l.trim())
            }
            close()
            return all.lastOrNull { it.isNotEmpty() }?.let { StackTrace(it) }
        }

        private fun hintFor(c: Cause): String? {
            val m = c.message; val t = c.simple
            return when {
                t == "UninitializedPropertyAccessException" -> "Usaste uma variável lateinit antes de lhe dar valor."
                "infinity maximum height" in m || "infinity maximum width" in m -> "Há uma lista que desliza dentro de outra zona que também desliza, como uma LazyColumn dentro de uma Column com verticalScroll. Dá altura à lista ou põe tudo na LazyColumn."
                "was already used" in m && "Key" in m -> "Dois elementos da lista têm a mesma key. Usa um identificador único, como key = { it.id }."
                "CompositionLocal" in m && "not present" in m -> "Falta fornecer este CompositionLocal. Envolve o ecrã com o tema ou com CompositionLocalProvider."
                "You need to use a Theme.AppCompat" in m -> "O tema do manifesto não serve para AppCompatActivity. Usa ComponentActivity ou um tema AppCompat."
                "Cannot create an instance of class" in m -> "O ViewModel tem parâmetros no construtor. Cria-o com viewModel { MeuViewModel(...) } ou tira os parâmetros."
                "Navigation destination" in m && "cannot be found" in m -> "Navegaste para uma rota que não está no NavHost. Confirma o texto da rota."
                t == "NetworkOnMainThreadException" -> "Um pedido à rede correu no fio principal. Passa-o para withContext(Dispatchers.IO)."
                t == "CalledFromWrongThreadException" -> "O ecrã só pode ser mudado no fio principal. Usa withContext(Dispatchers.Main)."
                t == "ActivityNotFoundException" -> if ("explicit activity class" in m) "A Activity não está declarada no manifesto." else "Nenhuma app do telemóvel sabe abrir este pedido. Trata a exceção e avisa quem usa a app."
                t == "SecurityException" && "ermission" in m -> "Falta uma permissão. Declara-a em Estrutura do projeto e, se for o caso, pede-a enquanto a app corre."
                t == "NotFoundException" && "Resource" in m || "String resource ID" in m -> "Um número foi usado como identificador de recurso. Passa-o a texto com toString()."
                t == "NullPointerException" -> "Um valor era nulo. Procura !! nesta linha e troca por ?. ou por um valor alternativo com ?:."
                t == "IndexOutOfBoundsException" || t == "ArrayIndexOutOfBoundsException" -> "A posição não existe na lista. Usa getOrNull(i) ou confirma o tamanho antes."
                t == "NoSuchElementException" -> "A lista estava vazia ou nada correspondeu. Usa firstOrNull em vez de first."
                t == "ConcurrentModificationException" -> "A lista mudou enquanto era percorrida. Percorre uma cópia com toList() ou usa removeAll { }."
                t == "NumberFormatException" -> "O texto não é um número. Usa toIntOrNull() e trata o caso nulo."
                t == "ClassCastException" -> "O valor não é do tipo esperado. Usa as? e trata o caso nulo."
                t == "JSONException" -> "O JSON não tem o que o código espera. Confirma o nome do campo e usa optString ou isNull."
                t == "UnknownHostException" -> "Não há rede ou o endereço está errado. Confirma também a permissão INTERNET."
                t == "StackOverflowError" -> "Uma função chama-se a si própria sem parar."
                t == "OutOfMemoryError" -> "A app ficou sem memória. Costuma ser uma imagem demasiado grande."
                else -> null
            }
        }
    }
}
