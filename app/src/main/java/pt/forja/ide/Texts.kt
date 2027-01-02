package pt.forja.ide

/**
 * Os textos da Forja estão em `res/values/strings.xml` (português, o original) e nas pastas `values-pt`, `values-pt-rBR` e `values-en`.
 * Serve dentro e fora de um `@Composable`. Ao mudar a língua do telemóvel, o Android recria o ecrã e os textos voltam a ser pedidos:
 * por isso um enum ou uma lista guardam o identificador (`R.string.x`) e não o texto.
 */
fun tr(text: Int, vararg values: Any?): String = ForjaApp.self.run { if (values.isEmpty()) getString(text) else getString(text, *values) }
