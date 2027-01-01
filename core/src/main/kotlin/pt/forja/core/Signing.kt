package pt.forja.core

import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Chave de publicação em PKCS12, o mesmo formato que o Android Studio cria. Não depende de nada fora do Java base. */
object Signing {
    class Key(val key: PrivateKey, val cert: X509Certificate)
    private const val ALIAS = "chave"

    private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
        val n = parts.sumOf { it.size }
        val len = if (n < 128) byteArrayOf(n.toByte()) else { val b = BigInteger.valueOf(n.toLong()).toByteArray().dropWhile { it == 0.toByte() }; byteArrayOf((0x80 or b.size).toByte()) + b }
        return parts.fold(byteArrayOf(tag.toByte()) + len) { a, b -> a + b }
    }
    private fun seq(vararg p: ByteArray) = der(0x30, *p)
    private fun int(v: BigInteger) = der(2, v.toByteArray())
    /** Os identificadores usados aqui têm todos os ramos abaixo de 128, menos os que já vêm em bytes. */
    private val SHA256_RSA = seq(der(6, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 1, 1, 0x0B)), der(5))
    private fun attribute(last: Int, v: String) = der(0x31, seq(der(6, byteArrayOf(0x55, 4, last.toByte())), der(0x0C, v.toByteArray())))
    private fun time(d: Date): ByteArray {
        val late = SimpleDateFormat("yyyy", Locale.ROOT).apply { timeZone = UTC }.format(d).toInt() >= 2050
        return der(if (late) 0x18 else 0x17, SimpleDateFormat(if (late) "yyyyMMddHHmmss'Z'" else "yyMMddHHmmss'Z'", Locale.ROOT).apply { timeZone = UTC }.format(d).toByteArray())
    }
    private val UTC = TimeZone.getTimeZone("UTC")

    /** RSA de 2048 bits e certificado próprio, válido por [years] anos. */
    fun create(name: String, organization: String, years: Int = 30, now: Long = System.currentTimeMillis()): Key {
        require(name.isNotBlank()) { "Escreve o teu nome ou o da tua marca" }
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val who = if (organization.isBlank()) seq(attribute(3, name.trim())) else seq(attribute(10, organization.trim()), attribute(3, name.trim()))
        val day = 86_400_000L
        val body = seq(der(0xA0, int(BigInteger.valueOf(2))), int(BigInteger(63, SecureRandom()).add(BigInteger.ONE)), SHA256_RSA, who, seq(time(Date(now - day)), time(Date(now + years * 365L * day))), who, pair.public.encoded)
        val sign = Signature.getInstance("SHA256withRSA").apply { initSign(pair.private); update(body) }.sign()
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(seq(body, SHA256_RSA, der(3, byteArrayOf(0), sign)))) as X509Certificate
        return Key(pair.private, cert)
    }

    fun save(k: Key, file: File, password: String) {
        require(password.length >= 6) { "A palavra-passe precisa de 6 caracteres ou mais" }
        val pw = password.toCharArray()
        val ks = KeyStore.getInstance("PKCS12").apply { load(null, null); setKeyEntry(ALIAS, k.key, pw, arrayOf(k.cert)) }
        file.absoluteFile.parentFile!!.mkdirs()
        // se a escrita falhar a meio, a chave anterior não se perde
        val tmp = File(file.path + ".novo")
        tmp.outputStream().use { ks.store(it, pw) }
        check(tmp.renameTo(file)) { "Não foi possível guardar a chave" }
    }
    fun load(bytes: ByteArray, password: String): Key {
        val pw = password.toCharArray()
        val ks = KeyStore.getInstance("PKCS12")
        try { ks.load(ByteArrayInputStream(bytes), pw) } catch (e: java.io.IOException) { throw IllegalArgumentException("Palavra-passe errada, ou o ficheiro não é uma chave .p12") }
        val a = requireNotNull(ks.aliases().asSequence().firstOrNull { ks.isKeyEntry(it) }) { "O ficheiro não tem nenhuma chave privada" }
        return Key(ks.getKey(a, pw) as PrivateKey, ks.getCertificate(a) as X509Certificate)
    }
    /** Impressão digital SHA-256, como a Firebase e as lojas a pedem. */
    fun fingerprint(c: X509Certificate, algorithm: String = "SHA-256"): String = java.security.MessageDigest.getInstance(algorithm).digest(c.encoded).joinToString(":") { "%02X".format(it) }

    /**
     * Copia um APK de testes, desligando `android:debuggable` no manifesto binário. Com ela ligada, qualquer pessoa com um cabo
     * consegue ler os dados da app, e as lojas recusam-na. O resultado ainda tem de ser assinado.
     */
    fun release(from: File, to: File) {
        ZipFile(from).use { z ->
            ZipOutputStream(to.outputStream().buffered()).use { out ->
                out.setLevel(6)
                for (e in z.entries()) {
                    if (e.isDirectory || Regex("META-INF/[^/]+\\.(SF|RSA|DSA|EC|MF)").matches(e.name)) continue
                    val b = z.getInputStream(e).use { it.readBytes() }.let { if (e.name == "AndroidManifest.xml") notDebuggable(it) else it }
                    val n = ZipEntry(e.name).apply { time = 315532800000L }
                    if (e.method == ZipEntry.STORED) { n.method = ZipEntry.STORED; n.size = b.size.toLong(); n.compressedSize = n.size; n.crc = java.util.zip.CRC32().apply { update(b) }.value }
                    out.putNextEntry(n); out.write(b); out.closeEntry()
                }
            }
        }
    }

    /** Percorre os blocos do XML binário até ao atributo com o identificador `android.R.attr.debuggable`. */
    fun notDebuggable(xml: ByteArray): ByteArray {
        val b = xml.copyOf()
        fun u2(i: Int) = (b[i].toInt() and 255) or ((b[i + 1].toInt() and 255) shl 8)
        fun u4(i: Int) = u2(i) or (u2(i + 2) shl 16)
        require(b.size > 8 && u2(0) == 3) { "O manifesto do APK não é XML binário" }
        var names = IntArray(0)
        var i = u2(2)
        while (i + 8 <= b.size) {
            val type = u2(i); val head = u2(i + 2); val size = u4(i + 4)
            require(size >= 8 && i + size <= b.size) { "O manifesto do APK está estragado" }
            if (type == 0x0180) names = IntArray((size - head) / 4) { u4(i + head + it * 4) }
            if (type == 0x0102) {
                val ext = i + head
                val first = ext + u2(ext + 8); val each = u2(ext + 10)
                repeat(u2(ext + 12)) { k ->
                    val a = first + k * each
                    if (names.getOrNull(u4(a + 4)) == DEBUGGABLE) for (x in 16..19) b[a + x] = 0
                }
            }
            i += size
        }
        return b
    }
    private const val DEBUGGABLE = 0x0101000F
}
