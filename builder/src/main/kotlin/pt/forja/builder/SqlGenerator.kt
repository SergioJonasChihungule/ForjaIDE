package pt.forja.builder

import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Paths

/** Copia os módulos `java.sql` e `java.transaction.xa` do Java que corre isto. O das ferramentas não os traz e o Room precisa deles para gerar código. */
object SqlGenerator {
    @JvmStatic fun main(args: Array<String>) {
        val fs = FileSystems.getFileSystem(URI.create("jrt:/")); val out = Paths.get(args[0]); var n = 0
        out.toFile().deleteRecursively()
        for (m in listOf("java.sql", "java.transaction.xa")) {
            val root = fs.getPath("modules", m)
            Files.walk(root).use { s -> s.filter { it.toString().endsWith(".class") && it.fileName.toString() != "module-info.class" }.forEach { p ->
                val b = Files.readAllBytes(p); val major = b[7].toInt() and 255
                check(major <= 61) { "Compila com o JDK 17: estas classes correm no Java 17 do telemóvel e não abrem as do JDK ${major - 44}" }
                val to = out.resolve(root.relativize(p).toString()); Files.createDirectories(to.parent); Files.write(to, b); n++
            } }
        }
        println("$n classes de java.sql")
    }
}
