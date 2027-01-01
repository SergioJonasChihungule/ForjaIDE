package pt.forja.builder

import pt.forja.core.Templates
import java.io.File

fun main(args: Array<String>) {
    val dir = File(args[0])
    dir.deleteRecursively(); dir.mkdirs()
    Templates.ALL.forEach { Templates.create(dir, it.id, "com.exemplo." + it.id, it.id) }
}
