@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0schedule-backup.ps1" %*
pause
