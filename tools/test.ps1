# Roda todos os testes automatizados: os do app Android (Gradle) e os das paginas e do protocolo (Node).
# ASCII puro (PowerShell 5.1). Uso: tools\test.ps1
$root = Split-Path -Parent $PSScriptRoot
$env:JAVA_HOME = (Get-ChildItem "C:\Program Files\Microsoft" -Directory -Filter "jdk-17*" | Select-Object -First 1).FullName
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:Path = "$env:JAVA_HOME\bin;" + $env:Path
$gradle = "$env:LOCALAPPDATA\Android\gradle\gradle-8.9\bin\gradle.bat"
Set-Location $root
$fail = 0
Write-Output "== app Android (Gradle)"
cmd /c "`"$gradle`" --no-daemon -q testDebugUnitTest > test.log 2>&1"
if ($LASTEXITCODE -ne 0) { $fail = 1; Write-Output "FALHOU"; Get-Content test.log | Where-Object { $_ -match 'FAILED|^e: |AssertionError|expected|Exception' } | Select-Object -First 30 }
else {
  $xml = Get-ChildItem "app\build\test-results\testDebugUnitTest\*.xml" -ErrorAction SilentlyContinue
  $n = 0; $bad = 0
  foreach ($x in $xml) { [xml]$d = Get-Content $x.FullName; $n += [int]$d.testsuite.tests; $bad += [int]$d.testsuite.failures + [int]$d.testsuite.errors }
  Write-Output "ok: $n testes, $bad falhas"
}
Write-Output "== paginas e protocolo (Node)"
node --test "tools/test/*.test.mjs"
if ($LASTEXITCODE -ne 0) { $fail = 1 }
exit $fail
