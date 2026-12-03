package br.com.afinc.cam

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Registro de diagnostico. Guarda na memoria as ultimas ocorrencias (erros e avisos), para quem usa conseguir
 * copiar e enviar quando algo nao funciona no aparelho dele. Nao grava em arquivo e nao sai do telefone sozinho.
 *
 * Erros de rede (conexao que caiu, fim de dados) nao entram: acontecem o tempo todo e so fariam ruido.
 */
object Diag {
    private const val MAX = 200
    private val lines = ArrayDeque<String>()
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
    private var last = ""
    private var repeats = 0

    /** Um erro capturado. Entra com o tipo, a mensagem e o ponto do codigo em que aconteceu. */
    fun e(t: Throwable) {
        if (t is java.io.IOException || t is InterruptedException) return
        val at = t.stackTrace.firstOrNull { it.className.startsWith("br.com.afinc.cam") }
            ?.let { " @ " + it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber } ?: ""
        add(t.javaClass.simpleName + ": " + (t.message ?: "") + at)
    }

    /** Um aviso escrito pelo proprio app (por exemplo, o erro que a tela mostra). */
    fun i(msg: String) { if (msg.isNotBlank()) add(msg) }

    @Synchronized private fun add(msg: String) {
        if (msg == last) { repeats++; return }               // a mesma linha em seguida conta, mas nao enche o registro
        if (repeats > 0) push("  (repetiu mais $repeats vez" + (if (repeats > 1) "es" else "") + ")")
        last = msg; repeats = 0
        push(clock.format(Date()) + " " + msg)
    }

    private fun push(s: String) { lines.addLast(s); while (lines.size > MAX) lines.removeFirst() }

    /** As linhas guardadas, da mais antiga para a mais nova. */
    @Synchronized fun dump(): String =
        (lines.toList() + (if (repeats > 0) listOf("  (repetiu mais $repeats vez" + (if (repeats > 1) "es" else "") + ")") else emptyList())).joinToString("\n")
}
