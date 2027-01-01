package pt.forja.core

/**
 * O que a notificação diz em cada estado da compilação. Aqui só se escolhe o texto, para se poder testar sem Android;
 * quem a mostra é o `BuildService` da app.
 */
data class BuildNotice(
    val stage: Stage, val title: String, val text: String,
    /** O que se vê com a notificação aberta. */
    val lines: List<String> = emptyList(),
    /** De 0 a 100, ou -1 quando já não há nada a avançar. */
    val progress: Int = -1
) {
    /** [CONFIRM] está à espera da pessoa: o Android não deixa abrir o instalador com a Forja fora do ecrã. */
    enum class Stage { BUILDING, INSTALLING, CONFIRM, DONE, FAILED }

    companion object {
        private const val SHOWN = 4

        fun building(project: String, status: String, progress: Float) = BuildNotice(Stage.BUILDING, "A compilar $project", status, progress = percent(progress))
        fun installing(project: String, progress: Float) = BuildNotice(Stage.INSTALLING, "A instalar $project", "O APK está pronto", progress = percent(progress))
        fun confirm(project: String, text: String) = BuildNotice(Stage.CONFIRM, "$project · Falta um passo", text)
        fun done(project: String, what: String, text: String) = BuildNotice(Stage.DONE, "$project · $what", text)

        /** Com erros no código, diz quantos são e onde; sem eles, o motivo em [status]. */
        fun failed(project: String, status: String, problems: List<Problem>): BuildNotice {
            val errors = problems.filter { it.severity == Severity.ERROR }
            val title = "$project · A compilação falhou"
            if (errors.isEmpty()) return BuildNotice(Stage.FAILED, title, short(status, 300).takeIf { it.isNotEmpty() && it != "A compilação falhou" } ?: "Toca para ver porquê")
            val lines = errors.take(SHOWN).map { where(it) + short(it.message, 120) } + if (errors.size > SHOWN) listOf("e mais ${errors.size - SHOWN}") else emptyList()
            return BuildNotice(Stage.FAILED, title, if (errors.size == 1) lines[0] else "${errors.size} erros. ${lines[0]}", lines)
        }

        private fun where(p: Problem) = if (p.file.isEmpty()) "" else p.file.substringAfterLast('/') + (if (p.line > 0) ":${p.line}" else "") + " "
        private fun short(s: String, max: Int): String = (s.lineSequence().firstOrNull { it.isNotBlank() } ?: "").trim().let { if (it.length > max) it.take(max - 1) + "…" else it }
        private fun percent(f: Float) = (f * 100).toInt().coerceIn(0, 100)
    }
}
