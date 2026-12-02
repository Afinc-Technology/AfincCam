@echo off
rem Instala (ou, com -Remover, desinstala) o Afinc Cam para Windows. Veja instalar.ps1.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0instalar.ps1" %*
