; Instalador do Afinc Cam para Windows (Inno Setup 6). Monte com windows\montar-instalador.cmd.
; Quem instala so da dois cliques: o Setup traz o aplicativo, o driver da camera, o adb e o app do telefone,
; e baixa o .NET se o computador ainda nao tiver.

#ifndef Stage
  #error Passe /DStage=pasta com as subpastas app e driver
#endif
#ifndef AppVer
  #define AppVer "1.0.0"
#endif

[Setup]
AppId={{6F0B8E5C-3C0B-4D0E-9E0D-AF1CCA0D0001}
AppName=Afinc Cam
AppVersion={#AppVer}
AppPublisher=Afinc Technology
AppPublisherURL=https://www.afinc.com.br/
DefaultDirName={autopf}\AfincCam
DisableDirPage=yes
DisableProgramGroupPage=yes
DisableReadyPage=yes
PrivilegesRequired=admin
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0.22000
OutputDir=..\dist
OutputBaseFilename=AfincCam-Setup
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
SetupIconFile=..\AfincCam.App\afinccam.ico
UninstallDisplayName=Afinc Cam
UninstallDisplayIcon={app}\app\AfincCam.exe
CloseApplications=no

ShowLanguageDialog=no

[Languages]
Name: "en"; MessagesFile: "compiler:Default.isl"
Name: "pt"; MessagesFile: "compiler:Languages\BrazilianPortuguese.isl"

[CustomMessages]
en.RegCam=Registering the Afinc Cam camera...
pt.RegCam=Registrando a câmera Afinc Cam...
en.OpenApp=Open Afinc Cam
pt.OpenApp=Abrir o Afinc Cam
en.DotNetGet=Downloading .NET 10 (required by Afinc Cam)...
pt.DotNetGet=Baixando o .NET 10 (necessário para o Afinc Cam)...
en.DotNetInstallFail=Could not install .NET 10. Install the ".NET Desktop Runtime 10 (x64)" and run this installer again.
pt.DotNetInstallFail=Não foi possível instalar o .NET 10. Instale o ".NET Desktop Runtime 10 (x64)" e rode este instalador de novo.
en.DotNetDownloadFail=Could not download .NET 10 (no internet?). Install the ".NET Desktop Runtime 10 (x64)" and run this installer again.
pt.DotNetDownloadFail=Não foi possível baixar o .NET 10 (sem internet?). Instale o ".NET Desktop Runtime 10 (x64)" e rode este instalador de novo.

[Files]
Source: "{#Stage}\app\*"; DestDir: "{app}\app"; Flags: recursesubdirs ignoreversion
Source: "{#Stage}\driver\*"; DestDir: "{app}\driver"; Flags: recursesubdirs ignoreversion

[Icons]
Name: "{autoprograms}\Afinc Cam"; Filename: "{app}\app\AfincCam.exe"

[InstallDelete]
; versoes de desenvolvimento subiam um helper em Node pelo Inicializar; o aplicativo agora faz esse trabalho
Type: files; Name: "{userstartup}\Afinc Cam Helper.lnk"

[Run]
Filename: "{sys}\regsvr32.exe"; Parameters: "/s ""{app}\driver\AfincCam.Source.comhost.dll"""; StatusMsg: "{cm:RegCam}"; Flags: runhidden
Filename: "{app}\app\AfincCam.exe"; Parameters: "--autostart"; Description: "{cm:OpenApp}"; Flags: nowait postinstall runasoriginaluser skipifsilent

[UninstallRun]
Filename: "{sys}\taskkill.exe"; Parameters: "/f /im AfincCam.exe"; Flags: runhidden; RunOnceId: "fechar"
Filename: "{sys}\net.exe"; Parameters: "stop FrameServer /y"; Flags: runhidden; RunOnceId: "frameserver"
Filename: "{sys}\regsvr32.exe"; Parameters: "/s /u ""{app}\driver\AfincCam.Source.comhost.dll"""; Flags: runhidden; RunOnceId: "driver"
Filename: "{sys}\reg.exe"; Parameters: "delete HKCU\Software\Microsoft\Windows\CurrentVersion\Run /v AfincCam /f"; Flags: runhidden; RunOnceId: "inicio"

[Code]
const
  DotNetUrl = 'https://aka.ms/dotnet/10.0/windowsdesktop-runtime-win-x64.exe';

function HasDotNet10(): Boolean;
var
  f: TFindRec;
begin
  Result := FindFirst(ExpandConstant('{commonpf64}\dotnet\shared\Microsoft.WindowsDesktop.App\10.*'), f);
  if Result then FindClose(f);
end;

procedure Quiet(const exe, params: String);
var
  code: Integer;
begin
  Exec(exe, params, '', SW_HIDE, ewWaitUntilTerminated, code);
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  code: Integer;
  old: String;
begin
  Result := '';
  // solta os arquivos de uma instalacao anterior: o aplicativo e o servico de cameras do Windows (que carrega o driver)
  Quiet(ExpandConstant('{sys}\taskkill.exe'), '/f /im AfincCam.exe');
  Quiet(ExpandConstant('{sys}\net.exe'), 'stop FrameServer /y');
  Quiet(ExpandConstant('{sys}\net.exe'), 'stop FrameServerMonitor /y');
  old := ExpandConstant('{app}\driver\AfincCam.Source.comhost.dll');
  if FileExists(old) then Quiet(ExpandConstant('{sys}\regsvr32.exe'), '/s /u "' + old + '"');

  if not HasDotNet10() then
  begin
    try
      WizardForm.PreparingLabel.Caption := CustomMessage('DotNetGet');
      DownloadTemporaryFile(DotNetUrl, 'dotnet-desktop.exe', '', nil);
      if (not Exec(ExpandConstant('{tmp}\dotnet-desktop.exe'), '/install /quiet /norestart', '', SW_SHOW, ewWaitUntilTerminated, code))
         or ((code <> 0) and (code <> 3010) and (code <> 1638)) then
        Result := CustomMessage('DotNetInstallFail');
    except
      Result := CustomMessage('DotNetDownloadFail');
    end;
  end;
end;
