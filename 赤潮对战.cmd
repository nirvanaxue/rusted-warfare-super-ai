@echo off
setlocal
cd /d "%~dp0"
set "RUNNER=%USERPROFILE%\.local\bin\uv.exe"
if not exist "%RUNNER%" set "RUNNER=uv"
"%RUNNER%" run --offline --python 3.12 python -X utf8 play_local.py start --crimson --income 2.5
if errorlevel 1 (
    echo Lobby failed to start. See runs\human for the desktop log.
    pause
    exit /b 1
)
