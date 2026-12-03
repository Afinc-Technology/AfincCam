package br.com.afinc.cam

import java.util.Locale

/**
 * Idioma da interface. Os textos do app sao escritos em portugues no codigo; em ingles, passam por aqui antes de
 * ir para a tela. Primeiro a frase inteira (tabela), depois as frases com um pedaco variavel (regras). O que nao
 * estiver em nenhum dos dois fica como esta, entao um nome dado pelo usuario (preset, LUT) nunca e alterado.
 *
 * O padrao e portugues. Quem trocar para ingles (pelo menu de segurar ou pelo painel) fica em ingles: a escolha e
 * guardada e vale nas proximas vezes.
 */
object L {
    @Volatile var en = false
        private set
    fun set(lang: String) { en = lang == "en" }

    /** Codigo do idioma em uso, para as paginas do painel acompanharem. */
    fun code() = if (en) "en" else "pt"

    private val exact = hashMapOf(
        // leituras do topo
        "LENTE" to "LENS", "OBTURADOR" to "SHUTTER", "MATIZ" to "TINT", "FOCO" to "FOCUS", "COR" to "COLOR",
        "GRAV." to "REC", "ROSTO" to "FACE", "FIXO" to "FIXED",
        // lentes
        "PRINCIPAL" to "MAIN", "FRONTAL" to "FRONT", "EXTERNA" to "EXTERNAL", "Principal" to "Main", "Frontal" to "Front",
        "Externa" to "External",
        // rodape
        "CONEXÃO" to "CONNECTION", "LUPA" to "MAGNIFY", "GRADE" to "GRID", "GUIA" to "GUIDE", "SEGURA" to "SAFE",
        "NÍVEL" to "LEVEL", "HISTOGRAMA" to "HISTOGRAM", "ÁUDIO" to "AUDIO", "ESTAB." to "STAB.", "FOTO" to "PHOTO",
        "TRAVAR" to "LOCK", "TELA" to "SCREEN", "GRAVAR" to "RECORD",
        // faixas de ajuste
        "ÂNGULO" to "ANGLE", "TRAVA AE" to "AE LOCK", "TRAVA WB" to "WB LOCK", "TRAVA AF" to "AF LOCK",
        "CARTÃO" to "CARD", "ZERAR" to "ZERO", "Tungstênio" to "Tungsten", "Fluoresc." to "Fluoresc.", "Sol" to "Sun",
        "Nublado" to "Cloudy", "Sombra" to "Shade", "LUT NA SAÍDA" to "LUT ON OUTPUT", "SEM LUT" to "NO LUT",
        "RUÍDO OFF" to "NOISE OFF", "RUÍDO RÁPIDA" to "NOISE FAST", "RUÍDO ALTA" to "NOISE HIGH",
        "NITIDEZ OFF" to "SHARPEN OFF", "NITIDEZ RÁPIDA" to "SHARPEN FAST", "NITIDEZ ALTA" to "SHARPEN HIGH",
        "PRÉ-GRAV." to "PRE-REC", "CLAQUETE" to "SLATE", "A marcar" to "A mark", "B marcar" to "B mark",
        "WI-FI LIGADO" to "WI-FI ON", "WI-FI DESLIGADO" to "WI-FI OFF", "NOVO CÓDIGO" to "NEW CODE",
        "+ SALVAR" to "+ SAVE", "RESETAR" to "RESET", "NÃO" to "NO", "SIM" to "YES",
        "exposição em manual: o EV só vale no automático" to "manual exposure: EV only applies in auto",
        "o matiz só vale com o WB em Kelvin" to "tint only applies with WB in Kelvin",
        "toque: foca o ponto · toque longo: menu · dois toques: automático" to "tap: focus there · long press: menu · double tap: auto",
        "só o cabo USB conecta · ligue para usar pela rede, sem cabo" to "only the USB cable connects · turn on to use over the network, without a cable",
        "toque no nome aplica · ✕ exclui" to "tap a name to apply · ✕ deletes",
        "Gerar um código novo? Os computadores pareados pela rede terão de parear de novo." to "Generate a new code? Computers paired over the network will have to pair again.",
        "Voltar todos os controles de imagem ao automático?" to "Return all image controls to automatic?",
        // menu de segurar e telas de espera
        "DESLIGAR CÂMERA" to "TURN CAMERA OFF", "LIGAR CÂMERA" to "TURN CAMERA ON", "TRAVAR FOCO AQUI" to "LOCK FOCUS HERE",
        "COPIAR DIAGNÓSTICO" to "COPY DIAGNOSTICS", "Diagnóstico copiado" to "Diagnostics copied",
        "LIGAR TELA" to "TURN SCREEN ON", "DESLIGAR TELA" to "TURN SCREEN OFF", "FECHAR" to "CLOSE",
        "TRAVADO  ·  segure para destravar" to "LOCKED  ·  hold to unlock",
        "câmera desligada\n\nsegure na tela para ligar" to "camera off\n\nhold the screen to turn it on",
        "câmera em espera (ninguém estava usando)\n\ntoque na tela para ligar" to "camera on standby (nobody was using it)\n\ntap the screen to turn it on",
        "monitor desligado\n\ntoque para ligar  ·  segure para o menu" to "monitor off\n\ntap to turn on  ·  hold for the menu",
        // avisos
        "Nenhum seletor de arquivos disponível" to "No file picker available",
        "Não é uma LUT 3D .cube válida (até 65 pontos)" to "Not a valid 3D .cube LUT (up to 65 points)",
        "Foto salva em Pictures/AfincCam" to "Photo saved to Pictures/AfincCam",
        "Não foi possível salvar a foto" to "Could not save the photo",
        "cartão cinza ou branco aqui" to "gray or white card here", "NO AR" to "ON AIR",
        // microfones e servico
        "Fone com fio" to "Wired headset", "Afinc Cam ativo" to "Afinc Cam running",
        // erros do motor
        "nenhuma camera disponivel" to "no camera available", "camera desconectada" to "camera disconnected",
        "sessao da camera recusada" to "camera session refused", "sem acesso ao armazenamento" to "no access to storage",
        "arquivo nao abriu" to "could not open the file"
    )

    private val rules: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        Regex("^TECLAS: (.+)$") to { m -> "KEYS: " + t(m.groupValues[1]) },
        Regex("^acima de ISO (\\d+) o ganho é digital: mais ruído$") to { m -> "above ISO ${m.groupValues[1]} the gain is digital: more noise" },
        Regex("^PRÉ (\\d+) s$") to { m -> "PRE ${m.groupValues[1]} s" },
        Regex("^LAPSO (.+)$") to { m -> "LAPSE " + m.groupValues[1].replace(',', '.') },
        Regex("^CENA (\\d+)$") to { m -> "SCENE ${m.groupValues[1]}" },
        Regex("^TOMADA (\\d+)$") to { m -> "TAKE ${m.groupValues[1]}" },
        Regex("^grava a (\\d+) Mb/s$") to { m -> "records at ${m.groupValues[1]} Mb/s" },
        Regex("^CÓDIGO  (.+)$") to { m -> "CODE  ${m.groupValues[1]}" },
        Regex("^CÓDIGO PARA CONECTAR   (.+)$") to { m -> "CODE TO CONNECT   ${m.groupValues[1]}" },
        Regex("^pedido uma vez a cada computador na rede \\((\\d+) pareados?\\)$") to { m -> "asked once per computer on the network (${m.groupValues[1]} paired)" },
        Regex("^ESPERA AUTOMÁTICA: NUNCA$") to { _ -> "AUTO STANDBY: NEVER" },
        Regex("^ESPERA AUTOMÁTICA: (\\d+) MIN$") to { m -> "AUTO STANDBY: ${m.groupValues[1]} MIN" },
        Regex("^Excluir a LUT \"(.*)\"\\?$") to { m -> "Delete the LUT \"${m.groupValues[1]}\"?" },
        Regex("^Excluir o preset \"(.*)\"\\?$") to { m -> "Delete the preset \"${m.groupValues[1]}\"?" },
        Regex("^Preset \"(.*)\" aplicado$") to { m -> "Preset \"${m.groupValues[1]}\" applied" },
        Regex("^Salvo como \"(.*)\"$") to { m -> "Saved as \"${m.groupValues[1]}\"" },
        Regex("^LUT \"(.*)\" importada$") to { m -> "LUT \"${m.groupValues[1]}\" imported" },
        Regex("^(.*) QUENTE$") to { m -> m.groupValues[1] + " HOT" },
        Regex("^Telefone( .*)?$") to { m -> "Phone" + m.groupValues[1] },
        Regex("^(Principal|Frontal|Externa|PRINCIPAL|FRONTAL|EXTERNA) (\\d+)$") to { m -> t(m.groupValues[1]) + " " + m.groupValues[2] },
        Regex("^Traseira (\\d+)$") to { m -> "Rear ${m.groupValues[1]}" },
        Regex("^TRASEIRA (\\d+)$") to { m -> "REAR ${m.groupValues[1]}" },
        Regex("^Transmitindo na porta (\\d+)$") to { m -> "Streaming on port ${m.groupValues[1]}" },
        Regex("^Erro: (.*)$") to { m -> "Error: " + t(m.groupValues[1]) },
        Regex("^gravacao nao iniciou: (.*)$") to { m -> "recording did not start: ${m.groupValues[1]}" },
        Regex("^falha ao abrir: (.*)$") to { m -> "failed to open: ${m.groupValues[1]}" },
        Regex("^erro da camera (.*)$") to { m -> "camera error ${m.groupValues[1]}" },
        Regex("^encoder recusou (.*)$") to { m -> "encoder refused ${m.groupValues[1]}" }
    )

    /** Traduz o texto se o idioma for ingles; espacos nas pontas sao preservados. */
    fun t(s: String): String {
        if (!en || s.isEmpty()) return s
        val core = s.trim(' ')
        if (core.isEmpty()) return s
        val lead = s.substring(0, s.indexOf(core)); val trail = s.substring(lead.length + core.length)
        exact[core]?.let { return lead + it + trail }
        for ((re, f) in rules) re.matchEntire(core)?.let { return lead + f(it) + trail }
        return s
    }
}
