namespace AfincCam.App;

/// <summary>
/// O protocolo do Afinc Cam, do lado do Windows: portas e nomes dos comandos. A referencia de todos os lados e o
/// arquivo protocol.json na raiz do repositorio; um teste confere que este arquivo bate com ele.
/// </summary>
public static class Proto
{
    public const int HttpPort = 8080;           // telefone: paginas, estado e os WebSockets de video e de controle
    public const int SecurePort = 8444;         // telefone: canal cifrado para a rede
    public const int DiscoveryPort = 8095;      // telefone: descoberta por UDP na rede local

    /// <summary>Nomes dos comandos (os mesmos de /do?t=...).</summary>
    public static class Cmd
    {
        public const string Set = "set";
        public const string RecToggle = "rec_toggle";
        public const string CamToggle = "cam_toggle";
        public const string LensNext = "lens_next";
        public const string Photo = "photo";
        public const string PresetIndex = "preset_index";
        public const string PresetLoad = "preset_load";
    }
}
