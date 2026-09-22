@echo off
chcp 65001 >nul 2>&1

echo [ContestHelper] Starting backend and frontend...

cd /d "%~dp0backend"
start "Backend" cmd /k "python -m uvicorn app.main:app --host 127.0.0.1 --port 8800 --reload"

cd /d "%~dp0frontend"
start "Frontend" cmd /k "npm run dev"

timeout /t 4 /nobreak >nul

start "" "http://localhost:5173"

echo.
echo   Backend:  http://127.0.0.1:8800
echo   Frontend: http://localhost:5173
echo.
echo   Press any key to stop all services...
pause >nul

taskkill /FI "WINDOWTITLE eq Backend" /F >nul 2>&1
taskkill /FI "WINDOWTITLE eq Frontend" /F >nul 2>&1
echo [ContestHelper] Stopped.
