namespace AfincCam.Source
{
    /// <summary>Identidade da camera, partilhada entre o driver e o aplicativo.</summary>
    public static class Shared
    {
        public const string ClsidSource = "1a36ba7e-a463-4733-a07a-3191430a0f43";
        public const string FriendlyName = "Afinc Cam";
        public const int Width = 1280;
        public const int Height = 720;
        public const int Fps = 30;
        public const int FrameBytes = Width * Height * 3 / 2;     // NV12
        public const int FeedPort = 8093;                         // o aplicativo entrega os quadros ao driver por aqui (so loopback)

        // Formatos que a camera oferece aos programas. O primeiro e o padrao (e o unico das versoes antigas).
        // Os dois ultimos sao em pe (9:16), para quem transmite na vertical. As larguras sao multiplas de 64 de
        // proposito: os programas que leem a camera por DirectShow (o OBS, por exemplo) recebem a imagem torta em
        // larguras como 720 e 1080, porque o Windows alinha cada linha a 64 no caminho.
        public static readonly int[] FormatW = { 1280, 1920, 576, 1152 };
        public static readonly int[] FormatH = { 720, 1080, 1024, 2048 };
        public const int FormatCount = 4;
        public const int MaxFrameBytes = 1152 * 2048 * 3 / 2;
        // O driver pergunta ao aplicativo quais formatos oferecer: manda este byte e recebe um byte com um bit por
        // formato. Muitos programas escolhem sozinhos o maior formato da camera; por isso os formatos em pe so
        // entram quando quem usa pede (senao a Camera do Windows, por exemplo, abriria em pe com faixas pretas).
        public const byte AskFormats = 0xF0;
        public static int BytesOf(int format) => FormatW[format] * FormatH[format] * 3 / 2;
    }
}
