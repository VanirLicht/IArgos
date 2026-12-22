@echo off
rem Abre el visor de MuJoCo (en Windows) con MechDog simulados manejados por el controlador entrenado.
rem Teclas: N siguiente perro, S soltar/seguir camara, C controlador, R reiniciar, Espacio pausa.
rem Uso: Ver_perros_simulados.bat [numero_de_perros]   (por omision 10)
cd /d "%~dp0"
set N=%1
if "%N%"=="" set N=10
echo Tomando el controlador mas reciente del entrenamiento...
wsl -d Ubuntu-24.04 -- bash -lc "cd /mnt/c/Users/eliot/MechDog_IA/simulacion && ~/mechdog_sim/.venv/bin/python -W ignore exportar_politica.py"
python ver.py %N%
