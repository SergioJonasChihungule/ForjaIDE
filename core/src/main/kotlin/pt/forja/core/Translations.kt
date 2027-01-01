package pt.forja.core

/** Os textos da app noutras línguas, em `values-xx/strings.xml`. */
object Translations {
    class Row(val name: String, val base: String, val value: String?) {
        /** O que está errado nesta tradução, ou nulo. */
        val problem: String? get() = if (value == null) "Por traduzir" else if (marks(base) != marks(value)) "Os parâmetros ${marks(base).joinToString(" ").ifEmpty { "a mais" }} têm de ser os mesmos do original" else null
    }
    private val PATH = Regex("app/src/main/res/values-([a-z]{2,3}(?:-r[A-Z]{2})?)/strings\\.xml")
    private val ENTRY = Regex("<string\\s+([^>]*)>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
    private val NAME = Regex("name=\"([^\"]+)\"")

    fun path(code: String) = "app/src/main/res/values-$code/strings.xml"
    fun validCode(c: String) = Regex("[a-z]{2,3}(-r[A-Z]{2})?").matches(c)
    fun languages(files: Map<String, String>): List<String> = files.keys.mapNotNull { PATH.matchEntire(it)?.groupValues?.get(1) }.sorted()
    fun label(code: String): String = java.util.Locale.forLanguageTag(code.replace("-r", "-")).getDisplayName(java.util.Locale.forLanguageTag("pt")).replaceFirstChar { it.uppercase() }

    private fun entries(xml: String?): Map<String, String> = ENTRY.findAll(xml ?: "").filter { "translatable=\"false\"" !in it.groupValues[1] }.mapNotNull { m -> NAME.find(m.groupValues[1])?.let { it.groupValues[1] to m.groupValues[2].trim() } }.toMap()
    private fun marks(s: String) = Regex("%(?:\\d+\\$)?[\\d.,]*[a-zA-Z]").findAll(s.replace("%%", "")).map { it.value }.sorted().toList()

    /** Uma linha por cada texto original que se traduz. */
    fun rows(files: Map<String, String>, code: String): List<Row> { val t = entries(files[path(code)]); return entries(files[Resources.STRINGS]).map { (n, b) -> Row(n, b, t[n]) } }
    /** Traduções cujo original já não existe: o Android pode fechar a app ao procurá-las noutra língua. */
    fun orphans(files: Map<String, String>, code: String): List<String> { val b = entries(files[Resources.STRINGS]).keys; return entries(files[path(code)]).keys.filter { it !in b } }

    val COMMON = listOf("en", "pt", "pt-rBR", "es", "fr", "de", "it", "nl", "pl", "ru", "uk", "tr", "ar", "hi", "zh", "ja", "ko", "sw")
}
