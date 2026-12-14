@echo off
rem Abre el panel de Botanic Network. El panel corre oculto (sin ventanas); esta ventana se cierra sola.
rem Para verlo con su consola (diagnóstico): scripts\panel.bat --consola
if /i "%~1"=="--consola" (
  title MCN-panel
  "%~dp0..\runtime\node\node.exe" "%~dp0..\tools\panel\panel.js" %2 %3 %4
  pause
  exit /b
)
if /i "%~1"=="--auto" (
  start "" wscript.exe "%~dp0panel-oculto.vbs" --auto
  exit /b
)
start "" wscript.exe "%~dp0abrir-panel.vbs"
