# Monta o instalador do Afinc Cam para Windows: windows\dist\AfincCam-Setup.exe
# (ferramenta de quem desenvolve; quem usa so da dois cliques no Setup).
# Precisa de: .NET 10 SDK, Inno Setup 6, o adb (Android platform-tools) e o APK ja compilado (gradlew assembleDebug).
param([string]$Versao = '1.0.0')

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here
$stage = Join-Path $env:TEMP 'afinccam-setup-stage'
if (Test-Path $stage) { Remove-Item $stage -Recurse -Force }

Write-Host 'Compilando o aplicativo e o driver...'
dotnet publish (Join-Path $here 'AfincCam.Source\AfincCam.Source.csproj') -c Release -o (Join-Path $stage 'driver') -nologo -v q
if ($LASTEXITCODE -ne 0) { throw 'falha ao compilar o driver' }
dotnet publish (Join-Path $here 'AfincCam.App\AfincCam.App.csproj') -c Release -o (Join-Path $stage 'app') -nologo -v q -p:Version=$Versao
if ($LASTEXITCODE -ne 0) { throw 'falha ao compilar o aplicativo' }

# adb: e o que cria o tunel USB com o telefone
$adb = (Get-Command adb -ErrorAction SilentlyContinue).Source
if (-not $adb) { $adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe' }
if (-not (Test-Path $adb)) { throw 'adb nao encontrado (instale o Android platform-tools)' }
$tools = Join-Path $stage 'app\tools'
New-Item -ItemType Directory -Path $tools -Force | Out-Null
foreach ($f in 'adb.exe', 'AdbWinApi.dll', 'AdbWinUsbApi.dll') { Copy-Item (Join-Path (Split-Path $adb) $f) $tools }

# o app do telefone vai junto, para instalar pelo menu do aplicativo ou copiando o arquivo
$apk = Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk'
if (Test-Path $apk) { Copy-Item $apk (Join-Path $stage 'app\AfincCam.apk') } else { Write-Warning 'APK nao encontrado; o instalador vai sem o app do telefone' }

$iscc = @("$env:LOCALAPPDATA\Programs\Inno Setup 6\ISCC.exe", "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $iscc) { throw 'Inno Setup 6 nao encontrado (winget install JRSoftware.InnoSetup)' }
Write-Host 'Montando o instalador...'
& $iscc "/DStage=$stage" "/DAppVer=$Versao" /Qp (Join-Path $here 'instalador\afinccam.iss')
if ($LASTEXITCODE -ne 0) { throw 'o Inno Setup falhou' }
$out = Join-Path $here 'dist\AfincCam-Setup.exe'
Write-Host ("Pronto: {0} ({1:N0} MB)" -f $out, ((Get-Item $out).Length / 1MB))
