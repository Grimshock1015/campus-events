@echo off
setlocal
cd /d "%~dp0"
echo Starting Gather and PostgreSQL. The first build may take a few minutes.
docker compose up --build --wait -d
if errorlevel 1 (
    echo Could not start Gather. Check Docker Desktop and ports 8080 and 55432.
    pause
    exit /b 1
)
echo Gather is ready at http://127.0.0.1:8080/
if /I not "%~1"=="--no-browser" start "" "http://127.0.0.1:8080/"
