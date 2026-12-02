@echo off
rem Afinc Cam como camera do Windows ("OBS Virtual Camera"), sem o OBS aberto.
rem Compila na primeira vez. Precisa do OBS instalado (pelo driver), do ffmpeg no PATH e do .NET 10.
setlocal
set "DIR=%~dp0wincam"
set "EXE=%DIR%\bin\Release\net10.0-windows\afinccam-wincam.exe"
if not exist "%EXE%" dotnet build "%DIR%\AfincCam.WinCam.csproj" -c Release -nologo -v q || exit /b 1
"%EXE%" %*
