@echo off
setlocal
cd /d "%~dp0"
docker compose stop
if errorlevel 1 (
    pause
    exit /b 1
)
echo Stopped Gather. PostgreSQL data is saved.
