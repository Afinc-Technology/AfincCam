package br.com.afinc.cam

import org.json.JSONObject

/**
 * Regras sobre os pedidos que chegam ao servidor, separadas da parte de rede para poderem ser testadas sozinhas.
 */
object Requests {
    // O endereco local (127.0.0.1:8080) e alcancavel por qualquer pagina aberta no navegador do computador. Sem
    // conferir a origem, um site qualquer conseguiria ver a camera e controla-la. Entao so entram:
    //  - programas (o Afinc Cam do computador, o adb, scripts): nao mandam "Origin";
    //  - as paginas do proprio Afinc Cam (mesma origem) e a pagina interna do aplicativo do Windows;
    //  - paginas servidas no proprio computador (localhost), para quem desenvolve.
    // O nome pedido (Host) tem de ser um endereco numerico ou "localhost": isso barra o truque de apontar um
    // dominio de fora para 127.0.0.1.
    private val numericHost = Regex("^(\\d{1,3}\\.){3}\\d{1,3}$")
    private fun hostOnly(h: String) = if (h.startsWith("[")) h.substringBefore("]") + "]" else h.substringBefore(':')
    private fun localName(n: String) = n == "127.0.0.1" || n == "localhost" || n == "[::1]"

    /**
     * Devolve null se o pedido pode entrar, ou o motivo da recusa. Os nomes dos cabecalhos vem em minusculas.
     */
    fun refuse(headers: Map<String, String>): String? {
        val host = headers["host"] ?: ""
        val name = hostOnly(host)
        if (name.isNotEmpty() && !localName(name) && !numericHost.matches(name)) return "nome de host nao aceito"
        val origin = headers["origin"]
        if (origin == null) return if (headers["sec-fetch-site"] == "cross-site") "pedido vindo de outro site" else null
        if (origin == "https://afinccam.app") return null
        if (!origin.startsWith("http://")) return "origem nao aceita"
        val o = origin.removePrefix("http://")
        return if (o == host || localName(hostOnly(o))) null else "origem nao aceita"
    }

    /**
     * Transforma a parte depois do "?" de /do?t=...&k=...&v=... no mesmo objeto que chegaria pelo WebSocket de
     * controle. Sim/nao e numeros viram o tipo certo; numero inteiro continua inteiro, para um identificador como
     * a lente "1" nao virar "1.0". O campo "name" (nome de preset) fica sempre texto.
     */
    fun parseDo(query: String): JSONObject {
        val j = JSONObject()
        for (kv in query.split('&')) {
            val i = kv.indexOf('='); if (i <= 0) continue
            val k = kv.substring(0, i)
            val v = try { java.net.URLDecoder.decode(kv.substring(i + 1), "UTF-8") } catch (_: Exception) { kv.substring(i + 1) }
            if (k == "name") j.put(k, v)
            else j.put(k, when {
                v == "true" || v == "false" -> v == "true"
                v.toLongOrNull() != null -> v.toLong()
                v.toDoubleOrNull() != null -> v.toDouble()
                else -> v
            } as Any)
        }
        return j
    }
}
