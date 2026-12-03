package br.com.afinc.cam

/**
 * O protocolo do Afinc Cam, do lado do telefone: portas, tipos de mensagem do video e nomes dos comandos.
 * A referencia de todos os lados (telefone, aplicativo do Windows, paginas e scripts) e o arquivo protocol.json na
 * raiz do repositorio; um teste confere que este arquivo e os dos outros lados batem com ele.
 */
object Proto {
    const val HTTP_PORT = 8080          // paginas, estado e os WebSockets de video e de controle
    const val GUEST_PORT = 8081         // interna: quem chega pelo canal cifrado ainda sem pareamento
    const val SECURE_PORT = 8444        // canal cifrado para a rede
    const val DISCOVERY_PORT = 8095     // descoberta por UDP na rede local

    /** Primeiro byte de cada mensagem binaria do /stream. */
    const val MSG_KEY = 1               // quadro-chave de video
    const val MSG_DELTA = 2             // quadro de video que depende do anterior
    const val MSG_AUDIO = 3             // audio PCM

    /** Nomes dos comandos (campo "t" no WebSocket de controle e em /do?t=...). */
    object Cmd {
        const val PING = "ping"
        const val IDR = "idr"
        const val STATS = "stats"
        const val GET = "get"
        const val VIS = "vis"
        const val SET = "set"
        const val CAM = "cam"
        const val CAM_TOGGLE = "cam_toggle"
        const val SCREEN = "screen"
        const val TOUCH = "touch"
        const val REC_START = "rec_start"
        const val REC_STOP = "rec_stop"
        const val REC_TOGGLE = "rec_toggle"
        const val PHOTO = "photo"
        const val LENS_NEXT = "lens_next"
        const val PRESET_SAVE = "preset_save"
        const val PRESET_LOAD = "preset_load"
        const val PRESET_DEL = "preset_del"
        const val PRESET_INDEX = "preset_index"
        const val RESET = "reset"
        const val WB_CARD = "wb_card"
        const val LUT_CHUNK = "lut_chunk"
        const val LUT_DEL = "lut_del"
        const val AUTO_OFF = "auto_off"
        const val NET = "net"
        const val LANG = "lang"
        const val TEST = "test"
    }
}
