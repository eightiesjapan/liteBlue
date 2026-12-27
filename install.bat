@echo off
rem liteBlue - installer launcher (Windows)
rem Opens itself once more in the classic console window: only there the installer can make its writing bigger.
if defined LITEBLUE_WINDOW goto run
set LITEBLUE_WINDOW=1
if not exist "%SystemRoot%\System32\conhost.exe" goto run
start "liteBlue" "%SystemRoot%\System32\conhost.exe" "%~f0"
if not errorlevel 1 exit /b
:run
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\install.ps1"
echo.
pause
