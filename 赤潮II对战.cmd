@echo off
setlocal
cd /d "%~dp0"
set "RUNNER=%USERPROFILE%\.local\bin\uv.exe"
if not exist "%RUNNER%" set "RUNNER=uv"
set "MODE=plus"
echo Crimson II  -  1v1
echo 1. Challenge  (AI x1.5)
echo 2. Equal income
choice /c 12 /n /m "Choose 1 or 2: "
if errorlevel 2 set "MODE=equal"
"%RUNNER%" run --offline --python 3.12 python -X utf8 play_local.py start --tide %MODE% --income 2.5 --choose-map
if errorlevel 1 pause
