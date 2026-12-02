# Instala o Afinc Cam para Windows: o aplicativo (painel + bandeja) e o driver da camera "Afinc Cam".
# Uso: instalar.cmd            (compila, pede permissao de administrador e instala)
#      instalar.cmd -Remover   (desinstala)
# Precisa de: Windows 11, .NET 10 SDK (para compilar) e ffmpeg no PATH (para decodificar o video).
param([switch]$Remover, [switch]$Elevado, [string]$Stage)

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$dest = Join-Path $env:ProgramFiles 'AfincCam'
$comhost = Join-Path $dest 'driver\AfincCam.Source.comhost.dll'
$atalho = Join-Path $env:ProgramData 'Microsoft\Windows\Start Menu\Programs\Afinc Cam.lnk'

if (-not $Elevado) {
    if (-not $Remover) {
        $Stage = Join-Path $env:TEMP 'afinccam-stage'
        if (Test-Path $Stage) { Remove-Item $Stage -Recurse -Force }
        Write-Host 'Compilando...'
        dotnet publish (Join-Path $here 'AfincCam.Source\AfincCam.Source.csproj') -c Release -o (Join-Path $Stage 'driver') -nologo -v q
        if ($LASTEXITCODE -ne 0) { throw 'falha ao compilar o driver' }
        dotnet publish (Join-Path $here 'AfincCam.App\AfincCam.App.csproj') -c Release -o (Join-Path $Stage 'app') -nologo -v q
        if ($LASTEXITCODE -ne 0) { throw 'falha ao compilar o aplicativo' }
    }
    Write-Host 'Pedindo permissao de administrador (aprove o aviso do Windows)...'
    $a = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$($MyInvocation.MyCommand.Path)`"", '-Elevado')
    if ($Remover) { $a += '-Remover' } else { $a += @('-Stage', "`"$Stage`"") }
    $p = Start-Process powershell -Verb RunAs -ArgumentList $a -Wait -PassThru
    if ($p.ExitCode -ne 0) { throw "a etapa de administrador falhou (codigo $($p.ExitCode)); veja $env:ProgramData\AfincCam-instalar.log" }
    if (-not $Remover) {
        Start-Process (Join-Path $dest 'app\AfincCam.exe') -ArgumentList '--tray'
        Write-Host "Instalado em $dest. O Afinc Cam esta na bandeja; a camera 'Afinc Cam' aparece com o telefone conectado."
    } else { Write-Host 'Removido.' }
    return
}

# ---------------- daqui para baixo roda como administrador
Start-Transcript -Path (Join-Path $env:ProgramData 'AfincCam-instalar.log') -Force | Out-Null
try {
    Get-Process AfincCam -ErrorAction SilentlyContinue | Stop-Process -Force
    # o servico de cameras do Windows mantem o driver carregado; ele volta sozinho quando alguem pede uma camera
    Stop-Service FrameServer -Force -ErrorAction SilentlyContinue
    Stop-Service FrameServerMonitor -Force -ErrorAction SilentlyContinue
    Start-Sleep -Milliseconds 800
    if (Test-Path $comhost) { & regsvr32.exe /s /u $comhost; Start-Sleep -Milliseconds 300 }
    if (Test-Path $dest) { Remove-Item $dest -Recurse -Force }
    if (Test-Path $atalho) { Remove-Item $atalho -Force }

    if (-not $Remover) {
        New-Item -ItemType Directory -Path $dest -Force | Out-Null
        Copy-Item (Join-Path $Stage 'driver') (Join-Path $dest 'driver') -Recurse
        Copy-Item (Join-Path $Stage 'app') (Join-Path $dest 'app') -Recurse
        $r = Start-Process regsvr32.exe -ArgumentList '/s', "`"$comhost`"" -Wait -PassThru
        if ($r.ExitCode -ne 0) { throw "regsvr32 devolveu $($r.ExitCode)" }
        $sh = New-Object -ComObject WScript.Shell
        $lnk = $sh.CreateShortcut($atalho)
        $lnk.TargetPath = Join-Path $dest 'app\AfincCam.exe'
        $lnk.WorkingDirectory = Join-Path $dest 'app'
        $lnk.Description = 'Afinc Cam - painel e camera do Windows'
        $lnk.Save()
        Write-Host 'driver registrado'
    }
    Stop-Transcript | Out-Null
    exit 0
} catch {
    Write-Host "ERRO: $_"
    Stop-Transcript | Out-Null
    exit 1
}
