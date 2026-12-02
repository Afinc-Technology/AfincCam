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
        private static readonly byte[] _frame = new byte[Shared.FrameBytes];
        private static readonly byte[] _black = MakeBlack();
        private static TcpClient? _client;
        private static NetworkStream? _stream;
        private static bool _have;
        private static long _retryAt;

        private static byte[] MakeBlack()
        {
            var b = new byte[Shared.FrameBytes];
            int y = Shared.Width * Shared.Height;
            Array.Fill(b, (byte)16, 0, y);
            Array.Fill(b, (byte)128, y, b.Length - y);
            return b;
        }

        /// <summary>Copia o quadro mais recente (ou preto) para o buffer da amostra.</summary>
        public static void CopyLatest(nint destination, int capacity)
        {
            lock (_lock)
            {
                Pull();
                Marshal.Copy(_have ? _frame : _black, 0, destination, Math.Min(capacity, Shared.FrameBytes));
            }
        }

        private static void Pull()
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

                _stream.WriteByte(1);                       // "manda um quadro"
                int status = _stream.ReadByte();            // 1 = segue um quadro; 0 = ainda nao ha imagem
                if (status == 1)
                {
                    int n = 0;
                    while (n < _frame.Length)
                    {
                        int r = _stream.Read(_frame, n, _frame.Length - n);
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
