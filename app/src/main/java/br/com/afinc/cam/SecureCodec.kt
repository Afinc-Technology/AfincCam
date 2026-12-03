package br.com.afinc.cam

import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A parte de cifra do canal da rede (Secure.kt), separada da parte de conexoes para poder ser testada sozinha:
 * derivacao das chaves e o vai-e-vem dos blocos cifrados.
 */
object SecureCodec {
    const val MAX_BLOCK = 1 shl 17

    private fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        for (p in parts) m.update(p)
        return m.doFinal()
    }

    /** HKDF-SHA256 com um bloco de saida (32 bytes): extrai com o sal e expande com o rotulo. */
    fun hkdf(salt: ByteArray, ikm: ByteArray, info: ByteArray): ByteArray = hmac(hmac(salt, ikm), info, byteArrayOf(1))

    /**
     * As duas chaves da conversa: (do computador para o telefone, do telefone para o computador). O material e o
     * segredo combinado mais, quando ha pareamento, a chave do pareamento; o sal sao os dois numeros aleatorios.
     */
    fun keys(shared: ByteArray, token: String?, nc: ByteArray, ns: ByteArray): Pair<ByteArray, ByteArray> {
        val ikm = shared + (token?.toByteArray() ?: ByteArray(0))
        return hkdf(nc + ns, ikm, "afc c2s".toByteArray()) to hkdf(nc + ns, ikm, "afc s2c".toByteArray())
    }

    private fun nonce(n: Long) = ByteArray(12).also { for (i in 0..7) it[11 - i] = (n shr (8 * i)).toByte() }

    /** Le o que houver em src, cifra e manda na hora (sem esperar encher). Cada bloco: [tamanho de 4 bytes][AES-256-GCM]. */
    fun seal(src: InputStream, dst: OutputStream, key: ByteArray) {
        val k = SecretKeySpec(key, "AES")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        val buf = ByteArray(32768)
        var n = 0L
        while (true) {
            val r = src.read(buf)
            if (r < 0) return
            if (r == 0) continue
            c.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, nonce(n++)))
            val ct = c.doFinal(buf, 0, r)
            val head = byteArrayOf((ct.size ushr 24).toByte(), (ct.size ushr 16).toByte(), (ct.size ushr 8).toByte(), ct.size.toByte())
            synchronized(dst) { dst.write(head); dst.write(ct); dst.flush() }
        }
    }

    /** O caminho de volta. Um bloco adulterado ou fora de ordem nao decifra: a funcao estoura e a conexao cai. */
    fun unseal(src: DataInputStream, dst: OutputStream, key: ByteArray) {
        val k = SecretKeySpec(key, "AES")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        var n = 0L
        while (true) {
            val len = try { src.readInt() } catch (_: java.io.EOFException) { return }
            if (len < 16 || len > MAX_BLOCK) return
            val ct = ByteArray(len); src.readFully(ct)
            c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, nonce(n++)))
            dst.write(c.doFinal(ct)); dst.flush()
        }
    }
}
