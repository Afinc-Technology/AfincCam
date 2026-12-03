# So compila o app Android (sem instalar nem abrir no telefone). ASCII puro (PowerShell 5.1).
$root = Split-Path -Parent $PSScriptRoot
$env:JAVA_HOME = (Get-ChildItem "C:\Program Files\Microsoft" -Directory -Filter "jdk-17*" | Select-Object -First 1).FullName
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:Path = "$env:JAVA_HOME\bin;" + $env:Path
$gradle = "$env:LOCALAPPDATA\Android\gradle\gradle-8.9\bin\gradle.bat"
Set-Location $root
cmd /c "`"$gradle`" --no-daemon -q assembleDebug > build.log 2>&1"
if ($LASTEXITCODE -ne 0) {
  Write-Output "BUILD FALHOU"
  Get-Content build.log | Where-Object { $_ -match '^e: |error:' } | Select-Object -First 25
  exit 1
}
Write-Output "build ok"
