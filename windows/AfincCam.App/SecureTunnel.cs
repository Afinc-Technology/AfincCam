using System.Buffers.Binary;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;

namespace AfincCam.App;

/// <summary>
/// Canal cifrado com o telefone pela rede (o par do Secure.kt do app). Cada conexao local que o repasse recebe
/// vira uma conexao cifrada: troca de chaves descartaveis (ECDH P-256), chaves da conversa derivadas do segredo
/// combinado e, com o computador ja pareado, tambem da chave do pareamento, que assim nunca passa pela rede.
/// Depois, cada bloco vai como [tamanho][AES-256-GCM], com um contador por sentido.
/// </summary>
public static class SecureTunnel
{
    public const int Port = Proto.SecurePort;
    private const int MaxBlock = 1 << 17;

    /// <summary>Liga os dois lados ate um deles fechar. token = chave do pareamento, ou null antes de parear.</summary>
    public static async Task Run(NetworkStream local, NetworkStream net, string? token, CancellationToken ct)
    {
        using var ecdh = ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);
        byte[] pub = ecdh.PublicKey.ExportSubjectPublicKeyInfo();
        byte[] nc = RandomNumberGenerator.GetBytes(16);
        byte[] tok = token != null ? Encoding.UTF8.GetBytes(token) : [];

        var hello = new byte[4 + 1 + 8 + 16 + 2 + pub.Length];
        Encoding.ASCII.GetBytes("AFC1").CopyTo(hello, 0);
        hello[4] = (byte)(token != null ? 1 : 0);
        if (token != null) SHA256.HashData(tok).AsSpan(0, 8).CopyTo(hello.AsSpan(5));
        nc.CopyTo(hello, 13);
        BinaryPrimitives.WriteUInt16BigEndian(hello.AsSpan(29), (ushort)pub.Length);
        pub.CopyTo(hello, 31);
        await net.WriteAsync(hello, ct);

        using var hs = CancellationTokenSource.CreateLinkedTokenSource(ct);
        hs.CancelAfter(5000);
        var head = new byte[18];
        await net.ReadExactlyAsync(head, hs.Token);
        int n = BinaryPrimitives.ReadUInt16BigEndian(head.AsSpan(16));
        if (n is <= 0 or > 512) return;
        var peerPub = new byte[n];
        await net.ReadExactlyAsync(peerPub, hs.Token);

        using var peer = ECDiffieHellman.Create();
        peer.ImportSubjectPublicKeyInfo(peerPub, out _);
        byte[] shared = ecdh.DeriveRawSecretAgreement(peer.PublicKey);
        byte[] ikm = [.. shared, .. tok];
        byte[] salt = [.. nc, .. head.AsSpan(0, 16)];
        byte[] kOut = HKDF.DeriveKey(HashAlgorithmName.SHA256, ikm, 32, salt, Encoding.ASCII.GetBytes("afc c2s"));
        byte[] kIn = HKDF.DeriveKey(HashAlgorithmName.SHA256, ikm, 32, salt, Encoding.ASCII.GetBytes("afc s2c"));

        await Task.WhenAny(Seal(local, net, kOut, ct), Unseal(net, local, kIn, ct));
    }

    private static void Nonce(Span<byte> nonce, ulong n)
    {
        nonce.Clear();
        BinaryPrimitives.WriteUInt64BigEndian(nonce[4..], n);
    }

    private static async Task Seal(NetworkStream src, NetworkStream dst, byte[] key, CancellationToken ct)
    {
        using var aes = new AesGcm(key, 16);
        var buf = new byte[32768];
        var outb = new byte[4 + buf.Length + 16];
        var nonce = new byte[12];
        ulong n = 0;
        while (true)
        {
            int r = await src.ReadAsync(buf, ct);
            if (r <= 0) return;
            Nonce(nonce, n++);
            BinaryPrimitives.WriteInt32BigEndian(outb, r + 16);
            aes.Encrypt(nonce, buf.AsSpan(0, r), outb.AsSpan(4, r), outb.AsSpan(4 + r, 16));
            await dst.WriteAsync(outb.AsMemory(0, 4 + r + 16), ct);
        }
    }

    private static async Task Unseal(NetworkStream src, NetworkStream dst, byte[] key, CancellationToken ct)
    {
        using var aes = new AesGcm(key, 16);
        var len = new byte[4];
        var buf = new byte[MaxBlock];
        var plain = new byte[MaxBlock];
        var nonce = new byte[12];
        ulong n = 0;
        while (true)
        {
            try { await src.ReadExactlyAsync(len, ct); } catch (EndOfStreamException) { return; }
            int l = BinaryPrimitives.ReadInt32BigEndian(len);
            if (l < 16 || l > MaxBlock) return;
            await src.ReadExactlyAsync(buf.AsMemory(0, l), ct);
            Nonce(nonce, n++);
            aes.Decrypt(nonce, buf.AsSpan(0, l - 16), buf.AsSpan(l - 16, 16), plain.AsSpan(0, l - 16));   // bloco adulterado: estoura e a conexao cai
            await dst.WriteAsync(plain.AsMemory(0, l - 16), ct);
        }
    }
}
