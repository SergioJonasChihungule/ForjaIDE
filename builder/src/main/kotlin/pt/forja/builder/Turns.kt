package pt.forja.builder

/** Um pedido da app. [key] diz que análise precisa: pedidos com a mesma partilham-na. */
class Ask(val op: String, val key: Any?, val body: Map<String, Any?>) { @Volatile var canceled = false }

/**
 * A ordem dos pedidos. Quem escreve não espera: uma sugestão interrompe a verificação de erros, que a app volta a pedir,
 * e substitui as sugestões que já não servem. Os pedidos saem sempre pela ordem de chegada, mesmo os cancelados,
 * porque trazem as mudanças dos ficheiros.
 */
class Turns {
    private val queue = ArrayDeque<Ask>()
    @Volatile private var running: Ask? = null
    private val lock = Object()

    fun add(a: Ask) = synchronized(lock) {
        queue.forEach { if (gives(it, a)) it.canceled = true }
        running?.let { if (gives(it, a) && (it.op == "check" || it.key != a.key)) it.canceled = true }
        queue.addLast(a); lock.notifyAll()
    }
    /** Espera pelo pedido seguinte. */
    fun next(): Ask = synchronized(lock) {
        running = null
        while (queue.isEmpty()) lock.wait()
        queue.removeFirst().also { running = it }
    }
    /** O pedido em curso já não interessa? */
    fun stale() = running?.canceled == true

    private fun gives(old: Ask, new: Ask) = when (old.op) {
        "check" -> new.op != "warm"
        "complete" -> new.op == "complete"
        "params" -> new.op == "params" || new.op == "complete"
        // tocou-se noutro nome ou voltou-se a escrever
        "doc" -> new.op == "doc" || new.op == "complete"
        else -> false // ir à definição e preparar o índice são pedidos de quem espera por eles
    }
}
