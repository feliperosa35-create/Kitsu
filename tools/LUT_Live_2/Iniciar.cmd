@echo off
setlocal
cd /d "%~dp0" || exit /b 1
echo Kitsu LUT Live 2 - Pressione Ctrl+C para parar.
python -u coletar.py --watch
if errorlevel 1 pause
