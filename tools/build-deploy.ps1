# Compila, instala e sobe o app no telefone (USB). ASCII puro (PowerShell 5.1).
# Uso: .\build-deploy.ps1            (compila + instala + inicia)
#      .\build-deploy.ps1 -NoBuild   (so reinstala e inicia)
param([switch]$NoBuild)
$root = Split-Path -Parent $PSScriptRoot
$env:JAVA_HOME = (Get-ChildItem "C:\Program Files\Microsoft" -Directory -Filter "jdk-17*" | Select-Object -First 1).FullName
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:Path = "$env:JAVA_HOME\bin;" + $env:Path
$gradle = "$env:LOCALAPPDATA\Android\gradle\gradle-8.9\bin\gradle.bat"
$apk = "$root\app\build\outputs\apk\debug\app-debug.apk"
$pkg = "br.com.afinc.cam"

Set-Location $root
if (-not $NoBuild) {
  cmd /c "`"$gradle`" --no-daemon -q assembleDebug > build.log 2>&1"
  if ($LASTEXITCODE -ne 0) {
    Write-Output "BUILD FALHOU"
    Get-Content build.log | Where-Object { $_.Trim() -ne '' } | Select-Object -Last 40
    exit 1
  }
  Write-Output "build ok"
}
$r = (adb install -r $apk 2>&1 | Select-Object -Last 1)
Write-Output ("install: " + $r)
if ("$r" -notmatch 'Success') {
  Write-Output "Instalacao recusada. Em aparelhos Xiaomi/HyperOS: desbloqueie a tela, ligue 'Instalar via USB' nas"
  Write-Output "opcoes do desenvolvedor e toque em Instalar quando o aviso aparecer no telefone."
  exit 2
}
adb shell pm grant $pkg android.permission.CAMERA | Out-Null
adb shell pm grant $pkg android.permission.POST_NOTIFICATIONS | Out-Null
adb shell am force-stop $pkg | Out-Null
adb logcat -c
adb shell am start -n "$pkg/.MainActivity" | Out-Null
adb forward tcp:8080 tcp:8080 | Out-Null
Start-Sleep -Seconds 5
adb logcat -d -s AfincCam:V AndroidRuntime:E | Select-Object -Last 15
