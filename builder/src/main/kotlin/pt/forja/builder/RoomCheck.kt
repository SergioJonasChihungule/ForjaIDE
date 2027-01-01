package pt.forja.builder

import org.jetbrains.org.objectweb.asm.ClassReader
import org.jetbrains.org.objectweb.asm.ClassWriter
import org.jetbrains.org.objectweb.asm.Opcodes
import org.jetbrains.org.objectweb.asm.Type
import org.jetbrains.org.objectweb.asm.tree.ClassNode
import org.jetbrains.org.objectweb.asm.tree.InsnNode
import org.jetbrains.org.objectweb.asm.tree.MethodInsnNode
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * O gerador do Room abre uma base de dados para verificar as consultas e falha por completo se a parte nativa do SQLite
 * não carregar. Num telemóvel onde isso aconteça, usa-se uma cópia do gerador que salta a verificação, como `@SkipQueryVerification`.
 */
object RoomCheck {
    fun prepare(processors: List<File>, work: File): List<File> {
        if (!File("/system/bin/linker64").exists()) return processors
        val sqlite = processors.firstOrNull { it.name.startsWith("sqlite-jdbc") } ?: return processors
        val room = processors.firstOrNull { it.name.startsWith("room-compiler-") && "processing" !in it.name } ?: return processors
        val error = load(sqlite, work) ?: return processors
        println("AVISO: as consultas do Room não são verificadas ao compilar neste telemóvel ($error). Um erro no SQL só aparece ao correr a app.")
        val to = File(work, "room-sem-verificar.jar"); skip(room, to)
        return processors.map { if (it == room) to else it }
    }

    /** Devolve o motivo se não carregar. */
    private fun load(jar: File, work: File): String? {
        val so = File(work, "sqlite-prova.so")
        return try {
            val arch = System.getProperty("os.arch").let { if (it == "amd64") "x86_64" else it }
            ZipFile(jar).use { z -> val e = z.getEntry("org/sqlite/native/Linux-Android/$arch/libsqlitejdbc.so") ?: return "sem versão para $arch"; z.getInputStream(e).use { i -> so.outputStream().use { i.copyTo(it) } } }
            System.load(so.path); null
        } catch (e: UnsatisfiedLinkError) { (e.message ?: "$e").replace(so.path, "sqlite").trim(':', ' ') } finally { so.delete() }
    }

    fun skip(from: File, to: File) {
        var n = 0
        ZipFile(from).use { z -> ZipOutputStream(to.outputStream().buffered()).use { o ->
            for (e in z.entries()) {
                if (e.isDirectory) continue
                var b = z.getInputStream(e).use { it.readBytes() }
                if (e.name == "$VERIFIER.class" || e.name == "$VERIFIER\$Companion.class") { change(b)?.let { b = it; n++ } }
                o.putNextEntry(ZipEntry(e.name)); o.write(b); o.closeEntry()
            }
        } }
        if (n != 2) wrong("Esta versão do Room não gera código neste telemóvel. Usa a 2.6.1 ou compila no GitHub.")
    }
    private fun change(b: ByteArray): ByteArray? {
        val c = ClassNode(); ClassReader(b).accept(c, 0); var done = false
        for (m in c.methods) {
            // além do carregador, o início da classe regista o controlador no DriverManager; cada chamada dá lugar ao valor vazio do seu tipo
            if (m.name == "<clinit>") for (i in m.instructions.toArray()) if (i is MethodInsnNode && i.opcode == Opcodes.INVOKESTATIC && (i.owner.startsWith("org/sqlite/") || i.owner == "java/sql/DriverManager" || i.owner == "kotlin/jvm/internal/Intrinsics")) {
                Type.getArgumentTypes(i.desc).reversed().forEach { m.instructions.insertBefore(i, InsnNode(if (it.size == 2) Opcodes.POP2 else Opcodes.POP)) }
                when (Type.getReturnType(i.desc).sort) {
                    Type.VOID -> m.instructions.remove(i)
                    Type.OBJECT, Type.ARRAY -> m.instructions.set(i, InsnNode(Opcodes.ACONST_NULL))
                    else -> m.instructions.set(i, InsnNode(Opcodes.ICONST_0))
                }
                done = true
            }
            if (m.name == "create" && m.desc.endsWith("L$VERIFIER;") && m.access and Opcodes.ACC_STATIC == 0) {
                m.instructions.clear(); m.tryCatchBlocks.clear(); m.localVariables?.clear(); m.instructions.add(InsnNode(Opcodes.ACONST_NULL)); m.instructions.add(InsnNode(Opcodes.ARETURN)); done = true
            }
        }
        return if (done) ClassWriter(ClassWriter.COMPUTE_MAXS).also { c.accept(it) }.toByteArray() else null
    }
    private const val VERIFIER = "androidx/room/verifier/DatabaseVerifier"
}
