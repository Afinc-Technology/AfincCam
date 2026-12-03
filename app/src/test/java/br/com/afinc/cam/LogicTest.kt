package br.com.afinc.cam

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.security.SecureRandom

/** Testes da logica que nao depende do telefone: traducao, regras dos pedidos, cifra do canal e registro. */
class LogicTest {

    // ---------------------------------------------------------------- traducao
    @Test fun portugues_nao_muda_nada() {
        L.set("pt")
        assertEquals("LENTE", L.t("LENTE"))
        assertEquals("ESPERA AUTOMÁTICA: 10 MIN", L.t("ESPERA AUTOMÁTICA: 10 MIN"))
    }

    @Test fun ingles_traduz_frase_inteira_e_frase_com_pedaco_variavel() {
        L.set("en")
        try {
            assertEquals("LENS", L.t("LENTE"))
            assertEquals("AUTO STANDBY: 10 MIN", L.t("ESPERA AUTOMÁTICA: 10 MIN"))
            assertEquals("AUTO STANDBY: NEVER", L.t("ESPERA AUTOMÁTICA: NUNCA"))
            assertEquals("KEYS: RECORD", L.t("TECLAS: GRAVAR"))                 // regra que traduz o pedaco de dentro
            assertEquals("above ISO 796 the gain is digital: more noise", L.t("acima de ISO 796 o ganho é digital: mais ruído"))
            assertEquals("Delete the preset \"Entrevista\"?", L.t("Excluir o preset \"Entrevista\"?"))
        } finally { L.set("pt") }
    }

    @Test fun ingles_preserva_espacos_das_pontas_e_o_que_nao_conhece() {
        L.set("en")
        try {
            assertEquals("  records at 10 Mb/s", L.t("  grava a 10 Mb/s"))
            assertEquals("Meu preset de palco", L.t("Meu preset de palco"))     // nome dado pelo usuario
            assertEquals("", L.t(""))
            assertEquals("   ", L.t("   "))
        } finally { L.set("pt") }
    }

    @Test fun idioma_desconhecido_cai_em_portugues() {
        L.set("auto"); assertFalse(L.en)
        L.set("fr"); assertFalse(L.en)
        L.set("en"); assertTrue(L.en); assertEquals("en", L.code())
        L.set("pt"); assertEquals("pt", L.code())
    }

    // ---------------------------------------------------------------- de onde vem o pedido
    private fun h(vararg p: Pair<String, String>) = mapOf(*p)

    @Test fun programas_e_paginas_do_proprio_app_entram() {
        assertNull(Requests.refuse(h("host" to "127.0.0.1:8080")))                                               // programa, sem Origin
        assertNull(Requests.refuse(h("host" to "127.0.0.1:8080", "origin" to "http://127.0.0.1:8080")))          // painel e fonte do OBS
        assertNull(Requests.refuse(h("host" to "127.0.0.1:8080", "origin" to "https://afinccam.app")))           // aplicativo do Windows
        assertNull(Requests.refuse(h("host" to "127.0.0.1:8080", "origin" to "http://localhost:8090")))          // pagina de desenvolvimento
        assertNull(Requests.refuse(h("host" to "192.168.15.13:8080", "origin" to "http://192.168.15.13:8080")))  // navegador na rede, mesma origem
        assertNull(Requests.refuse(h("host" to "127.0.0.1:8080", "sec-fetch-site" to "same-origin")))
        assertNull(Requests.refuse(h("host" to "127.0.0.1:8080", "sec-fetch-site" to "none")))                   // endereco digitado
        assertNull(Requests.refuse(h()))                                                                        // sem cabecalhos (cliente simples)
    }

    @Test fun outros_sites_sao_recusados() {
        assertNotNull(Requests.refuse(h("host" to "127.0.0.1:8080", "origin" to "https://site-qualquer.example")))
        assertNotNull(Requests.refuse(h("host" to "127.0.0.1:8080", "origin" to "http://site-qualquer.example")))
        assertNotNull(Requests.refuse(h("host" to "127.0.0.1:8080", "origin" to "null")))                       // pagina em sandbox
        assertNotNull(Requests.refuse(h("host" to "127.0.0.1:8080", "sec-fetch-site" to "cross-site")))         // link ou imagem embutidos
        assertNotNull(Requests.refuse(h("host" to "192.168.15.13:8080", "origin" to "http://192.168.15.99:8080")))
    }

    @Test fun dominio_de_fora_apontado_para_o_endereco_local_e_recusado() {
        assertNotNull(Requests.refuse(h("host" to "site-qualquer.example:8080")))
        assertNotNull(Requests.refuse(h("host" to "site-qualquer.example:8080", "origin" to "http://site-qualquer.example:8080")))
        assertNull(Requests.refuse(h("host" to "localhost:8080")))
        assertNull(Requests.refuse(h("host" to "[::1]:8080")))
    }

    // ---------------------------------------------------------------- comandos por endereco
    @Test fun do_mantem_inteiro_como_inteiro() {
        val j = Requests.parseDo("t=set&k=lens&v=1")
        assertEquals("set", j.optString("t"))
        assertEquals("1", j.opt("v").toString())                    // era "1.0" e a troca de lente falhava
    }

    @Test fun do_converte_tipos_e_decodifica_texto() {
        val j = Requests.parseDo("t=set&k=zoom&v=2.5&on=true&off=false")
        assertEquals(2.5, j.optDouble("v"), 0.0)
        assertTrue(j.optBoolean("on")); assertFalse(j.optBoolean("off", true))
        val p = Requests.parseDo("t=preset_load&name=Cena%20%C3%A0%20noite")
        assertEquals("Cena à noite", p.optString("name"))
        assertEquals("007", Requests.parseDo("t=preset_load&name=007").opt("name"))    // nome fica texto, mesmo parecendo numero
        assertEquals("", Requests.parseDo("").optString("t"))
        assertEquals("", Requests.parseDo("semigual&=x").optString("t"))
    }

    // ---------------------------------------------------------------- cifra do canal
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test fun hkdf_bate_com_o_vetor_da_rfc_5869() {
        // caso de teste 1 da RFC 5869; a saida de 32 bytes e o comeco dos 42 da norma
        val out = SecureCodec.hkdf(hex("000102030405060708090a0b0c"), hex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"), hex("f0f1f2f3f4f5f6f7f8f9"))
        assertArrayEquals(hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf"), out)
    }

    @Test fun chaves_dependem_do_pareamento_e_do_sentido() {
        val shared = ByteArray(32) { it.toByte() }; val nc = ByteArray(16) { 1 }; val ns = ByteArray(16) { 2 }
        val (a1, b1) = SecureCodec.keys(shared, null, nc, ns)
        val (a2, b2) = SecureCodec.keys(shared, "0123456789abcdef0123456789abcdef", nc, ns)
        assertEquals(32, a1.size)
        assertFalse(a1.contentEquals(b1))                           // cada sentido tem a sua chave
        assertFalse(a1.contentEquals(a2)); assertFalse(b1.contentEquals(b2))    // sem a chave do pareamento, as chaves sao outras
        assertArrayEquals(a2, SecureCodec.keys(shared, "0123456789abcdef0123456789abcdef", nc, ns).first)
    }

    private fun sealed(data: ByteArray, key: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        SecureCodec.seal(ByteArrayInputStream(data), out, key)
        return out.toByteArray()
    }

    @Test fun cifra_e_decifra_de_volta() {
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val data = ByteArray(100_000).also { SecureRandom().nextBytes(it) }          // mais de um bloco
        val wire = sealed(data, key)
        assertFalse(wire.contentEquals(data))
        val back = ByteArrayOutputStream()
        SecureCodec.unseal(DataInputStream(ByteArrayInputStream(wire)), back, key)
        assertArrayEquals(data, back.toByteArray())
    }

    @Test fun bloco_adulterado_ou_chave_errada_nao_decifra() {
        val key = ByteArray(32) { 7 }
        val wire = sealed("comando secreto".toByteArray(), key)
        val tampered = wire.clone().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        try { SecureCodec.unseal(DataInputStream(ByteArrayInputStream(tampered)), ByteArrayOutputStream(), key); fail("aceitou bloco adulterado") }
        catch (_: javax.crypto.AEADBadTagException) { }
        try { SecureCodec.unseal(DataInputStream(ByteArrayInputStream(wire)), ByteArrayOutputStream(), ByteArray(32) { 8 }); fail("aceitou chave errada") }
        catch (_: javax.crypto.AEADBadTagException) { }
    }

    @Test fun bloco_fora_de_ordem_nao_decifra() {
        val key = ByteArray(32) { 3 }
        val one = sealed(ByteArray(10) { 1 }, key)                       // cada um e o "primeiro bloco" de uma conversa
        // dois primeiros blocos em sequencia: o segundo chega com o contador errado
        val back = ByteArrayOutputStream()
        try { SecureCodec.unseal(DataInputStream(ByteArrayInputStream(one + one)), back, key); fail("aceitou bloco repetido") }
        catch (_: javax.crypto.AEADBadTagException) { }
        assertEquals(10, back.size())                                    // o primeiro passou; o repetido foi barrado
    }

    @Test fun tamanho_absurdo_encerra_sem_ler() {
        val back = ByteArrayOutputStream()
        SecureCodec.unseal(DataInputStream(ByteArrayInputStream(byteArrayOf(0x7f, 0, 0, 0, 1, 2, 3))), back, ByteArray(32))
        assertEquals(0, back.size())
    }

    // ---------------------------------------------------------------- ajustes
    @Test fun ajustes_dizem_o_que_precisa_reiniciar() {
        val s = Settings()
        assertEquals(Settings.REOPEN, s.set("lens", "2"))               // trocar de lente reabre a camera
        assertEquals(Settings.NONE, s.set("lens", "2"))                 // o mesmo valor de novo nao faz nada
        s.set("zoom", 2.5); assertEquals(2.5, s.zoom, 0.0)
        assertEquals(Settings.NONE, s.set("chave_que_nao_existe", 1))
    }

    // ---------------------------------------------------------------- registro de diagnostico
    @Test fun registro_ignora_rede_e_agrupa_repeticoes() {
        Diag.i("marca-de-teste-unica")
        Diag.e(java.net.SocketException("conexao caiu"))                // rede: nao entra
        repeat(3) { Diag.e(IllegalStateException("estado ruim")) }     // o mesmo erro, no mesmo ponto do codigo, tres vezes
        val d = Diag.dump()
        assertTrue(d.contains("marca-de-teste-unica"))
        assertFalse(d.contains("conexao caiu"))
        assertEquals(1, Regex("IllegalStateException: estado ruim").findAll(d).count())
        assertTrue(d.contains("repetiu mais 2 vezes"))
    }

    // ---------------------------------------------------------------- mascara do desfoque de fundo
    @Test fun mascara_ganha_borda_suave_e_distancia_ate_a_pessoa() {
        val w = 128; val h = 64                                         // a metade esquerda e a pessoa
        val src = java.nio.FloatBuffer.allocate(w * h)
        for (y in 0 until h) for (x in 0 until w) src.put(y * w + x, if (x < w / 2) 1f else 0f)
        val o = MaskFx.build(src, w, h, null)
        assertEquals(64, o.w); assertEquals(32, o.h)
        fun soft(x: Int) = o.bytes.get((16 * o.w + x) * 2).toInt() and 0xff
        fun wide(x: Int) = o.bytes.get((16 * o.w + x) * 2 + 1).toInt() and 0xff
        assertEquals(255, soft(4)); assertEquals(0, soft(60))           // longe da borda, a mascara nao muda
        assertTrue(soft(31) in 100..254 && soft(32) in 1..155)          // na borda, sem degrau
        assertEquals(255, wide(2)); assertEquals(0, wide(61))
        assertTrue(wide(31) in 110..150)                                // ~0,5 na borda da pessoa
        assertTrue(wide(36) < wide(33) && wide(40) < wide(36))          // e cai conforme se afasta
        // no tempo: a mascara seguinte anda 60% do caminho
        val gone = java.nio.FloatBuffer.allocate(w * h)
        assertEquals(0.4f, MaskFx.build(gone, w, h, o.cur).cur[16 * o.w + 4], 0.001f)
    }
}
