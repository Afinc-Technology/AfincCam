using System;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;

namespace AfincCam.Source
{
    /// <summary>
    /// De onde o driver tira a imagem. O driver roda dentro de um servico do Windows (Frame Server), em outra
    /// sessao; o aplicativo Afinc Cam, na sessao do usuario, decodifica o video do telefone. Os dois conversam por
    /// uma porta local: o driver pede um quadro, o aplicativo responde com o mais recente em NV12.
    /// Sem aplicativo ou sem telefone, a camera mostra preto.
    /// </summary>
    internal static class FrameFeed
    {
        private static readonly object _lock = new();
        private static readonly byte[] _frame = new byte[Shared.MaxFrameBytes];
        private static readonly byte[]?[] _black = new byte[]?[Shared.FormatCount];
        private static TcpClient? _client;
        private static NetworkStream? _stream;
        private static bool _have;
        private static long _retryAt;

        /// <summary>Quais formatos o aplicativo quer que a camera ofereca (um bit por formato). Sem resposta: so o primeiro.</summary>
        public static int AskFormats()
        {
            try
            {
                using var c = new TcpClient { NoDelay = true };
                if (!c.ConnectAsync(IPAddress.Loopback, Shared.FeedPort).Wait(300)) return 1;
                c.ReceiveTimeout = 500; c.SendTimeout = 500;
                var s = c.GetStream();
                s.WriteByte(Shared.AskFormats);
                int mask = s.ReadByte();
                return mask > 0 && mask < (1 << Shared.FormatCount) ? mask | 1 : 1;
            }
            catch { return 1; }
        }

        private static byte[] Black(int fmt)
        {
            var b = _black[fmt];
            if (b != null) return b;
            b = new byte[Shared.BytesOf(fmt)];
            int y = Shared.FormatW[fmt] * Shared.FormatH[fmt];
            Array.Fill(b, (byte)16, 0, y);
            Array.Fill(b, (byte)128, y, b.Length - y);
            return _black[fmt] = b;
        }

        /// <summary>Copia o quadro mais recente (ou preto), no formato pedido, para o buffer da amostra.</summary>
        public static void CopyLatest(nint destination, int capacity, int fmt)
        {
            lock (_lock)
            {
                Pull(fmt);
                Marshal.Copy(_have ? _frame : Black(fmt), 0, destination, Math.Min(capacity, Shared.BytesOf(fmt)));
            }
        }

        /// <summary>O mesmo, para memoria em linhas (cada linha comeca a 'pitch' bytes da anterior).</summary>
        public static void CopyLatest2D(nint scan0, int pitch, int fmt)
        {
            lock (_lock)
            {
                Pull(fmt);
                var src = _have ? _frame : Black(fmt);
                int w = Shared.FormatW[fmt], h = Shared.FormatH[fmt];
                if (pitch < w) return;
                for (int y = 0; y < h; y++) Marshal.Copy(src, y * w, scan0 + (nint)y * pitch, w);                       // luz
                nint uv = scan0 + (nint)h * pitch;
                for (int y = 0; y < h / 2; y++) Marshal.Copy(src, w * h + y * w, uv + (nint)y * pitch, w);             // cor
            }
        }

        private static void Pull(int fmt)
        {
            try
            {
                if (_stream == null)
                {
                    if (Environment.TickCount64 < _retryAt)
                        return;

                    var c = new TcpClient { NoDelay = true };
                    if (!c.ConnectAsync(IPAddress.Loopback, Shared.FeedPort).Wait(150))
                    {
                        c.Dispose();
                        throw new TimeoutException();
                    }
                    c.ReceiveTimeout = 250;
                    c.SendTimeout = 250;
                    _client = c;
                    _stream = c.GetStream();
                }

                _stream.WriteByte((byte)(fmt + 1));         // "manda um quadro neste formato" (1 = 1280x720, o das versoes antigas)
                int status = _stream.ReadByte();            // 1 = segue um quadro; 0 = ainda nao ha imagem
                if (status == 1)
                {
                    int n = 0;
                    int want = Shared.BytesOf(fmt);
                    while (n < want)
                    {
                        int r = _stream.Read(_frame, n, want - n);
                        if (r <= 0) throw new EndOfStreamException();
                        n += r;
                    }
                    _have = true;
                }
                else if (status == 0) _have = false;
                else throw new EndOfStreamException();
            }
            catch
            {
                try { _client?.Dispose(); } catch { }
                _client = null;
                _stream = null;
                _have = false;
                _retryAt = Environment.TickCount64 + 1000;
            }
        }
    }
}
