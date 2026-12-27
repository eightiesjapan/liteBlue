@echo off
rem liteBlue - problem report (Windows): one text file to attach when asking for help. Changes nothing.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\report.ps1"
echo.
pause
