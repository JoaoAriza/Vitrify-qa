@echo off
rem Desliga o ambiente de teste e apaga o banco descartavel. Ver env\down.ps1.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0down.ps1" %*
