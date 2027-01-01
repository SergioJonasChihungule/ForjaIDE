package pt.forja.builder

import org.jetbrains.org.objectweb.asm.ClassReader
import org.jetbrains.org.objectweb.asm.ClassVisitor
import org.jetbrains.org.objectweb.asm.ClassWriter
import org.jetbrains.org.objectweb.asm.Opcodes
import java.io.File
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Files

/**
 * O compilador pergunta a `java.awt.EventQueue` se está no fio das janelas quando o KSP gera código em mais do que uma volta.
 * A resposta verdadeira carrega a parte gráfica do Java, que as ferramentas não trazem: esta cópia da classe responde logo que não.
 */
object DesktopGenerator {
    @JvmStatic fun main(args: Array<String>) {
        val b = Files.readAllBytes(FileSystems.getFileSystem(URI.create("jrt:/")).getPath("modules", "java.desktop", "java/awt/EventQueue.class"))
        val w = ClassWriter(0); var n = 0
        ClassReader(b).accept(object : ClassVisitor(Opcodes.ASM9, w) {
            override fun visitMethod(a: Int, name: String, d: String, s: String?, e: Array<out String>?) =
                if (name != "isDispatchThread" || d != "()Z") super.visitMethod(a, name, d, s, e)
                else { n++; super.visitMethod(a, name, d, s, e).apply { visitCode(); visitInsn(Opcodes.ICONST_0); visitInsn(Opcodes.IRETURN); visitMaxs(1, 1); visitEnd() }; null }
        }, 0)
        check(n == 1) { "java.awt.EventQueue mudou" }
        File(args[0], "java/awt/EventQueue.class").apply { parentFile.mkdirs() }.writeBytes(w.toByteArray())
    }
}
