package br.com.afinc.cam

import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * Canal cifrado para a rede (porta propria). O Afinc Cam do computador entra por aqui em vez da porta aberta;
 * do lado de ca, o que chega decifrado e entregue ao servidor normal por uma conexao interna do telefone.
 *
 * Abertura: cada lado manda uma chave publica descartavel (ECDH P-256) e um numero aleatorio. As chaves da
 * conversa saem do segredo combinado e, quando o computador ja foi pareado, tambem da chave do pareamento,
 * que nunca passa pela rede. Assim, quem escuta nao le nada, e quem tenta se passar pelo telefone ou pelo
 * computador sem a chave do pareamento nao consegue conversar.
 * Sem pareamento (modo 0), o canal so da acesso ao que a porta aberta ja daria a um desconhecido: perguntar quem
 * e o telefone e informar o codigo. Nesse momento a protecao e contra quem escuta, nao contra quem se poe no meio.
 *
 * Depois da abertura, cada bloco e [tamanho de 4 bytes][AES-256-GCM], com um contador por sentido como nonce.
 */
class Secure(private val auth: Auth, private val trustedPort: Int, private val guestPort: Int) {
    companion object {
        const val PORT = 8444
        private const val MAX = 1 shl 17
    }

    private var ss: ServerSocket? = null
    private val open = CopyOnWriteArrayList<Socket>()
    /** Com a rede desligada no app, o canal recusa todo mundo. */
    @Volatile var enabled = false
    @Volatile private var running = false

    fun start() {
        running = true
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(PORT))
        ss = s
        thread(name = "sec-accept", isDaemon = true) {
            while (running) {
                try {
                    val c = s.accept()
                    thread(name = "sec-conn", isDaemon = true) { serve(c) }
                } catch (_: Exception) { if (running) Thread.sleep(100) }
            }
        }
    }

    fun stop() {
        running = false
        try { ss?.close() } catch (_: Exception) {}
        dropAll()
    }

    /** O pareamento foi refeito: derruba quem estava dentro. */
    fun dropAll() { for (s in open) try { s.close() } catch (_: Exception) {} }

    private fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        for (p in parts) m.update(p)
        return m.doFinal()
    }

    private fun serve(net: Socket) {
        var inner: Socket? = null
        if (!enabled) { try { net.close() } catch (_: Exception) {}; return }
        open.add(net)
        try {
            net.tcpNoDelay = true
            net.soTimeout = 5000
            val ins = DataInputStream(net.getInputStream())
            val out = net.getOutputStream()
            val magic = ByteArray(4); ins.readFully(magic)
            if (!magic.contentEquals("AFC1".toByteArray())) return
            val mode = ins.readUnsignedByte()
            val keyId = ByteArray(8); ins.readFully(keyId)
            val nc = ByteArray(16); ins.readFully(nc)
            val peer = ByteArray(ins.readUnsignedShort().also { if (it > 512) return }); ins.readFully(peer)

            val token = if (mode == 1) auth.byKeyId(keyId) ?: return else null
            val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val ka = KeyAgreement.getInstance("ECDH")
            ka.init(kp.private)
            ka.doPhase(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peer)), true)
            val shared = ka.generateSecret()
            val ns = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val pub = kp.public.encoded
            out.write(ns); out.write(pub.size shr 8); out.write(pub.size and 0xff); out.write(pub); out.flush()

            // HKDF-SHA256: sal = os dois numeros aleatorios; material = segredo combinado (+ chave do pareamento)
            val prk = hmac(nc + ns, shared, token?.toByteArray() ?: ByteArray(0))
            val kIn = hmac(prk, "afc c2s".toByteArray(), byteArrayOf(1))
            val kOut = hmac(prk, "afc s2c".toByteArray(), byteArrayOf(1))

            net.soTimeout = 0
            val s = Socket()
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), if (token != null) trustedPort else guestPort), 2000)
            inner = s
            val t = thread(name = "sec-out", isDaemon = true) {
                try { seal(s.getInputStream(), out, kOut) } catch (_: Exception) {}
                try { net.close() } catch (_: Exception) {}
                try { s.close() } catch (_: Exception) {}
            }
            try { unseal(ins, s.getOutputStream(), kIn) } catch (_: Exception) {}
            try { net.close() } catch (_: Exception) {}
            try { s.close() } catch (_: Exception) {}
            t.join(1000)
        } catch (_: Exception) {
        } finally {
            open.remove(net)
            try { net.close() } catch (_: Exception) {}
            try { inner?.close() } catch (_: Exception) {}
        }
    }

    private fun nonce(n: Long) = ByteArray(12).also { for (i in 0..7) it[11 - i] = (n shr (8 * i)).toByte() }

    /** Do telefone para a rede: le o que houver, cifra e manda na hora (sem esperar encher). */
    private fun seal(src: InputStream, dst: OutputStream, key: ByteArray) {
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

    /** Da rede para o telefone. Um bloco adulterado ou fora de ordem nao decifra, e a conexao cai. */
    private fun unseal(src: DataInputStream, dst: OutputStream, key: ByteArray) {
        val k = SecretKeySpec(key, "AES")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        var n = 0L
        while (true) {
            val len = try { src.readInt() } catch (_: java.io.EOFException) { return }
            if (len < 16 || len > MAX) return
            val ct = ByteArray(len); src.readFully(ct)
            c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, nonce(n++)))
            dst.write(c.doFinal(ct)); dst.flush()
        }
    }
}
