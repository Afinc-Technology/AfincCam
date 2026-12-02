# Instala o toolchain Android sem Android Studio: JDK 17 + command-line tools + SDK 34 + Gradle.
# ASCII puro (PowerShell 5.1). Idempotente: pula o que ja existe.
$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
$sdk    = "$env:LOCALAPPDATA\Android\Sdk"
$dlCmd  = "$env:LOCALAPPDATA\Android\dl-cmdline"
$dlGr   = "$env:LOCALAPPDATA\Android\dl-gradle"
$gradleHome = "$env:LOCALAPPDATA\Android\gradle"

function Find-Jdk17 {
  $c = Get-ChildItem "C:\Program Files\Microsoft" -Directory -Filter "jdk-17*" -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($c) { return $c.FullName }
  $c = Get-ChildItem "C:\Program Files\Eclipse Adoptium" -Directory -Filter "jdk-17*" -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($c) { return $c.FullName }
  return $null
}

Write-Output "[1/4] JDK 17"
$jdk = Find-Jdk17
if (-not $jdk) {
  winget install --id Microsoft.OpenJDK.17 --accept-package-agreements --accept-source-agreements --silent | Select-Object -Last 3
  $jdk = Find-Jdk17
}
Write-Output ("JDK17 = " + $jdk)
if (-not $jdk) { Write-Output "FALHA: JDK 17 nao instalado"; exit 1 }
$env:JAVA_HOME = $jdk
$env:Path = "$jdk\bin;" + $env:Path

Write-Output "[2/4] Android command-line tools"
$sm = "$sdk\cmdline-tools\latest\bin\sdkmanager.bat"
if (-not (Test-Path $sm)) {
  New-Item -ItemType Directory -Force -Path $dlCmd, "$sdk\cmdline-tools" | Out-Null
  $zip = "$dlCmd\cmdline.zip"
  $urls = @(
    "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip",
    "https://dl.google.com/android/repository/commandlinetools-win-13114758_latest.zip"
  )
  foreach ($u in $urls) {
    try { Invoke-WebRequest -Uri $u -OutFile $zip -UseBasicParsing -ErrorAction Stop; Write-Output ("baixado: " + $u); break }
    catch { Write-Output ("falhou: " + $u) }
  }
  Expand-Archive -Path $zip -DestinationPath "$dlCmd\x" -Force
  if (Test-Path "$sdk\cmdline-tools\latest") { Remove-Item "$sdk\cmdline-tools\latest" -Recurse -Force }
  Move-Item "$dlCmd\x\cmdline-tools" "$sdk\cmdline-tools\latest"
}
Write-Output ("sdkmanager existe: " + (Test-Path $sm))

Write-Output "[3/4] SDK packages"
(1..40 | ForEach-Object { 'y' }) | & $sm --sdk_root=$sdk --licenses | Select-Object -Last 2
& $sm --sdk_root=$sdk "platform-tools" "platforms;android-34" "build-tools;34.0.0" | Select-Object -Last 3
Write-Output ("platform 34: " + (Test-Path "$sdk\platforms\android-34") + " | build-tools: " + (Test-Path "$sdk\build-tools\34.0.0"))

Write-Output "[4/4] Gradle 8.9"
if (-not (Test-Path "$gradleHome\gradle-8.9\bin\gradle.bat")) {
  New-Item -ItemType Directory -Force -Path $dlGr, $gradleHome | Out-Null
  Invoke-WebRequest -Uri "https://services.gradle.org/distributions/gradle-8.9-bin.zip" -OutFile "$dlGr\gradle.zip" -UseBasicParsing
  Expand-Archive -Path "$dlGr\gradle.zip" -DestinationPath $gradleHome -Force
}
Write-Output ("gradle: " + (Test-Path "$gradleHome\gradle-8.9\bin\gradle.bat"))
Write-Output "TOOLCHAIN_DONE"
