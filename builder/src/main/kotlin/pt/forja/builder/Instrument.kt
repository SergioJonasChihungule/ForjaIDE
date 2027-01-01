package pt.forja.builder

import org.jetbrains.org.objectweb.asm.ClassReader
import org.jetbrains.org.objectweb.asm.ClassWriter
import org.jetbrains.org.objectweb.asm.Opcodes.*
import org.jetbrains.org.objectweb.asm.Type
import org.jetbrains.org.objectweb.asm.tree.*
import java.io.File
import java.util.zip.ZipFile

/**
 * Prepara as classes do projeto para parar em qualquer linha e para contar recomposições. Em cada linha fica
 * `if (Depurador.para(ficheiro, linha)) Depurador.parou(ficheiro, linha, nomes, valores)`.
 * [lines] tem os ficheiros do projeto, como `com/exemplo/Main.kt`, e quantas linhas cada um tem.
 */
class Instrument(private val lines: Map<String, Int>, private val classpath: List<File>) : AutoCloseable {
    private val zips by lazy { classpath.filter { it.isFile }.map { ZipFile(it) } }
    private val parents = HashMap<String, Pair<String?, Boolean>?>()
    private var own: File? = null
    override fun close() { if (classpath.isNotEmpty()) zips.forEach { it.close() } }

    /** Superclasse e se é uma interface, sem carregar a classe. */
    private fun parent(n: String): Pair<String?, Boolean>? = parents.getOrPut(n) {
        val b = own?.let { File(it, "$n.class") }?.takeIf { it.isFile }?.readBytes() ?: zips.firstNotNullOfOrNull { z -> z.getEntry("$n.class")?.let { e -> z.getInputStream(e).use { it.readBytes() } } }
        b?.let { ClassReader(it) }?.let { it.superName to (it.access and ACC_INTERFACE != 0) }
    }
    private fun chain(n: String) = generateSequence(n) { parent(it)?.first }.toList()

    fun all(from: File, to: File) {
        own = from
        to.deleteRecursively()
        from.walkTopDown().filter { it.isFile }.forEach { f ->
            val out = File(to, f.relativeTo(from).path); out.parentFile.mkdirs()
            val b = f.readBytes()
            out.writeBytes(if (f.extension == "class") try { change(b) ?: b } catch (_: org.jetbrains.org.objectweb.asm.MethodTooLargeException) { b } else b)
        }
    }

    fun change(bytes: ByteArray): ByteArray? {
        val c = ClassNode(); ClassReader(bytes).accept(c, ClassReader.SKIP_FRAMES)
        val file = c.name.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } + (c.sourceFile ?: return null)
        val max = lines[file] ?: return null
        var n = 0
        for (m in c.methods) {
            if (m.access and (ACC_ABSTRACT or ACC_NATIVE or ACC_BRIDGE) != 0) continue
            val composer = Type.getArgumentTypes(m.desc).any { it.internalName == COMPOSER } && m.access and ACC_SYNTHETIC == 0 && '$' !in m.name && m.name != "invoke"
            if (composer) {
                for (i in m.instructions.toArray()) if (i is MethodInsnNode && i.owner == COMPOSER && i.name == "skipToGroupEnd") m.instructions.insertBefore(i, InsnList().apply { add(LdcInsnNode(m.name)); add(MethodInsnNode(INVOKESTATIC, AGENT, "saltar", "(Ljava/lang/String;)V", false)) })
                m.instructions.insert(InsnList().apply { add(LdcInsnNode(m.name)); add(MethodInsnNode(INVOKESTATIC, AGENT, "compor", "(Ljava/lang/String;)V", false)) }); n++
            }
            val order = HashMap<AbstractInsnNode, Int>(); m.instructions.toArray().forEachIndexed { i, x -> order[x] = i }
            // num construtor, `this` só existe depois de chamar o da superclasse
            val ready = if (m.name != "<init>") -1 else m.instructions.toArray().indexOfFirst { it is MethodInsnNode && it.opcode == INVOKESPECIAL && it.name == "<init>" && (it.owner == c.superName || it.owner == c.name) }
            for (l in m.instructions.toArray()) {
                if (l !is LineNumberNode || l.line !in 1..max) continue
                val at = order[l]!!
                if (at < ready) continue
                // só as variáveis que já têm valor nesta linha
                val vars = m.localVariables.orEmpty().filter { v -> order[v.start]!! <= at && at < order[v.end]!! }.mapNotNull { v -> name(v.name)?.let { it to v } }.distinctBy { it.first }.take(40)
                val skip = LabelNode()
                m.instructions.insert(l, InsnList().apply {
                    fun where() { add(LdcInsnNode(file)); add(LdcInsnNode(l.line)) }
                    where(); add(MethodInsnNode(INVOKESTATIC, AGENT, "para", "(Ljava/lang/String;I)Z", false)); add(JumpInsnNode(IFEQ, skip))
                    where(); add(LdcInsnNode(vars.joinToString(",") { it.first })); add(LdcInsnNode(vars.size)); add(TypeInsnNode(ANEWARRAY, "java/lang/Object"))
                    vars.forEachIndexed { i, (_, v) -> add(InsnNode(DUP)); add(LdcInsnNode(i)); val t = Type.getType(v.desc); add(VarInsnNode(t.getOpcode(ILOAD), v.index)); box(t)?.let { add(it) }; add(InsnNode(AASTORE)) }
                    add(MethodInsnNode(INVOKESTATIC, AGENT, "parou", "(Ljava/lang/String;ILjava/lang/String;[Ljava/lang/Object;)V", false)); add(skip)
                })
                n++
            }
        }
        if (n == 0) return null
        val w = object : ClassWriter(COMPUTE_FRAMES or COMPUTE_MAXS) {
            override fun getCommonSuperClass(a: String, b: String): String {
                if (a == b) return a
                if (parent(a)?.second != false || parent(b)?.second != false) return "java/lang/Object"
                val l = chain(b).toSet(); return chain(a).firstOrNull { it in l } ?: "java/lang/Object"
            }
        }
        c.accept(w)
        return w.toByteArray()
    }

    /** O compilador guarda o que uma lambda captura com `$` à frente e os delegados com `$delegate` atrás. */
    private fun name(n: String): String? { val x = n.removePrefix("$").removeSuffix("\$delegate"); return x.takeIf { it == "this" && n == "this" || it != "this" && Regex("[\\p{L}_][\\p{L}\\d_]*").matches(it) && it !in HIDDEN } }
    private fun box(t: Type): MethodInsnNode? = when (t.sort) {
        Type.BOOLEAN -> "java/lang/Boolean"; Type.CHAR -> "java/lang/Character"; Type.BYTE -> "java/lang/Byte"; Type.SHORT -> "java/lang/Short"; Type.INT -> "java/lang/Integer"; Type.FLOAT -> "java/lang/Float"; Type.LONG -> "java/lang/Long"; Type.DOUBLE -> "java/lang/Double"; else -> null
    }?.let { MethodInsnNode(INVOKESTATIC, it, "valueOf", "(${t.descriptor})L$it;", false) }

    private companion object {
        const val AGENT = "pt/forja/registo/Depurador"
        const val COMPOSER = "androidx/compose/runtime/Composer"
        val HIDDEN = setOf("composer", "changed", "default", "dirty", "completion", "result", "continuation")
    }
}
