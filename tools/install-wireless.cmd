@echo off
setlocal
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -ExecutionPolicy RemoteSigned -File "%~dp0install-wireless.ps1"
set "result=%errorlevel%"
echo.
pause
exit /b %result%
