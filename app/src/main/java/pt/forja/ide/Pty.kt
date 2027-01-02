package pt.forja.ide

import android.os.ParcelFileDescriptor
import pt.forja.core.ShellLink
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/** O que está em `jni/pty.c`. */
object Pty {
    /** Sem a biblioteca, por exemplo na Forja compilada pela própria Forja, o terminal continua a funcionar por tubos. */
    val available: Boolean = try { System.loadLibrary("forjapty"); true } catch (_: UnsatisfiedLinkError) { false }

    @JvmStatic external fun start(shell: String, dir: String, env: Array<String>, cols: Int, rows: Int): IntArray
    @JvmStatic external fun resize(fd: Int, cols: Int, rows: Int)
    @JvmStatic external fun reset(fd: Int)
    @JvmStatic external fun hangup(pid: Int)
    @JvmStatic external fun await(pid: Int): Int
}

/** Uma shell num pseudo-terminal: é o que o `vi`, o `top` e outros programas de ecrã inteiro precisam. */
class PtyLink(shell: String, dir: File, env: Map<String, String>, cols: Int, rows: Int) : ShellLink {
    private val pid: Int
    private val screen: ParcelFileDescriptor
    private var open = true
    override val commands: ParcelFileDescriptor.AutoCloseOutputStream
    override val keys: FileOutputStream
    override val output: FileInputStream
    override val tty = true

    init {
        val r = Pty.start(shell, dir.path, (System.getenv() + env).map { "${it.key}=${it.value}" }.toTypedArray(), cols, rows)
        if (r[0] < 0) throw IOException(tr(R.string.no_pseudo_terminal_error, r[1]))
        screen = ParcelFileDescriptor.adoptFd(r[0]); commands = ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.adoptFd(r[1])); pid = r[2]
        keys = FileOutputStream(screen.fileDescriptor); output = FileInputStream(screen.fileDescriptor)
    }

    @Synchronized override fun resize(cols: Int, rows: Int) { if (open) Pty.resize(screen.fd, cols, rows) }
    @Synchronized override fun reset() { if (open) Pty.reset(screen.fd) }
    @Synchronized override fun close() { if (open) Pty.hangup(pid) }
    /** Só aqui se fecha: antes, a leitura podia estar a meio. */
    override fun ended() {
        synchronized(this) { open = false; try { commands.close(); screen.close() } catch (_: IOException) { } }
        Pty.await(pid)
    }
}
