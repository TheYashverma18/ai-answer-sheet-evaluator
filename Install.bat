@echo off
rem For developers working from the source code: builds the app, then installs it with
rem Desktop and Start-menu shortcuts (asks for your Gemini API key). Needs a JDK 21.
rem Group members who got the ready-made zip use the Install.bat inside that zip instead.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0packaging\build-app.ps1"
if errorlevel 1 goto :end
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0target\release\AI Answer Sheet Evaluator\install.ps1"
:end
echo.
pause
