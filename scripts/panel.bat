@echo off
title MCN-panel
set "NODE=%~dp0..\runtime\node\node.exe"
if not exist "%NODE%" (
  echo Falta Node.js. Ejecuta primero scripts\setup.bat
  pause
  exit /b 1
)
"%NODE%" "%~dp0..\tools\panel\panel.js" %*
pause
