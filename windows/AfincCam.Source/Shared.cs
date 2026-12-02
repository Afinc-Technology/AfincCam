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
    }
}
