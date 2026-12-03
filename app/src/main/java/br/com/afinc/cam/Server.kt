package br.com.afinc.cam

import android.content.res.AssetManager
import android.util.Base64
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingDeque
import kotlin.concurrent.thread

/** Uma conexao WebSocket. A escrita roda em thread propria para o encoder nunca bloquear na rede. */
class WsClient(private val sock: Socket, val path: String) {
    val local: Boolean = sock.inetAddress.isLoopbackAddress
    /** So audio (o Afinc Cam do computador tocando o microfone do telefone): nao recebe video. */
    val audioOnly: Boolean = path.startsWith("/audio")
    /** A pagina que recebe o video esta a vista (uma fonte do OBS fora de cena avisa que nao esta). */
    @Volatile var watching = true
    private val out = BufferedOutputStream(sock.getOutputStream(), 1 shl 16)
    private val q = LinkedBlockingDeque<Array<ByteArray>>()
    @Volatile var open = true
    @Volatile var needKey = true

    init { thread(name = "ws-writer", isDaemon = true) { writer() } }

    private fun writer() {
        try {
            while (open) {
                val m = q.take()
                for (b in m) out.write(b)
                if (q.isEmpty()) out.flush()
            }
        } catch (_: Exception) {
        } finally { close() }
    }

    fun queued() = q.size
    fun clear() = q.clear()
    fun sendBin(p: ByteArray) = enqueue(0x82, p)
    fun sendText(s: String) = enqueue(0x81, s.toByteArray())
    fun sendPong(p: ByteArray) = enqueue(0x8A, p)

    private fun enqueue(op: Int, p: ByteArray) {
        if (open) q.offer(arrayOf(header(op, p.size), p))
    }

    private fun header(op: Int, len: Int): ByteArray = when {
        len < 126 -> byteArrayOf(op.toByte(), len.toByte())
        len < 65536 -> byteArrayOf(op.toByte(), 126.toByte(), (len shr 8).toByte(), len.toByte())
        else -> ByteArray(10).also { b ->
            b[0] = op.toByte(); b[1] = 127.toByte()
            for (i in 0..7) b[9 - i] = (len.toLong() shr (8 * i)).toByte()
        }
    }

    fun close() {
        if (!open) return
        open = false
        try { sock.close() } catch (_: Exception) {}
        q.offer(arrayOf())
    }
}

/** HTTP estatico + WebSocket (/stream = video, /control = comandos) na mesma porta, so TCP. */
class Server(
    private val port: Int,
    private val assets: AssetManager,
    private val onText: (WsClient, String) -> Unit,
    private val onJoin: (WsClient) -> Unit,
    private val httpJson: (String) -> String?,
    private val auth: Auth
) {
    /** O PC avisa se esta camera esta no ar no OBS (GET /tally?on=1 ou 0). */
    @Volatile var onTally: ((Boolean) -> Unit)? = null
    /** Espelho da tela do telefone (JPEG), fornecido pela tela enquanto ela esta aberta. */
    @Volatile var screenJpeg: (() -> ByteArray?)? = null
    /** Aceitar conexoes pela rede (Wi-Fi). Desligado, so entra quem vem pelo cabo USB (conexao local). */
    @Volatile var netOn = false
    /** Comando simples por HTTP (GET /do?t=...), para atalhos de teclado e botoes externos. */
    @Volatile var onDo: ((org.json.JSONObject) -> Unit)? = null
    /** Arquivos gravados: abrir (devolve o conteudo, o tamanho e o nome) e apagar. */
    @Volatile var openFile: ((String, Long) -> Triple<InputStream, Long, String>?)? = null
    @Volatile var deleteFile: ((String, Long) -> Boolean)? = null
    companion object { const val DISCOVERY_PORT = 8095; const val GUEST_PORT = 8081 }
    private var guest: ServerSocket? = null
    val audios = CopyOnWriteArrayList<WsClient>()
    /** Quantos estao de fato vendo a imagem agora. */
    fun watchers(): Int = streams.count { it.open && it.watching }
    val streams = CopyOnWriteArrayList<WsClient>()
    val controls = CopyOnWriteArrayList<WsClient>()
    private var ss: ServerSocket? = null
    private var disc: DatagramSocket? = null
    @Volatile private var running = false

    fun start() {
        running = true
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(port))
        ss = s
        // Descoberta na rede local: o Afinc Cam do PC pergunta por broadcast e o telefone responde,
        // assim ninguem precisa digitar endereco para conectar por Wi-Fi.
        thread(name = "srv-disc", isDaemon = true) {
            try {
                val ds = DatagramSocket(null)
                ds.reuseAddress = true
                ds.bind(InetSocketAddress(DISCOVERY_PORT))
                disc = ds
                val buf = ByteArray(64)
                while (running) {
                    val p = DatagramPacket(buf, buf.size)
                    ds.receive(p)
                    if (netOn && String(p.data, 0, p.length).startsWith("AFINCCAM?")) {
                        val r = ("AFINCCAM! " + port + " " + android.os.Build.MODEL).toByteArray()
                        ds.send(DatagramPacket(r, r.size, p.address, p.port))
                    }
                }
            } catch (_: Exception) {
            }
        }
        thread(name = "srv-accept", isDaemon = true) {
            while (running) {
                try {
                    val c = s.accept()
                    thread(name = "srv-conn", isDaemon = true) { handle(c, true) }
                } catch (_: Exception) { if (running) Thread.sleep(100) }
            }
        }
        // Porta interna (so dentro do telefone) para quem chega pelo canal cifrado ainda sem pareamento:
        // aqui a conexao local NAO entra direto, vale a mesma regra de quem vem da rede.
        try {
            val g = ServerSocket()
            g.reuseAddress = true
            g.bind(InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), GUEST_PORT))
            guest = g
            thread(name = "srv-guest", isDaemon = true) {
                while (running) {
                    try {
                        val c = g.accept()
                        thread(name = "srv-conn", isDaemon = true) { handle(c, false) }
                    } catch (_: Exception) { if (running) Thread.sleep(100) }
                }
            }
        } catch (_: Exception) {
        }
    }

    fun stop() {
        running = false
        try { ss?.close() } catch (_: Exception) {}
        try { guest?.close() } catch (_: Exception) {}
        try { disc?.close() } catch (_: Exception) {}
        (streams + controls + audios).forEach { it.close() }
    }

    /** Envia um quadro. Devolve true se algum cliente precisa de keyframe. */
    fun video(payload: ByteArray, isKey: Boolean): Boolean {
        var wantKey = false
        for (c in streams) {
            if (!c.open) { streams.remove(c); continue }
            if (c.queued() > 6) { c.clear(); c.needKey = true }
            if (c.needKey && !isKey) { wantKey = true; continue }
            c.needKey = false
            c.sendBin(payload)
        }
        return wantKey
    }

    /** Derruba quem esta conectado pela rede (o pareamento foi refeito). Quem vem pelo cabo fica. */
    fun dropRemote() { for (c in streams + controls + audios) if (!c.local) c.close() }

    /** Audio ao vivo (PCM). So para quem ja esta recebendo video e nao esta atrasado. */
    fun audio(payload: ByteArray) {
        for (c in streams) if (c.open && !c.needKey && c.queued() <= 6) c.sendBin(payload)
        for (c in audios) { if (!c.open) audios.remove(c) else if (c.queued() <= 25) c.sendBin(payload) else c.clear() }
    }

    fun broadcast(text: String) {
        for (c in controls) if (c.open) c.sendText(text) else controls.remove(c)
        for (c in streams) if (c.open) c.sendText(text)
    }

    private fun readLine(ins: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = ins.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
    }

    private fun readFully(ins: InputStream, buf: ByteArray) {
        var o = 0
        while (o < buf.size) {
            val n = ins.read(buf, o, buf.size - o)
            if (n < 0) throw java.io.EOFException()
            o += n
        }
    }

    private fun param(query: String, name: String): String? =
        query.split('&').firstOrNull { it.startsWith("$name=") }?.substring(name.length + 1)?.let { try { java.net.URLDecoder.decode(it, "UTF-8") } catch (_: Exception) { it } }

    // ---- de onde vem o pedido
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

    /** Devolve null se o pedido pode entrar, ou o motivo da recusa. */
    private fun refuse(headers: Map<String, String>): String? {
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

    private fun handle(sock: Socket, trustLocal: Boolean) {
        var client: WsClient? = null
        try {
            if (!netOn && !sock.inetAddress.isLoopbackAddress) return        // rede desligada: nem responde
            sock.tcpNoDelay = true
            val ins = BufferedInputStream(sock.getInputStream())
            val first = readLine(ins) ?: return
            val parts = first.split(" ")
            if (parts.size < 2) return
            val path = parts[1].substringBefore('?')
            val query = parts[1].substringAfter('?', "")
            val headers = HashMap<String, String>()
            while (true) {
                val l = readLine(ins) ?: break
                if (l.isEmpty()) break
                val i = l.indexOf(':')
                if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
            }
            refuse(headers)?.let { why -> send(sock, 403, "text/plain; charset=utf-8", why.toByteArray()); return }
            // quem passou e veio de uma pagina aceita pode ler a resposta; os demais nao recebem essa permissao
            val cors = headers["origin"]?.let { "Access-Control-Allow-Origin: $it\r\nVary: Origin\r\n" } ?: ""
            // Pelo cabo (tunel adb) a conexao chega como local e entra direto. Pela rede, precisa da chave do
            // pareamento: cabecalho X-Afc-Token (o Afinc Cam do PC), cookie "afc" (navegador) ou ?k= na URL.
            val token = headers["x-afc-token"]
                ?: headers["cookie"]?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("afc=") }?.substring(4)
                ?: query.split('&').firstOrNull { it.startsWith("k=") }?.substring(2)
            val allowed = (trustLocal && sock.inetAddress.isLoopbackAddress) || auth.ok(token)
            if (path == "/hello") {
                if (!allowed) auth.askedAt = System.currentTimeMillis()
                send(sock, 200, "application/json; charset=utf-8",
                    ("{\"app\":\"Afinc Cam\",\"id\":\"" + auth.deviceId + "\",\"paired\":" + allowed + ",\"sec\":" + Secure.PORT + ",\"lang\":\"" + L.code() + "\"}").toByteArray())
                return
            }
            if (path == "/pair") {
                val t = auth.pair(query.split('&').firstOrNull { it.startsWith("pin=") }?.substring(4) ?: "")
                if (t != null) send(sock, 200, "application/json; charset=utf-8", ("{\"ok\":true,\"token\":\"" + t + "\"}").toByteArray(),
                    "Set-Cookie: afc=" + t + "; Max-Age=31536000; Path=/; SameSite=Lax; HttpOnly\r\n")
                else send(sock, 403, "application/json; charset=utf-8", ("{\"ok\":false,\"locked\":" + auth.locked() + "}").toByteArray())
                return
            }
            if (!allowed) {
                auth.askedAt = System.currentTimeMillis()
                val page = headers["upgrade"] == null && path in setOf("/", "/receiver", "/receiver.html", "/dock", "/control", "/control.html")
                if (page) send(sock, 200, "text/html; charset=utf-8", assets.open("pair.html").use { it.readBytes() })
                else send(sock, 401, "text/plain; charset=utf-8", "pareamento necessario".toByteArray())
                return
            }
            if (path == "/tally") {
                onTally?.invoke(query.split('&').contains("on=1"))
                send(sock, 200, "text/plain; charset=utf-8", "ok".toByteArray())
                return
            }
            if (path == "/do") {
                val j = org.json.JSONObject()
                for (kv in query.split('&')) {
                    val i = kv.indexOf('='); if (i <= 0) continue
                    val k = kv.substring(0, i)
                    val v = try { java.net.URLDecoder.decode(kv.substring(i + 1), "UTF-8") } catch (_: Exception) { kv.substring(i + 1) }
                    // numeros e sim/nao viram o tipo certo; o resto fica texto
                    if (k == "name") j.put(k, v)
                    else j.put(k, when { v == "true" || v == "false" -> v == "true"; v.toDoubleOrNull() != null -> v.toDouble(); else -> v })
                }
                val ok = j.optString("t").isNotEmpty() && onDo != null
                if (ok) try { onDo?.invoke(j) } catch (_: Exception) {}
                send(sock, if (ok) 200 else 404, "text/plain; charset=utf-8", (if (ok) "ok" else "falta o comando (t=)").toByteArray(), cors)
                return
            }
            if (path == "/file" || path == "/file_del") {
                val kind = param(query, "kind") ?: "v"
                val id = param(query, "id")?.toLongOrNull() ?: -1
                if (path == "/file_del") {
                    val ok = try { deleteFile?.invoke(kind, id) == true } catch (_: Exception) { false }
                    send(sock, if (ok) 200 else 404, "text/plain; charset=utf-8", (if (ok) "ok" else "nao encontrado").toByteArray())
                    return
                }
                val f = try { openFile?.invoke(kind, id) } catch (_: Exception) { null }
                if (f == null) { send(sock, 404, "text/plain; charset=utf-8", "nao encontrado".toByteArray()); return }
                f.first.use { src ->
                    val o = BufferedOutputStream(sock.getOutputStream(), 1 shl 16)
                    val safe = f.third.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    o.write(("HTTP/1.1 200 OK\r\nContent-Type: " + (if (kind == "p") "image/jpeg" else "video/mp4") + "\r\nContent-Length: " + f.second +
                            "\r\nContent-Disposition: attachment; filename=\"" + safe + "\"\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
                    src.copyTo(o, 1 shl 16)
                    o.flush()
                }
                return
            }
            if (headers["upgrade"]?.lowercase() == "websocket") {
                val key = headers["sec-websocket-key"] ?: return
                val acc = Base64.encodeToString(
                    MessageDigest.getInstance("SHA-1")
                        .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
                    Base64.NO_WRAP
                )
                val o = sock.getOutputStream()
                o.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                        "Sec-WebSocket-Accept: $acc\r\n\r\n").toByteArray())
                o.flush()
                val c = WsClient(sock, path)
                client = c
                if (c.audioOnly) audios.add(c) else if (path.startsWith("/stream")) streams.add(c) else controls.add(c)
                onJoin(c)
                readLoop(c, ins)
            } else {
                serveHttp(sock, path, cors)
            }
        } catch (_: Exception) {
        } finally {
            client?.let { it.close(); streams.remove(it); controls.remove(it); audios.remove(it) }
            try { sock.close() } catch (_: Exception) {}
        }
    }

    private fun readLoop(c: WsClient, ins: InputStream) {
        while (c.open) {
            val b0 = ins.read(); if (b0 < 0) break
            val b1 = ins.read(); if (b1 < 0) break
            val op = b0 and 0x0f
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7f).toLong()
            if (len == 126L) len = ((ins.read() shl 8) or ins.read()).toLong()
            else if (len == 127L) { len = 0; repeat(8) { len = (len shl 8) or ins.read().toLong() } }
            if (len < 0 || len > 1_000_000) break
            val mask = ByteArray(4)
            if (masked) readFully(ins, mask)
            val data = ByteArray(len.toInt())
            readFully(ins, data)
            if (masked) for (i in data.indices) data[i] = (data[i].toInt() xor mask[i and 3].toInt()).toByte()
            when (op) {
                1 -> try { onText(c, String(data)) } catch (_: Exception) {}
                8 -> return
                9 -> c.sendPong(data)
            }
        }
    }

    private fun send(sock: Socket, code: Int, type: String, body: ByteArray, extra: String = "") {
        val o = sock.getOutputStream()
        val text = when (code) { 200 -> "OK"; 401 -> "Unauthorized"; 403 -> "Forbidden"; else -> "Not Found" }
        o.write(("HTTP/1.1 " + code + " " + text + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.size + "\r\n" + extra +
                "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
        o.write(body)
        o.flush()
    }

    private fun serveHttp(sock: Socket, path: String, cors: String) {
        val asset = when (path) {
            "/", "/receiver", "/receiver.html" -> "receiver.html"
            "/dock", "/control", "/control.html" -> "control.html"
            else -> null
        }
        val body: ByteArray?
        val type: String
        if (asset != null) {
            body = assets.open(asset).use { it.readBytes() }
            type = "text/html; charset=utf-8"
        } else if (path == "/screen.jpg") {
            body = try { screenJpeg?.invoke() } catch (_: Exception) { null }
            type = "image/jpeg"
        } else {
            body = httpJson(path)?.toByteArray()
            type = "application/json; charset=utf-8"
        }
        val o = sock.getOutputStream()
        if (body == null) {
            o.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        } else {
            o.write(("HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
                    "Cache-Control: no-store\r\n" + cors + "Connection: close\r\n\r\n").toByteArray())
            o.write(body)
        }
        o.flush()
    }
}
