@echo off
rem Editor de animaciones MechDog: servidor local (pagina + puente USB que no reinicia al perro) y navegador
cd /d "%~dp0"
start "Servidor editor MechDog" /min python servidor.py
timeout /t 2 >nul
start "" http://127.0.0.1:8765/editor/
