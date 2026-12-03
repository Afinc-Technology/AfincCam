using AfincCam.Source;
using DirectN;

namespace AfincCam.App;

/// <summary>
/// A camera "Afinc Cam" no Windows (camera virtual do Windows 11). Ela existe enquanto este aplicativo a mantiver
/// criada: aparece nos programas quando o telefone esta conectado e some quando e removida.
/// </summary>
public sealed class VirtualCamera
{
    private IComObject<IMFVirtualCamera>? _camera;
    private bool _mfStarted;

    public bool Active => _camera != null;
    public string? Error { get; private set; }

    public bool Start()
    {
        if (_camera != null) return true;
        try
        {
            if (!_mfStarted) { MFFunctions.MFStartup(); _mfStarted = true; }
            var hr = Functions.MFCreateVirtualCamera(
                __MIDL___MIDL_itf_mfvirtualcamera_0000_0000_0001.MFVirtualCameraType_SoftwareCameraSource,
                __MIDL___MIDL_itf_mfvirtualcamera_0000_0000_0002.MFVirtualCameraLifetime_Session,
                __MIDL___MIDL_itf_mfvirtualcamera_0000_0000_0003.MFVirtualCameraAccess_CurrentUser,
                Shared.FriendlyName,
                "{" + Shared.ClsidSource + "}",
                null,
                0,
                out var camera);
            if (hr.IsSuccess)
            {
                var c = new ComObject<IMFVirtualCamera>(camera);
                hr = c.Object.Start(null);
                if (hr.IsSuccess) { _camera = c; Error = null; return true; }
                try { c.Object.Remove(); } catch { }
                c.Dispose();
            }
            Error = hr.Value == unchecked((int)0x80070005) || hr.Value == unchecked((int)0x80040154)
                ? L.T("o driver da câmera não está instalado (instale o Afinc Cam de novo)")
                : L.T("a câmera não iniciou") + $" ({hr})";
        }
        catch (Exception e) { Error = e.Message; }
        return false;
    }

    public void Stop()
    {
        var c = _camera;
        _camera = null;
        if (c == null) return;
        try { c.Object.Remove(); } catch { }
        try { c.Dispose(); } catch { }
    }
}
