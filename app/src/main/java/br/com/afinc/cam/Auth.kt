package br.com.afinc.cam

import android.content.Context
import java.security.SecureRandom

/**
 * Quem pode ver e controlar a camera pela rede.
 *
 * Pelo cabo USB (o tunel chega no telefone como conexao local) nao ha codigo: quem tem o cabo e a depuracao
 * autorizada ja tem o aparelho na mao. Pela rede, o computador precisa ser pareado uma vez: informa o codigo de
 * 6 digitos que o telefone mostra e recebe uma chave longa, que passa a apresentar em toda conexao.
 * Cinco codigos errados travam novas tentativas por um minuto.
 */
class Auth(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("afinccam_auth", Context.MODE_PRIVATE)
    private val rnd = SecureRandom()
    private val tokens = HashSet<String>(prefs.getStringSet("tokens", emptySet()) ?: emptySet())
    private var fails = 0
    private var lockedUntil = 0L

    /** Identifica este telefone para o computador lembrar a chave certa. Nao e segredo. */
    val deviceId: String = prefs.getString("id", null) ?: hex(6).also { prefs.edit().putString("id", it).apply() }
    @Volatile var pin: String = prefs.getString("pin", null) ?: newPin().also { prefs.edit().putString("pin", it).apply() }
        private set
    /** Quando alguem da rede pediu para parear; a tela usa isso para mostrar o codigo. */
    @Volatile var askedAt = 0L

    private fun hex(bytes: Int) = ByteArray(bytes).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private fun newPin() = "%06d".format(rnd.nextInt(1_000_000))

    fun ok(token: String?): Boolean = token != null && token.length >= 16 && synchronized(tokens) { tokens.contains(token) }

    /** Acha a chave de pareamento pelo comeco do SHA-256 dela (o canal cifrado identifica o computador sem mostrar a chave). */
    fun byKeyId(id: ByteArray): String? = synchronized(tokens) {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        tokens.firstOrNull { md.digest(it.toByteArray()).copyOf(8).contentEquals(id) }
    }

    fun locked(): Boolean = synchronized(tokens) { System.currentTimeMillis() < lockedUntil }

    /** Troca o codigo por uma chave. Devolve null se o codigo esta errado ou as tentativas estao travadas. */
    fun pair(tryPin: String): String? = synchronized(tokens) {
        val now = System.currentTimeMillis()
        askedAt = now
        if (now < lockedUntil) return null
        if (tryPin == pin) {
            fails = 0
            val t = hex(16)
            tokens.add(t)
            prefs.edit().putStringSet("tokens", HashSet(tokens)).apply()
            return t
        }
        if (++fails >= 5) { fails = 0; lockedUntil = now + 60_000 }
        null
    }

    fun count(): Int = synchronized(tokens) { tokens.size }

    /** Codigo novo e todos os computadores pareados esquecidos. */
    fun reset() = synchronized(tokens) {
        tokens.clear()
        pin = newPin()
        fails = 0; lockedUntil = 0
        prefs.edit().putStringSet("tokens", HashSet<String>()).putString("pin", pin).apply()
    }
}
