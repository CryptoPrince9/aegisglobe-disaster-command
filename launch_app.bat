@echo off
setlocal EnableExtensions

set "APP_DIR=D:\Antigravity\scratch\global-disaster-command"
set "APP_URL=http://127.0.0.1:4890"
set "CHROME_EXE=C:\Program Files\Google\Chrome\Application\chrome.exe"
set "CHROME_X86=C:\Program Files (x86)\Google\Chrome\Application\chrome.exe"

cd /d "%APP_DIR%"

netstat -ano | findstr /R /C:":4890 .*LISTENING" >nul 2>&1
if errorlevel 1 (
    powershell -NoProfile -WindowStyle Hidden -Command "Start-Process -FilePath 'uv' -ArgumentList 'run','uvicorn','server.app:app','--host','127.0.0.1','--port','4890' -WorkingDirectory '%APP_DIR%' -WindowStyle Hidden"
)

powershell -NoProfile -WindowStyle Hidden -Command "for ($i = 0; $i -lt 30; $i++) { try { $r = Invoke-WebRequest -Uri '%APP_URL%/api/health' -UseBasicParsing -TimeoutSec 2; if ($r.StatusCode -eq 200) { exit 0 } } catch {}; Start-Sleep -Milliseconds 300 }; exit 0"

if exist "%CHROME_EXE%" (
    start "" "%CHROME_EXE%" --app=%APP_URL%
) else if exist "%CHROME_X86%" (
    start "" "%CHROME_X86%" --app=%APP_URL%
) else (
    start "" "%APP_URL%"
)

endlocal
exit /b 0
