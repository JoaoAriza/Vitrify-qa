@echo off
rem Sobe o ambiente de teste (Postgres 5436, backend 8091, frontend 5175). Ver env\up.ps1.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0up.ps1" %*
