@echo off
rem Monta windows\dist\AfincCam-Setup.exe. Veja montar-instalador.ps1.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0montar-instalador.ps1" %*
