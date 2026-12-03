using System.Globalization;
using System.Text.Json;

namespace AfincCam.App;

/// <summary>
/// Idioma do aplicativo. Os textos sao escritos em portugues no codigo; em ingles, passam por L.T(), que procura a
/// frase na tabela abaixo. O que nao estiver na tabela sai como esta.
/// O padrao e portugues. O menu da bandeja troca para ingles; a escolha fica em "Lang" no
/// %LOCALAPPDATA%\AfincCam\config.json ("pt" ou "en") e vale nas proximas vezes.
/// </summary>
public static class L
{
    public static readonly bool En = Detect();

    private static bool Detect()
    {
        try
        {
            using var doc = JsonDocument.Parse(File.ReadAllText(Config.FilePath));
            return doc.RootElement.TryGetProperty("Lang", out var v) && v.GetString() == "en";
        }
        catch { return false; }
    }

    private static readonly Dictionary<string, string> Table = new()
    {
        // menu da bandeja
        ["Abrir painel"] = "Open panel",
        ["Sair"] = "Quit",
        ["Idioma"] = "Language",
        ["Iniciar com o Windows"] = "Start with Windows",
        ["Adicionar a câmera ao OBS"] = "Add the camera to OBS",
        ["Instalar o app no telefone (USB)"] = "Install the app on the phone (USB)",
        ["Apagar a tela do telefone (USB)"] = "Turn the phone screen off (USB)",
        ["Acender a tela do telefone (USB)"] = "Turn the phone screen on (USB)",
        ["Som do telefone no Windows"] = "Phone sound on Windows",
        ["Preset com o nome da cena do OBS"] = "Preset named after the OBS scene",
        ["Atalhos de teclado"] = "Keyboard shortcuts",
        ["Ver os atalhos…"] = "View shortcuts…",
        ["Copiar diagnóstico"] = "Copy diagnostics",
        ["Diagnóstico copiado. Cole onde for enviar."] = "Diagnostics copied. Paste it wherever you are sending it.",
        ["Não consegui copiar: "] = "Could not copy: ",
        ["Conectar também por Wi-Fi"] = "Also connect over Wi-Fi",
        ["Formatos da câmera do Windows"] = "Windows camera formats",
        ["1280×720 (sempre)"] = "1280×720 (always)",
        ["Em pé: 576×1024 e 1152×2048"] = "Upright: 576×1024 and 1152×2048",
        ["Desligado"] = "Off",
        ["Escolha o cabo virtual (CABLE Input): a outra ponta vira o microfone"] = "Choose the virtual cable (CABLE Input): its other end becomes the microphone",
        ["Para virar microfone no Meet/Teams, instale um cabo de áudio virtual (ex.: VB-CABLE)"] = "To use it as a microphone in Meet/Teams, install a virtual audio cable (e.g. VB-CABLE)",
        // estado
        ["procurando o telefone…"] = "looking for the phone…",
        ["telefone na rede: digite o código no painel"] = "phone on the network: type the code in the panel",
        ["telefone no USB: abra o Afinc Cam nele"] = "phone on USB: open Afinc Cam on it",
        ["conecte o telefone pelo cabo USB"] = "connect the phone with the USB cable",
        ["câmera parada"] = "camera stopped",
        ["câmera pronta"] = "camera ready",
        ["em uso"] = "in use",
        ["erro: "] = "error: ",
        [" cifrado"] = " encrypted",
        ["porta 8093 ocupada: "] = "port 8093 in use: ",
        ["o driver da câmera não está instalado (instale o Afinc Cam de novo)"] = "the camera driver is not installed (run the Afinc Cam installer again)",
        ["a câmera não iniciou"] = "the camera did not start",
        ["o decodificador não carregou"] = "the decoder did not load",
        ["CÂMERA EM ESPERA"] = "CAMERA ON STANDBY",
        ["AGUARDANDO O TELEFONE"] = "WAITING FOR THE PHONE",
        // mensagens
        ["Conecte o telefone primeiro."] = "Connect the phone first.",
        ["   (em uso por outro programa)"] = "   (in use by another program)",
        ["Os atalhos estão desligados no menu.\n\n"] = "Shortcuts are turned off in the menu.\n\n",
        ["\n\nPara trocar, edite o arquivo abaixo e reabra o Afinc Cam:\n"] = "\n\nTo change them, edit the file below and reopen Afinc Cam:\n",
        ["\n\nBotões externos (Stream Deck etc.) podem chamar o mesmo comando por endereço, por exemplo:\nhttp://127.0.0.1:8080/do?t=rec_toggle"] =
            "\n\nExternal buttons (Stream Deck etc.) can call the same command by URL, for example:\nhttp://127.0.0.1:8080/do?t=rec_toggle",
        ["Afinc Cam — atalhos"] = "Afinc Cam — shortcuts",
        ["gravar / parar"] = "record / stop",
        ["ligar / desligar a câmera"] = "camera on / off",
        ["próxima lente"] = "next lens",
        ["foto"] = "photo",
        ["App instalado no telefone."] = "App installed on the phone.",
        ["O telefone tem uma versão anterior do Afinc Cam, assinada com outra chave (até a 1.6.0).\n\nDesinstale o Afinc Cam do telefone e instale de novo. Os presets e o pareamento se perdem; as gravações e as fotos ficam."] =
            "The phone has an earlier version of Afinc Cam, signed with a different key (up to 1.6.0).\n\nUninstall Afinc Cam from the phone and install it again. Presets and pairing are lost; recordings and photos stay.",
        ["Não foi possível instalar pelo cabo.\n\n"] = "Could not install over the cable.\n\n",
        ["\n\nO telefone precisa estar com a depuração USB ligada (e, em Xiaomi, \"Instalar via USB\"). "] =
            "\n\nThe phone needs USB debugging turned on (and, on Xiaomi, \"Install via USB\"). ",
        ["Outra forma: copie o arquivo AfincCam.apk para o telefone e abra-o lá."] = "Another way: copy the AfincCam.apk file to the phone and open it there.",
        ["O painel precisa do WebView2 Runtime (já vem no Windows 11).\n\n"] = "The panel needs the WebView2 Runtime (it comes with Windows 11).\n\n",
        ["adb não encontrado"] = "adb not found",
        ["sem resposta do telefone (o cabo está conectado e a depuração USB ligada?)"] = "no answer from the phone (is the cable connected and USB debugging on?)",
        // OBS
        ["Não consegui falar com o OBS.\n\nAbra o OBS e, em Ferramentas → Configurações do servidor WebSocket, ligue o servidor na porta 4455 sem autenticação."] =
            "Could not talk to OBS.\n\nOpen OBS and, in Tools → WebSocket Server Settings, turn the server on at port 4455 without authentication.",
        ["A fonte \"Afinc Cam\" já existe no OBS."] = "The \"Afinc Cam\" source already exists in OBS.",
        ["O OBS não informou a cena atual."] = "OBS did not report the current scene.",
        ["Fonte \"Afinc Cam\" criada na cena \"{0}\".\n\nPara os controles dentro do OBS: Docks → Docks de navegador personalizados → http://{1}/dock"] =
            "Source \"Afinc Cam\" created in the scene \"{0}\".\n\nFor the controls inside OBS: Docks → Custom Browser Docks → http://{1}/dock",
        ["O OBS recusou criar a fonte."] = "OBS refused to create the source.",
        ["Erro ao falar com o OBS: "] = "Error talking to OBS: ",
    };

    /// <summary>O texto no idioma em uso.</summary>
    public static string T(string pt) => En && Table.TryGetValue(pt, out var en) ? en : pt;
}
